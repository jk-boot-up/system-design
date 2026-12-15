"""Contact sheet of a video's slides: sheet.py <video-dir> -> <video-dir>/video/build/sheet-<n>.png (12 per sheet)."""
import sys
from pathlib import Path
from PIL import Image, ImageDraw
build = Path(sys.argv[1]) / "video" / "build"
pngs = sorted(p for p in build.glob("*.png") if not p.name.startswith("sheet"))
tw, th, cols = 960, 540, 3
for n in range(0, len(pngs), 12):
    part = pngs[n:n + 12]
    rows = (len(part) + cols - 1) // cols
    sheet = Image.new("RGB", (tw * cols, th * rows), (0, 0, 0))
    for i, p in enumerate(part):
        im = Image.open(p).convert("RGB").resize((tw - 8, th - 8))
        sheet.paste(im, ((i % cols) * tw + 4, (i // cols) * th + 4))
        ImageDraw.Draw(sheet).text(((i % cols) * tw + 12, (i // cols) * th + 10), p.stem, fill=(255, 255, 0))
    sheet.save(build / ("sheet-%d.png" % (n // 12 + 1)))
print(len(pngs), "slides")
