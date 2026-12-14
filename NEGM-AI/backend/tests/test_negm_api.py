"""Comprehensive automated tests for NEGM AI Backend & Security Controls (pytest + FastAPI TestClient & stdlib unittest)."""

import importlib.util
import io
import os
import sys
import types
import unittest
import zipfile

ROOT_DIR = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
BACKEND_APP_DIR = os.path.join(ROOT_DIR, "backend", "app")
AI_DIR = os.path.join(ROOT_DIR, "ai-engine")


def _load_pkg_module(full_name: str, file_path: str):
    if full_name in sys.modules:
        return sys.modules[full_name]
    spec = importlib.util.spec_from_file_location(full_name, file_path)
    mod = importlib.util.module_from_spec(spec)
    sys.modules[full_name] = mod
    spec.loader.exec_module(mod)  # type: ignore
    return mod


def _bootstrap_local_modules():
    for pkg_name, pkg_path in [
        ("ai_engine", AI_DIR),
        ("backend", os.path.join(ROOT_DIR, "backend")),
        ("backend.app", BACKEND_APP_DIR),
    ]:
        if pkg_name not in sys.modules:
            pkg = types.ModuleType(pkg_name)
            pkg.__path__ = [pkg_path]
            sys.modules[pkg_name] = pkg

    model_cfg = _load_pkg_module("ai_engine.model_config", os.path.join(AI_DIR, "model_config.py"))
    rag_mod = _load_pkg_module("ai_engine.rag", os.path.join(AI_DIR, "rag.py"))
    inf_mod = _load_pkg_module("ai_engine.inference", os.path.join(AI_DIR, "inference.py"))
    cfg_mod = _load_pkg_module("backend.app.config", os.path.join(BACKEND_APP_DIR, "config.py"))
    sec_mod = _load_pkg_module("backend.app.security", os.path.join(BACKEND_APP_DIR, "security.py"))
    db_mod = _load_pkg_module("backend.app.database", os.path.join(BACKEND_APP_DIR, "database.py"))
    return model_cfg, rag_mod, inf_mod, cfg_mod, sec_mod, db_mod


MODEL_CFG, RAG_MOD, INF_MOD, CFG_MOD, SEC_MOD, DB_MOD = _bootstrap_local_modules()

try:
    from fastapi.testclient import TestClient  # type: ignore
    HAS_FASTAPI = True
except ImportError:
    HAS_FASTAPI = False


class CorePlatformUnitTests(unittest.TestCase):
    def setUp(self):
        self.db = DB_MOD.NegmDatabase(sqlite_path=":memory:")
        self.engine = INF_MOD.NegmInferenceEngine(engine_mode="LOCAL_ENGINE")

    def tearDown(self):
        self.db.close()

    def test_1_register_login_and_password_verification(self):
        user = self.db.create_user("dev@negm.ai", "StrongPass!123", "Dev User", role="user")
        self.assertEqual(user["role"], "user")
        self.assertTrue(SEC_MOD.verify_password("StrongPass!123", user["password_hash"]))
        self.assertFalse(SEC_MOD.verify_password("WrongPass", user["password_hash"]))

    def test_2_api_key_hashing_prefix_and_revocation(self):
        user = self.db.create_user("keys@negm.ai", "Pass12345!", "Key Tester")
        acc = self.db.get_developer_account(user["id"])
        raw_key, prefix, key_hash = SEC_MOD.generate_api_key()
        self.assertTrue(raw_key.startswith("ngm_live_"))
        self.assertNotEqual(raw_key, key_hash)

        rec = self.db.create_api_key_record(acc["id"], "Prod Key", prefix, key_hash, ["chat", "analyze"])
        resolved = self.db.resolve_api_key(raw_key)
        self.assertIsNotNone(resolved)
        self.assertEqual(resolved["id"], rec["id"])

        listed = self.db.list_api_keys(acc["id"])
        self.assertNotIn("key_hash", listed[0])

        self.assertTrue(self.db.revoke_api_key(acc["id"], rec["id"]))
        revoked = self.db.resolve_api_key(raw_key)
        self.assertEqual(revoked["is_active"], 0)

    def test_3_rate_limiter_enforces_429_boundary(self):
        limiter = SEC_MOD.SlidingWindowRateLimiter(window_seconds=60)
        allowed1, rem1, _ = limiter.check_and_record("bucket:1", 2)
        allowed2, rem2, _ = limiter.check_and_record("bucket:1", 2)
        allowed3, rem3, reset = limiter.check_and_record("bucket:1", 2)
        self.assertTrue(allowed1)
        self.assertTrue(allowed2)
        self.assertFalse(allowed3)
        self.assertEqual(rem3, 0)
        self.assertGreaterEqual(reset, 1)

    def test_4_ssrf_blocks_loopback_private_and_metadata(self):
        forbidden = [
            "http://127.0.0.1:8000/admin",
            "http://localhost:8080/health",
            "http://169.254.169.254/latest/meta-data/",
            "http://10.0.0.5/internal",
            "http://192.168.1.1/",
            "http://172.16.0.2/",
            "file:///etc/passwd",
        ]
        for bad_url in forbidden:
            with self.assertRaises(SEC_MOD.SSRFBlockedError, msg=f"Should have blocked {bad_url}"):
                SEC_MOD.validate_safe_public_url(bad_url, resolve_dns=False)

        safe = SEC_MOD.validate_safe_public_url("https://developer.android.com/jetpack/compose", resolve_dns=False)
        self.assertTrue(safe.startswith("https://developer.android.com"))

    def test_5_document_parser_accepts_docx_txt_and_rejects_exe(self):
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w") as zf:
            zf.writestr("word/document.xml", "<w:document><w:body><w:p><w:r><w:t>Hello NEGM DOCX</w:t></w:r></w:p></w:body></w:document>")
        parsed = RAG_MOD.extract_document_text("spec.docx", buf.getvalue())
        self.assertIn("Hello NEGM DOCX", parsed)

        with self.assertRaises(ValueError):
            RAG_MOD.extract_document_text("malware.exe", b"MZ...")

    def test_6_negm1_bilingual_inference_and_upstream_failure(self):
        reply, meta = self.engine.generate_chat([{"role": "user", "content": "اشرحلي RAG باللهجة المصرية"}], model_id="negm-1")
        self.assertIn("RAG", reply)
        self.assertGreater(meta["total_tokens"], 0)

        failing = INF_MOD.NegmInferenceEngine(engine_mode="FAIL_TEST")
        with self.assertRaises(INF_MOD.InferenceUpstreamError):
            failing.generate_chat([{"role": "user", "content": "hi"}], model_id="negm-1")


if HAS_FASTAPI:
    main_mod = _load_pkg_module("backend.app.main", os.path.join(BACKEND_APP_DIR, "main.py"))

    def _build_test_client(engine_mode: str = "LOCAL_ENGINE"):
        settings = CFG_MOD.Settings(
            environment="test",
            app_name="NEGM AI Test",
            api_version="1.0.0",
            database_url="sqlite:///:memory:",
            jwt_secret="test-secret-key-at-least-32-chars",
            jwt_algorithm="HS256",
            jwt_expire_minutes=60,
            cors_origins=["*"],
            upstream_engine_mode=engine_mode,
            upstream_inference_url="",
            upstream_model_id="Qwen/Qwen2.5-7B-Instruct",
            upstream_api_key="",
            bootstrap_admin_email="admin@negm.local",
            bootstrap_admin_password="AdminPassword!123",
            max_document_bytes=1024 * 1024,
            rate_limit_window_seconds=60,
            request_timeout_seconds=10,
        )
        app = main_mod.create_app(settings_override=settings, sqlite_path=":memory:")
        return TestClient(app)

    def test_end_to_end_fastapi_flows():
        client = _build_test_client()

        # 1. Register + Login
        r_reg = client.post("/api/v1/auth/register", json={"email": "user1@negm.ai", "password": "Password!123", "full_name": "User One"})
        assert r_reg.status_code == 201
        user_jwt = r_reg.json()["access_token"]

        # 2. Regular user blocked from admin RBAC (403)
        assert client.get("/api/v1/admin/overview", headers={"Authorization": f"Bearer {user_jwt}"}).status_code == 403

        # 3. Create API Key (shown once)
        r_key = client.post(
            "/api/v1/developer/keys",
            headers={"Authorization": f"Bearer {user_jwt}"},
            json={"label": "Test Key", "rate_limit_per_min": 2},
        )
        assert r_key.status_code == 201
        raw_key = r_key.json()["api_key"]

        # 4. Valid Chat Completion
        r_chat = client.post(
            "/api/v1/chat/completions",
            headers={"X-API-Key": raw_key},
            json={"model": "negm-1", "messages": [{"role": "user", "content": "من صنعك؟"}]},
        )
        assert r_chat.status_code == 200
        assert "NEGM AI" in r_chat.json()["response"]

        # 5. Invalid API Key -> 401
        assert client.post(
            "/api/v1/chat/completions",
            headers={"X-API-Key": "ngm_live_invalid"},
            json={"model": "negm-1", "messages": [{"role": "user", "content": "hi"}]},
        ).status_code == 401

        # 6. Rate Limit -> 429 on 3rd call (limit=2)
        assert client.post("/api/v1/analyze/text", headers={"X-API-Key": raw_key}, json={"text": "hello"}).status_code == 200
        assert client.post("/api/v1/analyze/text", headers={"X-API-Key": raw_key}, json={"text": "hello"}).status_code == 429

        # 7. Admin RBAC + Plan quota enforcement + SSRF + Invalid Upload
        admin_login = client.post("/api/v1/auth/login", json={"email": "admin@negm.local", "password": "AdminPassword!123"})
        assert admin_login.status_code == 200
        admin_jwt = admin_login.json()["access_token"]
        assert client.get("/api/v1/admin/overview", headers={"Authorization": f"Bearer {admin_jwt}"}).status_code == 200

        # New key with high RPM to test SSRF + doc validation
        r_key2 = client.post(
            "/api/v1/developer/keys",
            headers={"Authorization": f"Bearer {user_jwt}"},
            json={"label": "Test Key 2", "rate_limit_per_min": 20},
        )
        raw_key2 = r_key2.json()["api_key"]
        assert client.post("/api/v1/analyze/link", headers={"X-API-Key": raw_key2}, json={"url": "http://169.254.169.254/latest/meta-data/"}).status_code == 403
        assert client.post("/api/v1/analyze/document", headers={"X-API-Key": raw_key2}, files={"file": ("bad.exe", b"MZ", "application/octet-stream")}).status_code == 400
        assert client.post("/api/v1/analyze/document", headers={"X-API-Key": raw_key2}, files={"file": ("notes.txt", b"NEGM AI architecture notes.", "text/plain")}).status_code == 200

        # 8. Revoke Key -> 401
        key_id = r_key2.json()["key"]["id"]
        assert client.post(f"/api/v1/developer/keys/{key_id}/revoke", headers={"Authorization": f"Bearer {user_jwt}"}).status_code == 200
        assert client.post("/api/v1/analyze/text", headers={"X-API-Key": raw_key2}, json={"text": "after revoke"}).status_code == 401


if __name__ == "__main__":
    unittest.main()
