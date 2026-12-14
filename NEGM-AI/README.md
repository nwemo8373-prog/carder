# NEGM AI Platform & Public Developer API (`NEGM-1`)

A complete, modular bilingual (Arabic + Egyptian dialect & English) AI platform featuring **NEGM-1**, RAG knowledge indexing, SSRF-safe link analysis, PDF/DOCX/TXT document intelligence, image understanding & generation, an OpenAI/NEGM-compatible REST & SSE Developer API, Admin RBAC panel, and static multi-page Web Frontend.

---

## Model Transparency (`NEGM-1`)

NEGM AI does **not** falsely claim to have pre-trained a frontier LLM from scratch or automatically mutated model weights on live user clicks:

| Layer | Implementation |
| --- | --- |
| **Base Model Lineage** | Built on an open-weights Transformer (`Qwen/Qwen2.5-7B-Instruct`, Apache-2.0 License) or configured inference upstream. |
| **NEGM-1 Adaptation** | System instructions, bilingual Arabic (including Egyptian dialect) + English persona, coding & structured JSON alignment, plus **LoRA / QLoRA** adapter configuration (`ai-engine/model_config.py`). |
| **Knowledge Grounding (RAG)** | External websites, YouTube/TikTok metadata, docs, and admin entries are chunked, embedded/indexed via **PostgreSQL + pgvector** (or local SQLite vector index), and retrieved with explicit source citations (`vector DB != weight retraining`). |
| **Continuous Learning Pipeline** | User feedback & corrections enter a **Human-Reviewed Approval Queue** in Admin Dashboard (`PENDING` → `APPROVED` / `REJECTED`) before JSONL export for scheduled offline LoRA/QLoRA fine-tuning. |

---

## Architecture (`NEGM-AI/`)

```text
NEGM-AI/
├── frontend/
│   ├── index.html          # Home, Streaming Chat with NEGM-1, Models & Dynamic Plans
│   ├── developers.html     # API Keys (SHA-256 hashed, shown once), Recharts Analytics + Custom Tooltips, Playground
│   ├── documentation.html  # 17-section API Reference + Python / JS / cURL + Swagger UI link
│   ├── admin.html          # RBAC Admin Dashboard, Plans Editor, Users/Keys, Logs, Feedback Queue
│   ├── css/style.css       # Black / Deep Navy / Crisp White / Gold palette + RTL/LTR support
│   ├── js/app.js           # Config-driven frontend API client & bilingual AR/EN i18n
│   └── assets/negm_logo.png
├── backend/
│   ├── app/
│   │   ├── main.py         # FastAPI entry point, OpenAPI /docs, CORS, rate-limit headers
│   │   ├── config.py       # Pydantic/env configuration (zero hardcoded secrets)
│   │   ├── database.py     # SQLite / PostgreSQL schema manager + plans/models/users seed
│   │   ├── security.py     # PBKDF2 password hashing, HS256 JWT, SHA-256 API keys, SSRF guard, Sliding-Window Limiter, RBAC
│   │   ├── schemas.py      # Request/Response schemas
│   │   └── routers/        # auth, chat, models_router, analyze, developer, admin
│   ├── tests/
│   │   └── test_negm_api.py
│   ├── requirements.txt
│   └── Dockerfile
├── ai-engine/
│   ├── model_config.py     # NEGM-1 base architecture, LoRA/QLoRA specs & license disclosure
│   ├── rag.py              # Text/DOCX/PDF extraction, chunking, cosine/pgvector retrieval
│   ├── inference.py        # Unified inference engine (vLLM/OpenAI-compat/Gemini/deterministic bilingual fallback)
│   └── evaluation/eval_negm1.py
├── migrations/
│   └── 001_init_postgres_pgvector.sql
├── docker-compose.yml
├── .env.example
└── .gitignore
```

---

## Quick Start (Local Development)

1. Copy `.env.example` to `.env` and set strong `JWT_SECRET` and optional `UPSTREAM_INFERENCE_URL` / `UPSTREAM_API_KEY`:
   ```bash
   cd NEGM-AI
   cp .env.example .env
   ```
2. Install dependencies & start the FastAPI backend:
   ```bash
   pip install -r backend/requirements.txt
   uvicorn backend.app.main:app --host 0.0.0.0 --port 8000 --reload
   ```
   Open interactive Swagger UI at `http://localhost:8000/docs`.
3. Or start everything with Docker Compose (PostgreSQL + pgvector + Backend + Nginx Frontend):
   ```bash
   docker compose up --build
   ```
4. Deploy `NEGM-AI/frontend/` to **GitHub Pages**, set the **Backend API URL** once in Settings or Developer Center, and start calling `/api/v1/*` with zero hardcoded keys.

---

## Running Automated Tests

```bash
cd NEGM-AI
PYTHONPATH=. pytest backend/tests/test_negm_api.py -v
python3 ai-engine/evaluation/eval_negm1.py
```
