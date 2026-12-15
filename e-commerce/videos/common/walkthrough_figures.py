"""Draws one step of the system walkthrough (design/walkthrough/walkthrough.json) as a video figure.

The video's pictures come from the same data as the animated walkthrough, so the two can never disagree: the nodes and
their places, the step's active nodes, the packets with their labels, and the badges and failed or healthy nodes.

A video's own figures.py only names its scenario:

    from walkthrough_figures import scenario_figures
    __getattr__ = scenario_figures("checkout")       # scene body "step_4" draws step 4
"""

import json
import math
from pathlib import Path

from videokit.slides.theme import (ACCENT, AMBER, CLIENT, GREEN, LINE, MUTED, PANEL, RED, SANS, SANS_B, TEXT,
                                   font)

DATA = Path(__file__).resolve().parents[2] / "design" / "walkthrough" / "walkthrough.json"

# The walkthrough lays nodes out on a 1610 x 640 canvas; the slide area below the title is 100..1820 x 230..960.
BOX_W, BOX_H = 232, 96
X0, X1, Y0, Y1 = 130, 1480, 80, 560
CX0, CX1, CY0, CY1 = 100 + BOX_W / 2, 1820 - BOX_W / 2, 290 + BOX_H / 2, 930 - BOX_H / 2

PACKET = dict(req=CLIENT, res=GREEN, event=ACCENT, error=RED)
TONE = dict(ok=GREEN, warn=AMBER, bad=RED)


def load():
    return json.loads(DATA.read_text(encoding="utf-8"))


def scenario(sid):
    for s in load()["scenarios"]:
        if s["id"] == sid:
            return s
    raise KeyError(sid)


def _centre(node):
    x = CX0 + (node["x"] - X0) * (CX1 - CX0) / (X1 - X0)
    y = CY0 + (node["y"] - Y0) * (CY1 - CY0) / (Y1 - Y0)
    return x, y


def _clip(cx, cy, tx, ty, pad=6):
    """Where the line from a box's centre towards (tx, ty) leaves the box."""
    dx, dy = tx - cx, ty - cy
    if dx == 0 and dy == 0:
        return cx, cy
    sx = (BOX_W / 2 + pad) / abs(dx) if dx else math.inf
    sy = (BOX_H / 2 + pad) / abs(dy) if dy else math.inf
    s = min(sx, sy)
    return cx + dx * s, cy + dy * s


def _arrow(d, a, b, colour, width):
    (x1, y1), (x2, y2) = a, b
    d.line([(x1, y1), (x2, y2)], fill=colour, width=width)
    ang = math.atan2(y2 - y1, x2 - x1)
    size = 20
    left = (x2 - size * math.cos(ang - 0.45), y2 - size * math.sin(ang - 0.45))
    right = (x2 - size * math.cos(ang + 0.45), y2 - size * math.sin(ang + 0.45))
    d.polygon([(x2, y2), left, right], fill=colour)


def _label(d, x, y, text, colour):
    fnt = font(SANS_B, 22)
    w = fnt.getlength(text) + 28
    d.rounded_rectangle([x - w / 2, y - 19, x + w / 2, y + 19], radius=19, fill=(2, 6, 23), outline=colour, width=2)
    d.text((x, y - 13), text, font=fnt, fill=colour, anchor="ma")


def _free_spot(start, end, text, centres):
    """A point on the arrow where its label covers no box: the middle if free, else the nearest free point."""
    w = font(SANS_B, 22).getlength(text) + 28
    for t in (0.5, 0.4, 0.6, 0.3, 0.7, 0.2, 0.8):
        x, y = start[0] + (end[0] - start[0]) * t, start[1] + (end[1] - start[1]) * t
        if all(abs(x - cx) > (w + BOX_W) / 2 or abs(y - cy) > (38 + BOX_H) / 2 for cx, cy in centres):
            return x, y
    return (start[0] + end[0]) / 2, (start[1] + end[1]) / 2


def draw_step(img, d, sid, number):
    draw_map(img, d, scenario(sid)["steps"][number - 1])


def draw_map(img, d, step):
    """The system map with one step drawn on it: a walkthrough step, or any dict of the same shape
    (active, ok, bad, dim, packets, badges), e.g. one service and its calls in a service video."""
    data = load()
    nodes = {n["id"]: n for n in data["nodes"]}
    active = set(step.get("active", []))
    ok, bad, dim = set(step.get("ok", [])), set(step.get("bad", [])), set(step.get("dim", []))
    centres = {k: _centre(n) for k, n in nodes.items()}

    for e in data["edges"]:                                     # the wiring, faint
        a, b = centres[e["from"]], centres[e["to"]]
        d.line([a, b], fill=(40, 52, 72), width=2)

    # Arrows first, so an arrow that crosses a box passes behind it; labels and badges are drawn last.
    labels = []
    for p in step.get("packets", []):                           # what moves in this step
        colour = PACKET.get(p.get("kind"), CLIENT)
        a, b = centres[p["from"]], centres[p["to"]]
        if abs(a[1] - b[1]) < 1:                                # same row: a bracket above the boxes
            apart = max(1, round(abs(a[0] - b[0]) / ((CX1 - CX0) / 5)))
            top = a[1] - BOX_H / 2 - 6
            peak = top - (46 if apart == 1 else 70)
            d.line([(a[0], top), (a[0], peak), (b[0], peak), (b[0], top - 18)], fill=colour, width=5, joint="curve")
            d.polygon([(b[0], top), (b[0] - 11, top - 20), (b[0] + 11, top - 20)], fill=colour)
            labels.append(((a[0] + b[0]) / 2, peak, p, colour))
        else:
            start, end = _clip(*a, *b), _clip(*b, *a)
            _arrow(d, start, end, colour, 5)
            x, y = _free_spot(start, end, p.get("label") or "", centres.values())
            labels.append((x, y, p, colour))
    for key, n in nodes.items():
        x, y = centres[key]
        colour = RED if key in bad else GREEN if key in ok else ACCENT if key in active else LINE
        lit = key in active or key in ok or key in bad
        faded = key in dim or not lit
        d.rounded_rectangle([x - BOX_W / 2, y - BOX_H / 2, x + BOX_W / 2, y + BOX_H / 2], radius=14,
                            fill=PANEL if lit else (20, 28, 44), outline=colour, width=4 if lit else 2)
        fnt = font(SANS_B, 26)
        while fnt.getlength(n["label"]) > BOX_W - 20 and fnt.size > 16:
            fnt = font(SANS_B, fnt.size - 1)
        sub = font(SANS, 18)
        while sub.getlength(n["tech"]) > BOX_W - 16 and sub.size > 12:
            sub = font(SANS, sub.size - 1)
        d.text((x, y - 30), n["label"], font=fnt, fill=MUTED if faded else TEXT, anchor="ma")
        d.text((x, y + 8), n["tech"], font=sub, fill=(90, 104, 128) if faded else MUTED, anchor="ma")

    for x, y, p, colour in labels:                              # labels on top of every arrow
        if p.get("label"):
            _label(d, x, y, p["label"], colour)

    for badge in step.get("badges", []):                        # state badges sit on the top-right corner
        x, y = centres[badge["node"]]
        _label(d, x + BOX_W / 2 - 40, y - BOX_H / 2 - 26, badge["text"], TONE.get(badge.get("tone"), AMBER))

    legend = [("request", CLIENT), ("answer", GREEN), ("event", ACCENT), ("error", RED)]
    lx = 100
    for name, colour in legend:
        d.rounded_rectangle([lx, 968, lx + 26, 990], radius=5, fill=colour)
        d.text((lx + 36, 966), name, font=font(SANS, 22), fill=MUTED)
        lx += 60 + font(SANS, 22).getlength(name)


def scenario_figures(sid):
    """A module __getattr__ for a video's figures.py: `step_<n>` draws step n of the scenario."""
    def __getattr__(name):
        if name.startswith("step_"):
            n = int(name[5:])
            return lambda img, d, cfg: draw_step(img, d, sid, n)
        raise AttributeError(name)
    return __getattr__


def map_figures(maps):
    """A module __getattr__ for a video's figures.py: scene body "map_<name>" draws maps[name] on the system map."""
    def __getattr__(name):
        if name.startswith("map_"):
            return lambda img, d, cfg: draw_map(img, d, maps[name[4:]])
        raise AttributeError(name)
    return __getattr__
