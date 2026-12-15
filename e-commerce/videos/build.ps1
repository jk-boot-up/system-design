# Builds one video with the shared videokit (security repo) on Windows.
#   videos\build.ps1 00-overview [all|slides|narrate|video|subtitles]
param([Parameter(Mandatory)][string]$Video, [string]$Stage = 'all')
$ff = (Get-ChildItem "$env:LOCALAPPDATA\Microsoft\WinGet\Packages" -Recurse -Filter ffmpeg.exe | Select-Object -First 1).DirectoryName
$env:PATH = "$ff;$env:PATH"
$env:VIDEOKIT_HOME = "$env:USERPROFILE\.cache\videokit"
$env:PYTHONPATH = 'C:\Users\jkraj\codebase\jk-boot-up\security\main\security\tools\videokit'
$env:PYTHONUTF8 = '1'
$py = "$env:VIDEOKIT_HOME\venv\Scripts\python.exe"
$env:ESPEAK_LIB = & $py -c "import espeakng_loader as e; print(e.get_library_path())"
$env:ESPEAK_DATA_PATH = & $py -c "import espeakng_loader as e; print(e.get_data_path())"
& $py -m videokit $Stage (Join-Path $PSScriptRoot $Video)
