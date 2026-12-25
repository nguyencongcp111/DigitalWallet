"""Maps a raw model score onto the scale on which Payment decides (0.40 = MEDIUM, 0.70 = HIGH)."""
import math

MEDIUM, HIGH = 0.40, 0.70


class Calibrator:
    """Piecewise linear and increasing: 0 -> 0, t_medium -> 0.40, t_high -> 0.70, and 1 at the top."""

    def __init__(self, t_medium: float, t_high: float):
        self.t_medium = max(float(t_medium), math.ulp(0.0))
        self.t_high = max(float(t_high), math.nextafter(self.t_medium, math.inf))
        top = max(1.0, math.nextafter(self.t_high, math.inf))
        self._knots = ((0.0, 0.0), (self.t_medium, MEDIUM), (self.t_high, HIGH), (top, 1.0))

    def apply(self, raw: float) -> float:
        if not math.isfinite(raw):
            raise ValueError("model returned a non-finite score")
        value = 1.0
        for (x0, y0), (x1, y1) in zip(self._knots, self._knots[1:]):
            if raw < x1:
                value = y0 + (y1 - y0) * max(raw - x0, 0.0) / (x1 - x0)
                break
        # rounded down: a score below a threshold must not reach it by rounding
        return math.floor(value * 10_000 + 1e-7) / 10_000
