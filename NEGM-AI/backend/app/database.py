"""Database access layer for NEGM AI Backend (SQLite local dev + PostgreSQL migration parity)."""

import json
import sqlite3
import threading
import uuid
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional

from .security import hash_api_key, hash_password


def _utc_now() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M:%S")


class NegmDatabase:
    def __init__(self, sqlite_path: str = ":memory:") -> None:
        self.sqlite_path = sqlite_path
        self._lock = threading.RLock()
        self._conn = sqlite3.connect(sqlite_path, check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._conn.execute("PRAGMA foreign_keys = ON;")
        self._init_schema()
        self._seed_defaults()

    def close(self) -> None:
        with self._lock:
            self._conn.close()

    def _init_schema(self) -> None:
        with self._lock:
            self._conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS users (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    email TEXT UNIQUE NOT NULL,
                    password_hash TEXT NOT NULL,
                    full_name TEXT NOT NULL DEFAULT 'NEGM User',
                    role TEXT NOT NULL DEFAULT 'user',
                    is_active INTEGER NOT NULL DEFAULT 1,
                    created_at TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS plans (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    code TEXT UNIQUE NOT NULL,
                    name TEXT NOT NULL,
                    requests_per_min INTEGER NOT NULL,
                    monthly_request_quota INTEGER NOT NULL,
                    max_tokens_per_request INTEGER NOT NULL,
                    price_usd_monthly REAL NOT NULL DEFAULT 0.0,
                    is_active INTEGER NOT NULL DEFAULT 1,
                    updated_at TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS developer_accounts (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    user_id INTEGER UNIQUE NOT NULL,
                    organization_name TEXT NOT NULL DEFAULT 'Personal Workspace',
                    active_plan_code TEXT NOT NULL DEFAULT 'free',
                    monthly_requests_used INTEGER NOT NULL DEFAULT 0,
                    monthly_tokens_used INTEGER NOT NULL DEFAULT 0,
                    created_at TEXT NOT NULL,
                    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
                );
                CREATE TABLE IF NOT EXISTS api_keys (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    developer_account_id INTEGER NOT NULL,
                    label TEXT NOT NULL,
                    key_prefix TEXT NOT NULL,
                    key_hash TEXT UNIQUE NOT NULL,
                    scopes_json TEXT NOT NULL DEFAULT '["chat","models","analyze","usage"]',
                    rate_limit_per_min INTEGER NOT NULL DEFAULT 20,
                    requests_count INTEGER NOT NULL DEFAULT 0,
                    is_active INTEGER NOT NULL DEFAULT 1,
                    last_used_at TEXT,
                    created_at TEXT NOT NULL,
                    revoked_at TEXT,
                    FOREIGN KEY (developer_account_id) REFERENCES developer_accounts(id) ON DELETE CASCADE
                );
                CREATE TABLE IF NOT EXISTS api_usage (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    developer_account_id INTEGER NOT NULL,
                    api_key_id INTEGER NOT NULL,
                    date_bucket TEXT NOT NULL,
                    requests_count INTEGER NOT NULL DEFAULT 0,
                    prompt_tokens INTEGER NOT NULL DEFAULT 0,
                    completion_tokens INTEGER NOT NULL DEFAULT 0,
                    total_tokens INTEGER NOT NULL DEFAULT 0,
                    UNIQUE (api_key_id, date_bucket)
                );
                CREATE TABLE IF NOT EXISTS api_requests (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    request_id TEXT NOT NULL,
                    api_key_id INTEGER,
                    developer_account_id INTEGER,
                    endpoint TEXT NOT NULL,
                    method TEXT NOT NULL,
                    model_id TEXT,
                    status_code INTEGER NOT NULL,
                    latency_ms INTEGER NOT NULL,
                    prompt_tokens INTEGER NOT NULL DEFAULT 0,
                    completion_tokens INTEGER NOT NULL DEFAULT 0,
                    total_tokens INTEGER NOT NULL DEFAULT 0,
                    error_detail TEXT DEFAULT '',
                    created_at TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS models (
                    id TEXT PRIMARY KEY,
                    display_name TEXT NOT NULL,
                    description TEXT NOT NULL,
                    base_model TEXT NOT NULL,
                    base_license TEXT NOT NULL,
                    customization_notes TEXT NOT NULL,
                    capabilities_json TEXT NOT NULL,
                    context_window INTEGER NOT NULL,
                    status TEXT NOT NULL DEFAULT 'active',
                    created_at TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS model_versions (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    model_id TEXT NOT NULL,
                    version_tag TEXT NOT NULL,
                    eval_accuracy REAL NOT NULL DEFAULT 0.0,
                    is_default INTEGER NOT NULL DEFAULT 1,
                    released_at TEXT NOT NULL,
                    UNIQUE (model_id, version_tag)
                );
                CREATE TABLE IF NOT EXISTS conversations (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    user_id INTEGER,
                    title TEXT NOT NULL,
                    model_id TEXT NOT NULL DEFAULT 'negm-1',
                    created_at TEXT NOT NULL,
                    updated_at TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS messages (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    conversation_id INTEGER NOT NULL,
                    role TEXT NOT NULL,
                    content TEXT NOT NULL,
                    sources_json TEXT NOT NULL DEFAULT '[]',
                    latency_ms INTEGER NOT NULL DEFAULT 0,
                    created_at TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS documents (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    user_id INTEGER,
                    source_title TEXT NOT NULL,
                    source_url TEXT NOT NULL,
                    source_type TEXT NOT NULL,
                    chunk_index INTEGER NOT NULL DEFAULT 0,
                    content TEXT NOT NULL,
                    created_at TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS feedback (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    user_id INTEGER,
                    prompt TEXT NOT NULL,
                    model_response TEXT NOT NULL,
                    corrected_response TEXT DEFAULT '',
                    rating INTEGER NOT NULL,
                    review_status TEXT NOT NULL DEFAULT 'pending',
                    reviewed_by INTEGER,
                    created_at TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS audit_logs (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    actor_user_id INTEGER,
                    action TEXT NOT NULL,
                    target_type TEXT NOT NULL,
                    target_id TEXT NOT NULL,
                    details_json TEXT NOT NULL DEFAULT '{}',
                    created_at TEXT NOT NULL
                );
                """
            )
            self._conn.commit()

    def _seed_defaults(self) -> None:
        now = _utc_now()
        with self._lock:
            plans = [
                ("free", "Free", 20, 1000, 2048, 0.0),
                ("developer", "Developer", 120, 50000, 8192, 19.0),
                ("business", "Business", 600, 500000, 32768, 99.0),
            ]
            for code, name, rpm, monthly, max_tok, price in plans:
                self._conn.execute(
                    """
                    INSERT OR IGNORE INTO plans (code, name, requests_per_min, monthly_request_quota, max_tokens_per_request, price_usd_monthly, is_active, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, 1, ?)
                    """,
                    (code, name, rpm, monthly, max_tok, price, now),
                )

            models = [
                (
                    "negm-1",
                    "NEGM-1",
                    "Primary bilingual Arabic (including Egyptian dialect), English, code & RAG model.",
                    "Qwen/Qwen2.5-7B-Instruct",
                    "Apache-2.0 (Open-Weights)",
                    "System alignment + Bilingual Arabic/Egyptian LoRA/QLoRA adapter + RAG citations.",
                    json.dumps(["chat", "code", "text_analysis", "document_analysis", "link_analysis", "rag", "streaming"]),
                    32768,
                    "active",
                ),
                (
                    "negm-1-mini",
                    "NEGM-1 Mini",
                    "Lightweight low-latency bilingual variant.",
                    "Qwen/Qwen2.5-3B-Instruct",
                    "Apache-2.0 (Open-Weights)",
                    "LoRA light adapter + fast JSON schema formatting.",
                    json.dumps(["chat", "text_analysis", "streaming"]),
                    16384,
                    "active",
                ),
                (
                    "negm-vision-1",
                    "NEGM-Vision-1",
                    "Multimodal vision analysis and Arabic/English OCR.",
                    "Qwen/Qwen2.5-VL-7B-Instruct",
                    "Apache-2.0 (Open-Weights)",
                    "Multimodal scene & OCR pipeline.",
                    json.dumps(["image_analysis", "ocr", "visual_qa"]),
                    16384,
                    "active",
                ),
                (
                    "negm-image-1",
                    "NEGM-Image-1",
                    "Dedicated text-to-image generation endpoint.",
                    "black-forest-labs/FLUX.1-schnell",
                    "Apache-2.0 (Open-Weights)",
                    "Separate /api/v1/images/generations service.",
                    json.dumps(["image_generation"]),
                    4096,
                    "active",
                ),
            ]
            for m_id, disp, desc, base_m, lic, notes, caps, ctx, st in models:
                self._conn.execute(
                    """
                    INSERT OR IGNORE INTO models (id, display_name, description, base_model, base_license, customization_notes, capabilities_json, context_window, status, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (m_id, disp, desc, base_m, lic, notes, caps, ctx, st, now),
                )
                self._conn.execute(
                    """
                    INSERT OR IGNORE INTO model_versions (model_id, version_tag, eval_accuracy, is_default, released_at)
                    VALUES (?, 'v1.0.0', 92.5, 1, ?)
                    """,
                    (m_id, now),
                )
            self._conn.commit()

    def create_user(self, email: str, password: str, full_name: str, role: str = "user") -> Dict[str, Any]:
        now = _utc_now()
        clean_email = email.strip().lower()
        pw_hash = hash_password(password)
        with self._lock:
            cur = self._conn.execute(
                """
                INSERT INTO users (email, password_hash, full_name, role, is_active, created_at)
                VALUES (?, ?, ?, ?, 1, ?)
                """,
                (clean_email, pw_hash, full_name.strip() or "NEGM User", role, now),
            )
            user_id = cur.lastrowid
            self._conn.execute(
                """
                INSERT INTO developer_accounts (user_id, organization_name, active_plan_code, created_at)
                VALUES (?, ?, 'free', ?)
                """,
                (user_id, f"{full_name.strip() or 'Personal'} Workspace", now),
            )
            self._conn.commit()
            return self.get_user_by_id(user_id)  # type: ignore

    def get_user_by_email(self, email: str) -> Optional[Dict[str, Any]]:
        with self._lock:
            row = self._conn.execute("SELECT * FROM users WHERE email = ?", (email.strip().lower(),)).fetchone()
            return dict(row) if row else None

    def get_user_by_id(self, user_id: int) -> Optional[Dict[str, Any]]:
        with self._lock:
            row = self._conn.execute("SELECT * FROM users WHERE id = ?", (user_id,)).fetchone()
            return dict(row) if row else None

    def get_developer_account(self, user_id: int) -> Optional[Dict[str, Any]]:
        with self._lock:
            row = self._conn.execute(
                """
                SELECT da.*, p.name AS plan_name, p.requests_per_min AS plan_rpm,
                       p.monthly_request_quota, p.max_tokens_per_request, p.price_usd_monthly
                FROM developer_accounts da
                JOIN plans p ON p.code = da.active_plan_code
                WHERE da.user_id = ?
                """,
                (user_id,),
            ).fetchone()
            return dict(row) if row else None

    def create_api_key_record(
        self,
        developer_account_id: int,
        label: str,
        key_prefix: str,
        key_hash: str,
        scopes: List[str],
        rate_limit_per_min: Optional[int] = None,
    ) -> Dict[str, Any]:
        now = _utc_now()
        with self._lock:
            acc = self._conn.execute(
                "SELECT da.*, p.requests_per_min FROM developer_accounts da JOIN plans p ON p.code = da.active_plan_code WHERE da.id = ?",
                (developer_account_id,),
            ).fetchone()
            if not acc:
                raise ValueError("Developer account not found.")
            effective_rpm = min(rate_limit_per_min or acc["requests_per_min"], acc["requests_per_min"])
            cur = self._conn.execute(
                """
                INSERT INTO api_keys (developer_account_id, label, key_prefix, key_hash, scopes_json, rate_limit_per_min, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                (developer_account_id, label.strip() or "Default Key", key_prefix, key_hash, json.dumps(scopes), effective_rpm, now),
            )
            self._conn.commit()
            row = self._conn.execute("SELECT * FROM api_keys WHERE id = ?", (cur.lastrowid,)).fetchone()
            return dict(row)  # type: ignore

    def list_api_keys(self, developer_account_id: int) -> List[Dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                "SELECT id, developer_account_id, label, key_prefix, scopes_json, rate_limit_per_min, requests_count, is_active, last_used_at, created_at, revoked_at FROM api_keys WHERE developer_account_id = ? ORDER BY id DESC",
                (developer_account_id,),
            ).fetchall()
            return [dict(r) for r in rows]

    def resolve_api_key(self, raw_key: str) -> Optional[Dict[str, Any]]:
        digest = hash_api_key(raw_key)
        with self._lock:
            row = self._conn.execute(
                """
                SELECT k.*, da.user_id, da.active_plan_code, da.monthly_requests_used, da.monthly_tokens_used,
                       p.requests_per_min AS plan_rpm, p.monthly_request_quota, p.max_tokens_per_request, u.is_active AS user_active
                FROM api_keys k
                JOIN developer_accounts da ON da.id = k.developer_account_id
                JOIN plans p ON p.code = da.active_plan_code
                JOIN users u ON u.id = da.user_id
                WHERE k.key_hash = ?
                """,
                (digest,),
            ).fetchone()
            return dict(row) if row else None

    def revoke_api_key(self, developer_account_id: int, key_id: int) -> bool:
        now = _utc_now()
        with self._lock:
            cur = self._conn.execute(
                "UPDATE api_keys SET is_active = 0, revoked_at = ? WHERE id = ? AND developer_account_id = ?",
                (now, key_id, developer_account_id),
            )
            self._conn.commit()
            return cur.rowcount > 0

    def rotate_api_key(self, developer_account_id: int, key_id: int, new_prefix: str, new_hash: str) -> Optional[Dict[str, Any]]:
        now = _utc_now()
        with self._lock:
            cur = self._conn.execute(
                "UPDATE api_keys SET key_prefix = ?, key_hash = ?, is_active = 1, revoked_at = NULL, last_used_at = ? WHERE id = ? AND developer_account_id = ?",
                (new_prefix, new_hash, now, key_id, developer_account_id),
            )
            self._conn.commit()
            if cur.rowcount == 0:
                return None
            row = self._conn.execute(
                "SELECT id, developer_account_id, label, key_prefix, scopes_json, rate_limit_per_min, requests_count, is_active, last_used_at, created_at FROM api_keys WHERE id = ?",
                (key_id,),
            ).fetchone()
            return dict(row) if row else None

    def record_api_usage(
        self,
        api_key_id: Optional[int],
        developer_account_id: Optional[int],
        endpoint: str,
        method: str,
        model_id: str,
        status_code: int,
        latency_ms: int,
        prompt_tokens: int = 0,
        completion_tokens: int = 0,
        error_detail: str = "",
    ) -> str:
        now = _utc_now()
        date_bucket = now[:10]
        req_id = str(uuid.uuid4())
        total_tokens = prompt_tokens + completion_tokens
        with self._lock:
            self._conn.execute(
                """
                INSERT INTO api_requests (request_id, api_key_id, developer_account_id, endpoint, method, model_id, status_code, latency_ms, prompt_tokens, completion_tokens, total_tokens, error_detail, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (req_id, api_key_id, developer_account_id, endpoint, method, model_id, status_code, latency_ms, prompt_tokens, completion_tokens, total_tokens, error_detail, now),
            )
            if api_key_id is not None and 200 <= status_code < 300:
                self._conn.execute(
                    "UPDATE api_keys SET requests_count = requests_count + 1, last_used_at = ? WHERE id = ?",
                    (now, api_key_id),
                )
                self._conn.execute(
                    """
                    INSERT INTO api_usage (developer_account_id, api_key_id, date_bucket, requests_count, prompt_tokens, completion_tokens, total_tokens)
                    VALUES (?, ?, ?, 1, ?, ?, ?)
                    ON CONFLICT(api_key_id, date_bucket) DO UPDATE SET
                        requests_count = api_usage.requests_count + 1,
                        prompt_tokens = api_usage.prompt_tokens + excluded.prompt_tokens,
                        completion_tokens = api_usage.completion_tokens + excluded.completion_tokens,
                        total_tokens = api_usage.total_tokens + excluded.total_tokens
                    """,
                    (developer_account_id or 0, api_key_id, date_bucket, prompt_tokens, completion_tokens, total_tokens),
                )
            if developer_account_id is not None and 200 <= status_code < 300:
                self._conn.execute(
                    "UPDATE developer_accounts SET monthly_requests_used = monthly_requests_used + 1, monthly_tokens_used = monthly_tokens_used + ? WHERE id = ?",
                    (total_tokens, developer_account_id),
                )
            self._conn.commit()
        return req_id

    def get_usage_summary(self, developer_account_id: int) -> Dict[str, Any]:
        with self._lock:
            acc = self._conn.execute(
                """
                SELECT da.*, p.name AS plan_name, p.requests_per_min, p.monthly_request_quota
                FROM developer_accounts da JOIN plans p ON p.code = da.active_plan_code
                WHERE da.id = ?
                """,
                (developer_account_id,),
            ).fetchone()
            keys = self.list_api_keys(developer_account_id)
            logs = self._conn.execute(
                "SELECT request_id, endpoint, method, model_id, status_code, latency_ms, total_tokens, error_detail, created_at FROM api_requests WHERE developer_account_id = ? ORDER BY id DESC LIMIT 30",
                (developer_account_id,),
            ).fetchall()
            return {
                "account": dict(acc) if acc else {},
                "keys": keys,
                "recent_requests": [dict(r) for r in logs],
            }

    def list_models(self) -> List[Dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute("SELECT * FROM models ORDER BY id ASC").fetchall()
            return [dict(r) for r in rows]

    def get_model(self, model_id: str) -> Optional[Dict[str, Any]]:
        with self._lock:
            row = self._conn.execute("SELECT * FROM models WHERE id = ?", (model_id,)).fetchone()
            return dict(row) if row else None

    def list_plans(self) -> List[Dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute("SELECT * FROM plans ORDER BY price_usd_monthly ASC").fetchall()
            return [dict(r) for r in rows]

    def update_plan(self, code: str, requests_per_min: int, monthly_request_quota: int, max_tokens_per_request: int) -> Optional[Dict[str, Any]]:
        now = _utc_now()
        with self._lock:
            cur = self._conn.execute(
                "UPDATE plans SET requests_per_min = ?, monthly_request_quota = ?, max_tokens_per_request = ?, updated_at = ? WHERE code = ?",
                (requests_per_min, monthly_request_quota, max_tokens_per_request, now, code),
            )
            self._conn.commit()
            if cur.rowcount == 0:
                return None
            row = self._conn.execute("SELECT * FROM plans WHERE code = ?", (code,)).fetchone()
            return dict(row) if row else None

    def set_account_plan(self, user_id: int, plan_code: str) -> Optional[Dict[str, Any]]:
        with self._lock:
            plan = self._conn.execute("SELECT * FROM plans WHERE code = ?", (plan_code,)).fetchone()
            if not plan:
                return None
            self._conn.execute(
                "UPDATE developer_accounts SET active_plan_code = ? WHERE user_id = ?",
                (plan_code, user_id),
            )
            self._conn.commit()
            return self.get_developer_account(user_id)

    def add_document_chunks(self, user_id: Optional[int], title: str, url: str, source_type: str, chunks: List[str]) -> int:
        now = _utc_now()
        with self._lock:
            for idx, chunk in enumerate(chunks):
                self._conn.execute(
                    """
                    INSERT INTO documents (user_id, source_title, source_url, source_type, chunk_index, content, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """,
                    (user_id, title, url, source_type, idx, chunk, now),
                )
            self._conn.commit()
        return len(chunks)

    def list_documents(self) -> List[Dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute("SELECT * FROM documents ORDER BY id DESC").fetchall()
            return [dict(r) for r in rows]

    def insert_feedback(self, user_id: Optional[int], prompt: str, response: str, rating: int, corrected: str = "") -> Dict[str, Any]:
        now = _utc_now()
        with self._lock:
            cur = self._conn.execute(
                """
                INSERT INTO feedback (user_id, prompt, model_response, corrected_response, rating, review_status, created_at)
                VALUES (?, ?, ?, ?, ?, 'pending', ?)
                """,
                (user_id, prompt, response, corrected, rating, now),
            )
            self._conn.commit()
            row = self._conn.execute("SELECT * FROM feedback WHERE id = ?", (cur.lastrowid,)).fetchone()
            return dict(row)  # type: ignore

    def admin_overview(self) -> Dict[str, Any]:
        with self._lock:
            users_count = self._conn.execute("SELECT COUNT(*) FROM users").fetchone()[0]
            keys_count = self._conn.execute("SELECT COUNT(*) FROM api_keys WHERE is_active = 1").fetchone()[0]
            reqs_count = self._conn.execute("SELECT COUNT(*) FROM api_requests").fetchone()[0]
            err_count = self._conn.execute("SELECT COUNT(*) FROM api_requests WHERE status_code >= 400").fetchone()[0]
            docs_count = self._conn.execute("SELECT COUNT(*) FROM documents").fetchone()[0]
            pending_fb = self._conn.execute("SELECT COUNT(*) FROM feedback WHERE review_status = 'pending'").fetchone()[0]
            return {
                "users_count": users_count,
                "active_keys_count": keys_count,
                "total_requests": reqs_count,
                "error_requests": err_count,
                "indexed_chunks": docs_count,
                "pending_feedback": pending_fb,
            }

    def list_all_users(self) -> List[Dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                """
                SELECT u.id, u.email, u.full_name, u.role, u.is_active, u.created_at,
                       da.active_plan_code, da.monthly_requests_used, da.monthly_tokens_used
                FROM users u LEFT JOIN developer_accounts da ON da.user_id = u.id
                ORDER BY u.id DESC
                """
            ).fetchall()
            return [dict(r) for r in rows]

    def set_user_active(self, user_id: int, is_active: bool) -> bool:
        with self._lock:
            cur = self._conn.execute("UPDATE users SET is_active = ? WHERE id = ?", (1 if is_active else 0, user_id))
            self._conn.commit()
            return cur.rowcount > 0

    def list_all_requests(self, limit: int = 50) -> List[Dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                "SELECT * FROM api_requests ORDER BY id DESC LIMIT ?",
                (limit,),
            ).fetchall()
            return [dict(r) for r in rows]

    def list_feedback(self) -> List[Dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute("SELECT * FROM feedback ORDER BY id DESC").fetchall()
            return [dict(r) for r in rows]

    def review_feedback(self, feedback_id: int, status: str, reviewer_id: int) -> bool:
        if status not in {"approved", "rejected", "pending"}:
            raise ValueError("Invalid feedback status")
        with self._lock:
            cur = self._conn.execute(
                "UPDATE feedback SET review_status = ?, reviewed_by = ? WHERE id = ?",
                (status, reviewer_id, feedback_id),
            )
            self._conn.commit()
            return cur.rowcount > 0

    def update_model_status(self, model_id: str, status: str) -> bool:
        if status not in {"active", "beta", "disabled"}:
            raise ValueError("Invalid model status")
        with self._lock:
            cur = self._conn.execute("UPDATE models SET status = ? WHERE id = ?", (status, model_id))
            self._conn.commit()
            return cur.rowcount > 0

    def log_audit(self, actor_user_id: Optional[int], action: str, target_type: str, target_id: str, details: Optional[Dict[str, Any]] = None) -> None:
        now = _utc_now()
        with self._lock:
            self._conn.execute(
                "INSERT INTO audit_logs (actor_user_id, action, target_type, target_id, details_json, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                (actor_user_id, action, target_type, target_id, json.dumps(details or {}), now),
            )
            self._conn.commit()
