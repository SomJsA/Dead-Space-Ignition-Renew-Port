param(
  [string]$RuntimeDir = 'C:\Users\somjs\Documents\ChatGPT\_tmp_rexglue_sdk_20261115\out\android-arm64',
  [string]$TitleBuildDir = "$PSScriptRoot\..\projects\ds_ignition\out\build\android-arm64-probe",
  [string]$JniLibDir = "$PSScriptRoot\..\android-app\app\src\main\jniLibs\arm64-v8a"
)

$ErrorActionPreference = 'Stop'

New-Item -ItemType Directory -Force -Path $JniLibDir | Out-Null
Get-ChildItem -LiteralPath $JniLibDir -Filter '*.so' -File -ErrorAction SilentlyContinue |
  Remove-Item -Force

$title = Join-Path $TitleBuildDir 'libmain.so'
if (-not (Test-Path -LiteralPath $title)) {
  throw "Missing Android title shared object: $title"
}
Copy-Item -LiteralPath $title -Destination (Join-Path $JniLibDir 'libmain.so') -Force

$runtime = Get-ChildItem -LiteralPath $RuntimeDir -Filter '*.so' -File
if (-not $runtime) {
  throw "No Android ReXGlue shared libraries found in $RuntimeDir"
}
foreach ($library in $runtime) {
  Copy-Item -LiteralPath $library.FullName -Destination (Join-Path $JniLibDir $library.Name) -Force
}

Write-Host "Staged $((Get-ChildItem -LiteralPath $JniLibDir -Filter '*.so').Count) arm64-v8a libraries to $JniLibDir"
