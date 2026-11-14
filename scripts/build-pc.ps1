param(
  [ValidateSet('Debug','Release','RelWithDebInfo')]
  [string]$Configuration = 'Release'
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$project = Join-Path $repo 'projects\ds_ignition'
$build = Join-Path $project 'out\build\win-amd64-x64'
if (-not $env:REXGLUE_SDK_PREFIX) {
  throw 'Set REXGLUE_SDK_PREFIX to the unpacked ReXGlue win-amd64 SDK directory.'
}
$env:PATH = "C:\Program Files\Microsoft Visual Studio\2022\Community\VC\Tools\Llvm\bin;C:\Program Files\Microsoft Visual Studio\2022\Community\Common7\IDE\CommonExtensions\Microsoft\CMake\Ninja;$env:PATH"
cmake -S $project -B $build -G 'Ninja Multi-Config' -DCMAKE_CXX_COMPILER=clang++ -DCMAKE_CXX_FLAGS='-target x86_64-pc-windows-msvc' -DCMAKE_PREFIX_PATH=$env:REXGLUE_SDK_PREFIX
cmake --build $build --config $Configuration -j 4
