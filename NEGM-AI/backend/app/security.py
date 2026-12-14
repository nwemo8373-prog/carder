"""Security utilities: password hashing, JWT tokens, SHA-256 API keys, SSRF protection, and sliding-window rate limiting."""

import base64
import hashlib
import hmac
import ipaddress
import json
import os
import secrets
import socket
import threading
import time
from collections import defaultdict, deque
from typing import Any, Deque, Dict, Optional, Tuple
from urllib.parse import urlparse


BLOCKED_HOSTNAMES = {
    "localhost",
    "localhost.localdomain",
    "metadata.google.internal",
    "metadata",
    "169.254.169.254",
    "0.0.0.0",
    "::1",
}


class SSRFBlockedError(Exception):
    """Raised when a URL resolves to loopback, private, link-local, or cloud metadata networks."""


def hash_password(password: str, salt: Optional[str] = None) -> str:
    salt_hex = salt or secrets.token_hex(16)
    dk = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt_hex.encode("utf-8"), 120_000)
    return f"pbkdf2_sha256${salt_hex}${dk.hex()}"


def verify_password(password: str, stored_hash: str) -> bool:
    try:
        scheme, salt_hex, expected_hex = stored_hash.split("$", 2)
        if scheme != "pbkdf2_sha256":
            return False
        candidate = hash_password(password, salt=salt_hex)
        return hmac.compare_digest(candidate, stored_hash)
    except Exception:
        return False


def _b64url_encode(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def _b64url_decode(segment: str) -> bytes:
    padding = "=" * (-len(segment) % 4)
    return base64.urlsafe_b64decode(segment + padding)


def create_jwt_token(payload: Dict[str, Any], secret: str, expire_minutes: int = 720) -> str:
    header = {"alg": "HS256", "typ": "JWT"}
    body = dict(payload)
    now = int(time.time())
    body["iat"] = now
    body["exp"] = now + (expire_minutes * 60)
    h_b64 = _b64url_encode(json.dumps(header, separators=(",", ":")).encode("utf-8"))
    p_b64 = _b64url_encode(json.dumps(body, separators=(",", ":")).encode("utf-8"))
    signing_input = f"{h_b64}.{p_b64}".encode("ascii")
    sig = hmac.new(secret.encode("utf-8"), signing_input, hashlib.sha256).digest()
    return f"{h_b64}.{p_b64}.{_b64url_encode(sig)}"


def decode_jwt_token(token: str, secret: str) -> Optional[Dict[str, Any]]:
    try:
        parts = token.strip().split(".")
        if len(parts) != 3:
            return None
        h_b64, p_b64, s_b64 = parts
        signing_input = f"{h_b64}.{p_b64}".encode("ascii")
        expected_sig = hmac.new(secret.encode("utf-8"), signing_input, hashlib.sha256).digest()
        actual_sig = _b64url_decode(s_b64)
        if not hmac.compare_digest(expected_sig, actual_sig):
            return None
        payload = json.loads(_b64url_decode(p_b64).decode("utf-8"))
        if int(payload.get("exp", 0)) < int(time.time()):
            return None
        return payload
    except Exception:
        return None


def generate_api_key() -> Tuple[str, str, str]:
    """Return (raw_key_shown_once, masked_prefix, sha256_hex_digest)."""
    raw_secret = f"ngm_live_{secrets.token_urlsafe(24)}"
    prefix = f"{raw_secret[:14]}...{raw_secret[-4:]}"
    return raw_secret, prefix, hash_api_key(raw_secret)


def hash_api_key(raw_key: str) -> str:
    return hashlib.sha256((raw_key or "").strip().encode("utf-8")).hexdigest()


def is_ip_restricted(ip_str: str) -> bool:
    ip_obj = ipaddress.ip_address(ip_str.strip("[]"))
    if (
        ip_obj.is_private
        or ip_obj.is_loopback
        or ip_obj.is_link_local
        or ip_obj.is_multicast
        or ip_obj.is_reserved
        or ip_obj.is_unspecified
    ):
        return True
    # Explicit CGNAT check 100.64.0.0/10
    if isinstance(ip_obj, ipaddress.IPv4Address) and ip_obj in ipaddress.ip_network("100.64.0.0/10"):
        return True
    return False


def validate_safe_public_url(raw_url: str, resolve_dns: bool = True) -> str:
    cleaned = (raw_url or "").strip()
    if not cleaned:
        raise SSRFBlockedError("URL cannot be empty.")
    parsed = urlparse(cleaned)
    scheme = (parsed.scheme or "").lower()
    if scheme not in {"http", "https"}:
        raise SSRFBlockedError(f"Forbidden URL scheme '{scheme}'. Only http/https are permitted.")
    if parsed.username or parsed.password:
        raise SSRFBlockedError("Embedded URL credentials are not permitted.")
    host = (parsed.hostname or "").lower().rstrip(".")
    if not host or host in BLOCKED_HOSTNAMES or host.endswith(".local") or host.endswith(".internal"):
        raise SSRFBlockedError(f"SSRF Blocked: Forbidden internal host '{host}'.")

    # Reject literal private/loopback/link-local/metadata IPs immediately
    is_literal_ip = False
    try:
        ipaddress.ip_address(host.strip("[]"))
        is_literal_ip = True
    except ValueError:
        is_literal_ip = False

    if is_literal_ip:
        if is_ip_restricted(host):
            raise SSRFBlockedError(f"SSRF Blocked: Restricted IP address '{host}'.")
        return cleaned

    if resolve_dns:
        try:
            infos = socket.getaddrinfo(host, parsed.port or (443 if scheme == "https" else 80), proto=socket.IPPROTO_TCP)
            for _, _, _, _, sockaddr in infos:
                addr = sockaddr[0]
                if is_ip_restricted(addr):
                    raise SSRFBlockedError(f"SSRF Blocked: Host '{host}' resolved to restricted IP '{addr}'.")
        except socket.gaierror:
            # Host unreachable; permit DNS check failure to be handled cleanly by network fetcher
            pass
    return cleaned


class SlidingWindowRateLimiter:
    def __init__(self, window_seconds: int = 60) -> None:
        self.window_seconds = window_seconds
        self._lock = threading.Lock()
        self._hits: Dict[str, Deque[float]] = defaultdict(deque)

    def check_and_record(self, bucket_key: str, limit_per_min: int) -> Tuple[bool, int, int]:
        """Return (allowed, remaining, reset_seconds)."""
        now = time.time()
        cutoff = now - self.window_seconds
        with self._lock:
            q = self._hits[bucket_key]
            while q and q[0] <= cutoff:
                q.popleft()
            if len(q) >= max(1, limit_per_min):
                reset_in = max(1, int(self.window_seconds - (now - q[0])))
                return False, 0, reset_in
            q.append(now)
            remaining = max(0, limit_per_min - len(q))
            return True, remaining, self.window_seconds
