"""Generate the boundary-integrated Rayleigh and aerosol lookup for air.glsl."""
from pathlib import Path
import gzip
import numpy as np

from solar_table import R, RAYLEIGH, transmission

VIEW, HEIGHT, SUN, ANGLE = 64, 24, 32, 9


def build_branch(ground):
    h = (100 * np.linspace(0, 1, HEIGHT, dtype="f") ** 2)[None, None, :, None]
    r = R + h
    horizon = -np.sqrt(h * (r + R)) / r
    u = np.linspace(0, 1, VIEW, dtype="f") ** 2
    mu = horizon + ((-1 if ground else 1) - horizon) * u
    sunlight = np.linspace(-1, 1, SUN, dtype="f")[None, :, None, None] ** 3
    nu = np.linspace(-1, 1, ANGLE, dtype="f")[:, None, None, None]
    radial = r * mu
    c = h * (r + R)
    if ground:
        end = c / np.maximum(1e-8, -radial + np.sqrt(np.maximum(0, radial**2 - c)))
    else:
        end = -radial + np.sqrt(np.maximum(0, radial**2 + (R + 100)**2 - r**2))
    split = np.clip(-radial, 0, end)
    columns = np.zeros((*mu.shape, 2), dtype="f")
    molecular = np.zeros((ANGLE, SUN, HEIGHT, VIEW, 4), dtype="<f2")
    aerosol = np.zeros_like(molecular)
    ray_sum = np.zeros(molecular.shape[:-1] + (3,), dtype="f")
    mie_sum = np.zeros_like(ray_sum)
    coefficient = RAYLEIGH.astype("f")
    # Split at closest approach. Square the sample spacing on both sides
    # to resolve the dense part of grazing paths.
    times = [split * (1 - (1 - i/32)**2) for i in range(33)]
    times += [split + (end - split) * (i/32)**2 for i in range(1, 33)]
    for a, b in zip(times, times[1:]):
        dt = (b-a)[..., None]
        t = (a+b)*.5
        radius = np.sqrt(r*r + t*(2*radial+t))
        altitude = np.maximum(0, radius-R)
        rho_r = np.exp(-altitude/8)[..., None]
        rho_m = np.exp(-altitude/1.4)[..., None]
        ray = rho_r * coefficient
        mie = rho_m * .007
        extinction = ray + mie
        daylight = (r*sunlight + t*nu) / radius
        edge = -np.sqrt(altitude*(radius+R))/radius
        fade = np.clip((daylight-edge+.0047)/.0094, 0, 1)
        light = .008 + .62*(fade*fade*(3-2*fade))[..., None] * transmission(
            altitude, daylight, daylight < 0)
        weight = np.exp(-columns[..., :1]*coefficient-columns[..., 1:]*.007)
        weight = weight * -np.expm1(-extinction*dt) / np.maximum(extinction, 1e-8)
        ray_sum += weight*ray*light
        mie_sum += weight*mie*light
        columns[..., :1] += rho_r*dt
        columns[..., 1:] += rho_m*dt
    molecular[..., :3], aerosol[..., :3] = ray_sum, mie_sum
    molecular[..., 3], aerosol[..., 3] = columns[..., 0], columns[..., 1]
    return molecular, aerosol


def main():
    ground = build_branch(True)
    sky = build_branch(False)
    table = np.concatenate((*ground, *sky), axis=3)
    assert np.isfinite(table).all() and (table >= 0).all()
    path = Path(__file__).resolve().parents[1] / "app/src/main/assets/air-scattering-v1.bin"
    path.write_bytes(gzip.compress(table.tobytes(), compresslevel=6, mtime=0))
    print(f"{table.shape}: {table.nbytes} bytes decoded, {path.stat().st_size} bytes packaged")


if __name__ == "__main__":
    main()
