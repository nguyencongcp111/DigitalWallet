import os
from dataclasses import dataclass


@dataclass(frozen=True)
class Settings:
    threshold_medium: float = float(os.getenv("FDS_THRESHOLD_MEDIUM", "0.40"))
    threshold_high: float = float(os.getenv("FDS_THRESHOLD_HIGH", "0.70"))
    model_mode: str = os.getenv("FDS_MODEL_MODE", "rules")          # rules | shadow | model
    model_dir: str = os.getenv("FDS_MODEL_DIR", "/srv/artifacts")
    model_name: str = "rule-based-baseline"
    model_version: str = "1.0.0"


settings = Settings()
