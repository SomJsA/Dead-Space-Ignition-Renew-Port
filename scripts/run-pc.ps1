param(
  [string]$GameRoot = ''
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$project = Join-Path $repo 'projects\ds_ignition'
$exe = Join-Path $project 'out\build\win-amd64-x64\Release\ds_ignition.exe'
if (-not $GameRoot) { $GameRoot = Join-Path $repo 'game\x360rs_verified\58410A7B' }
if (-not (Test-Path -LiteralPath $exe)) { throw "Build not found: $exe" }
& $exe "--title.game_root=$GameRoot" "--hid.mnk_mode=true"
exit $LASTEXITCODE


