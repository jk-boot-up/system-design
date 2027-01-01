#!/usr/bin/env python3
"""Builds the website's front page, index.html, from the README and the animated walkthrough of every system and service.

    python3 tools/sitekit/site.py            write index.html
    python3 tools/sitekit/site.py check      only say whether index.html is up to date, and whether something is missing
"""
import html
import json
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
GITHUB = "https://github.com/jk-boot-up/system-design"
e = html.escape


def about(path):
    """The title of a README and the first sentences below it."""
    text = (ROOT / path / "README.md").read_text(encoding="utf-8")
    title = text.splitlines()[0].lstrip("# ").strip()
    first = next(p for p in text.split("\n\n")[1:] if p.strip())
    first = re.sub(r"\[([^\]]+)\]\([^)]*\)", r"\1", re.sub(r"\*\*|`", "", " ".join(first.split())))
    sentences, said = re.split(r"(?<=[.!?\"])\s+(?=[A-Z\"])", first), ""
    while sentences and len(said) < 60:
        said = (said + " " + sentences.pop(0)).strip()
    return title, said


def card(path, level):
    title, said = about(path)
    walk = path + "/design/walkthrough/index.html"
    scene, links, watch = "", [], (ROOT / walk).exists()
    if watch:
        story = json.loads((ROOT / path / "design/walkthrough/walkthrough.json").read_text(encoding="utf-8"))
        scene = '<p class="scene">%s</p>' % e(story["subtitle"])
        links.append('<a class="go" href="%s" aria-label="Watch %s">▶ Watch</a>' % (walk, e(title)))
    for page, name in ((path + "/design/SPEC.html", "Specification"), (path + "/design/README.html", "Design")):
        if (ROOT / page).exists():
            links.append('<a href="%s" aria-label="%s of %s">%s</a>' % (page, name, e(title), name))
    links.append('<a href="%s/tree/main/%s" aria-label="Code of %s">Code</a>' % (GITHUB, path, e(title)))
    return '<article class="card"><%s>%s</%s><p>%s</p>%s<div class="links">%s</div></article>' % (
        level, e(title), level, e(said), scene, "".join(links)), watch


def committed(pattern):
    """Files known to Git. A system that is still being built lies in the folder too, and must not go online."""
    out = subprocess.run(["git", "-C", str(ROOT), "ls-files", "--", ":(glob)" + pattern], capture_output=True, text=True, check=True).stdout
    return sorted(ROOT / line for line in out.splitlines())


def systems():
    """Every committed folder with a design of its own is a system."""
    return sorted(p.parent.parent.name for p in committed("*/design/README.md"))


def services(system):
    """The services in the table of a system's README, where each has its own walkthrough."""
    text = (ROOT / system / "README.md").read_text(encoding="utf-8")
    listed = list(dict.fromkeys(re.findall(r"\]\(((?:services|web)/[a-z0-9-]+)/README\.md\)", text)))
    paths = [system + "/" + p for p in listed]
    return paths if any((ROOT / p / "design/walkthrough/index.html").exists() for p in paths) else []


def build():
    cards, chips, watch, count = [], [('systems', 'Systems')], 0, 0

    def section(anchor, title, paths):
        nonlocal watch
        cards.append('<section class="cat" id="%s"><h2>%s</h2><div class="cards">' % (anchor, e(title)))
        for path in paths:
            text, animated = card(path, "h3")
            cards.append(text)
            watch += animated
        cards.append("</div></section>")

    names = systems()
    section("systems", "Systems", names)
    inside = 0
    for system in names:
        parts = services(system)
        if parts:
            title = "Inside the " + about(system)[0]
            section(system + "-services", title, parts)
            chips.append((system + "-services", title))
            inside += len(parts)
    page = (pathlib.Path(__file__).parent / "template.html").read_text(encoding="utf-8")
    for key, value in {"__COUNT__": str(len(names)), "__WATCH__": str(watch), "__GITHUB__": GITHUB, "__CARDS__": "\n".join(cards),
                       "__CHIPS__": "".join('<a href="#%s">%s</a>' % (a, e(t)) for a, t in chips)}.items():
        page = page.replace(key, value)
    return page, len(names), inside, watch


def main():
    page, count, inside, watch = build()
    problems = ["no walkthrough: " + s for s in systems() if not (ROOT / s / "design/walkthrough/index.html").exists()]
    problems += ["a walkthrough is not on the page: " + str(p.relative_to(ROOT)) for p in committed("**/design/walkthrough/index.html")
                 if 'href="%s"' % p.relative_to(ROOT).as_posix() not in page]
    problems += ["a link of the front page leads nowhere: " + h for h in sorted(set(re.findall(r'href="([^"#:]+)"', page))) if not (ROOT / h).exists()]
    out = ROOT / "index.html"
    if sys.argv[1:] == ["check"]:
        if not out.exists() or out.read_text(encoding="utf-8") != page:
            problems.append("index.html is old: run python3 tools/sitekit/site.py")
    else:
        out.write_text(page, encoding="utf-8")
    print("\n".join(problems) or "%d systems and %d services, %d walkthroughs, all listed" % (count, inside, watch))
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
