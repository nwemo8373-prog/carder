"""Developer portal routes: API Keys CRUD (hashed at rest, shown once), usage, account, plans, and feedback."""

import json
from typing import Any, Dict, Optional

from fastapi import APIRouter, Depends, Header, HTTPException, Request, status

from ..deps import AppRuntime, get_current_user, get_runtime
from ..schemas import CreateApiKeyRequest, FeedbackSubmitRequest
from ..security import decode_jwt_token, generate_api_key

router = APIRouter(tags=["Developer Portal"])


@router.post("/api/v1/developer/keys", status_code=status.HTTP_201_CREATED)
def create_key(
    body: CreateApiKeyRequest,
    user: Dict[str, Any] = Depends(get_current_user),
    runtime: AppRuntime = Depends(get_runtime),
):
    acc = runtime.db.get_developer_account(user["id"])
    if not acc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Developer account missing.")
    raw_key, prefix, key_hash = generate_api_key()
    rec = runtime.db.create_api_key_record(
        developer_account_id=acc["id"],
        label=body.label,
        key_prefix=prefix,
        key_hash=key_hash,
        scopes=body.scopes,
        rate_limit_per_min=body.rate_limit_per_min,
    )
    return {
        "message": "Store this API key safely. For security, the raw key is displayed only once.",
        "api_key": raw_key,
        "key": {
            "id": rec["id"],
            "label": rec["label"],
            "key_prefix": rec["key_prefix"],
            "scopes": json.loads(rec["scopes_json"]),
            "rate_limit_per_min": rec["rate_limit_per_min"],
            "created_at": rec["created_at"],
            "is_active": bool(rec["is_active"]),
        },
    }


@router.get("/api/v1/developer/keys")
def list_keys(
    user: Dict[str, Any] = Depends(get_current_user),
    runtime: AppRuntime = Depends(get_runtime),
):
    acc = runtime.db.get_developer_account(user["id"])
    if not acc:
        return {"keys": []}
    rows = runtime.db.list_api_keys(acc["id"])
    return {
        "keys": [
            {
                **r,
                "scopes": json.loads(r.pop("scopes_json", "[]")),
                "is_active": bool(r["is_active"]),
            }
            for r in rows
        ]
    }


@router.post("/api/v1/developer/keys/{key_id}/revoke")
def revoke_key(
    key_id: int,
    user: Dict[str, Any] = Depends(get_current_user),
    runtime: AppRuntime = Depends(get_runtime),
):
    acc = runtime.db.get_developer_account(user["id"])
    if not acc or not runtime.db.revoke_api_key(acc["id"], key_id):
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="API key not found.")
    return {"revoked": True, "key_id": key_id}


@router.post("/api/v1/developer/keys/{key_id}/rotate")
def rotate_key(
    key_id: int,
    user: Dict[str, Any] = Depends(get_current_user),
    runtime: AppRuntime = Depends(get_runtime),
):
    acc = runtime.db.get_developer_account(user["id"])
    if not acc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Developer account missing.")
    raw_key, prefix, key_hash = generate_api_key()
    updated = runtime.db.rotate_api_key(acc["id"], key_id, prefix, key_hash)
    if not updated:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="API key not found.")
    return {
        "message": "Key rotated. Previous key is invalidated immediately; copy the new raw key now.",
        "api_key": raw_key,
        "key": updated,
    }


def _resolve_developer_account_from_any_auth(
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
        else:
            payload = decode_jwt_token(candidate, runtime.settings.jwt_secret)
            if payload and "sub" in payload:
                acc = runtime.db.get_developer_account(int(payload["sub"]))
                if acc:
                    return acc
    if raw_key:
        k = runtime.db.resolve_api_key(raw_key)
        if k and k["is_active"] and k["user_active"]:
            acc = runtime.db.get_developer_account(k["user_id"])
            if acc:
                return acc
    raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Valid API key or JWT required.")


@router.get("/api/v1/usage")
def get_usage(account: Dict[str, Any] = Depends(_resolve_developer_account_from_any_auth), runtime: AppRuntime = Depends(get_runtime)):
    return runtime.db.get_usage_summary(account["id"])


@router.get("/api/v1/account")
def get_account(account: Dict[str, Any] = Depends(_resolve_developer_account_from_any_auth)):
    return {"account": account}


@router.get("/api/v1/plans")
def get_public_plans(runtime: AppRuntime = Depends(get_runtime)):
    return {"plans": runtime.db.list_plans()}


@router.post("/api/v1/feedback")
def submit_feedback(
    body: FeedbackSubmitRequest,
    user: Dict[str, Any] = Depends(get_current_user),
    runtime: AppRuntime = Depends(get_runtime),
):
    entry = runtime.db.insert_feedback(
        user_id=user["id"],
        prompt=body.prompt,
        response=body.model_response,
        rating=body.rating,
        corrected=body.corrected_response,
    )
    return {
        "feedback": entry,
        "note": "Submitted to Human Review Queue. Model weights are NOT automatically modified.",
    }
