"""Service-to-service authentication (audit BH-17): only Payment Service, holding BPS_TOKEN, may call this API.

The token is required at start-up (no default) and compared in constant time; /health stays public for Docker.
"""
import hmac
import os

from fastapi import Header, HTTPException

TOKEN_ENV = "BPS_TOKEN"


def _expected() -> str:
    token = os.getenv(TOKEN_ENV, "")
    if len(token) < 32 or "change-me" in token.lower() or token.startswith("<"):
        raise RuntimeError(f"{TOKEN_ENV} is missing, shorter than 32 characters or a placeholder "
                           "(python scripts/development/init_env.py)")
    return token


EXPECTED = _expected()


def require_service_token(x_service_token: str | None = Header(default=None)) -> None:
    if not x_service_token or not hmac.compare_digest(x_service_token.encode(), EXPECTED.encode()):
        raise HTTPException(status_code=401, detail={"code": "UNAUTHENTICATED", "message": "Service token required"})
