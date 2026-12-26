param(
    [Parameter(Mandatory = $true)] [string] $Output,
    [switch] $Online
)

$ErrorActionPreference = 'Stop'
$compiler = Join-Path $env:WINDIR 'Microsoft.NET/Framework64/v4.0.30319/csc.exe'
$target = [IO.Path]::GetFullPath($Output)
[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($target)) | Out-Null
$options = @('/nologo', '/target:winexe', '/optimize+', '/codepage:65001',
    '/reference:System.Windows.Forms.dll', '/reference:System.Drawing.dll',
    '/reference:System.Web.Extensions.dll', '/reference:System.Security.dll', "/out:$target")
$options += '/define:HLEIG_REMOTE_LEADERBOARD'
$options += "/win32icon:$PSScriptRoot/port-app-icon.ico"
$sources = @('PrivateBetaLayout.cs', 'PreviewLauncher.cs', 'FrancoData.cs', 'LeaderboardLauncher.cs', 'RoomLobbyClient.cs', 'RoomPeerProcess.cs',
    'RoomLobby.cs', 'LanRoomOptions.cs', 'LanDiscovery.cs') |
    ForEach-Object { Join-Path $PSScriptRoot $_ }
& $compiler @options @sources
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
$target
