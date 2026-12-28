#!/usr/bin/env python3
"""Derives the desktop icon.png and multi-size icon.ico from the iOS AppIcon master.

The 1024x1024 iOS AppIcon is the single source of artwork for every platform; this script only
downscales it (full-bleed square, no recolouring, no rounded plate) and never draws artwork itself.
CI re-runs it before packaging, so it uses the Python stdlib only.
"""
import os
import struct
import sys
import zlib

SOURCE = os.path.normpath(
    os.path.join(
        os.path.dirname(os.path.abspath(__file__)),
        "../../ios/Readify/Resources/Assets.xcassets/AppIcon.appiconset/AppIcon.png",
    )
)
ICO_SIZES = [16, 24, 32, 48, 64, 128, 256]
PNG_SIZE = 256
PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"


def decode_png(data: bytes) -> tuple[int, list[bytes]]:
    """Decodes a square, opaque, 8-bit RGB, non-interlaced PNG into (size, RGB rows)."""
    if not data.startswith(PNG_SIGNATURE):
        raise ValueError("not a PNG file")
    ihdr = b""
    idat = bytearray()
    pos = len(PNG_SIGNATURE)
    while pos < len(data):
        (length,) = struct.unpack_from(">I", data, pos)
        tag = data[pos + 4 : pos + 8]
        body = data[pos + 8 : pos + 8 + length]
        if tag == b"IHDR":
            ihdr = body
        elif tag == b"IDAT":
            idat.extend(body)
        pos += 12 + length

    width, height, depth, color, _, _, interlace = struct.unpack(">IIBBBBB", ihdr)
    if width != height or (depth, color, interlace) != (8, 2, 0):
        raise ValueError(
            "expected a square 8-bit RGB non-interlaced PNG, got "
            f"{width}x{height} depth={depth} color={color} interlace={interlace}"
        )

    bpp = 3
    stride = width * bpp
    raw = zlib.decompress(bytes(idat))
    if len(raw) != height * (stride + 1):
        raise ValueError("unexpected PNG data length")
    rows = []
    prev = bytes(stride)
    for y in range(height):
        start = y * (stride + 1)
        kind = raw[start]
        row = bytearray(raw[start + 1 : start + 1 + stride])
        if kind > 4:
            raise ValueError(f"unknown PNG filter {kind}")
        if kind:
            for i in range(stride):
                left = row[i - bpp] if i >= bpp else 0
                up = prev[i]
                if kind == 1:
                    pred = left
                elif kind == 2:
                    pred = up
                elif kind == 3:
                    pred = (left + up) >> 1
                else:
                    corner = prev[i - bpp] if i >= bpp else 0
                    pa = abs(up - corner)
                    pb = abs(left - corner)
                    pc = abs(left + up - 2 * corner)
                    pred = left if pa <= pb and pa <= pc else up if pb <= pc else corner
                row[i] = (row[i] + pred) & 0xFF
        prev = bytes(row)
        rows.append(prev)
    return width, rows


def box_weights(src: int, dst: int) -> list[list[tuple[int, int]]]:
    """For each output pixel, the (source index, coverage) pairs it averages; coverage sums to src."""
    return [
        [
            (i, min((i + 1) * dst, (d + 1) * src) - max(i * dst, d * src))
            for i in range(d * src // dst, ((d + 1) * src + dst - 1) // dst)
        ]
        for d in range(dst)
    ]


def downscale_rgba(src: int, rows: list[bytes], size: int) -> bytes:
    """Area-averages the RGB rows down to size x size opaque RGBA."""
    if size > src:
        raise ValueError(f"source {src}px is smaller than the requested {size}px icon")
    weights = box_weights(src, size)
    total = src * src
    out = bytearray()
    for row_weights in weights:
        columns = [0] * (src * 3)
        for y, wy in row_weights:
            columns = [acc + wy * value for acc, value in zip(columns, rows[y])]
        for col_weights in weights:
            for channel in range(3):
                acc = sum(wx * columns[x * 3 + channel] for x, wx in col_weights)
                out.append((acc + total // 2) // total)
            out.append(255)
    return bytes(out)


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
    return PNG_SIGNATURE + chunk(b"IHDR", ihdr) + chunk(b"IDAT", idat) + chunk(b"IEND", b"")


def encode_ico(pngs: list[tuple[int, bytes]]) -> bytes:
    header = struct.pack("<HHH", 0, 1, len(pngs))
    offset = 6 + 16 * len(pngs)
    entries = bytearray()
    payload = bytearray()
    for sz, p in pngs:
        dim_byte = 0 if sz >= 256 else sz
        entries.extend(struct.pack("<BBBBHHII", dim_byte, dim_byte, 0, 0, 1, 32, len(p), offset))
        payload.extend(p)
        offset += len(p)
    return bytes(header + entries + payload)


def main() -> None:
    out_dir = sys.argv[1] if len(sys.argv) > 1 else "src/main/resources"
    with open(SOURCE, "rb") as f:
        src, rows = decode_png(f.read())
    pngs = {sz: encode_png(sz, downscale_rgba(src, rows, sz)) for sz in {*ICO_SIZES, PNG_SIZE}}
    ico_bytes = encode_ico([(sz, pngs[sz]) for sz in ICO_SIZES])
    png_bytes = pngs[PNG_SIZE]

    os.makedirs(out_dir, exist_ok=True)
    with open(os.path.join(out_dir, "icon.ico"), "wb") as f:
        f.write(ico_bytes)
    with open(os.path.join(out_dir, "icon.png"), "wb") as f:
        f.write(png_bytes)
    print(f"Generated icon.ico ({len(ico_bytes)} bytes) and icon.png ({len(png_bytes)} bytes) in {out_dir}")


if __name__ == "__main__":
    main()
