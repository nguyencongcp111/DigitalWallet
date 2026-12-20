"""Create infrastructure/.env for the development stack with freshly generated secrets.

JWT_SECRET, INTERNAL_TOKEN and OTP_PEPPER have no default anymore (audit finding BH-03): every machine gets its own
random values. An existing infrastructure/.env is never overwritten (use --force to regenerate the secrets only).
Database passwords keep the development values from .env.example (the Postgres volume was initialised with them).

Usage:  python scripts/development/init_env.py [--force]
"""
import secrets
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TEMPLATE = ROOT / ".env.example"
TARGET = ROOT / "infrastructure" / ".env"
GENERATED = ("JWT_SECRET", "INTERNAL_TOKEN", "OTP_PEPPER")


def main() -> int:
    force = "--force" in sys.argv[1:]
    if TARGET.exists() and not force:
        print(f"{TARGET} already exists - nothing changed (use --force to regenerate the secrets).")
        return 0
    lines = []
    for line in TEMPLATE.read_text(encoding="utf-8").splitlines():
        name = line.split("=", 1)[0].strip()
        if name in GENERATED:
            line = f"{name}={secrets.token_urlsafe(48)}"
        lines.append(line)
    TARGET.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"Wrote {TARGET} with new random {', '.join(GENERATED)} (values not printed). Keep this file out of git.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
