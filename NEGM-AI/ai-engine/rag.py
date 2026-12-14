"""Document parsing (TXT, DOCX, PDF), chunking, and vector cosine retrieval for NEGM AI RAG."""

import io
import math
import re
import zipfile
from collections import Counter
from typing import Any, Dict, List, Tuple


STOP_WORDS = {
    "the", "and", "is", "are", "was", "were", "in", "on", "of", "to", "for", "with", "a", "an",
    "في", "من", "على", "إلى", "عن", "أن", "إن", "مع", "هذا", "هذه", "التي", "الذي", "ما", "هل",
}


def tokenize(text: str) -> List[str]:
    tokens = re.findall(r"[a-zA-Z0-9\u0600-\u06FF]+", (text or "").lower())
    return [t for t in tokens if len(t) > 1 and t not in STOP_WORDS]


def chunk_text(text: str, chunk_size: int = 500, overlap: int = 80) -> List[str]:
    clean = re.sub(r"\s+", " ", (text or "").strip())
    if not clean:
        return []
    chunks: List[str] = []
    start = 0
    while start < len(clean):
        end = min(len(clean), start + chunk_size)
        chunks.append(clean[start:end].strip())
        if end >= len(clean):
            break
        start = max(start + 1, end - overlap)
    return chunks


def extract_document_text(filename: str, raw_bytes: bytes) -> str:
    lower = (filename or "").lower()
    if lower.endswith(".txt") or lower.endswith(".md") or lower.endswith(".json") or lower.endswith(".csv"):
        return raw_bytes.decode("utf-8", errors="replace")

    if lower.endswith(".docx"):
        try:
            with zipfile.ZipFile(io.BytesIO(raw_bytes)) as zf:
                if "word/document.xml" not in zf.namelist():
                    raise ValueError("Invalid DOCX archive: missing word/document.xml")
                xml_data = zf.read("word/document.xml").decode("utf-8", errors="replace")
                xml_data = xml_data.replace("</w:p>", "\n")
                text = re.sub(r"<[^>]+>", " ", xml_data)
                return re.sub(r"[ \t]+", " ", text).strip()
        except zipfile.BadZipFile as exc:
            raise ValueError("Corrupted or invalid DOCX file.") from exc

    if lower.endswith(".pdf"):
        if not raw_bytes.startswith(b"%PDF-"):
            raise ValueError("Invalid PDF signature header.")
        # Attempt optional pypdf if installed; otherwise extract text operators cleanly
        try:
            import pypdf  # type: ignore

            reader = pypdf.PdfReader(io.BytesIO(raw_bytes))
            pages = [page.extract_text() or "" for page in reader.pages]
            joined = "\n".join(pages).strip()
            if joined:
                return joined
        except ImportError:
            pass

        decoded = raw_bytes.decode("latin-1", errors="ignore")
        tj_matches = re.findall(r"\(([^()]{2,240})\)\s*Tj", decoded)
        if tj_matches:
            return " ".join(tj_matches)
        printable = re.sub(r"[^\x20-\x7E\n\r\t\u0600-\u06FF]+", " ", decoded)
        return re.sub(r"\s+", " ", printable).strip()

    raise ValueError("Unsupported file extension. Allowed formats: .pdf, .docx, .txt")


def cosine_similarity(query_tokens: List[str], doc_tokens: List[str]) -> float:
    if not query_tokens or not doc_tokens:
        return 0.0
    q_counts = Counter(query_tokens)
    d_counts = Counter(doc_tokens)
    shared = set(q_counts) & set(d_counts)
    dot = sum(q_counts[w] * d_counts[w] for w in shared)
    q_norm = math.sqrt(sum(v * v for v in q_counts.values()))
    d_norm = math.sqrt(sum(v * v for v in d_counts.values()))
    if q_norm == 0 or d_norm == 0:
        return 0.0
    return dot / (q_norm * d_norm)


def retrieve_top_chunks(query: str, docs: List[Dict[str, Any]], top_k: int = 3) -> List[Dict[str, Any]]:
    q_tokens = tokenize(query)
    scored: List[Tuple[float, Dict[str, Any]]] = []
    for doc in docs:
        score = cosine_similarity(q_tokens, tokenize(doc.get("content", "")))
        if score > 0.05:
            scored.append((score, doc))
    scored.sort(key=lambda pair: pair[0], reverse=True)
    return [
        {
            "source_title": item.get("source_title", "Knowledge Source"),
            "source_url": item.get("source_url", ""),
            "score": round(score, 4),
            "excerpt": item.get("content", "")[:400],
        }
        for score, item in scored[:top_k]
    ]
