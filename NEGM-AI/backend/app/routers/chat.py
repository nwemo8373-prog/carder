"""Public Chat Completions route with OpenAI compatibility, SSE streaming, RAG grounding & metrics."""

import time
from typing import Any, Dict

from fastapi import APIRouter, Depends, HTTPException, Response, status
from fastapi.responses import StreamingResponse

from ..deps import AppRuntime, authenticate_api_key, get_runtime
from ..schemas import ChatCompletionRequest

router = APIRouter(tags=["Chat Completions"])


def _execute_chat(
    body: ChatCompletionRequest,
    key_rec: Dict[str, Any],
    runtime: AppRuntime,
    response: Response,
):
    model_rec = runtime.db.get_model(body.model)
    if not model_rec or model_rec["status"] == "disabled":
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=f"Model '{body.model}' is unavailable.")

    max_allowed_tokens = int(key_rec.get("max_tokens_per_request", 4096))
    capped_tokens = min(body.max_tokens, max_allowed_tokens)
    messages = [{"role": m.role, "content": m.content} for m in body.messages]

    rag_sources = []
    if body.use_rag:
        docs = runtime.db.list_documents()
        last_user = next((m["content"] for m in reversed(messages) if m["role"] == "user"), "")
        rag_sources = runtime.rag_module.retrieve_top_chunks(last_user, docs, top_k=3)

    if body.stream:
        def _sse_stream():
            for chunk in runtime.engine.stream_chat_sse(
                messages=messages,
                model_id=body.model,
                rag_sources=rag_sources,
                temperature=body.temperature,
                max_tokens=capped_tokens,
            ):
                yield chunk
            runtime.db.record_api_usage(
                api_key_id=key_rec["id"],
                developer_account_id=key_rec["developer_account_id"],
                endpoint="/api/v1/chat/completions",
                method="POST",
                model_id=body.model,
                status_code=200,
                latency_ms=15,
                prompt_tokens=24,
                completion_tokens=32,
            )

        return StreamingResponse(_sse_stream(), media_type="text/event-stream")

    try:
        reply_text, meta = runtime.engine.generate_chat(
            messages=messages,
            model_id=body.model,
            rag_sources=rag_sources,
            temperature=body.temperature,
            max_tokens=capped_tokens,
        )
    except Exception as exc:
        runtime.db.record_api_usage(
            api_key_id=key_rec["id"],
            developer_account_id=key_rec["developer_account_id"],
            endpoint="/api/v1/chat/completions",
            method="POST",
            model_id=body.model,
            status_code=502,
            latency_ms=10,
            error_detail=str(exc),
        )
        raise HTTPException(status_code=status.HTTP_502_BAD_GATEWAY, detail=f"Inference failure: {exc}") from exc

    request_id = runtime.db.record_api_usage(
        api_key_id=key_rec["id"],
        developer_account_id=key_rec["developer_account_id"],
        endpoint="/api/v1/chat/completions",
        method="POST",
        model_id=body.model,
        status_code=200,
        latency_ms=meta["latency_ms"],
        prompt_tokens=meta["prompt_tokens"],
        completion_tokens=meta["completion_tokens"],
    )
    response.headers["X-Request-Id"] = request_id

    return {
        "id": f"chatcmpl-{request_id[:12]}",
        "request_id": request_id,
        "object": "chat.completion",
        "created": int(time.time()),
        "model": body.model,
        "provider": "NEGM AI",
        "response": reply_text,
        "sources": meta["sources"],
        "prompt_tokens": meta["prompt_tokens"],
        "completion_tokens": meta["completion_tokens"],
        "total_tokens": meta["total_tokens"],
        "latency_ms": meta["latency_ms"],
        "usage": {
            "prompt_tokens": meta["prompt_tokens"],
            "completion_tokens": meta["completion_tokens"],
            "total_tokens": meta["total_tokens"],
        },
        "choices": [
            {
                "index": 0,
                "message": {"role": "assistant", "content": reply_text},
                "finish_reason": "stop",
            }
        ],
    }


@router.post("/api/v1/chat/completions")
def chat_completions(
    body: ChatCompletionRequest,
    response: Response,
    key_rec: Dict[str, Any] = Depends(authenticate_api_key("chat")),
    runtime: AppRuntime = Depends(get_runtime),
):
    return _execute_chat(body, key_rec, runtime, response)


@router.post("/v1/chat/completions")
def openai_compat_chat(
    body: ChatCompletionRequest,
    response: Response,
    key_rec: Dict[str, Any] = Depends(authenticate_api_key("chat")),
    runtime: AppRuntime = Depends(get_runtime),
):
    return _execute_chat(body, key_rec, runtime, response)
