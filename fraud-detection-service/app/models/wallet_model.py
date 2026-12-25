"""The trained wallet model: loaded once at start-up, only from a file that matches its metadata."""
import hashlib
import io
import json
import re
import threading
from pathlib import Path

from app.models.calibration import Calibrator
from app.models.vector import to_vector
from app.schemas.evaluation import EvaluationRequest

MODEL_FILE, METADATA_FILE = "wallet-model.joblib", "metadata.json"
MAX_REASONS = 3


class ModelLoadError(RuntimeError):
    pass


def _reason(feature: str) -> str:
    return "ML_" + re.sub(r"(?<=[a-z0-9])(?=[A-Z])", "_", feature).upper()


class WalletModel:
    def __init__(self, estimator, metadata: dict):
        self._estimator = estimator
        self._lock = threading.Lock()       # scoring is CPU-bound: parallel calls only slow each other down
        self._features = tuple(metadata["features"])
        self._medians = tuple(metadata["medians"])
        self._calibrator = Calibrator(metadata["t_medium"], metadata["t_high"])
        self.name, self.version = metadata["name"], metadata["version"]

    @classmethod
    def load(cls, directory: Path) -> "WalletModel":
        """Hash and library versions are checked before unpickling."""
        try:
            metadata = json.loads((Path(directory) / METADATA_FILE).read_text(encoding="utf-8"))
            content = (Path(directory) / MODEL_FILE).read_bytes()
        except (OSError, ValueError) as e:
            raise ModelLoadError(f"cannot read the wallet model: {e}") from e
        if hashlib.sha256(content).hexdigest() != metadata.get("sha256"):
            raise ModelLoadError(f"{MODEL_FILE} does not match the sha256 in {METADATA_FILE}")
        cls._require_version("scikit-learn", "sklearn", metadata.get("sklearn"))
        if metadata.get("xgboost"):
            cls._require_version("xgboost", "xgboost", metadata["xgboost"])
        import joblib
        try:
            return cls(joblib.load(io.BytesIO(content)), metadata)
        except Exception as e:
            raise ModelLoadError(f"cannot load the wallet model: {e}") from e

    @staticmethod
    def _require_version(label: str, module: str, expected: str | None) -> None:
        try:
            installed = __import__(module).__version__
        except ImportError as e:
            raise ModelLoadError(f"{label} is not installed") from e
        if installed != expected:
            raise ModelLoadError(f"the model was built with {label} {expected}, but {installed} is installed")

    def score(self, req: EvaluationRequest) -> tuple[float, list[str]]:
        """Calibrated score, and the features whose replacement by their training median lowers it the most."""
        x = to_vector(req, self._features)
        batch = [x] + [x[:i] + [m] + x[i + 1:] for i, m in enumerate(self._medians)]
        with self._lock:
            raw = [float(p) for p in self._estimator.predict_proba(batch)[:, 1]]
        drops = sorted(((raw[0] - r, name) for r, name in zip(raw[1:], self._features)), key=lambda d: -d[0])
        return self._calibrator.apply(raw[0]), [_reason(n) for drop, n in drops[:MAX_REASONS] if drop > 1e-9]
