#!/usr/bin/env python3
"""Generates crisp multi-size Readify icon.ico and icon.png using pure Python stdlib (zlib + struct)."""
import math
import os
import struct
import sys
import zlib


def render_rgba(size: int) -> bytes:
    buf = bytearray(size * size * 4)
    s = float(size)
    radius = s * 0.22

    for y in range(size):
        fy = y + 0.5
        for x in range(size):
            fx = x + 0.5
            # Rounded-square SDF
            dx = max(abs(fx - s * 0.5) - (s * 0.46 - radius), 0.0)
            dy = max(abs(fy - s * 0.5) - (s * 0.46 - radius), 0.0)
            dist = math.hypot(dx, dy) - radius
            if dist > 0.8:
                continue
            alpha = 1.0 if dist < -0.6 else max(0.0, min(1.0, (0.8 - dist) / 1.4))

            # Deep indigo-teal gradient background
            t = (fx * 0.45 + fy * 0.55) / s
            r = int(26 * (1 - t) + 18 * t)
            g = int(78 * (1 - t) + 118 * t)
            b = int(148 * (1 - t) + 150 * t)

            # Open book pages in warm ivory
            nx = (fx - s * 0.5) / (s * 0.5)
            ny = (fy - s * 0.5) / (s * 0.5)
            arch = 0.06 * (1.0 - min(1.0, (abs(nx) / 0.58) ** 1.6))
            in_book = abs(nx) <= 0.58 and (-0.42 + arch) <= ny <= (0.44 + arch)
            if in_book:
                spine_dist = abs(nx)
                if spine_dist < 0.032:
                    r, g, b = 212, 204, 188
                else:
                    shade = max(0.0, 0.12 - spine_dist * 0.5)
                    r = int(252 * (1 - shade) + 215 * shade)
                    g = int(249 * (1 - shade) + 212 * shade)
                    b = int(241 * (1 - shade) + 202 * shade)

                    # Subtle vertical/horizontal text lines on pages
                    if 0.10 <= spine_dist <= 0.48 and -0.26 <= ny <= 0.28:
                        col_phase = (spine_dist - 0.10) / 0.095
                        frac = abs(col_phase - round(col_phase))
                        if frac < 0.18:
                            r, g, b = 78, 114, 152

                    # Bookmark ribbon on right page
                    if 0.24 <= nx <= 0.34 and -0.42 <= ny <= 0.05:
                        r, g, b = 232, 93, 74

            idx = (y * size + x) * 4
            buf[idx] = max(0, min(255, r))
            buf[idx + 1] = max(0, min(255, g))
            buf[idx + 2] = max(0, min(255, b))
            buf[idx + 3] = int(alpha * 255)
    return bytes(buf)


def encode_png(size: int, rgba: bytes) -> bytes:
    raw_rows = bytearray()
    stride = size * 4
    for y in range(size):
        raw_rows.append(0)
        raw_rows.extend(rgba[y * stride : (y + 1) * stride])

    def chunk(tag: bytes, data: bytes) -> bytes:
        crc = zlib.crc32(tag + data) & 0xFFFFFFFF
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", crc)

    ihdr = struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0)
    idat = zlib.compress(bytes(raw_rows), 9)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", idat) + chunk(b"IEND", b"")


def encode_ico(sizes: list[int]) -> tuple[bytes, bytes]:
    pngs = []
    largest_png = b""
    for sz in sizes:
        p = encode_png(sz, render_rgba(sz))
        pngs.append((sz, p))
        if sz == max(sizes):
            largest_png = p

    header = struct.pack("<HHH", 0, 1, len(pngs))
    offset = 6 + 16 * len(pngs)
    entries = bytearray()
    payload = bytearray()
    for sz, p in pngs:
        dim_byte = 0 if sz >= 256 else sz
        entries.extend(struct.pack("<BBBBHHII", dim_byte, dim_byte, 0, 0, 1, 32, len(p), offset))
        payload.extend(p)
        offset += len(p)
    return bytes(header + entries + payload), largest_png


def main() -> None:
    out_dir = sys.argv[1] if len(sys.argv) > 1 else "src/main/resources"
    os.makedirs(out_dir, exist_ok=True)
    ico_bytes, png_bytes = encode_ico([16, 32, 48, 64, 128, 256])
    with open(os.path.join(out_dir, "icon.ico"), "wb") as f:
        f.write(ico_bytes)
    with open(os.path.join(out_dir, "icon.png"), "wb") as f:
        f.write(png_bytes)
    print(f"Generated icon.ico ({len(ico_bytes)} bytes) and icon.png ({len(png_bytes)} bytes) in {out_dir}")


if __name__ == "__main__":
    main()
