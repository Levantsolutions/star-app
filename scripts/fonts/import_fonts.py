#!/usr/bin/env python3
"""Imports the platform's bundled OFL fonts into the Android app.

The platform ships its faces as WOFF2 under app/fonts (see that folder's README). Android
resources need TrueType, so this converts the three faces the app uses back to TTF unchanged (no subsetting, every
name and licence record kept), checks the result, and copies the OFL licence texts beside them.

It runs only in the "Import fonts" GitHub Actions workflow (.github/workflows/fonts.yml), which
opens a draft PR with the result. Nothing runs on anyone's computer, and the app build itself
never downloads fonts (docs/PROMPT.md 13.1). The app picks the fonts up at run time
(StarTheme.kt, StarFonts); without them it uses the system sans-serif.

Usage: python3 scripts/fonts/import_fonts.py <platform-checkout> <platform-commit>
Needs fontTools with brotli; the workflow installs Ubuntu's python3-fonttools and python3-brotli.
"""
import pathlib
import shutil
import sys

from fontTools.ttLib import TTFont

ROOT = pathlib.Path(__file__).resolve().parents[2]
FONT_DIR = ROOT / "androidApp" / "src" / "main" / "res" / "font"
LICENCE_DIR = ROOT / "androidApp" / "src" / "main" / "assets" / "licences"

# platform file -> (Android resource name, licence file). StarTheme.kt reads these names.
# Only the faces the app uses, all SIL OFL 1.1 with no Reserved Font Name, so a converted copy may keep
# its name (D-043). Playfair Display reserves its name and is not bundled; Cinzel is not used by the app.
FACES = {
    "plus-jakarta-sans.woff2": ("plus_jakarta_sans", "OFL-PlusJakartaSans.txt"),
    "nunito.woff2": ("nunito", "OFL-Nunito.txt"),
    "noto-sans-arabic.woff2": ("noto_sans_arabic", "OFL-NotoSansArabic.txt"),
}


def convert(src: pathlib.Path, dest: pathlib.Path) -> str:
    font = TTFont(src)
    glyphs = len(font.getGlyphOrder())
    font.flavor = None  # WOFF2 -> plain TrueType, glyphs and tables unchanged
    font.save(dest)
    check = TTFont(dest)
    if check.flavor is not None or len(check.getGlyphOrder()) != glyphs:
        raise SystemExit(f"{dest.name}: conversion changed the font")
    axes = [a.axisTag for a in check["fvar"].axes] if "fvar" in check else []
    return f"{glyphs} glyphs, axes {','.join(axes) or 'none'}"


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__)
        return 2
    src = pathlib.Path(sys.argv[1]) / "app" / "fonts"
    FONT_DIR.mkdir(parents=True, exist_ok=True)
    LICENCE_DIR.mkdir(parents=True, exist_ok=True)
    lines = [f"Fonts converted from the platform repository's app/fonts at commit {sys.argv[2]}.",
             "Each WOFF2 file was converted to TrueType unchanged (scripts/fonts/import_fonts.py).", ""]
    for file, (name, licence) in FACES.items():
        text = (src / licence).read_text(encoding="utf-8")
        if "SIL Open Font License, Version 1.1" not in text or "with Reserved Font Name" in text:
            raise SystemExit(f"{licence}: not OFL 1.1 without a Reserved Font Name; stop and ask the owner")
        info = convert(src / file, FONT_DIR / f"{name}.ttf")
        shutil.copy(src / licence, LICENCE_DIR / licence)
        print(f"{file} -> res/font/{name}.ttf ({info}), licence {licence}")
        lines.append(f"{file} -> res/font/{name}.ttf ({info}), licence {licence}")
    (LICENCE_DIR / "FONTS-SOURCE.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
