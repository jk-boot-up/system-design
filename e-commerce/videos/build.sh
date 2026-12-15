#!/usr/bin/env bash
# Builds one video with the shared videokit (security repo) on Windows, from Git Bash.
#   videos/build.sh <video-dir> [all|slides|narrate|video|subtitles]
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
export VIDEOKIT_HOME="$USERPROFILE/.cache/videokit"
py="$VIDEOKIT_HOME/venv/Scripts/python.exe"
ff="$(dirname "$(find "$LOCALAPPDATA/Microsoft/WinGet/Packages" -name ffmpeg.exe | head -1)")"
export PATH="$ff:$PATH"
export PYTHONPATH="C:/Users/jkraj/codebase/jk-boot-up/security/main/security/tools/videokit" PYTHONUTF8=1
export ESPEAK_LIB="$("$py" -c 'import espeakng_loader as e; print(e.get_library_path())')"
export ESPEAK_DATA_PATH="$("$py" -c 'import espeakng_loader as e; print(e.get_data_path())')"
exec "$py" -m videokit "${2:-all}" "$here/$1"
