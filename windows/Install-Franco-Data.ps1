[CmdletBinding()]
param([string] $Package, [string] $DataDirectory)

$ErrorActionPreference = 'Stop'
if (!('FrancoData' -as [type])) { Add-Type -Path (Join-Path $PSScriptRoot 'FrancoData.cs') }
Add-Type -AssemblyName System.IO.Compression.FileSystem

if (!$Package) {
    $parent = Split-Path -Parent $PSScriptRoot
    $Package = Join-Path $parent 'Franco.marker'
    if (!(Test-Path -LiteralPath $Package -PathType Leaf)) {
        $Package = Join-Path $PSScriptRoot 'Franco.marker'
    }
}
$archive = [IO.Path]::GetFullPath($Package)
if (!$DataDirectory) { $DataDirectory = [FrancoData]::DataDirectory() }
$destination = [IO.Path]::GetFullPath($DataDirectory)

function Test-FrancoInstallation([string] $Root) {
    $marker = Join-Path $Root ([FrancoData]::MarkerName)
    return (Test-Path -LiteralPath $marker -PathType Leaf) -and
        (Get-Item -LiteralPath $marker).Length -le 128 -and
        [IO.File]::ReadAllText($marker).Trim() -ceq [FrancoData]::MarkerVersion -and
        (Test-Path -LiteralPath (Join-Path $Root 'x360rs_verified\58410A7B\default.xex') -PathType Leaf)
}

if (Test-FrancoInstallation $destination) {
    Write-Output "Already installed: $destination"
    return
}
if (Test-Path -LiteralPath $destination) { throw "Data directory already exists: $destination" }
if (!(Test-Path -LiteralPath $archive -PathType Leaf)) { throw "Could not find data package: $archive" }

$index = [IO.Compression.ZipFile]::OpenRead($archive)
try {
    $marker = $index.GetEntry([FrancoData]::MarkerName)
    if (!$marker -or $marker.Length -gt 128 -or
        !$index.GetEntry('x360rs_verified/58410A7B/default.xex')) {
        throw 'The Franco data package is incomplete.'
    }
    $reader = [IO.StreamReader]::new($marker.Open())
    try {
        if ($reader.ReadToEnd().Trim() -cne [FrancoData]::MarkerVersion) {
            throw 'The Franco data package has an unsupported version.'
        }
    } finally { $reader.Dispose() }
} finally { $index.Dispose() }

$parent = [IO.Path]::GetDirectoryName($destination)
[void][IO.Directory]::CreateDirectory($parent)
$staging = [IO.Path]::GetFullPath((Join-Path $parent ('.franco-' + [guid]::NewGuid().ToString('N'))))
if ([IO.Path]::GetDirectoryName($staging) -ine $parent) { throw 'Invalid data staging directory.' }
try {
    Write-Output "Extracting Franco.marker to $destination"
    [IO.Compression.ZipFile]::ExtractToDirectory($archive, $staging)
    if (!(Test-FrancoInstallation $staging)) { throw 'Extracted Franco data is incomplete.' }
    try { [IO.Directory]::Move($staging, $destination) }
    catch [IO.IOException] { if (!(Test-FrancoInstallation $destination)) { throw } }
    Write-Output "Data ready: $destination"
} finally {
    if (Test-Path -LiteralPath $staging -PathType Container) {
        Remove-Item -LiteralPath $staging -Recurse -Force
    }
}
