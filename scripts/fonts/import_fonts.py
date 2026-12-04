#!/usr/bin/env python3
"""Imports the platform's bundled OFL fonts into the Android app.

The platform ships its five faces as WOFF2 under app/fonts (see that folder's README). Android
resources need TrueType, so this converts each file back to TTF unchanged (no subsetting, every
name and licence record kept) and copies the OFL licence texts beside them.

Needs fontTools with brotli: `pip install fonttools brotli`. Run by a person or CI with network
access; the build itself never downloads fonts (docs/PROMPT.md 13.1).

Usage: python3 scripts/fonts/import_fonts.py <platform-checkout>
Then set StarFonts in androidApp/.../ui/theme/StarTheme.kt to the R.font resources.
"""
import pathlib
import shutil
import sys

from fontTools.ttLib import TTFont

ROOT = pathlib.Path(__file__).resolve().parents[2]
FONT_DIR = ROOT / "androidApp" / "src" / "main" / "res" / "font"
LICENCE_DIR = ROOT / "androidApp" / "src" / "main" / "assets" / "licences"

# platform file -> Android resource name (lower case, underscores only)
FACES = {
    "plus-jakarta-sans.woff2": "plus_jakarta_sans",
    "nunito.woff2": "nunito",
    "noto-sans-arabic.woff2": "noto_sans_arabic",
    "playfair-display.woff2": "playfair_display",
    "cinzel.woff2": "cinzel",
}


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__)
        return 2
    src = pathlib.Path(sys.argv[1]) / "app" / "fonts"
    FONT_DIR.mkdir(parents=True, exist_ok=True)
    LICENCE_DIR.mkdir(parents=True, exist_ok=True)
    for file, name in FACES.items():
        font = TTFont(src / file)
        font.flavor = None  # WOFF2 -> plain TrueType, glyphs and tables unchanged
        font.save(FONT_DIR / f"{name}.ttf")
        print(f"{file} -> res/font/{name}.ttf")
    for licence in src.glob("OFL-*.txt"):
        shutil.copy(licence, LICENCE_DIR / licence.name)
    return 0


if __name__ == "__main__":
    sys.exit(main())
