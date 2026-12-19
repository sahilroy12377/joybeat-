#!/usr/bin/env python3
"""
Border-connected flood-fill background remover using Pillow (PIL).
Removes solid/near-white studio backgrounds while keeping white interior
product surfaces (such as glossy white earbuds or light headbands) intact.

Usage:
    pip install pillow
    python3 tools/remove_bg.py input.jpg app/src/main/res/drawable/ic_device_makpower.png --tolerance 18 --size 512
"""

import argparse
from collections import deque
from pathlib import Path
from PIL import Image


def is_background_pixel(rgb, ref_rgb, tolerance):
    return (
        abs(rgb[0] - ref_rgb[0]) <= tolerance
        and abs(rgb[1] - ref_rgb[1]) <= tolerance
        and abs(rgb[2] - ref_rgb[2]) <= tolerance
    )


def remove_border_background(input_path: Path, output_path: Path, tolerance: int, size: int) -> None:
    img = Image.open(input_path).convert("RGBA")
    width, height = img.size
    pixels = img.load()

    corners = [(0, 0), (width - 1, 0), (0, height - 1), (width - 1, height - 1)]
    ref_r = sum(pixels[x, y][0] for x, y in corners) // 4
    ref_g = sum(pixels[x, y][1] for x, y in corners) // 4
    ref_b = sum(pixels[x, y][2] for x, y in corners) // 4
    ref_rgb = (ref_r, ref_g, ref_b)

    visited = bytearray(width * height)
    queue = deque()

    def try_seed(x: int, y: int) -> None:
        idx = y * width + x
        if visited[idx]:
            return
        r, g, b, _ = pixels[x, y]
        if is_background_pixel((r, g, b), ref_rgb, tolerance):
            visited[idx] = 1
            queue.append((x, y))

    for x in range(width):
        try_seed(x, 0)
        try_seed(x, height - 1)
    for y in range(height):
        try_seed(0, y)
        try_seed(width - 1, y)

    while queue:
        cx, cy = queue.popleft()
        r, g, b, _ = pixels[cx, cy]
        pixels[cx, cy] = (r, g, b, 0)

        for nx, ny in ((cx - 1, cy), (cx + 1, cy), (cx, cy - 1), (cx, cy + 1)):
            if 0 <= nx < width and 0 <= ny < height:
                nidx = ny * width + nx
                if not visited[nidx]:
                    nr, ng, nb, _ = pixels[nx, ny]
                    if is_background_pixel((nr, ng, nb), ref_rgb, tolerance):
                        visited[nidx] = 1
                        queue.append((nx, ny))

    alpha_bbox = img.getbbox()
    if alpha_bbox:
        img = img.crop(alpha_bbox)

    inner_limit = int(size * 0.92)
    img.thumbnail((inner_limit, inner_limit), Image.Resampling.LANCZOS)

    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    offset_x = (size - img.width) // 2
    offset_y = (size - img.height) // 2
    canvas.paste(img, (offset_x, offset_y), img)

    output_path.parent.mkdir(parents=True, exist_ok=True)
    canvas.save(output_path, format="PNG", optimize=True)
    print(f"Saved transparent cutout: {output_path} ({size}x{size} RGBA)")


def verify_alpha(path: Path) -> None:
    img = Image.open(path).convert("RGBA")
    alpha = list(img.getdata(3))
    transparent = sum(1 for a in alpha if a == 0)
    pct = (transparent / max(1, len(alpha))) * 100.0
    print(f"Verified {path}: {img.width}x{img.height} RGBA, {pct:.1f}% transparent")


def main() -> None:
    parser = argparse.ArgumentParser(description="Create or verify transparent RGBA PNG cutouts for Joybeat.")
    parser.add_argument("input", type=Path, help="Input JPG/PNG image path")
    parser.add_argument("output", type=Path, nargs="?", help="Output PNG path inside res/drawable/")
    parser.add_argument("--tolerance", type=int, default=18, help="Color tolerance around corner background (default: 18)")
    parser.add_argument("--size", type=int, default=512, help="Output square canvas size in px (default: 512)")
    parser.add_argument("--verify-only", action="store_true", help="Verify alpha channel without modifying the image")
    args = parser.parse_args()

    if args.verify_only or args.output is None:
        verify_alpha(args.input)
    else:
        remove_border_background(args.input, args.output, args.tolerance, args.size)
        verify_alpha(args.output)


if __name__ == "__main__":
    main()
