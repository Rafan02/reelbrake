"""Generate crisp PNG icons for the ReelBrake Chrome Extension without Pillow."""

from __future__ import annotations

import math
import struct
import zlib
from pathlib import Path


def _png_chunk(chunk_type: bytes, data: bytes) -> bytes:
    chunk = chunk_type + data
    return struct.pack(">I", len(data)) + chunk + struct.pack(">I", zlib.crc32(chunk) & 0xFFFFFFFF)


def write_png(path: Path, width: int, height: int, rgba_pixels: bytearray) -> None:
    raw = bytearray()
    stride = width * 4
    for y in range(height):
        raw.append(0)  # Filter type 0 (None)
        raw.extend(rgba_pixels[y * stride : (y + 1) * stride])

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    png = bytearray(b"\x89PNG\r\n\x1a\n")
    png.extend(_png_chunk(b"IHDR", ihdr))
    png.extend(_png_chunk(b"IDAT", zlib.compress(bytes(raw), level=9)))
    png.extend(_png_chunk(b"IEND", b""))
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(bytes(png))


def _blend(dst: tuple[int, int, int, int], src: tuple[int, int, int, int]) -> tuple[int, int, int, int]:
    sa = src[3] / 255.0
    da = dst[3] / 255.0
    out_a = sa + da * (1.0 - sa)
    if out_a <= 0:
        return (0, 0, 0, 0)
    r = int((src[0] * sa + dst[0] * da * (1.0 - sa)) / out_a)
    g = int((src[1] * sa + dst[1] * da * (1.0 - sa)) / out_a)
    b = int((src[2] * sa + dst[2] * da * (1.0 - sa)) / out_a)
    return (r, g, b, int(out_a * 255))


def render_icon(size: int) -> bytearray:
    pixels = bytearray(size * size * 4)
    cx = (size - 1) / 2.0
    cy = (size - 1) / 2.0
    radius = size * 0.48
    corner = size * 0.24

    for y in range(size):
        for x in range(size):
            # Rounded square SDF
            dx = abs(x - cx) - (radius - corner)
            dy = abs(y - cy) - (radius - corner)
            outside = math.hypot(max(dx, 0.0), max(dy, 0.0)) + min(max(dx, dy), 0.0) - corner

            px = (0, 0, 0, 0)
            if outside <= 1.0:
                alpha = int(max(0.0, min(1.0, 0.5 - outside)) * 255)
                # Rich deep slate gradient background
                t = y / max(1, size - 1)
                bg = (int(22 + 10 * t), int(27 + 10 * t), int(25 + 12 * t), alpha)
                px = _blend(px, bg)

                # Outer progress ring (sage -> amber)
                dist = math.hypot(x - cx, y - cy)
                ring_r = size * 0.31
                ring_w = max(1.4, size * 0.075)
                ring_d = abs(dist - ring_r) - ring_w * 0.5
                if ring_d <= 1.0:
                    ra = int(max(0.0, min(1.0, 0.5 - ring_d)) * 255)
                    ang = math.atan2(y - cy, x - cx)
                    # Top-right to bottom arc: warm amber accent, rest sage
                    if -0.4 <= ang <= 1.35:
                        col = (242, 179, 98, ra)
                    else:
                        col = (126, 206, 160, ra)
                    px = _blend(px, col)

                # Center pause/brake double-bar symbol
                bar_h = size * 0.25
                bar_w = max(1.5, size * 0.075)
                bar_gap = size * 0.085
                in_y = abs(y - cy) <= bar_h * 0.5
                in_left = abs((x - cx) + bar_gap) <= bar_w * 0.5
                in_right = abs((x - cx) - bar_gap) <= bar_w * 0.5
                if in_y and (in_left or in_right):
                    px = _blend(px, (244, 241, 234, 245))

            idx = (y * size + x) * 4
            pixels[idx : idx + 4] = bytes(px)
    return pixels


def main() -> None:
    icons_dir = Path(__file__).resolve().parent.parent / "extension" / "icons"
    for sz in (16, 48, 128):
        write_png(icons_dir / f"icon{sz}.png", sz, sz, render_icon(sz))
    print(f"Generated icons in {icons_dir}")


if __name__ == "__main__":
    main()
