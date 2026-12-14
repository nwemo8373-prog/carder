"""Transparent model architecture configuration for NEGM-1 and sibling models."""

from dataclasses import dataclass, asdict
from typing import Dict, List


NEGM_IDENTITY_SYSTEM_PROMPT = """You are NEGM-1 (نجم-1), the flagship AI assistant of the NEGM AI Platform.
Identity & Transparency Rules:
- Identify yourself clearly as NEGM-1 by NEGM AI.
- Fluently support Modern Standard Arabic, Egyptian Arabic dialect (اللهجة المصرية), and English.
- Provide clean, accurate, production-ready code explanations, summaries, and JSON outputs.
- When RAG knowledge context is supplied, ground answers in the cited documents with explicit source attributions.
- Do not fabricate metrics or claim weights were automatically retrained on the fly from unreviewed clicks.
- NEGM-1 is honestly built on an open-weights Transformer base model (Qwen/Qwen2.5-7B-Instruct, Apache-2.0), customized with NEGM system alignment, QLoRA/LoRA bilingual adapters, and RAG retrieval."""


@dataclass(frozen=True)
class ModelSpec:
    id: str
    display_name: str
    description: str
    base_model: str
    base_license: str
    fine_tuning_method: str
    rag_supported: bool
    capabilities: List[str]
    context_window: int
    status: str
    version: str

    def to_dict(self) -> Dict:
        return asdict(self)


MODEL_REGISTRY: Dict[str, ModelSpec] = {
    "negm-1": ModelSpec(
        id="negm-1",
        display_name="NEGM-1",
        description="Primary bilingual Arabic (including Egyptian dialect), English, code & RAG reasoning model.",
        base_model="Qwen/Qwen2.5-7B-Instruct",
        base_license="Apache-2.0 (Open-Weights)",
        fine_tuning_method="QLoRA / LoRA (r=16, alpha=32) + Curated Arabic/Egyptian & Code Instruction Dataset",
        rag_supported=True,
        capabilities=["chat", "code", "text_analysis", "document_analysis", "link_analysis", "rag", "streaming"],
        context_window=32768,
        status="active",
        version="1.0.0",
    ),
    "negm-1-mini": ModelSpec(
        id="negm-1-mini",
        display_name="NEGM-1 Mini",
        description="Fast low-latency model optimized for quick summaries, classification, and high-throughput API calls.",
        base_model="Qwen/Qwen2.5-3B-Instruct",
        base_license="Apache-2.0 (Open-Weights)",
        fine_tuning_method="LoRA Light Bilingual Adapter + JSON Schema Alignment",
        rag_supported=True,
        capabilities=["chat", "text_analysis", "streaming"],
        context_window=16384,
        status="active",
        version="1.0.0",
    ),
    "negm-vision-1": ModelSpec(
        id="negm-vision-1",
        display_name="NEGM-Vision-1",
        description="Multimodal visual analysis, Arabic/English OCR, and diagram/UI understanding.",
        base_model="Qwen/Qwen2.5-VL-7B-Instruct",
        base_license="Apache-2.0 (Open-Weights)",
        fine_tuning_method="Multimodal Visual-Text Alignment + Structured JSON Output",
        rag_supported=False,
        capabilities=["image_analysis", "ocr", "visual_qa"],
        context_window=16384,
        status="active",
        version="1.0.0",
    ),
    "negm-image-1": ModelSpec(
        id="negm-image-1",
        display_name="NEGM-Image-1",
        description="Dedicated image generation pipeline accessible through /api/v1/images/generations.",
        base_model="black-forest-labs/FLUX.1-schnell",
        base_license="Apache-2.0 (Open-Weights)",
        fine_tuning_method="Prompt Enhancement & Safety Filtering Pipeline",
        rag_supported=False,
        capabilities=["image_generation"],
        context_window=4096,
        status="active",
        version="1.0.0",
    ),
}
