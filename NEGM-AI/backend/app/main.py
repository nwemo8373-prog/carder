"""Main FastAPI entrypoint for NEGM AI Platform & NEGM-1 Developer API."""

import importlib.util
import os
import sys
import types
from typing import Optional

from fastapi import FastAPI, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse

from .config import Settings, get_settings
from .database import NegmDatabase
from .deps import AppRuntime
from .routers import admin, analyze, auth, chat, developer, models_router
from .security import SlidingWindowRateLimiter


def _load_ai_engine():
    """Load modules cleanly from sibling ai-engine directory regardless of hyphenated folder name."""
    root_dir = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
    ai_dir = os.path.join(root_dir, "ai-engine")
    if "ai_engine" not in sys.modules:
        pkg = types.ModuleType("ai_engine")
        pkg.__path__ = [ai_dir]
        sys.modules["ai_engine"] = pkg

    def _load(name: str, filename: str):
        full_name = f"ai_engine.{name}"
        if full_name in sys.modules:
            return sys.modules[full_name]
        spec = importlib.util.spec_from_file_location(full_name, os.path.join(ai_dir, filename))
        mod = importlib.util.module_from_spec(spec)
        sys.modules[full_name] = mod
        spec.loader.exec_module(mod)  # type: ignore
        return mod

    model_cfg = _load("model_config", "model_config.py")
    rag_mod = _load("rag", "rag.py")
    inf_mod = _load("inference", "inference.py")
    return model_cfg, rag_mod, inf_mod


def create_app(
    settings_override: Optional[Settings] = None,
    sqlite_path: Optional[str] = None,
) -> FastAPI:
    settings = settings_override or get_settings()
    model_cfg, rag_mod, inf_mod = _load_ai_engine()

    db_file = sqlite_path
    if not db_file:
        if settings.database_url.startswith("sqlite:///"):
            db_file = settings.database_url.replace("sqlite:///", "", 1)
        else:
            db_file = "./negm_ai.db"

    db = NegmDatabase(sqlite_path=db_file)

    # Seed bootstrap admin if configured and not already present
    if settings.bootstrap_admin_email and settings.bootstrap_admin_password:
        if not db.get_user_by_email(settings.bootstrap_admin_email):
            db.create_user(
                email=settings.bootstrap_admin_email,
                password=settings.bootstrap_admin_password,
                full_name="NEGM Administrator",
                role="admin",
            )

    engine = inf_mod.NegmInferenceEngine(
        engine_mode=settings.upstream_engine_mode,
        upstream_url=settings.upstream_inference_url,
        upstream_model=settings.upstream_model_id,
        upstream_key=settings.upstream_api_key,
        timeout_seconds=settings.request_timeout_seconds,
    )

    app = FastAPI(
        title=settings.app_name,
        version=settings.api_version,
        description=(
            "Public Developer API & Management Platform for NEGM AI and the NEGM-1 model "
            "(built transparently on open-weights architecture + LoRA/QLoRA + RAG)."
        ),
        docs_url="/docs",
        redoc_url="/redoc",
    )

    app.state.negm = AppRuntime(
        settings=settings,
        db=db,
        rate_limiter=SlidingWindowRateLimiter(window_seconds=settings.rate_limit_window_seconds),
        engine=engine,
        rag_module=rag_mod,
        model_config_module=model_cfg,
    )

    app.add_middleware(
        CORSMiddleware,
        allow_origins=settings.cors_origins or ["*"],
        allow_credentials=True,
        allow_methods=["*"],
        allow_headers=["*"],
    )

    @app.middleware("http")
    async def attach_rate_limit_headers(request: Request, call_next):
        response = await call_next(request)
        headers = getattr(request.state, "rate_headers", None)
        if isinstance(headers, dict):
            for k, v in headers.items():
                response.headers[k] = v
        response.headers["X-Powered-By"] = "NEGM-AI"
        return response

    @app.get("/api/v1/status", tags=["System"])
    def platform_status():
        return {
            "platform": "NEGM AI",
            "status": "operational",
            "primary_model": "negm-1",
            "version": settings.api_version,
            "engine_mode": settings.upstream_engine_mode,
        }

    app.include_router(auth.router)
    app.include_router(models_router.router)
    app.include_router(chat.router)
    app.include_router(analyze.router)
    app.include_router(developer.router)
    app.include_router(admin.router)
    return app


app = create_app()
