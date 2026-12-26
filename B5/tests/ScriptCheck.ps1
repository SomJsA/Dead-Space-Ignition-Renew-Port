param([string]$Folder, [string]$Client, [string]$Origin, [ValidateSet('active','off')][string]$Mode)
$ErrorActionPreference = 'Stop'
$base = [IO.Path]::GetFullPath($Folder)
$script = Join-Path $base 'Start-Campaign-Navigation.ps1'
$tokens = $errors = $null
$ast = [System.Management.Automation.Language.Parser]::ParseFile($script, [ref]$tokens, [ref]$errors)
if ($errors.Count) { throw 'Invalid navigation script' }
$functions = @('Set-CampaignScoreEnvironment', 'Clear-CampaignScoreEnvironment')
foreach ($name in $functions) {
    $definition = $ast.Find({ param($item)
        $item -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $item.Name -eq $name
    }, $true)
    if (!$definition) { throw 'Missing campaign support' }
    . ([scriptblock]::Create($definition.Extent.Text))
}
$launch = $ast.Find({ param($item)
    $item -is [System.Management.Automation.Language.TryStatementAst] -and
    $item.Extent.Text.StartsWith("try {") -and $item.Extent.Text.Contains('$scoring = Set-CampaignScoreEnvironment') -and
    $item.Extent.Text.Contains('$process = Start-Process') -and
    $item.Extent.Text.Contains('Clear-CampaignScoreEnvironment') -and $item.Body.Statements.Count -eq 2
}, $true)
if (!$launch) { throw 'Missing scoped child process launch' }
$gameCommand = @{ File = Join-Path $base 'StoreCheck.exe'; WorkingDirectory = $base }
$cache = $base
foreach ($case in @('campaign', 'jump', 'custom-profile', 'tree')) {
    $Node = if ($case -eq 'jump') { '11' } else { $null }
    $ProfileDirectory = if ($case -eq 'custom-profile') { 'other' } else { $null }
    $StoryTree = $case -eq 'tree'
    $expected = $Mode -eq 'active' -and $case -eq 'campaign'
    $testMode = if ($expected) { 'score' } else { 'off' }
    $env:HLEIG_LB_TOKEN = 'inherited'
    $env:HLEIG_LB_DEVICE = 'inherited'
    $env:HLEIG_LB_ORIGIN = 'inherited'
    $env:HLEIG_LB_MODE = 'active'
    . ([scriptblock]::Create($launch.Extent.Text)) $testMode
    $null = $process.Handle
    if (!$process.WaitForExit(18000)) { $process.Kill(); throw 'Timeout' }
    if ($process.ExitCode -ne 0 -or $scoring -ne $expected) { throw "Failed $case code=$($process.ExitCode) actual=$scoring expected=$expected" }
    if ($env:HLEIG_LB_MODE -ne 'off' -or $env:HLEIG_LB_TOKEN -or $env:HLEIG_LB_DEVICE -or $env:HLEIG_LB_ORIGIN) {
        throw 'Credential remained in host process'
    }
}
Write-Output "PASS $Client $Mode campaign, independent jump, custom profile, story selection, host cleanup"
