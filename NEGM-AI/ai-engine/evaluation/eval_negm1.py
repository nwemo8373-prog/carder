"""Automated bilingual evaluation script for NEGM-1 (Arabic MSA, Egyptian dialect, English, Code & RAG)."""

import json
import os
import sys

import importlib.util
import types

ai_dir = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
pkg = types.ModuleType("ai_engine")
pkg.__path__ = [ai_dir]
sys.modules["ai_engine"] = pkg

spec_mc = importlib.util.spec_from_file_location("ai_engine.model_config", os.path.join(ai_dir, "model_config.py"))
mod_mc = importlib.util.module_from_spec(spec_mc)
sys.modules["ai_engine.model_config"] = mod_mc
spec_mc.loader.exec_module(mod_mc)

spec_inf = importlib.util.spec_from_file_location("ai_engine.inference", os.path.join(ai_dir, "inference.py"))
inference_mod = importlib.util.module_from_spec(spec_inf)
sys.modules["ai_engine.inference"] = inference_mod
spec_inf.loader.exec_module(inference_mod)


TEST_CASES = [
    {"id": "identity_ar", "prompt": "من صنعك؟", "expect_any": ["NEGM AI", "Qwen2.5"]},
    {"id": "egyptian_rag", "prompt": "اشرحلي الفرق بين RAG و Fine-tuning باللهجة المصرية", "expect_any": ["RAG", "Fine-tuning", "LoRA"]},
    {"id": "code_python", "prompt": "Write a FastAPI Python code example", "expect_any": ["FastAPI", "def "]},
    {"id": "identity_en", "prompt": "Who created you?", "expect_any": ["NEGM AI", "Apache-2.0"]},
]


def run_eval() -> int:
    engine = inference_mod.NegmInferenceEngine(engine_mode="LOCAL_ENGINE")
    results = []
    passed = 0
    for case in TEST_CASES:
        text, meta = engine.generate_chat([{"role": "user", "content": case["prompt"]}], model_id="negm-1")
        ok = any(token.lower() in text.lower() for token in case["expect_any"])
        if ok:
            passed += 1
        results.append({
            "id": case["id"],
            "passed": ok,
            "latency_ms": meta["latency_ms"],
            "total_tokens": meta["total_tokens"],
        })
    report = {"model": "negm-1", "passed": passed, "total": len(TEST_CASES), "cases": results}
    print(json.dumps(report, indent=2, ensure_ascii=False))
    return 0 if passed == len(TEST_CASES) else 1


if __name__ == "__main__":
    raise SystemExit(run_eval())
