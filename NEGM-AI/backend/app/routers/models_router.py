"""Model transparency & discovery routes (/api/v1/models and /api/v1/models/{model_id})."""

import json
from fastapi import APIRouter, Depends, HTTPException, status

from ..deps import AppRuntime, get_runtime

router = APIRouter(prefix="/api/v1/models", tags=["Models"])


@router.get("")
def list_models(runtime: AppRuntime = Depends(get_runtime)):
    rows = runtime.db.list_models()
    formatted = []
    for r in rows:
        item = dict(r)
        item["capabilities"] = json.loads(item.pop("capabilities_json", "[]"))
        formatted.append(item)
    return {"models": formatted}


@router.get("/{model_id}")
def get_model_details(model_id: str, runtime: AppRuntime = Depends(get_runtime)):
    row = runtime.db.get_model(model_id)
    if not row:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=f"Model '{model_id}' not found.")
    item = dict(row)
    item["capabilities"] = json.loads(item.pop("capabilities_json", "[]"))
    spec = runtime.model_config_module.MODEL_REGISTRY.get(model_id)
    if spec:
        item["fine_tuning_method"] = spec.fine_tuning_method
        item["rag_supported"] = spec.rag_supported
        item["version"] = spec.version
    return item
