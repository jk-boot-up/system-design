"""Upload sheets and thumbnails for every built video, and the index of the whole set.

    sheets.py            writes videos/<dir>/docs/youtube.md and docs/thumbnail.png for each built video,
                         and videos/README.md (the index, in upload order)

Nothing is uploaded: a sheet is the text a person pastes into YouTube Studio, with the rules of
design/VIDEO-PLAN.md section 5 already checked. Chapters come from the built video's timeline.json, so they match
the picture.
"""

import importlib.util
import json
import re
import subprocess
import sys
from pathlib import Path

from PIL import Image

VIDEOS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(VIDEOS))
import catalog  # noqa: E402


def load_scenes(vdir):
    spec = importlib.util.spec_from_file_location("scenes_" + vdir.name.replace("-", "_"), vdir / "video" / "scenes.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod.SCENES


def mmss(seconds):
    s = int(round(seconds))
    return "%d:%02d:%02d" % (s // 3600, s % 3600 // 60, s % 60) if s >= 3600 else "%02d:%02d" % (s // 60, s % 60)


def chapters(scenes, durations):
    """One chapter per scene title; steps that share a heading are kept apart by their own titles."""
    out, t = [], 0.0
    for sc in scenes:
        title = "Introduction" if sc["key"].endswith("poster") else sc["title"]
        out.append((t, title))
        t += durations[sc["key"]]
    return out


def clean(text):
    return re.sub(r"https?://|[<>]", "", text)


def sheet(v, vdir, total):
    durations = json.loads((vdir / "video" / "build" / "timeline.json").read_text())
    scenes = load_scenes(vdir)
    chs = chapters(scenes, durations)
    length = sum(durations.values())
    desc = clean(v["description"])
    tags = v["tags"] + [t for t in catalog.COMMON_TAGS if t.lower() not in (x.lower() for x in v["tags"])]
    playlist = catalog.PLAYLISTS[v["playlist"]]
    stem = vdir.name + "-explained"
    lines = [
        "# YouTube sheet: %s" % v["title"], "",
        "Prepared text for YouTube Studio. **Nothing is uploaded until the author has watched the video and asks for "
        "it.**", "",
        "## Title", "", v["title"], "",
        "## Description", "", desc, "",
        "The full course, every part in one video: %s." % catalog.COURSE, "",
        "Source code, diagrams and the animated walkthrough: %s" % catalog.REPO, "",
        "Chapters:", "", "```", *["%s %s" % (mmss(t), title) for t, title in chs], "```", "",
        "## Tags", "", ", ".join(tags), "",
        "## Playlist", "", "%s, position %d of %d." % (playlist, v["position"],
                                                       sum(1 for x in catalog.VIDEOS if x["playlist"] == v["playlist"])),
        "",
        "## Files", "",
        "| What | File |", "| --- | --- |",
        "| Video (%s) | `video/%s.mp4` |" % (mmss(length), stem),
        "| Captions | `video/%s.srt` |" % stem,
        "| Thumbnail | `docs/thumbnail.png` (1280×720) |", "",
        "## Settings", "",
        "Unlisted first, Public after the quality check; not made for kids; no paid promotion; altered content: No; "
        "category Science & Technology; language English; captions from the `.srt`. Never announce a next video.", "",
        "## Checks", "",
        "- [%s] title at most 100 characters (%d)" % ("x" if len(v["title"]) <= 100 else " ", len(v["title"])),
        "- [%s] description has no URL scheme and no angle brackets" % (
            "x" if not re.search(r"https?://|[<>]", v["description"]) else " "),
        "- [%s] description at most 5,000 characters (%d)" % ("x" if len(desc) <= 5000 else " ", len(desc)),
        "- [%s] tags at most 500 characters (%d)" % ("x" if len(",".join(tags)) <= 500 else " ", len(",".join(tags))),
        "- [%s] chapters start at 00:00, at least three (%d)" % ("x" if chs[0][0] == 0 and len(chs) >= 3 else " ",
                                                                  len(chs)),
        "- [%s] length 5 to 12 minutes (%s)" % ("x" if 300 <= length <= 720 else " ", mmss(length)),
        "- [ ] watched by the author: sound, captions against slides, thumbnail", "",
    ]
    docs = vdir / "docs"
    docs.mkdir(exist_ok=True)
    (docs / "youtube.md").write_text("\n".join(lines), encoding="utf-8")
    Image.open(vdir / "video" / "build" / "01-poster.png").convert("RGB").resize((1280, 720), Image.LANCZOS) \
        .save(docs / "thumbnail.png", optimize=True)
    return length, all(ln.startswith("- [x]") for ln in lines if ln.startswith("- [") and "watched" not in ln)


def main():
    rows, total = [], 0.0
    for v in catalog.VIDEOS:
        vdir = VIDEOS / v["dir"]
        built = (vdir / "video" / "build" / "timeline.json").exists() and \
            (vdir / "video" / (v["dir"] + "-explained.mp4")).exists()
        if built:
            length, ok = sheet(v, vdir, total)
            total += length
            state = "built, checks %s" % ("pass" if ok else "FAIL")
        else:
            length, state = None, "script only" if (vdir / "video" / "scenes.py").exists() else "planned"
        title = "[%s](%s/docs/youtube.md)" % (v["title"], v["dir"]) if (vdir / "docs" / "youtube.md").exists() else v["title"]
        rows.append("| %s %d | %s | %s | %s |" % (
            v["playlist"], v["position"], title, mmss(length) if length else "—", state))
    index = ["# E-commerce videos", "",
             "Generated by `common/sheets.py` from `catalog.py`, in upload order ([video plan](../design/VIDEO-PLAN.md)). "
             "Files are prepared only: nothing is uploaded, scheduled or published.", "",
             "| # | Video and its upload sheet | Length | State |", "| --- | --- | --- | --- |", *rows, "",
             "Built so far: %s in total." % mmss(total), ""]
    (VIDEOS / "README.md").write_text("\n".join(index), encoding="utf-8")
    print("\n".join(rows))


if __name__ == "__main__":
    main()
