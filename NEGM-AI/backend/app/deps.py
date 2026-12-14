"""Shared FastAPI dependencies for JWT auth, API-key hashing/rate-limit/quota checks, and RBAC."""

import json
from dataclasses import dataclass
from typing import Any, Dict, Optional

from fastapi import Depends, Header, HTTPException, Request, status

from .config import Settings
from .database import NegmDatabase
from .security import SlidingWindowRateLimiter, decode_jwt_token


@dataclass
class AppRuntime:
    settings: Settings
    db: NegmDatabase
    rate_limiter: SlidingWindowRateLimiter
    engine: Any
    rag_module: Any
    model_config_module: Any


def get_runtime(request: Request) -> AppRuntime:
    return request.app.state.negm


def get_current_user(
    authorization: Optional[str] = Header(default=None),
    runtime: AppRuntime = Depends(get_runtime),
) -> Dict[str, Any]:
    if not authorization or not authorization.lower().startswith("bearer "):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Missing Bearer JWT token.")
    token = authorization[7:].strip()
    payload = decode_jwt_token(token, runtime.settings.jwt_secret)
    if not payload or "sub" not in payload:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid or expired JWT token.")
    user = runtime.db.get_user_by_id(int(payload["sub"]))
    if not user or not user["is_active"]:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Account inactive or not found.")
    return user


def require_admin(user: Dict[str, Any] = Depends(get_current_user)) -> Dict[str, Any]:
    if user.get("role") != "admin":
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Admin role required.")
    return user


def authenticate_api_key(required_scope: Optional[str] = None):
    def _dependency(
        request: Request,
        x_api_key: Optional[str] = Header(default=None),
        authorization: Optional[str] = Header(default=None),
        runtime: AppRuntime = Depends(get_runtime),
    ) -> Dict[str, Any]:
        raw_key = (x_api_key or "").strip()
        if not raw_key and authorization and authorization.lower().startswith("bearer "):
            candidate = authorization[7:].strip()
            if candidate.startswith("ngm_live_"):
                raw_key = candidate
        if not raw_key:
            raw_key = (request.query_params.get("key") or "").strip()

        if not raw_key:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Missing API key. Supply X-API-Key or Authorization: Bearer ngm_live_...",
            )

        key_rec = runtime.db.resolve_api_key(raw_key)
        if not key_rec or not key_rec["is_active"] or not key_rec["user_active"]:
            raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid, revoked, or inactive API key.")

        scopes = json.loads(key_rec.get("scopes_json") or "[]")
        if required_scope and required_scope not in scopes and "admin" not in scopes:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail=f"API key lacks required scope '{required_scope}'.",
            )

        # Enforce monthly plan quota from plans table
        if key_rec["monthly_requests_used"] >= key_rec["monthly_request_quota"]:
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                detail="Monthly plan request quota exceeded. Upgrade plan or wait for reset.",
            )

        effective_rpm = min(int(key_rec["rate_limit_per_min"]), int(key_rec["plan_rpm"]))
        allowed, remaining, reset_sec = runtime.rate_limiter.check_and_record(
            bucket_key=f"key:{key_rec['id']}",
            limit_per_min=effective_rpm,
        )
        request.state.rate_headers = {
            "X-RateLimit-Limit": str(effective_rpm),
            "X-RateLimit-Remaining": str(remaining),
            "X-RateLimit-Reset": str(reset_sec),
        }
        if not allowed:
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                detail=f"Rate limit exceeded ({effective_rpm} req/min). Retry in {reset_sec}s.",
                headers={"Retry-After": str(reset_sec), **request.state.rate_headers},
            )
        return key_rec

    return _dependency
