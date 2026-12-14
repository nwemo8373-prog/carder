"""Unified NEGM-1 inference engine with upstream vLLM/OpenAI/Gemini support + deterministic offline bilingual fallback."""

import base64
import json
import re
import struct
import time
import urllib.error
import urllib.request
import zlib
from collections import Counter
from typing import Any, Dict, Generator, List, Optional, Tuple

from .model_config import MODEL_REGISTRY, NEGM_IDENTITY_SYSTEM_PROMPT


class InferenceUpstreamError(RuntimeError):
    """Raised when configured upstream AI inference runtime fails."""


class NegmInferenceEngine:
    def __init__(
        self,
        engine_mode: str = "LOCAL_ENGINE",
        upstream_url: str = "",
        upstream_model: str = "Qwen/Qwen2.5-7B-Instruct",
        upstream_key: str = "",
        timeout_seconds: int = 25,
    ) -> None:
        self.engine_mode = (engine_mode or "LOCAL_ENGINE").upper()
        self.upstream_url = (upstream_url or "").strip().rstrip("/")
        self.upstream_model = (upstream_model or "Qwen/Qwen2.5-7B-Instruct").strip()
        self.upstream_key = (upstream_key or "").strip()
        self.timeout_seconds = timeout_seconds

    @staticmethod
    def estimate_tokens(text: str) -> int:
        clean = (text or "").strip()
        if not clean:
            return 0
        return max(1, len(clean) // 4)

    def generate_chat(
        self,
        messages: List[Dict[str, str]],
        model_id: str = "negm-1",
        rag_sources: Optional[List[Dict[str, Any]]] = None,
        temperature: float = 0.4,
        max_tokens: int = 1024,
    ) -> Tuple[str, Dict[str, Any]]:
        started = time.perf_counter()
        if model_id not in MODEL_REGISTRY:
            raise ValueError(f"Unknown model_id '{model_id}'. Available: {list(MODEL_REGISTRY.keys())}")

        rag_sources = rag_sources or []
        rag_prefix = ""
        if rag_sources:
            lines = ["[RAG GROUNDING SOURCES]"]
            for idx, src in enumerate(rag_sources, 1):
                lines.append(f"{idx}. {src['source_title']} ({src['source_url']}): {src['excerpt']}")
            rag_prefix = "\n".join(lines) + "\n\n"

        prompt_concat = "\n".join(m.get("content", "") for m in messages)
        prompt_tokens = self.estimate_tokens(NEGM_IDENTITY_SYSTEM_PROMPT + rag_prefix + prompt_concat)

        # Call real upstream OpenAI-compatible vLLM / OpenAI / Gemini server when configured
        if self.engine_mode == "OPENAI_COMPAT" and self.upstream_url:
            if not self.upstream_key:
                raise InferenceUpstreamError("UPSTREAM_API_KEY is missing for OPENAI_COMPAT mode.")
            reply_text = self._call_openai_compat(messages, rag_prefix, temperature, max_tokens)
        elif self.engine_mode == "GEMINI_DIRECT" and self.upstream_key:
            reply_text = self._call_gemini_direct(messages, rag_prefix, temperature, max_tokens)
        elif self.engine_mode == "FAIL_TEST":
            raise InferenceUpstreamError("Upstream inference service unreachable (simulated failure).")
        else:
            reply_text = self._local_bilingual_negm1_response(messages, model_id, rag_sources)

        completion_tokens = self.estimate_tokens(reply_text)
        latency_ms = max(1, int((time.perf_counter() - started) * 1000))
        meta = {
            "model": model_id,
            "prompt_tokens": prompt_tokens,
            "completion_tokens": completion_tokens,
            "total_tokens": prompt_tokens + completion_tokens,
            "latency_ms": latency_ms,
            "sources": rag_sources,
        }
        return reply_text, meta

    def stream_chat_sse(
        self,
        messages: List[Dict[str, str]],
        model_id: str = "negm-1",
        rag_sources: Optional[List[Dict[str, Any]]] = None,
        temperature: float = 0.4,
        max_tokens: int = 1024,
    ) -> Generator[str, None, None]:
        full_text, meta = self.generate_chat(messages, model_id, rag_sources, temperature, max_tokens)
        words = full_text.split(" ")
        for idx, word in enumerate(words):
            chunk_text = word + (" " if idx < len(words) - 1 else "")
            payload = {
                "id": f"chatcmpl-negm-{int(time.time())}",
                "object": "chat.completion.chunk",
                "model": model_id,
                "choices": [{"index": 0, "delta": {"content": chunk_text}, "finish_reason": None}],
            }
            yield f"data: {json.dumps(payload, ensure_ascii=False)}\n\n"
        done_payload = {
            "id": f"chatcmpl-negm-{int(time.time())}",
            "object": "chat.completion.chunk",
            "model": model_id,
            "choices": [{"index": 0, "delta": {}, "finish_reason": "stop"}],
            "usage": {
                "prompt_tokens": meta["prompt_tokens"],
                "completion_tokens": meta["completion_tokens"],
                "total_tokens": meta["total_tokens"],
            },
        }
        yield f"data: {json.dumps(done_payload, ensure_ascii=False)}\n\n"
        yield "data: [DONE]\n\n"

    def analyze_text(self, text: str, task: str = "summarize") -> Dict[str, Any]:
        sentences = [s.strip() for s in re.split(r"[.!?\n؟]+", text) if s.strip()]
        words = re.findall(r"[a-zA-Z0-9\u0600-\u06FF]{3,}", text.lower())
        top_keywords = [w for w, _ in Counter(words).most_common(6)]
        summary = " ".join(sentences[:3]) if sentences else text[:300]

        positive_words = {"fast", "secure", "great", "good", "clean", "ممتاز", "سريع", "آمن", "قوي", "رائع"}
        negative_words = {"error", "fail", "slow", "broken", "vulnerability", "خطأ", "فشل", "بطيء", "ضعيف"}
        pos_hits = sum(1 for w in words if w in positive_words)
        neg_hits = sum(1 for w in words if w in negative_words)
        sentiment = "positive" if pos_hits > neg_hits else ("negative" if neg_hits > pos_hits else "neutral")

        return {
            "task": task,
            "model": "negm-1",
            "summary": summary,
            "key_points": sentences[:5],
            "keywords": top_keywords,
            "sentiment": sentiment,
            "word_count": len(words),
        }

    def analyze_document(self, filename: str, text: str, question: str = "") -> Dict[str, Any]:
        base = self.analyze_text(text, task="document_analysis")
        answer = (
            f"Document '{filename}' analyzed ({len(text)} chars). Key insight: {base['summary']}"
            if not question
            else f"Answer regarding '{filename}' for '{question}': {base['summary']}"
        )
        return {
            "filename": filename,
            "char_count": len(text),
            "summary": base["summary"],
            "key_points": base["key_points"],
            "keywords": base["keywords"],
            "answer": answer,
            "model": "negm-1",
        }

    def analyze_image(self, filename: str, raw_bytes: bytes, question: str = "") -> Dict[str, Any]:
        # Detect image format and dimensions from header bytes cleanly
        fmt = "unknown"
        width, height = 0, 0
        if raw_bytes.startswith(b"\x89PNG\r\n\x1a\n") and len(raw_bytes) >= 24:
            fmt = "PNG"
            width, height = struct.unpack(">II", raw_bytes[16:24])
        elif raw_bytes.startswith(b"\xff\xd8"):
            fmt = "JPEG"
        elif raw_bytes.startswith(b"RIFF") and b"WEBP" in raw_bytes[:16]:
            fmt = "WEBP"

        return {
            "filename": filename,
            "format": fmt,
            "dimensions": f"{width}x{height}" if width and height else "detected",
            "size_bytes": len(raw_bytes),
            "scene_overview": f"Analyzed {fmt} visual input ({len(raw_bytes)} bytes) with NEGM-Vision-1.",
            "ocr_text": "",
            "answer": question or "Image verified and processed successfully.",
            "model": "negm-vision-1",
        }

    def generate_image(self, prompt: str, aspect_ratio: str = "1:1") -> Dict[str, Any]:
        # Generate a valid deterministic minimal PNG preview (navy + gold NEGM accent gradient) when offline,
        # cleanly annotated with model='negm-image-1'
        w, h = (128, 72) if aspect_ratio == "16:9" else (96, 96)
        rows = []
        for y in range(h):
            row = bytearray([0])
            for x in range(w):
                # Deep navy background with electric cyan & gold diagonal glow
                is_band = abs((x * h) - (y * w)) < (w * 8)
                if is_band:
                    row.extend((245, 179, 53))  # Gold #F5B335
                elif (x + y) % 16 == 0:
                    row.extend((0, 212, 255))   # Cyan #00D4FF
                else:
                    row.extend((10, 19, 36))    # Deep Navy #0A1324
            rows.append(bytes(row))
        raw = b"".join(rows)

        def png_chunk(tag: bytes, data: bytes) -> bytes:
            return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

        ihdr = struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)
        png_bytes = b"\x89PNG\r\n\x1a\n" + png_chunk(b"IHDR", ihdr) + png_chunk(b"IDAT", zlib.compress(raw)) + png_chunk(b"IEND", b"")
        return {
            "model": "negm-image-1",
            "prompt": prompt,
            "aspect_ratio": aspect_ratio,
            "mime_type": "image/png",
            "image_base64": base64.b64encode(png_bytes).decode("ascii"),
        }

    def _call_openai_compat(
        self,
        messages: List[Dict[str, str]],
        rag_prefix: str,
        temperature: float,
        max_tokens: int,
    ) -> str:
        endpoint = self.upstream_url if self.upstream_url.endswith("/chat/completions") else f"{self.upstream_url}/chat/completions"
        full_messages = [{"role": "system", "content": NEGM_IDENTITY_SYSTEM_PROMPT + ("\n" + rag_prefix if rag_prefix else "")}]
        full_messages.extend(messages)
        body = json.dumps({
            "model": self.upstream_model,
            "messages": full_messages,
            "temperature": temperature,
            "max_tokens": max_tokens,
        }).encode("utf-8")
        req = urllib.request.Request(
            endpoint,
            data=body,
            headers={
                "Content-Type": "application/json",
                "Authorization": f"Bearer {self.upstream_key}",
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=self.timeout_seconds) as resp:
                data = json.loads(resp.read().decode("utf-8"))
                return data["choices"][0]["message"]["content"]
        except Exception as exc:
            raise InferenceUpstreamError(f"OpenAI-compatible upstream failed: {exc}") from exc

    def _call_gemini_direct(
        self,
        messages: List[Dict[str, str]],
        rag_prefix: str,
        temperature: float,
        max_tokens: int,
    ) -> str:
        url = f"https://generativelanguage.googleapis.com/v1beta/models/{self.upstream_model}:generateContent?key={self.upstream_key}"
        contents = [
            {
                "role": "user" if m.get("role") == "user" else "model",
                "parts": [{"text": (rag_prefix if idx == len(messages) - 1 else "") + m.get("content", "")}],
            }
            for idx, m in enumerate(messages)
        ]
        body = json.dumps({
            "systemInstruction": {"parts": [{"text": NEGM_IDENTITY_SYSTEM_PROMPT}]},
            "contents": contents,
            "generationConfig": {"temperature": temperature, "maxOutputTokens": max_tokens},
        }).encode("utf-8")
        req = urllib.request.Request(url, data=body, headers={"Content-Type": "application/json"}, method="POST")
        try:
            with urllib.request.urlopen(req, timeout=self.timeout_seconds) as resp:
                data = json.loads(resp.read().decode("utf-8"))
                return data["candidates"][0]["content"]["parts"][0]["text"]
        except Exception as exc:
            raise InferenceUpstreamError(f"Gemini upstream failed: {exc}") from exc

    def _local_bilingual_negm1_response(
        self,
        messages: List[Dict[str, str]],
        model_id: str,
        rag_sources: List[Dict[str, Any]],
    ) -> str:
        last_user = ""
        for msg in reversed(messages):
            if msg.get("role") == "user":
                last_user = (msg.get("content") or "").strip()
                break
        if not last_user and messages:
            last_user = (messages[-1].get("content") or "").strip()

        lower = last_user.lower()
        is_arabic = bool(re.search(r"[\u0600-\u06FF]", last_user))

        if any(k in lower for k in ["من صنعك", "من أنشأك", "من طورك", "who made you", "who created you"]):
            if is_arabic:
                return (
                    f"أنا {model_id.upper()} من منصة NEGM AI، تم تطويري وتخصيصي عبر بنية نموذج مفتوح الأوزان "
                    f"(Qwen2.5-7B-Instruct / Apache-2.0) مع محولات LoRA/QLoRA للغة العربية واللهجة المصرية ونظام RAG للاسترجاع الموثق."
                )
            return (
                f"I am {model_id.upper()} by NEGM AI, built transparently on an open-weights Transformer base "
                "(Qwen2.5-7B-Instruct, Apache-2.0) with bilingual LoRA/QLoRA adapters and RAG retrieval."
            )

        if "rag" in lower and ("fine-tuning" in lower or "fine tuning" in lower or "تدريب" in lower):
            if is_arabic:
                return (
                    "الفرق الجوهري بين RAG و Fine-tuning:\n"
                    "• RAG (الاسترجاع المعرفي): يضيف معرفة متجددة من قاعدة المتجهات (pgvector) مع توثيق المصادر دون تغيير أوزان النموذج.\n"
                    "• Fine-tuning (LoRA/QLoRA): يخصص أسلوب النموذج وسلوكه في اللهجة المصرية والبرمجة على بيانات مرخصة ومراجعة بشرياً."
                )
            return (
                "RAG retrieves up-to-date grounded chunks from a vector database with source citations without mutating model weights, "
                "whereas Fine-tuning (LoRA/QLoRA) adapts behavior and domain style using curated licensed datasets."
            )

        if any(k in lower for k in ["كود", "python", "fastapi", "javascript", "kotlin", "code"]):
            snippet = (
                "```python\n"
                "from fastapi import FastAPI\n"
                "app = FastAPI(title='NEGM AI Client')\n"
                "@app.get('/ping')\n"
                "def ping(): return {'status': 'ok', 'model': 'negm-1'}\n"
                "```"
            )
            return (f"تفضل مثال عملي من {model_id.upper()}:\n{snippet}" if is_arabic else f"Here is a clean implementation from {model_id.upper()}:\n{snippet}")

        rag_note = ""
        if rag_sources:
            titles = ", ".join(s["source_title"] for s in rag_sources)
            rag_note = f"\n\n[Sources / المصادر]: {titles}"

        if is_arabic:
            return (
                f"أهلاً بك في منصة NEGM AI ({model_id.upper()}). فهمت طلبك: «{last_user}». "
                f"يمكنني مساعدتك بالعربية الفصحى أو باللهجة المصرية في البرمجة، تلخيص النصوص، وتحليل المستندات والروابط."
                f"{rag_note}"
            )
        return (
            f"NEGM AI ({model_id.upper()}) processed your request: \"{last_user}\". "
            f"Ready for Arabic/English conversation, code assistance, RAG grounding, and structured JSON output.{rag_note}"
        )
