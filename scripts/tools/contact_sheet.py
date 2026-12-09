"""Contact sheet for PR screenshots: rows of labelled images. Needs Pillow and DejaVu fonts (local, not CI).

Usage: contact_sheet.py out.png "Title" "Row label|caption=path;caption=path" ...
Used for the before/after sheets sent with each visual PR (main = before, the branch = after).
"""
import sys
from PIL import Image, ImageDraw, ImageFont

FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
BOLD = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
W = 330  # thumbnail width


def main() -> None:
    out, title, rows = sys.argv[1], sys.argv[2], sys.argv[3:]
    parsed = []
    for r in rows:
        label, cells = r.split("|", 1)
        parsed.append((label, [c.split("=", 1) for c in cells.split(";") if c]))
    thumbs = []
    for label, cells in parsed:
        row = []
        for cap, path in cells:
            try:
                im = Image.open(path).convert("RGB")
                im = im.resize((W, int(im.height * W / im.width)), Image.LANCZOS)
            except FileNotFoundError:
                im = Image.new("RGB", (W, 720), (235, 235, 235))
                ImageDraw.Draw(im).text((20, 340), "(none: new screen)", fill=(90, 90, 90), font=ImageFont.truetype(FONT, 20))
            row.append((cap, im))
        thumbs.append((label, row))
    cols = max(len(r) for _, r in thumbs)
    rowh = [max(im.height for _, im in r) for _, r in thumbs]
    pad, head, caph = 24, 70, 34
    width = pad + cols * (W + pad)
    height = head + sum(h + caph + 40 + pad for h in rowh)
    sheet = Image.new("RGB", (width, height), (255, 255, 255))
    d = ImageDraw.Draw(sheet)
    d.text((pad, 20), title, fill=(20, 20, 20), font=ImageFont.truetype(BOLD, 28))
    y = head
    for (label, row), h in zip(thumbs, rowh):
        d.text((pad, y), label, fill=(20, 20, 20), font=ImageFont.truetype(BOLD, 22))
        y += 34
        for i, (cap, im) in enumerate(row):
            x = pad + i * (W + pad)
            d.text((x, y), cap, fill=(70, 70, 70), font=ImageFont.truetype(FONT, 18))
            sheet.paste(im, (x, y + caph))
            d.rectangle([x - 1, y + caph - 1, x + W, y + caph + im.height], outline=(200, 200, 200))
        y += caph + h + 40 + pad - 34
    sheet.save(out, optimize=True)


if __name__ == "__main__":
    main()
