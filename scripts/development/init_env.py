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
GENERATED = ("JWT_SECRET", "INTERNAL_TOKEN", "OTP_PEPPER", "FDS_TOKEN", "BPS_TOKEN", "ADMIN_PASSWORD")


def main() -> int:
    force = "--force" in sys.argv[1:]
    if TARGET.exists() and not force:
        # Keep existing values; only add secrets introduced since the file was created (e.g. FDS_TOKEN, ADMIN_PASSWORD).
        lines = TARGET.read_text(encoding="utf-8").splitlines()
        present = {l.split("=", 1)[0].strip() for l in lines if "=" in l and not l.lstrip().startswith("#")}
        missing = [n for n in GENERATED if n not in present]
        if not missing:
            print(f"{TARGET} already exists - nothing changed (use --force to regenerate the secrets).")
            return 0
        lines += [f"{n}={secrets.token_urlsafe(48)}" for n in missing]
        TARGET.write_text("\n".join(lines) + "\n", encoding="utf-8")
        print(f"Added {', '.join(missing)} to {TARGET} (values not printed).")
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
