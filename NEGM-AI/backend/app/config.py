"""Environment configuration for NEGM AI Backend."""

import os
from dataclasses import dataclass
from typing import List


@dataclass(frozen=True)
class Settings:
    environment: str
    app_name: str
    api_version: str
    database_url: str
    jwt_secret: str
    jwt_algorithm: str
    jwt_expire_minutes: int
    cors_origins: List[str]
    upstream_engine_mode: str
    upstream_inference_url: str
    upstream_model_id: str
    upstream_api_key: str
    bootstrap_admin_email: str
    bootstrap_admin_password: str
    max_document_bytes: int
    rate_limit_window_seconds: int
    request_timeout_seconds: int


def get_settings() -> Settings:
    cors_raw = os.getenv(
        "CORS_ORIGINS",
        "http://localhost:3000,http://localhost:8080,http://127.0.0.1:5500",
    )
    cors_list = [origin.strip() for origin in cors_raw.split(",") if origin.strip()]
    return Settings(
        environment=os.getenv("ENVIRONMENT", "development"),
        app_name=os.getenv("APP_NAME", "NEGM AI Platform"),
        api_version=os.getenv("API_VERSION", "1.0.0"),
        database_url=os.getenv("DATABASE_URL", "sqlite:///./negm_ai.db"),
        jwt_secret=os.getenv("JWT_SECRET", "dev-only-change-before-production-32bytes"),
        jwt_algorithm=os.getenv("JWT_ALGORITHM", "HS256"),
        jwt_expire_minutes=int(os.getenv("JWT_EXPIRE_MINUTES", "720")),
        cors_origins=cors_list,
        upstream_engine_mode=os.getenv("UPSTREAM_ENGINE_MODE", "LOCAL_ENGINE"),
        upstream_inference_url=os.getenv("UPSTREAM_INFERENCE_URL", ""),
        upstream_model_id=os.getenv("UPSTREAM_MODEL_ID", "Qwen/Qwen2.5-7B-Instruct"),
        upstream_api_key=os.getenv("UPSTREAM_API_KEY", ""),
        bootstrap_admin_email=os.getenv("BOOTSTRAP_ADMIN_EMAIL", "admin@negm.local"),
        bootstrap_admin_password=os.getenv("BOOTSTRAP_ADMIN_PASSWORD", "ChangeMeAdmin123!"),
        max_document_bytes=int(os.getenv("MAX_DOCUMENT_BYTES", str(5 * 1024 * 1024))),
        rate_limit_window_seconds=int(os.getenv("RATE_LIMIT_WINDOW_SECONDS", "60")),
        request_timeout_seconds=int(os.getenv("REQUEST_TIMEOUT_SECONDS", "25")),
    )
