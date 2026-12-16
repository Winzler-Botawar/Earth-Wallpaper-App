"""Build the Android half-float solar transmission table and check interpolation error."""
from pathlib import Path
import numpy as np

SIDE = 256
ROWS = 128
R = 6371.0
SCALE = np.array([8.0, 1.4])
RAYLEIGH = np.array([0.0058, 0.0135, 0.0331])


def horizon(h):
    return np.sqrt(h * (2 * R + h)) / (R + h)


def transmission(h, mu, negative):
    h, mu = np.broadcast_arrays(h, mu)
    r = (R + h)[..., None]
    column = np.exp(-h[..., None] / SCALE) * SCALE / (
        np.abs(mu[..., None]) + np.sqrt(SCALE / (1.57 * r)))
    tangent = np.maximum(0, r * np.sqrt(np.maximum(0, 1 - mu[..., None]**2)) - R)
    oblique = np.sqrt(6.28318 * r * SCALE) * np.exp(-tangent / SCALE) - column
    column = np.where(np.broadcast_to(negative, h.shape)[..., None], np.maximum(0, oblique), column)
    return np.exp(-RAYLEIGH * column[..., :1] - 0.007 * column[..., 1:])


def build():
    h = 100 * np.linspace(0, 1, ROWS)[:, None]**2
    x = np.linspace(0, 1, SIDE)[None, :]
    dayside = transmission(h, x*x, False)
    twilight = transmission(h, -x*(horizon(h)+0.0047), True)
    rgb = np.concatenate([dayside, twilight], axis=1)
    rgba = np.ones((*rgb.shape[:2], 4), dtype="<f2")
    rgba[:, :, :3] = rgb
    return rgba


def validate(table):
    rng = np.random.default_rng(6371)
    h = 100*rng.random(200000)**2
    neg = rng.random(len(h)) < 0.5
    x = rng.random(len(h))
    mu = np.where(neg, -x*(horizon(h)+0.0047), x*x)
    ref = transmission(h, mu, neg)
    col = (SIDE-1)*x + neg*SIDE
    row = (ROWS-1)*np.sqrt(h/100)
    i, j = col.astype(int), row.astype(int)
    u, v = (col-i)[:, None], (row-j)[:, None]
    t = table[:,:,:3].astype(float)
    interp = (1-v)*((1-u)*t[j,i]+u*t[j,i+1])+v*((1-u)*t[j+1,i]+u*t[j+1,i+1])
    fade = np.clip((mu+horizon(h)+0.0047)/0.0094, 0, 1)
    errors = np.abs((fade*fade*(3-2*fade))[:, None]*(interp-ref))
    print("absolute RGB transmission error, p99 / max", np.percentile(errors,99), errors.max())
    assert errors.max() < 0.005


if __name__ == "__main__":
    data = build()
    validate(data)
    dest = Path(__file__).resolve().parents[1] / "app/src/main/assets/solar-transmission.bin"
    dest.write_bytes(data.tobytes())
