"""Simulator configuration (config.yaml) as an immutable dataclass."""
from dataclasses import dataclass
from pathlib import Path

import yaml

DEFAULT_PATH = Path(__file__).with_name("config.yaml")


@dataclass(frozen=True)
class SimConfig:
    users: int
    days: int
    start: str
    timezone: str
    fraud_rate: float
    shift: float
    new_user_share: float
    personas: dict
    normal: dict
    fraud: dict


def load_config(path: Path | None = None) -> SimConfig:
    return SimConfig(**yaml.safe_load((path or DEFAULT_PATH).read_text(encoding="utf-8")))
