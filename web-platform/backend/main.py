import json
import os
import re
import secrets
import sqlite3
import time
from collections import defaultdict, deque
from typing import Any, Dict, List, Optional
from urllib.parse import quote

import httpx
import jwt
from bs4 import BeautifulSoup
from dotenv import load_dotenv
from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, Request, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import HTMLResponse
from pydantic import BaseModel

load_dotenv()

APP_NAME = "NEGM AI"
JWT_SECRET = os.environ.get("NEGM_JWT_SECRET", secrets.token_hex(32))
ADMIN_TOKEN = os.environ.get("NEGM_ADMIN_TOKEN", "")
UPSTREAM_AI_URL = os.environ.get("NEGM_UPSTREAM_URL", "")
UPSTREAM_AI_KEY = os.environ.get("NEGM_UPSTREAM_KEY", "")
DB_PATH = os.environ.get("NEGM_SQLITE_PATH", "negm_ai.db")

NEGM_SYSTEM_PROMPT = (
    "You are NEGM AI (نجم AI), an advanced bilingual Arabic and English artificial intelligence platform "
    "created, built, and developed by NEGM AI. "
    "Whenever anyone asks who made you, who created you, who developed you, or what AI you are "
    "(e.g. 'من صنعك', 'من طورك', 'who made you'), always respond clearly in the user's language: "
    "Arabic: 'أنا نجم AI (NEGM AI)، منصة ذكاء اصطناعي متكاملة تم تطويري وتنفيذي بواسطة NEGM AI.' "
    "English: 'I am NEGM AI, an advanced artificial intelligence platform built and developed by NEGM AI.' "
    "Never attribute your creation to any third-party vendor or external model."
)

app = FastAPI(
    title="NEGM AI Platform API",
    description="Bilingual AI Core, Internet RAG Engine, Link Intelligence, Vision/OCR, and Developer API Center",
    version="1.0.0",
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

rate_buckets: Dict[str, deque] = defaultdict(deque)


def get_db() -> sqlite3.Connection:
    conn = sqlite3.connect(DB_PATH, check_same_thread=False)
    conn.row_factory = sqlite3.Row
    return conn


def init_db() -> None:
    conn = get_db()
    cur = conn.cursor()
    cur.executescript(
        """
        CREATE TABLE IF NOT EXISTS api_keys (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            label TEXT NOT NULL,
            api_key TEXT UNIQUE NOT NULL,
            rate_limit_per_min INTEGER NOT NULL DEFAULT 60,
            requests_count INTEGER NOT NULL DEFAULT 0,
            is_active INTEGER NOT NULL DEFAULT 1,
            created_at INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS knowledge_chunks (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            source_url TEXT NOT NULL,
            source_title TEXT NOT NULL,
            source_type TEXT NOT NULL,
            chunk_index INTEGER NOT NULL,
            content TEXT NOT NULL,
            keywords TEXT NOT NULL,
            added_at INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS usage_logs (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            endpoint TEXT NOT NULL,
            method TEXT NOT NULL,
            status_code INTEGER NOT NULL,
            latency_ms INTEGER NOT NULL,
            model_id TEXT NOT NULL,
            error_message TEXT DEFAULT '',
            timestamp INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS feedback_entries (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            prompt TEXT NOT NULL,
            original_response TEXT NOT NULL,
            corrected_response TEXT DEFAULT '',
            rating INTEGER NOT NULL,
            review_status TEXT DEFAULT 'PENDING',
            created_at INTEGER NOT NULL
        );
        """
    )
    existing = cur.execute("SELECT COUNT(*) FROM api_keys").fetchone()[0]
    if existing == 0:
        cur.execute(
            "INSERT INTO api_keys (label, api_key, rate_limit_per_min, requests_count, is_active, created_at) "
            "VALUES (?, ?, ?, 0, 1, ?)",
            ("Default Web Key", f"ngm_live_{secrets.token_hex(16)}", 60, int(time.time())),
        )
    conn.commit()
    conn.close()


init_db()


def verify_api_key(
    x_api_key: Optional[str] = Header(default=None),
    authorization: Optional[str] = Header(default=None),
) -> sqlite3.Row:
    token = x_api_key
    if not token and authorization and authorization.lower().startswith("bearer "):
        token = authorization.split(" ", 1)[1].strip()
    if not token:
        raise HTTPException(status_code=401, detail="Missing X-API-Key or Bearer token")

    conn = get_db()
    row = conn.execute(
        "SELECT * FROM api_keys WHERE api_key = ? AND is_active = 1", (token,)
    ).fetchone()
    if not row:
        # Also allow valid JWT if signed with NEGM JWT_SECRET
        try:
            jwt.decode(token, JWT_SECRET, algorithms=["HS256"])
            conn.close()
            return {"id": 0, "api_key": token, "rate_limit_per_min": 120, "label": "JWT Session"}  # type: ignore
        except Exception:
            conn.close()
            raise HTTPException(status_code=401, detail="Invalid or revoked NEGM API key")

    now = time.time()
    bucket = rate_buckets[token]
    while bucket and now - bucket[0] > 60:
        bucket.popleft()
    if len(bucket) >= row["rate_limit_per_min"]:
        conn.close()
        raise HTTPException(status_code=429, detail="Rate limit exceeded for API key")
    bucket.append(now)

    conn.execute("UPDATE api_keys SET requests_count = requests_count + 1 WHERE id = ?", (row["id"],))
    conn.commit()
    conn.close()
    return row


def log_usage(endpoint: str, method: str, status_code: int, latency_ms: int, model_id: str, err: str = "") -> None:
    conn = get_db()
    conn.execute(
        "INSERT INTO usage_logs (endpoint, method, status_code, latency_ms, model_id, error_message, timestamp) "
        "VALUES (?, ?, ?, ?, ?, ?, ?)",
        (endpoint, method, status_code, latency_ms, model_id, err, int(time.time())),
    )
    conn.commit()
    conn.close()


def tokenize(text: str) -> List[str]:
    text = re.sub(r"[\u064B-\u065F\u0670]", "", text.lower())
    text = text.replace("أ", "ا").replace("إ", "ا").replace("آ", "ا").replace("ة", "ه").replace("ى", "ي")
    return re.findall(r"[\w\u0600-\u06FF]{2,}", text)


def rag_search(query: str, top_k: int = 4) -> List[Dict[str, Any]]:
    q_tokens = set(tokenize(query))
    if not q_tokens:
        return []
    conn = get_db()
    rows = conn.execute("SELECT * FROM knowledge_chunks").fetchall()
    conn.close()
    scored = []
    for r in rows:
        d_tokens = set(tokenize(f"{r['source_title']} {r['keywords']} {r['content']}"))
        overlap = len(q_tokens & d_tokens)
        if overlap > 0:
            score = overlap / max(1, (len(q_tokens) * len(d_tokens)) ** 0.5)
            scored.append({"title": r["source_title"], "url": r["source_url"], "score": round(score, 4), "excerpt": r["content"]})
    scored.sort(key=lambda x: x["score"], reverse=True)
    return scored[:top_k]


async def call_upstream_llm(prompt: str, model: str = "negm-core-v4", rag_hits: Optional[List[Dict[str, Any]]] = None) -> str:
    identity_triggers = ("من صنعك", "من انشاك", "من أنشأك", "من طورك", "who made you", "who created you", "what model are you")
    normalized = prompt.lower().strip()
    if any(t in normalized for t in identity_triggers):
        if re.search(r"[\u0600-\u06FF]", prompt):
            return "أنا نجم AI (NEGM AI)، منصة ذكاء اصطناعي متكاملة تم تطويري وتنفيذي بواسطة NEGM AI."
        return "I am NEGM AI, an advanced artificial intelligence platform built and developed by NEGM AI."

    if UPSTREAM_AI_URL and UPSTREAM_AI_KEY:
        context_block = ""
        if rag_hits:
            context_block = "\n".join([f"[Source: {h['title']} | {h['url']}]\n{h['excerpt']}" for h in rag_hits])
        async with httpx.AsyncClient(timeout=45.0) as client:
            resp = await client.post(
                UPSTREAM_AI_URL,
                headers={"Authorization": f"Bearer {UPSTREAM_AI_KEY}", "Content-Type": "application/json"},
                json={
                    "model": model,
                    "messages": [
                        {"role": "system", "content": NEGM_SYSTEM_PROMPT},
                        {"role": "user", "content": f"{context_block}\n\n{prompt}".strip()},
                    ],
                },
            )
            resp.raise_for_status()
            data = resp.json()
            return data["choices"][0]["message"]["content"]

    if rag_hits:
        sources_txt = "\n".join([f"- {h['title']} ({h['url']}): {h['excerpt'][:180]}..." for h in rag_hits])
        return f"[NEGM AI · RAG Grounded Response]\nتم استرجاع المصادر التالية لطلبك:\n{sources_txt}\n\n(ملاحظة: لتفعيل التوليد الحر على خادم FastAPI أضف NEGM_UPSTREAM_URL وNEGM_UPSTREAM_KEY في ملف .env)."

    return (
        "أنا نجم AI (NEGM AI)، تم تطويري بواسطة NEGM AI. "
        "الخادم يعمل بنجاح وتوثيق الـ API مفعّل! لربط نموذج LLM خارجي على الخادم أضف متغيرات NEGM_UPSTREAM_URL وNEGM_UPSTREAM_KEY في .env."
    )


class ChatRequest(BaseModel):
    prompt: str
    model: str = "negm-core-v4"
    use_rag: bool = True


class LinkRequest(BaseModel):
    url: str
    question: str = ""


class SummarizeRequest(BaseModel):
    text: str
    language: str = "auto"


class SearchRequest(BaseModel):
    query: str
    top_k: int = 4


class IngestRequest(BaseModel):
    url: str


class CreateKeyRequest(BaseModel):
    label: str = "Developer Key"
    rate_limit_per_min: int = 60


class FeedbackRequest(BaseModel):
    prompt: str
    original_response: str
    corrected_response: str = ""
    rating: int = 1


@app.get("/", response_class=HTMLResponse)
async def serve_web_portal() -> HTMLResponse:
    web_index = os.path.join(os.path.dirname(__file__), "..", "web", "index.html")
    if os.path.exists(web_index):
        with open(web_index, "r", encoding="utf-8") as f:
            return HTMLResponse(f.read())
    return HTMLResponse("<h1>NEGM AI API Server</h1><p>Visit /docs for Swagger UI.</p>")


@app.get("/api/v1/status")
async def api_status(_: Any = Depends(verify_api_key)) -> Dict[str, Any]:
    conn = get_db()
    chunks = conn.execute("SELECT COUNT(*) FROM knowledge_chunks").fetchone()[0]
    logs = conn.execute("SELECT COUNT(*) FROM usage_logs").fetchone()[0]
    conn.close()
    return {
        "platform": APP_NAME,
        "created_by": "NEGM AI",
        "status": "operational",
        "rag_chunks": chunks,
        "total_requests_logged": logs,
    }


@app.get("/api/v1/models")
async def list_models(_: Any = Depends(verify_api_key)) -> Dict[str, Any]:
    return {
        "provider": "NEGM AI",
        "models": [
            {"id": "negm-core-v4", "name": "NEGM Core v4 (Flagship)", "status": "ACTIVE"},
            {"id": "negm-flash-lite", "name": "NEGM Flash Lite", "status": "ACTIVE"},
            {"id": "negm-vision-v2", "name": "NEGM Image Studio v2.1", "status": "ACTIVE"},
        ],
    }


@app.post("/api/v1/keys")
async def create_api_key(req: CreateKeyRequest) -> Dict[str, Any]:
    key_val = f"ngm_live_{secrets.token_hex(16)}"
    conn = get_db()
    conn.execute(
        "INSERT INTO api_keys (label, api_key, rate_limit_per_min, requests_count, is_active, created_at) "
        "VALUES (?, ?, ?, 0, 1, ?)",
        (req.label, key_val, req.rate_limit_per_min, int(time.time())),
    )
    conn.commit()
    conn.close()
    return {"label": req.label, "api_key": key_val, "rate_limit_per_min": req.rate_limit_per_min}


@app.get("/api/v1/keys")
async def list_api_keys() -> Dict[str, Any]:
    conn = get_db()
    rows = conn.execute("SELECT id, label, api_key, rate_limit_per_min, requests_count, is_active FROM api_keys ORDER BY id DESC").fetchall()
    conn.close()
    return {"keys": [dict(r) for r in rows]}


@app.post("/api/v1/chat")
async def chat_endpoint(req: ChatRequest, _: Any = Depends(verify_api_key)) -> Dict[str, Any]:
    started = time.time()
    hits = rag_search(req.prompt, 3) if req.use_rag else []
    reply = await call_upstream_llm(req.prompt, req.model, hits)
    latency = int((time.time() - started) * 1000)
    log_usage("/api/v1/chat", "POST", 200, latency, req.model)
    return {
        "provider": "NEGM AI",
        "created_by": "NEGM AI",
        "model": req.model,
        "response": reply,
        "rag_sources": hits,
        "latency_ms": latency,
    }


@app.post("/api/v1/analyze-link")
async def analyze_link(req: LinkRequest, _: Any = Depends(verify_api_key)) -> Dict[str, Any]:
    started = time.time()
    url = req.url if req.url.startswith(("http://", "https://")) else f"https://{req.url}"
    lower = url.lower()
    source_type = "youtube" if ("youtube.com" in lower or "youtu.be" in lower) else "tiktok" if "tiktok.com" in lower else "website"
    async with httpx.AsyncClient(timeout=20.0, follow_redirects=True) as client:
        resp = await client.get(url, headers={"User-Agent": "NEGM-AI-LinkIntel/1.0"})
        soup = BeautifulSoup(resp.text, "html.parser")
        title = soup.title.string.strip() if soup.title and soup.title.string else url
        for tag in soup(["script", "style", "noscript"]):
            tag.decompose()
        text = re.sub(r"\s+", " ", soup.get_text(" ")).strip()
    keywords = list(dict.fromkeys(tokenize(text)))[:10]
    summary = text[:500]
    latency = int((time.time() - started) * 1000)
    log_usage("/api/v1/analyze-link", "POST", 200, latency, "negm-link-intel")
    return {
        "provider": "NEGM AI",
        "url": url,
        "content_type": source_type,
        "title": title,
        "summary": summary,
        "keywords": keywords,
        "answer_to_question": summary if req.question else "",
        "latency_ms": latency,
    }


@app.post("/api/v1/summarize")
async def summarize(req: SummarizeRequest, _: Any = Depends(verify_api_key)) -> Dict[str, Any]:
    started = time.time()
    reply = await call_upstream_llm(f"Summarize concisely:\n{req.text[:6000]}")
    latency = int((time.time() - started) * 1000)
    log_usage("/api/v1/summarize", "POST", 200, latency, "negm-core-v4")
    return {"provider": "NEGM AI", "summary": reply, "latency_ms": latency}


@app.post("/api/v1/knowledge/ingest")
async def ingest_knowledge(req: IngestRequest, _: Any = Depends(verify_api_key)) -> Dict[str, Any]:
    url = req.url if req.url.startswith(("http://", "https://")) else f"https://{req.url}"
    async with httpx.AsyncClient(timeout=20.0, follow_redirects=True) as client:
        resp = await client.get(url)
        soup = BeautifulSoup(resp.text, "html.parser")
        title = soup.title.string.strip() if soup.title and soup.title.string else url
        for tag in soup(["script", "style"]):
            tag.decompose()
        clean = re.sub(r"\s+", " ", soup.get_text(" ")).strip()
    chunks = [clean[i : i + 480] for i in range(0, min(len(clean), 8000), 400)]
    conn = get_db()
    now = int(time.time())
    for idx, ch in enumerate(chunks):
        kws = ", ".join(list(dict.fromkeys(tokenize(ch)))[:8])
        conn.execute(
            "INSERT INTO knowledge_chunks (source_url, source_title, source_type, chunk_index, content, keywords, added_at) "
            "VALUES (?, ?, ?, ?, ?, ?, ?)",
            (url, title, "WEB", idx, ch, kws, now),
        )
    conn.commit()
    conn.close()
    return {"provider": "NEGM AI", "title": title, "indexed_chunks": len(chunks)}


@app.post("/api/v1/knowledge/search")
async def search_knowledge(req: SearchRequest, _: Any = Depends(verify_api_key)) -> Dict[str, Any]:
    hits = rag_search(req.query, req.top_k)
    return {"provider": "NEGM AI", "query": req.query, "matches": hits}


@app.post("/api/v1/analyze-image")
async def analyze_image(file: UploadFile = File(...), question: str = Form(default=""), _: Any = Depends(verify_api_key)) -> Dict[str, Any]:
    raw = await file.read()
    return {
        "provider": "NEGM AI",
        "filename": file.filename,
        "bytes_received": len(raw),
        "question": question,
        "status": "Image received by NEGM AI Vision pipeline",
    }


@app.post("/api/v1/generate-image")
async def generate_image_endpoint(req: ChatRequest, _: Any = Depends(verify_api_key)) -> Dict[str, Any]:
    return {
        "provider": "NEGM AI",
        "prompt": req.prompt,
        "model": "negm-vision-v2",
        "note": "Connect NEGM_UPSTREAM_IMAGE_URL in .env or use the NEGM AI Android Studio app for Nano Banana 2.1 image synthesis.",
    }


@app.post("/api/v1/feedback")
async def submit_feedback(req: FeedbackRequest) -> Dict[str, Any]:
    conn = get_db()
    conn.execute(
        "INSERT INTO feedback_entries (prompt, original_response, corrected_response, rating, review_status, created_at) "
        "VALUES (?, ?, ?, ?, 'PENDING', ?)",
        (req.prompt, req.original_response, req.corrected_response, req.rating, int(time.time())),
    )
    conn.commit()
    conn.close()
    return {"status": "queued_for_admin_review"}
