param(
  [string]$GameRoot = '',
  [string]$UserRoot = '',
  [switch]$UnlockXbla,
  [ValidateRange(1, 8)]
  [int]$QualityScale = 2,
  [ValidateRange(-1, 5)]
  [int]$AnisotropicOverride = 5,
  [ValidateSet('none', 'fxaa', 'fxaa_extreme')]
  [string]$SwapPostEffect = 'fxaa'
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$project = Join-Path $repo 'projects\ds_ignition'
$exe = Join-Path $project 'out\build\win-amd64-x64\Release\ds_ignition.exe'
if (-not $GameRoot) { $GameRoot = Join-Path $repo 'game\x360rs_verified\58410A7B' }
if (-not $UserRoot) { $UserRoot = Join-Path $repo 'userdata\pc' }
if (-not (Test-Path -LiteralPath $exe)) { throw "Build not found: $exe" }
$arguments = @(
  "--title.game_root=$GameRoot",
  "--hid.mnk_mode=true",
  "--app.user_root=$UserRoot",
  "--gpu.resolution_scale_x=$QualityScale",
  "--gpu.resolution_scale_y=$QualityScale",
  "--gpu.anisotropic_override=$AnisotropicOverride",
  "--gpu.xenos.swap_post_effect=$SwapPostEffect"
)
$unlockMarker = Join-Path $UserRoot 'marketplace\58410A7B.license'
if ($UnlockXbla -or (Test-Path -LiteralPath $unlockMarker)) {
  $arguments += '--kernel.license_mask=1'
}
& $exe @arguments
exit $LASTEXITCODE


