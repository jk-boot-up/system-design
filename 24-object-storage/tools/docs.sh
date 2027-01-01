#!/usr/bin/env bash
# Rebuild this system's documentation for the given paths (default: the whole system folder):
# extract diagram sources, render changed diagrams to SVG, regenerate HTML pages.
#   tools/docs.sh                     everything in this system folder
#   tools/docs.sh design              only the whole-system design documents
set -euo pipefail
repo="$(cd "$(dirname "$0")/.." && pwd)"
paths=()
for p in "$@"; do paths+=("$(cd "$(dirname "$p")" && pwd)/$(basename "$p")"); done
cd "$repo"
python3 tools/extract_diagrams.py ${paths[@]+"${paths[@]}"}
( cd tools/diagrams && { node -e "require.resolve('markdown-it')" 2>/dev/null || npm install --no-audit --no-fund; } && node render.mjs ${paths[@]+"${paths[@]}"} )
node tools/md2html.mjs ${paths[@]+"${paths[@]}"}
python3 tools/walkthrough/build.py ${paths[@]+"${paths[@]}"}
if command -v node >/dev/null && node -e "require('playwright')" 2>/dev/null; then
  roots=(.); [ ${#paths[@]} -gt 0 ] && roots=("${paths[@]}")
  find "${roots[@]}" -path '*/design/walkthrough/index.html' -not -path '*/node_modules/*' -print0 | xargs -0 -r node tools/walkthrough/check.cjs
fi
