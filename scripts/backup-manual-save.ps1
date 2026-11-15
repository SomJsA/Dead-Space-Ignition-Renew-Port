param(
  [string]$SaveRoot = 'userdata\manual_play_20261115',
  [string]$BackupRoot = 'backups',
  [string]$Label = 'manual_play',
  [int]$ProcessId = 0
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$source = [System.IO.Path]::GetFullPath((Join-Path $repo $SaveRoot))
$destinationRoot = [System.IO.Path]::GetFullPath((Join-Path $repo $BackupRoot))

if ($ProcessId -gt 0) {
  $process = Get-Process -Id $ProcessId -ErrorAction SilentlyContinue
  if ($process) {
    throw "Process $ProcessId is still running; stop the game before taking a save snapshot."
  }
}
if (-not (Test-Path -LiteralPath $source)) {
  throw "Save root does not exist: $source"
}

$stamp = Get-Date -Format 'yyyyMMdd_HHmmss'
$destination = Join-Path $destinationRoot "${Label}_${stamp}"
New-Item -ItemType Directory -Force -Path $destination | Out-Null
Get-ChildItem -LiteralPath $source -Force | ForEach-Object {
  Copy-Item -LiteralPath $_.FullName -Destination $destination -Recurse -Force
}

$files = @(Get-ChildItem -LiteralPath $destination -Recurse -File -ErrorAction SilentlyContinue)
[pscustomobject]@{
  Source = $source
  Backup = $destination
  Files = $files.Count
  Bytes = ($files | Measure-Object -Property Length -Sum).Sum
} | ConvertTo-Json -Compress
