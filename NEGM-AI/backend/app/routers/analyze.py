"""Text, SSRF-protected Link, Document (PDF/DOCX/TXT), Image Understanding, and Image Generation routes."""

import json
import re
import time
import urllib.request
from typing import Any, Dict, Optional

from fastapi import APIRouter, Depends, File, Form, HTTPException, Request, UploadFile, status

from ..deps import AppRuntime, authenticate_api_key, get_runtime
from ..schemas import AnalyzeDocumentJsonRequest, AnalyzeLinkRequest, AnalyzeTextRequest, ImageGenerationRequest
from ..security import SSRFBlockedError, validate_safe_public_url

router = APIRouter(tags=["Intelligence & Analysis"])

ALLOWED_DOC_EXTENSIONS = (".pdf", ".docx", ".txt")
ALLOWED_IMAGE_EXTENSIONS = (".png", ".jpg", ".jpeg", ".webp")


@router.post("/api/v1/analyze/text")
def analyze_text(
    body: AnalyzeTextRequest,
    key_rec: Dict[str, Any] = Depends(authenticate_api_key("analyze")),
    runtime: AppRuntime = Depends(get_runtime),
):
    started = time.perf_counter()
    res = runtime.engine.analyze_text(body.text, task=body.task)
    latency = max(1, int((time.perf_counter() - started) * 1000))
    req_id = runtime.db.record_api_usage(
        api_key_id=key_rec["id"],
        developer_account_id=key_rec["developer_account_id"],
        endpoint="/api/v1/analyze/text",
        method="POST",
        model_id="negm-1",
        status_code=200,
        latency_ms=latency,
        prompt_tokens=runtime.engine.estimate_tokens(body.text),
        completion_tokens=runtime.engine.estimate_tokens(res["summary"]),
    )
    return {"request_id": req_id, "latency_ms": latency, **res}


class _NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        validate_safe_public_url(newurl, resolve_dns=True)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


@router.post("/api/v1/analyze/link")
def analyze_link(
    body: AnalyzeLinkRequest,
    key_rec: Dict[str, Any] = Depends(authenticate_api_key("analyze")),
    runtime: AppRuntime = Depends(get_runtime),
):
    started = time.perf_counter()
    try:
        safe_url = validate_safe_public_url(body.url, resolve_dns=True)
    except SSRFBlockedError as exc:
        runtime.db.record_api_usage(
            api_key_id=key_rec["id"],
            developer_account_id=key_rec["developer_account_id"],
            endpoint="/api/v1/analyze/link",
            method="POST",
            model_id="negm-1",
            status_code=403,
            latency_ms=1,
            error_detail=str(exc),
        )
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail=str(exc)) from exc

    opener = urllib.request.build_opener(_NoRedirectHandler())
    req = urllib.request.Request(
        safe_url,
        headers={"User-Agent": "NEGM-AI-LinkIntel/1.0"},
        method="GET",
    )
    try:
        with opener.open(req, timeout=min(15, runtime.settings.request_timeout_seconds)) as resp:
            raw_html = resp.read(512 * 1024).decode("utf-8", errors="replace")
            http_status = resp.status
    except SSRFBlockedError as exc:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(status_code=status.HTTP_502_BAD_GATEWAY, detail=f"Failed to fetch public URL: {exc}") from exc

    title_m = re.search(r"<title[^>]*>(.*?)</title>", raw_html, flags=re.IGNORECASE | re.DOTALL)
    title = re.sub(r"\s+", " ", title_m.group(1)).strip() if title_m else safe_url
    clean_text = re.sub(r"<(script|style)[^>]*>.*?</\1>", " ", raw_html, flags=re.IGNORECASE | re.DOTALL)
    clean_text = re.sub(r"<[^>]+>", " ", clean_text)
    clean_text = re.sub(r"\s+", " ", clean_text).strip()

    analysis = runtime.engine.analyze_text(clean_text[:12000] or title, task="link_summary")
    if body.index_in_rag and clean_text:
        chunks = runtime.rag_module.chunk_text(clean_text[:15000])
        runtime.db.add_document_chunks(key_rec["user_id"], title, safe_url, "web", chunks)

    latency = max(1, int((time.perf_counter() - started) * 1000))
    req_id = runtime.db.record_api_usage(
        api_key_id=key_rec["id"],
        developer_account_id=key_rec["developer_account_id"],
        endpoint="/api/v1/analyze/link",
        method="POST",
        model_id="negm-1",
        status_code=200,
        latency_ms=latency,
    )
    return {
        "request_id": req_id,
        "url": safe_url,
        "http_status": http_status,
        "title": title,
        "question": body.question,
        "latency_ms": latency,
        **analysis,
    }


@router.post("/api/v1/analyze/document")
async def analyze_document(
    request: Request,
    file: Optional[UploadFile] = File(default=None),
    question: str = Form(default=""),
    key_rec: Dict[str, Any] = Depends(authenticate_api_key("analyze")),
    runtime: AppRuntime = Depends(get_runtime),
):
    started = time.perf_counter()
    content_type = (request.headers.get("content-type") or "").lower()

    if file is not None:
        filename = (file.filename or "").strip()
        lower_name = filename.lower()
        if not lower_name.endswith(ALLOWED_DOC_EXTENSIONS):
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=f"Invalid or forbidden document type '{filename}'. Only .pdf, .docx, .txt are accepted.",
            )
        raw_bytes = await file.read()
        if len(raw_bytes) > runtime.settings.max_document_bytes:
            raise HTTPException(
                status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE,
                detail=f"File exceeds max limit of {runtime.settings.max_document_bytes} bytes.",
            )
        try:
            extracted_text = runtime.rag_module.extract_document_text(filename, raw_bytes)
        except ValueError as exc:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    elif "application/json" in content_type:
        body_raw = await request.json()
        parsed = AnalyzeDocumentJsonRequest(**body_raw)
        lower_name = parsed.filename.lower()
        if not lower_name.endswith(ALLOWED_DOC_EXTENSIONS):
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=f"Invalid document extension '{parsed.filename}'. Only .pdf, .docx, .txt allowed.",
            )
        filename = parsed.filename
        extracted_text = parsed.content
        question = parsed.question
    else:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Upload a file (.pdf/.docx/.txt) or send JSON payload.")

    result = runtime.engine.analyze_document(filename, extracted_text, question=question)
    latency = max(1, int((time.perf_counter() - started) * 1000))
    req_id = runtime.db.record_api_usage(
        api_key_id=key_rec["id"],
        developer_account_id=key_rec["developer_account_id"],
        endpoint="/api/v1/analyze/document",
        method="POST",
        model_id="negm-1",
        status_code=200,
        latency_ms=latency,
        prompt_tokens=runtime.engine.estimate_tokens(extracted_text),
        completion_tokens=runtime.engine.estimate_tokens(result["summary"]),
    )
    return {"request_id": req_id, "latency_ms": latency, **result}


@router.post("/api/v1/analyze/image")
async def analyze_image(
    file: UploadFile = File(...),
    question: str = Form(default=""),
    key_rec: Dict[str, Any] = Depends(authenticate_api_key("analyze")),
    runtime: AppRuntime = Depends(get_runtime),
):
    started = time.perf_counter()
    filename = (file.filename or "image.png").strip()
    if not filename.lower().endswith(ALLOWED_IMAGE_EXTENSIONS):
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Only PNG, JPG, JPEG, WEBP images are supported.")
    raw_bytes = await file.read()
    if len(raw_bytes) > runtime.settings.max_document_bytes:
        raise HTTPException(status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE, detail="Image exceeds upload limit.")
    res = runtime.engine.analyze_image(filename, raw_bytes, question=question)
    latency = max(1, int((time.perf_counter() - started) * 1000))
    req_id = runtime.db.record_api_usage(
        api_key_id=key_rec["id"],
        developer_account_id=key_rec["developer_account_id"],
        endpoint="/api/v1/analyze/image",
        method="POST",
        model_id="negm-vision-1",
        status_code=200,
        latency_ms=latency,
    )
    return {"request_id": req_id, "latency_ms": latency, **res}


@router.post("/api/v1/images/generations")
def generate_image(
    body: ImageGenerationRequest,
    key_rec: Dict[str, Any] = Depends(authenticate_api_key("analyze")),
    runtime: AppRuntime = Depends(get_runtime),
):
    started = time.perf_counter()
    out = runtime.engine.generate_image(prompt=body.prompt, aspect_ratio=body.aspect_ratio)
    latency = max(1, int((time.perf_counter() - started) * 1000))
    req_id = runtime.db.record_api_usage(
        api_key_id=key_rec["id"],
        developer_account_id=key_rec["developer_account_id"],
        endpoint="/api/v1/images/generations",
        method="POST",
        model_id="negm-image-1",
        status_code=200,
        latency_ms=latency,
    )
    return {"request_id": req_id, "latency_ms": latency, **out}
