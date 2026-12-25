"""Metrics for heavily imbalanced fraud data. Accuracy is deliberately absent."""
import numpy as np
from sklearn.metrics import average_precision_score, roc_curve


def pr_auc(y, s, w=None) -> float:
    return float(average_precision_score(y, s, sample_weight=w))


def recall_at_fpr(y, s, fpr: float, w=None) -> float:
    """Recall at an exact false positive rate, interpolated on the ROC curve (fair to discrete rule scores)."""
    f, t, _ = roc_curve(y, s, sample_weight=w, drop_intermediate=False)
    i = int(np.searchsorted(f, fpr, side="right")) - 1        # last point within the budget
    if i == len(f) - 1 or f[i] == fpr:
        return float(t[i])
    return float(t[i] + (t[i + 1] - t[i]) * (fpr - f[i]) / (f[i + 1] - f[i]))


def threshold_at_fpr(y, s, fpr: float) -> float:
    """Lowest threshold (alert when score >= threshold) whose false positive rate stays within `fpr`."""
    f, _, thr = roc_curve(y, s, drop_intermediate=False)
    i = int(np.searchsorted(f, fpr, side="right")) - 1
    return float(thr[i]) if np.isfinite(thr[i]) else float(np.nextafter(np.max(s), np.inf))


def operating_point(y, s, amount, threshold: float) -> dict:
    y, alert, amount = np.asarray(y) == 1, np.asarray(s) >= threshold, np.asarray(amount, dtype=float)
    tp, fp = (alert & y).sum(), (alert & ~y).sum()
    recall, precision = tp / y.sum(), tp / (tp + fp) if tp + fp else 0.0
    return {"recall": float(recall), "fpr": float(fp / (~y).sum()), "precision": float(precision),
            "f1": float(2 * precision * recall / (precision + recall)) if precision + recall else 0.0,
            "alerts_per_1000": float(1000 * alert.mean()), "amount_recall": float(amount[alert & y].sum() / amount[y].sum())}


def paired_bootstrap(y, a, b, groups, stat, n: int = 1000, seed: int = 0) -> tuple[float, float, float]:
    """stat(a) - stat(b) with a 95% interval; whole groups (accounts) are resampled, both scores on the same sample."""
    y, a, b = map(np.asarray, (y, a, b))
    _, g = np.unique(groups, return_inverse=True)
    k, rng, diffs = g.max() + 1, np.random.default_rng(seed), []
    while len(diffs) < n:
        w = np.bincount(rng.integers(0, k, k), minlength=k)[g]
        keep = w > 0
        if y[keep].min() == y[keep].max():
            continue
        diffs.append(stat(y[keep], a[keep], w[keep]) - stat(y[keep], b[keep], w[keep]))
    lo, hi = np.percentile(diffs, [2.5, 97.5])
    return stat(y, a) - stat(y, b), float(lo), float(hi)
