"""RBAC-protected Admin Panel endpoints (/api/v1/admin/*)."""

from typing import Any, Dict

from fastapi import APIRouter, Depends, HTTPException, status

from ..deps import AppRuntime, get_runtime, require_admin
from ..schemas import PlanUpdateRequest, SetUserPlanRequest

router = APIRouter(prefix="/api/v1/admin", tags=["Admin RBAC"])


@router.get("/overview")
def overview(_admin: Dict[str, Any] = Depends(require_admin), runtime: AppRuntime = Depends(get_runtime)):
    return runtime.db.admin_overview()


@router.get("/users")
def list_users(_admin: Dict[str, Any] = Depends(require_admin), runtime: AppRuntime = Depends(get_runtime)):
    return {"users": runtime.db.list_all_users()}


@router.post("/users/{user_id}/toggle")
def toggle_user(
    user_id: int,
    admin: Dict[str, Any] = Depends(require_admin),
    runtime: AppRuntime = Depends(get_runtime),
):
    target = runtime.db.get_user_by_id(user_id)
    if not target:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="User not found.")
    new_active = not bool(target["is_active"])
    runtime.db.set_user_active(user_id, new_active)
    runtime.db.log_audit(admin["id"], "toggle_user", "user", str(user_id), {"is_active": new_active})
    return {"user_id": user_id, "is_active": new_active}


@router.post("/users/{user_id}/plan")
def update_user_plan(
    user_id: int,
    body: SetUserPlanRequest,
    admin: Dict[str, Any] = Depends(require_admin),
    runtime: AppRuntime = Depends(get_runtime),
):
    updated = runtime.db.set_account_plan(user_id, body.plan_code)
    if not updated:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="User or plan not found.")
    runtime.db.log_audit(admin["id"], "set_user_plan", "user", str(user_id), {"plan_code": body.plan_code})
    return {"account": updated}


@router.get("/plans")
def get_plans(_admin: Dict[str, Any] = Depends(require_admin), runtime: AppRuntime = Depends(get_runtime)):
    return {"plans": runtime.db.list_plans()}


@router.put("/plans/{plan_code}")
def update_plan(
    plan_code: str,
    body: PlanUpdateRequest,
    admin: Dict[str, Any] = Depends(require_admin),
    runtime: AppRuntime = Depends(get_runtime),
):
    updated = runtime.db.update_plan(
        code=plan_code,
        requests_per_min=body.requests_per_min,
        monthly_request_quota=body.monthly_request_quota,
        max_tokens_per_request=body.max_tokens_per_request,
    )
    if not updated:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Plan not found.")
    runtime.db.log_audit(admin["id"], "update_plan", "plan", plan_code, body.model_dump())
    return {"plan": updated}


@router.post("/models/{model_id}/status")
def set_model_status(
    model_id: str,
    status_value: str,
    admin: Dict[str, Any] = Depends(require_admin),
    runtime: AppRuntime = Depends(get_runtime),
):
    try:
        ok = runtime.db.update_model_status(model_id, status_value)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    if not ok:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Model not found.")
    runtime.db.log_audit(admin["id"], "set_model_status", "model", model_id, {"status": status_value})
    return {"model_id": model_id, "status": status_value}


@router.get("/logs")
def get_logs(limit: int = 50, _admin: Dict[str, Any] = Depends(require_admin), runtime: AppRuntime = Depends(get_runtime)):
    return {"logs": runtime.db.list_all_requests(limit=min(limit, 200))}


@router.get("/feedback")
def list_feedback(_admin: Dict[str, Any] = Depends(require_admin), runtime: AppRuntime = Depends(get_runtime)):
    return {"feedback": runtime.db.list_feedback()}


@router.post("/feedback/{feedback_id}/review")
def review_feedback(
    feedback_id: int,
    decision: str,
    admin: Dict[str, Any] = Depends(require_admin),
    runtime: AppRuntime = Depends(get_runtime),
):
    try:
        ok = runtime.db.review_feedback(feedback_id, decision, admin["id"])
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    if not ok:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Feedback entry not found.")
    runtime.db.log_audit(admin["id"], "review_feedback", "feedback", str(feedback_id), {"decision": decision})
    return {"feedback_id": feedback_id, "review_status": decision}
