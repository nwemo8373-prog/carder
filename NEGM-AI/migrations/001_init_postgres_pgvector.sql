-- NEGM AI PostgreSQL + pgvector Initial Schema (Migration 001)
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE IF NOT EXISTS users (
    id BIGSERIAL PRIMARY KEY,
    email TEXT UNIQUE NOT NULL,
    password_hash TEXT NOT NULL,
    full_name TEXT NOT NULL DEFAULT 'NEGM User',
    role TEXT NOT NULL DEFAULT 'user', -- 'user' | 'admin'
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS plans (
    id BIGSERIAL PRIMARY KEY,
    code TEXT UNIQUE NOT NULL,         -- 'free' | 'developer' | 'business'
    name TEXT NOT NULL,
    requests_per_min INTEGER NOT NULL,
    monthly_request_quota BIGINT NOT NULL,
    max_tokens_per_request INTEGER NOT NULL,
    price_usd_monthly NUMERIC(10, 2) NOT NULL DEFAULT 0.00,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS developer_accounts (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT UNIQUE NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    organization_name TEXT NOT NULL DEFAULT 'Personal Workspace',
    active_plan_code TEXT NOT NULL DEFAULT 'free' REFERENCES plans(code),
    monthly_requests_used BIGINT NOT NULL DEFAULT 0,
    monthly_tokens_used BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS subscriptions (
    id BIGSERIAL PRIMARY KEY,
    developer_account_id BIGINT NOT NULL REFERENCES developer_accounts(id) ON DELETE CASCADE,
    plan_code TEXT NOT NULL REFERENCES plans(code),
    status TEXT NOT NULL DEFAULT 'active', -- 'active' | 'canceled' | 'past_due'
    started_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    renews_at TIMESTAMPTZ NOT NULL DEFAULT (NOW() + INTERVAL '30 days')
);

CREATE TABLE IF NOT EXISTS api_keys (
    id BIGSERIAL PRIMARY KEY,
    developer_account_id BIGINT NOT NULL REFERENCES developer_accounts(id) ON DELETE CASCADE,
    label TEXT NOT NULL,
    key_prefix TEXT NOT NULL,          -- masked display prefix e.g. ngm_live_ab12...
    key_hash TEXT UNIQUE NOT NULL,     -- SHA-256 hex digest (raw secret never persisted)
    scopes JSONB NOT NULL DEFAULT '["chat","models","analyze","usage"]'::jsonb,
    rate_limit_per_min INTEGER NOT NULL DEFAULT 30,
    requests_count BIGINT NOT NULL DEFAULT 0,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    last_used_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at TIMESTAMPTZ
);

CREATE TABLE IF NOT EXISTS api_usage (
    id BIGSERIAL PRIMARY KEY,
    developer_account_id BIGINT NOT NULL REFERENCES developer_accounts(id) ON DELETE CASCADE,
    api_key_id BIGINT NOT NULL REFERENCES api_keys(id) ON DELETE CASCADE,
    date_bucket DATE NOT NULL DEFAULT CURRENT_DATE,
    requests_count BIGINT NOT NULL DEFAULT 0,
    prompt_tokens BIGINT NOT NULL DEFAULT 0,
    completion_tokens BIGINT NOT NULL DEFAULT 0,
    total_tokens BIGINT NOT NULL DEFAULT 0,
    UNIQUE (api_key_id, date_bucket)
);

CREATE TABLE IF NOT EXISTS api_requests (
    id BIGSERIAL PRIMARY KEY,
    request_id UUID NOT NULL DEFAULT gen_random_uuid(),
    api_key_id BIGINT REFERENCES api_keys(id) ON DELETE SET NULL,
    developer_account_id BIGINT REFERENCES developer_accounts(id) ON DELETE SET NULL,
    endpoint TEXT NOT NULL,
    method TEXT NOT NULL,
    model_id TEXT,
    status_code INTEGER NOT NULL,
    latency_ms INTEGER NOT NULL,
    prompt_tokens INTEGER NOT NULL DEFAULT 0,
    completion_tokens INTEGER NOT NULL DEFAULT 0,
    total_tokens INTEGER NOT NULL DEFAULT 0,
    error_detail TEXT DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS models (
    id TEXT PRIMARY KEY,               -- e.g. 'negm-1'
    display_name TEXT NOT NULL,
    description TEXT NOT NULL,
    base_model TEXT NOT NULL,
    base_license TEXT NOT NULL,
    customization_notes TEXT NOT NULL,
    capabilities JSONB NOT NULL DEFAULT '["chat","code","text","document","rag"]'::jsonb,
    context_window INTEGER NOT NULL DEFAULT 32768,
    status TEXT NOT NULL DEFAULT 'active', -- 'active' | 'beta' | 'disabled'
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS model_versions (
    id BIGSERIAL PRIMARY KEY,
    model_id TEXT NOT NULL REFERENCES models(id) ON DELETE CASCADE,
    version_tag TEXT NOT NULL,         -- e.g. 'v1.0.0-lora-ar-en'
    adapter_config JSONB NOT NULL DEFAULT '{}'::jsonb,
    eval_accuracy NUMERIC(5, 2) DEFAULT 0.00,
    is_default BOOLEAN NOT NULL DEFAULT FALSE,
    released_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (model_id, version_tag)
);

CREATE TABLE IF NOT EXISTS conversations (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT REFERENCES users(id) ON DELETE CASCADE,
    title TEXT NOT NULL,
    model_id TEXT NOT NULL DEFAULT 'negm-1',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS messages (
    id BIGSERIAL PRIMARY KEY,
    conversation_id BIGINT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    role TEXT NOT NULL,                -- 'user' | 'assistant' | 'system'
    content TEXT NOT NULL,
    sources_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    latency_ms INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS documents (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT REFERENCES users(id) ON DELETE SET NULL,
    source_title TEXT NOT NULL,
    source_url TEXT NOT NULL,
    source_type TEXT NOT NULL,         -- 'pdf' | 'docx' | 'txt' | 'web' | 'youtube' | 'admin'
    chunk_index INTEGER NOT NULL DEFAULT 0,
    content TEXT NOT NULL,
    embedding vector(1536),
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_documents_embedding ON documents USING ivfflat (embedding vector_cosine_ops) WITH (lists = 50);

CREATE TABLE IF NOT EXISTS feedback (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT REFERENCES users(id) ON DELETE SET NULL,
    prompt TEXT NOT NULL,
    model_response TEXT NOT NULL,
    corrected_response TEXT DEFAULT '',
    rating SMALLINT NOT NULL,          -- 1 | -1
    review_status TEXT NOT NULL DEFAULT 'pending', -- 'pending' | 'approved' | 'rejected'
    reviewed_by BIGINT REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS admin_users (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT UNIQUE NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    permissions JSONB NOT NULL DEFAULT '["users","keys","models","plans","logs","feedback"]'::jsonb,
    granted_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS audit_logs (
    id BIGSERIAL PRIMARY KEY,
    actor_user_id BIGINT REFERENCES users(id) ON DELETE SET NULL,
    action TEXT NOT NULL,
    target_type TEXT NOT NULL,
    target_id TEXT NOT NULL,
    details JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Seed Initial Plans & Models
INSERT INTO plans (code, name, requests_per_min, monthly_request_quota, max_tokens_per_request, price_usd_monthly)
VALUES
    ('free', 'Free', 20, 1000, 2048, 0.00),
    ('developer', 'Developer', 120, 50000, 8192, 19.00),
    ('business', 'Business', 600, 500000, 32768, 99.00)
ON CONFLICT (code) DO NOTHING;

INSERT INTO models (id, display_name, description, base_model, base_license, customization_notes, capabilities, context_window, status)
VALUES
    ('negm-1', 'NEGM-1', 'Primary bilingual Arabic (including Egyptian dialect), coding, RAG & analysis model.', 'Qwen/Qwen2.5-7B-Instruct', 'Apache-2.0 Open-Weights', 'System alignment + Bilingual Arabic/Egyptian LoRA/QLoRA adapter manifest + pgvector RAG citations.', '["chat","code","text","document","rag","streaming"]'::jsonb, 32768, 'active'),
    ('negm-1-mini', 'NEGM-1 Mini', 'Low-latency lightweight variant for fast text classification and edge integration.', 'Qwen/Qwen2.5-3B-Instruct', 'Apache-2.0 Open-Weights', 'Distilled bilingual prompt tuning + fast JSON response formatting.', '["chat","text","classification"]'::jsonb, 16384, 'active'),
    ('negm-vision-1', 'NEGM-Vision-1', 'Multimodal vision understanding and Arabic/English OCR extraction model.', 'Qwen/Qwen2.5-VL-7B-Instruct', 'Apache-2.0 Open-Weights', 'Multimodal OCR + structured JSON scene analysis pipeline.', '["vision","ocr","image_qa"]'::jsonb, 16384, 'active'),
    ('negm-image-1', 'NEGM-Image-1', 'Separate dedicated text-to-image synthesis adapter endpoint.', 'black-forest-labs/FLUX.1-schnell', 'Apache-2.0 Open-Weights', 'Dedicated generation pipeline via /api/v1/images/generations.', '["image_generation"]'::jsonb, 4096, 'active')
ON CONFLICT (id) DO NOTHING;
