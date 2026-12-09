"""iOS app icon set (Step D): opaque square PNGs at every size, from the brand kit's star and folio paths.

Usage: python3 scripts/tools/ios_app_icon.py [out_dir]   (default design/icon/ios/AppIcon.appiconset)
Needs Pillow (local, like contact_sheet.py). Colours come from design/tokens/star-tokens.json: the mark's light tile
colour fills the whole square (iOS cuts the corners itself, so there is no tile inside the tile), the star is
emerald and the folio the brand blue, as on Android's adaptive icon. No alpha channel: the App Store refuses it.
"""
import json
import sys
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
STAR = [(32, 4), (36.06, 16.42), (49.12, 16.44), (38.56, 24.13), (42.58, 36.56), (32, 28.9), (21.42, 36.56),
        (25.44, 24.13), (14.88, 16.44), (27.94, 16.42)]
FOLIO = [[(12, 40), (30, 49), (30, 59), (12, 50)], [(52, 40), (34, 49), (34, 59), (52, 50)]]
CENTRE = (32, 31.5)   # middle of the glyph's bounding box in the 64 grid
GLYPH = 0.66          # glyph height (55 units) as a share of the icon's side, close to Android's look in its mask
SUPER = 4             # supersampling for smooth edges

# (idiom, size in points, scale); every pixel size Xcode's classic icon set asks for, plus the App Store's 1024.
SLOTS = [
    ("iphone", 20, 2), ("iphone", 20, 3), ("iphone", 29, 2), ("iphone", 29, 3), ("iphone", 40, 2), ("iphone", 40, 3),
    ("iphone", 60, 2), ("iphone", 60, 3),
    ("ipad", 20, 1), ("ipad", 20, 2), ("ipad", 29, 1), ("ipad", 29, 2), ("ipad", 40, 1), ("ipad", 40, 2),
    ("ipad", 76, 1), ("ipad", 76, 2), ("ipad", 83.5, 2),
    ("ios-marketing", 1024, 1),
]


def colours() -> tuple[str, str, str]:
    t = json.loads((ROOT / "design/tokens/star-tokens.json").read_text(encoding="utf-8"))
    return t["color"]["canvas"], t["color"]["emerald"], t["themes"]["classic"]["brand"]


def render(px: int) -> Image.Image:
    canvas, emerald, brand = colours()
    big = px * SUPER
    k = big * GLYPH / 55
    ox, oy = big / 2 - CENTRE[0] * k, big / 2 - CENTRE[1] * k
    im = Image.new("RGB", (big, big), canvas)
    d = ImageDraw.Draw(im)
    d.polygon([(ox + x * k, oy + y * k) for x, y in STAR], fill=emerald)
    for quad in FOLIO:
        d.polygon([(ox + x * k, oy + y * k) for x, y in quad], fill=brand)
    return im.resize((px, px), Image.LANCZOS)


def main() -> None:
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "design/icon/ios/AppIcon.appiconset"
    out.mkdir(parents=True, exist_ok=True)
    images, made = [], set()
    for idiom, pt, scale in SLOTS:
        px = round(pt * scale)
        name = f"icon-{px}.png"
        if px not in made:
            render(px).save(out / name, optimize=True)
            made.add(px)
        size = f"{pt:g}x{pt:g}"
        images.append({"filename": name, "idiom": idiom, "scale": f"{scale}x", "size": size})
    contents = {"images": images, "info": {"author": "xcode", "version": 1}}
    (out / "Contents.json").write_text(json.dumps(contents, indent=2) + "\n", encoding="utf-8")
    print(f"{len(made)} PNGs, {len(images)} slots in {out.relative_to(ROOT) if out.is_relative_to(ROOT) else out}")


if __name__ == "__main__":
    main()
