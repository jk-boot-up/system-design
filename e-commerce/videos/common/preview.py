"""Renders walkthrough step figures to PNGs for a quick look: preview.py <scenario> <out-dir>."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent))
from videokit.slides import draw
from walkthrough_figures import draw_step, scenario

sid, out = sys.argv[1], Path(sys.argv[2])
out.mkdir(parents=True, exist_ok=True)
for i, st in enumerate(scenario(sid)["steps"], 1):
    img, d = draw.base_slide()
    draw.title(d, "Step %d" % i)
    draw_step(img, d, sid, i)
    img.save(out / ("%s-%d.png" % (sid, i)))
print("ok")
