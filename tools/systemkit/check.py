#!/usr/bin/env python3
"""Checks a system folder against tools/systemkit/STANDARD.md and prints only what is wrong.

    python3 tools/systemkit/check.py 14-payment-system [...]
"""
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DESIGN = {"SPEC": 700, "README": 60, "01-high-level-design": 350, "02-data-flow-diagrams": 120, "03-deployment": 150, "04-database-design": 250,
          "05-sequence-diagrams": 150, "06-flow-diagrams": 120, "07-state-diagrams": 80, "08-class-diagrams": 80, "09-api-catalogue": 200,
          "10-event-catalogue": 60, "11-system-module-service-diagrams": 100, "12-security-design": 220, "13-observability-and-slos": 220,
          "14-capacity-and-performance": 450, "15-runbooks": 250, "16-interview-guide": 700}
ORDINAL = re.compile(r"\b(?:\d+(?:st|nd|rd|th)|first|second|third|fourth|fifth|sixth)\s+(?:demo|scenario|animation|example|walkthrough)s?\b|"
                     r"\b(?:demo|scenario|animation|walkthrough)\s+#?\d+\b", re.I)
SKIP = {"node_modules", "build", ".gradle", "target"}


def files(base, *suffixes):
    return [p for p in base.rglob("*") if p.is_file() and p.suffix in suffixes and not SKIP & set(p.relative_to(base).parts)]


def memory(text):
    total = 0
    for n, unit in re.findall(r"mem_limit:\s*[\"']?(\d+)\s*([mMgG])", text):
        total += int(n) * (1024 if unit in "gG" else 1)
    return total


def check(name):
    base, bad = ROOT / name, []
    need = ["README.md", "PREREQUISITES.md", "STATUS.md", "deploy/compose/compose.yaml", "tests/e2e/smoke.sh", "tests/performance/results.md",
            "deploy/k8s/base/kustomization.yaml", "deploy/k8s/overlays/dev/kustomization.yaml", "deploy/k8s/overlays/prod/kustomization.yaml",
            "design/walkthrough/walkthrough.json", "design/walkthrough/index.html", "run.sh"]
    bad += ["missing " + f for f in need if not (base / f).exists()]
    for doc, words in DESIGN.items():
        p = base / "design" / (doc + ".md")
        if not p.exists():
            bad.append("missing design/%s.md" % doc)
        elif len(p.read_text().split()) < words:
            bad.append("design/%s.md is thin: %d words, at least %d" % (doc, len(p.read_text().split()), words))
        elif not p.with_suffix(".html").exists():
            bad.append("design/%s.html is not rendered" % doc)
    adrs = sorted((base / "design/adr").glob("0*.md"))
    if len(adrs) < 6:
        bad.append("%d decision records, at least 6" % len(adrs))
    for p in adrs:
        t = p.read_text()
        for part in ("## Context", "## Options", "## Decision", "## Consequences", "## When to choose differently"):
            if part not in t:
                bad.append("%s has no '%s'" % (p.relative_to(base), part))
    readme = (base / "README.md").read_text() if (base / "README.md").exists() else ""
    for part in ("## Run it", "## What runs on this computer and what does not"):
        if part not in readme:
            bad.append("README.md has no '%s'" % part)
    w = base / "design/walkthrough/walkthrough.json"
    if w.exists():
        d = json.loads(w.read_text())
        steps = sum(len(s["steps"]) for s in d["scenarios"])
        if len(d["scenarios"]) < 6 or steps < 36:
            bad.append("the animation has %d scenarios and %d steps, at least 6 and 36" % (len(d["scenarios"]), steps))
        for s in d["scenarios"]:
            if not any(st.get("state") for st in s["steps"]):
                bad.append("scenario %s never shows state" % s["id"])
            for i, st in enumerate(s["steps"], 1):
                if len(st["say"].split()) > 60:
                    bad.append("scenario %s step %d: narration is over 60 words" % (s["id"], i))
        for i, a in enumerate(d["nodes"]):
            for b in d["nodes"][i + 1:]:
                if abs(a["x"] - b["x"]) < 238 and abs(a["y"] - b["y"]) < 100:
                    bad.append("nodes %s and %s overlap" % (a["id"], b["id"]))
    java = files(base, ".java")
    tests = [p for p in java if "/src/test/" in p.as_posix()]
    count = sum(len(re.findall(r"@(?:Test|ParameterizedTest|RepeatedTest|Property)\b", p.read_text())) for p in tests)
    if count < 30:
        bad.append("%d tests, at least 30" % count)
    if not any('@Tag("containers")' in p.read_text() for p in tests):
        bad.append("no integration test tagged containers")
    comp = base / "deploy/compose/compose.yaml"
    if comp.exists():
        t = comp.read_text()
        if not memory(t):
            bad.append("compose.yaml sets no mem_limit")
        if re.search(r"image:.*:latest\b", t):
            bad.append("compose.yaml uses a latest tag")
    for o in ("dev", "prod"):
        if (base / "deploy/k8s/overlays" / o).exists():
            r = subprocess.run(["kubectl", "kustomize", str(base / "deploy/k8s/overlays" / o)], capture_output=True, text=True)
            if r.returncode:
                bad.append("overlay %s does not render: %s" % (o, r.stderr.strip()[:200]))
    others = [p.name for p in ROOT.glob("[0-9][0-9]-*") if p.name != name]
    for p in files(base, ".md", ".json", ".java", ".sh", ".yaml", ".yml", ".kts"):
        t = p.read_text(errors="replace")
        m = ORDINAL.search(t)
        if m:
            bad.append("%s numbers a demo: '%s'; name it by what it shows" % (p.relative_to(base), m.group(0)))
        if re.search(r"\b(?:TODO|FIXME|XXX)\b", t):
            bad.append("%s has a TODO" % p.relative_to(base))
        if re.search(r"@[A-Z][A-Z0-9_]+@|\{\{[A-Z0-9_]+\}\}", t):
            bad.append("%s has a placeholder that was never filled" % p.relative_to(base))
        bad += ["%s refers to %s" % (p.relative_to(base), o) for o in others if o in t]
    r = subprocess.run([sys.executable, str(base / "tools/check_links.py")], capture_output=True, text=True)
    if r.returncode:
        bad.append("links: " + (r.stdout + r.stderr).strip()[:600])
    if not list((ROOT / ".github/workflows").glob(name.split("-", 1)[1] + "*.yml")):
        bad.append("no workflow .github/workflows/%s*.yml" % name.split("-", 1)[1])
    return bad, count


worst = 0
for name in [a.rstrip("/") for a in sys.argv[1:]]:
    problems, tests = check(name)
    print("%s: %s" % (name, "OK, %d tests" % tests if not problems else "%d problems\n  %s" % (len(problems), "\n  ".join(problems))))
    worst |= bool(problems)
sys.exit(worst)
