"""Regenerate the bundled terrain lookup after changing the global DEM assets."""

import gzip
from pathlib import Path


ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"
WIDTH, ROWS = 1024, 512
STRIDE = WIDTH + WIDTH // 2


def height_code(sample):
    # Each source unit is 2 m. The shader needs the ceiling in 40 m units.
    return min(255, (sample + 19) // 20)


def read_global():
    fine = bytearray(WIDTH * ROWS)
    with gzip.open(ASSETS / "geography.bin", "rb") as source:
        for y in range(ROWS * 4):
            row = source.read(WIDTH * 16)
            if len(row) != WIDTH * 16:
                raise ValueError("Incomplete global height field")
            for x in range(WIDTH):
                offset = x * 16
                maximum = max((row[i + 2] << 8) | row[i + 3] for i in range(offset, offset + 16, 4))
                index = y // 4 * WIDTH + x
                fine[index] = max(fine[index], height_code(maximum))
        if source.read(1):
            raise ValueError("Unexpected global height field size")
    return fine


def include_everest(fine):
    data = gzip.decompress((ASSETS / "everest.bin").read_bytes())
    if len(data) != 2048 * 2048 * 2:
        raise ValueError("Unexpected Everest height field size")
    maximum = height_code(max((hi << 8) | lo for hi, lo in zip(data[::2], data[1::2])))
    # Match the complete inset blend region in heightKm().
    for y in range(int(.338 * ROWS), int(.350 * ROWS) + 1):
        for x in range(int(.738 * WIDTH), int(.746 * WIDTH) + 1):
            index = y * WIDTH + x
            fine[index] = max(fine[index], maximum)


def pad_maxima(grid, width, rows, packed, offset):
    for y in range(rows):
        previous = max(0, y - 1) * width
        current = y * width
        following = min(rows - 1, y + 1) * width
        vertical = [max(grid[previous + x], grid[current + x], grid[following + x])
                    for x in range(width)]
        for x in range(width):
            packed[y * STRIDE + offset + x] = max(
                vertical[(x - 1) % width], vertical[x], vertical[(x + 1) % width]
            )


def main():
    fine = read_global()
    include_everest(fine)
    coarse = bytearray(max(fine[i], fine[i + 1], fine[i + WIDTH], fine[i + WIDTH + 1])
                       for y in range(0, ROWS, 2)
                       for i in range(y * WIDTH, (y + 1) * WIDTH, 2))
    packed = bytearray(STRIDE * ROWS)
    pad_maxima(fine, WIDTH, ROWS, packed, 0)
    pad_maxima(coarse, WIDTH // 2, ROWS // 2, packed, WIDTH)
    # Android's asset merger expands files named .gz and drops that suffix.
    output = ASSETS / "terrain-bounds-v1.bin"
    output.write_bytes(gzip.compress(packed, mtime=0))
    print(f"{output.name}: {len(packed)} bytes decoded, {output.stat().st_size} bytes packaged")


if __name__ == "__main__":
    main()
