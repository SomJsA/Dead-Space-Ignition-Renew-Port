param(
  [string]$GameRoot = '',
  [string]$UserRoot = '',
  [switch]$UnlockXbla,
  [ValidateSet('4k60', 'balanced')]
  [string]$Profile = '4k60',
  [ValidateRange(0, 8)]
  [int]$QualityScale = 0,
  [ValidateRange(0, 7680)]
  [int]$WindowWidth = 0,
  [ValidateRange(0, 4320)]
  [int]$WindowHeight = 0,
  [switch]$Fullscreen,
  [ValidateRange(-1, 5)]
  [int]$AnisotropicOverride = 5,
  [ValidateSet('none', 'fxaa', 'fxaa_extreme')]
  [string]$SwapPostEffect = 'fxaa_extreme',
  [ValidateRange(0, 1000)]
  [double]$FrameLimit = 0
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$project = Join-Path $repo 'projects\ds_ignition'
$exe = Join-Path $project 'out\build\win-amd64-x64\Release\ds_ignition.exe'
if (-not $GameRoot) { $GameRoot = Join-Path $repo 'game\x360rs_verified\58410A7B' }
if (-not $UserRoot) { $UserRoot = Join-Path $repo 'userdata\pc' }
if (-not (Test-Path -LiteralPath $exe)) { throw "Build not found: $exe" }
if (-not (Test-Path -LiteralPath (Join-Path $GameRoot 'default.xex'))) {
  throw "Game root missing default.xex: $GameRoot"
}
$is4k60 = $Profile -eq '4k60'
if ($QualityScale -eq 0) { $QualityScale = if ($is4k60) { 3 } else { 2 } }
if ($WindowWidth -eq 0) { $WindowWidth = if ($is4k60) { 3840 } else { 1920 } }
if ($WindowHeight -eq 0) { $WindowHeight = if ($is4k60) { 2160 } else { 1080 } }
$fullscreenValue = if ($Fullscreen) { 'true' } else { 'false' }
$arguments = @(
  "--title.game_root=$GameRoot",
  "--hid.mnk_mode=true",
  "--app.user_root=$UserRoot",
  "--ui.fullscreen=$fullscreenValue",
  "--ui.window_width=$WindowWidth",
  "--ui.window_height=$WindowHeight",
  '--ui.aspect_ratio=16:9',
  "--gpu.resolution_scale_x=$QualityScale",
  "--gpu.resolution_scale_y=$QualityScale",
  "--gpu.anisotropic_override=$AnisotropicOverride",
  "--gpu.xenos.swap_post_effect=$SwapPostEffect"
)
if ($FrameLimit -gt 0) { $arguments += "--gpu.frame_limit=$FrameLimit" }
$unlockMarker = Join-Path $UserRoot 'marketplace\58410A7B.license'
if ($UnlockXbla -or (Test-Path -LiteralPath $unlockMarker)) {
  $arguments += '--kernel.license_mask=1'
}
& $exe @arguments
exit $LASTEXITCODE


