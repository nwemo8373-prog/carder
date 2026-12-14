"""Pydantic request and response schemas for NEGM AI Public API."""

from typing import Any, Dict, List, Optional
from pydantic import BaseModel, Field


class RegisterRequest(BaseModel):
    email: str = Field(..., min_length=4, max_length=160)
    password: str = Field(..., min_length=8, max_length=128)
    full_name: str = Field(default="NEGM Developer", min_length=1, max_length=120)


class LoginRequest(BaseModel):
    email: str
    password: str


class CreateApiKeyRequest(BaseModel):
    label: str = Field(default="Production Key", min_length=1, max_length=80)
    scopes: List[str] = Field(default_factory=lambda: ["chat", "models", "analyze", "usage"])
    rate_limit_per_min: Optional[int] = Field(default=None, ge=1, le=2000)


class ChatMessage(BaseModel):
    role: str = Field(..., pattern="^(system|user|assistant)$")
    content: str = Field(..., min_length=1)


class ChatCompletionRequest(BaseModel):
    model: str = Field(default="negm-1")
    messages: List[ChatMessage] = Field(..., min_length=1)
    use_rag: bool = Field(default=True)
    stream: bool = Field(default=False)
    temperature: float = Field(default=0.4, ge=0.0, le=2.0)
    max_tokens: int = Field(default=1024, ge=16, le=32768)


class AnalyzeTextRequest(BaseModel):
    text: str = Field(..., min_length=1, max_length=100000)
    task: str = Field(default="summarize")


class AnalyzeLinkRequest(BaseModel):
    url: str = Field(..., min_length=4, max_length=2048)
    question: str = Field(default="")
    index_in_rag: bool = Field(default=False)


class AnalyzeDocumentJsonRequest(BaseModel):
    filename: str = Field(default="document.txt", min_length=1, max_length=255)
    content: str = Field(..., min_length=1, max_length=200000)
    question: str = Field(default="")


class ImageGenerationRequest(BaseModel):
    prompt: str = Field(..., min_length=2, max_length=2000)
    aspect_ratio: str = Field(default="1:1")


class FeedbackSubmitRequest(BaseModel):
    prompt: str
    model_response: str
    rating: int = Field(..., ge=-1, le=1)
    corrected_response: str = Field(default="")


class PlanUpdateRequest(BaseModel):
    requests_per_min: int = Field(..., ge=1, le=10000)
    monthly_request_quota: int = Field(..., ge=10, le=100000000)
    max_tokens_per_request: int = Field(..., ge=64, le=131072)


class SetUserPlanRequest(BaseModel):
    plan_code: str = Field(..., pattern="^(free|developer|business)$")
