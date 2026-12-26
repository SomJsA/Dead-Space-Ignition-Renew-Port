[CmdletBinding()]
param(
    [ValidateSet('Godot', 'Xbox')][string]$Client = 'Godot',
    [string]$ProfileDirectory = '',
    [switch]$LaunchUI,
    [switch]$EnableAssistant,
    [switch]$StoryTree,
    [ValidatePattern('^[0-9A-Za-z]+$')][string]$SelectNode,
    [ValidateSet('auto','zh-CN','en')][string]$InterfaceLanguage = 'auto',
    [ValidatePattern('^[a-zA-Z0-9_-]{1,64}$')][string]$ResumeEvent,
    [long]$JumpStartedUtcTicks,
    [switch]$PrepareOnly
)

$ErrorActionPreference = 'Stop'
$storyJumpLimitMs = 20000
$base = $PSScriptRoot
$Client = 'Xbox'
if (!('FrancoData' -as [type])) { Add-Type -Path (Join-Path $base 'FrancoData.cs') }
if (!$PSBoundParameters.ContainsKey('Client') -and ![IO.File]::Exists((Join-Path $base 'Godot.exe'))) {
    $Client = 'Xbox'
}
# UI language and story subtitles are separate launcher settings. This script never writes either.
$navChinese = [Globalization.CultureInfo]::CurrentUICulture.TwoLetterISOLanguageName -eq 'zh'
if ($InterfaceLanguage -eq 'auto') {
    try {
        $settingsFile = Join-Path $base 'launcher-settings.txt'
        $navEditionRoot = [FrancoData]::EditionDirectory(($Client -eq 'Godot'))
        $saved = Join-Path $navEditionRoot 'launcher-settings.txt'
        if ([IO.File]::Exists($saved)) { $settingsFile = $saved }
        if ([IO.File]::Exists($settingsFile)) {
            $fields = [IO.File]::ReadAllLines($settingsFile)
            if ($fields.Length -eq 3 -and $fields[0] -in 'zh-CN','en') {
                $navChinese = $fields[0] -eq 'zh-CN'
            }
        }
    } catch [IO.IOException] {
    } catch [UnauthorizedAccessException] {
    }
} else {
    $navChinese = $InterfaceLanguage -eq 'zh-CN'
}
$navText = @{
    StoryTree = @('Story Tree','剧情树')
    JumpPrompt = @('Jump to {0}?','跳转到{0}？')
    Cancel = @('Cancel','取消')
    Confirm = @('Confirm Jump','确认跳转')
    Drag = @('Drag to pan · Scroll to zoom · Select a card','拖动平移 · 滚轮缩放 · 选择卡片','Drag to pan · Scroll to zoom')
    Selection = @('Current Selection','当前选择')
    Version = @('Client Version','前端版本')
    GodotName = @('Godot Frontend','Godot 前端')
    XboxName = @('Xbox Recompiled','Xbox 重编译版')
    Enable = @('Enable Assistant','启用助手')
    Hint = @('Press F7 in game to open or hide the assistant.','游戏中按 F7 展开或收起助手。')
    Play = @('Play','开始游戏')
    Assistant = @('Assistant','助手')
    HotKey = @('F7 Open Assistant','F7 展开助手')
    Hide = @('Hide','收起')
    HideKey = @('F7 Hide Assistant','F7 收起助手')
    Skip = @('Skip Minigame','跳过当前小游戏')
    SkipHint = @('Available in active single-player minigames. Shortcut: F8.','仅单人小游戏进行中可用。快捷键 F8。','Press F8 during a single-player minigame.')
    TreeButton = @('Open Story Tree','打开剧情树')
    Pause = @('Pause Game','暂停游戏')
    Resume = @('Resume Game','继续游戏')
    PauseHint = @('Use the original game pause menu.','使用游戏原生暂停菜单。')
    Back = @('‹ Back','‹ 返回')
    BackHint = @('Back to Assistant','返回助手')
    OpenFailed = @('Could not open checkpoint. Choose a checkpoint to retry.','无法打开节点，请重新选择。','Could not open this checkpoint. Try again.')
    TimedOut = @('Jump timed out. Choose a checkpoint to retry.','跳转超时，请重新选择节点。','Jump timed out. Choose a checkpoint again.')
    Closing = @('The game is still closing. Try again shortly.','游戏正在关闭，请稍后再试。')
    Unavailable = @('The current session is unavailable for a jump.','当前会话无法跳转。')
    SelectCard = @('Select a story card to jump to.','请先选择剧情卡片。')
    SeeFirst = @('Watch this cutscene or reach this story choice or minigame before jumping to it.','请先在战役中看完影片、看到分支选项或进入小游戏。')
    Template = @('The story checkpoint template is invalid.','剧情节点模板无效。')
    Budget = @('The story jump timed out while preparing the checkpoint.','准备剧情节点时跳转超时。')
    Independent = @('Story jumps require a separate save.','剧情跳转需要独立存档。')
    Busy = @('This save is in use. Close the active game first.','此存档正在使用，请先关闭当前游戏。')
    UnknownNode = @('Unknown story checkpoint {0}.','找不到剧情节点 {0}。')
    NoData = @('Could not find the installed game data.','找不到游戏数据。请确认已将 Franco.marker 解包到同级 Franco 文件夹。','Game data not found. Check the extracted Franco folder next to the program folder.')
    DataRoot = @('Extract Franco.marker once into a sibling Franco folder, or set HLEIG_DATA_ROOT.','请将 Franco.marker 解包到同级 Franco 文件夹，或设置 HLEIG_DATA_ROOT。')
}
foreach ($key in @($navText.Keys)) {
    $values = $navText[$key]
    $navText[$key] = if ($navChinese) { $values[1] } elseif ($values.Length -eq 3) { $values[2] } else { $values[0] }
}
$savePath = 'B13EBABEBABEBABE\58410A7B\00000001\SaveGame\vt3_save.bin'
$headerPath = 'B13EBABEBABEBABE\58410A7B\Headers\00000001\SaveGame.header'
$nodes = Get-Content -LiteralPath (Join-Path $base 'campaign-tree.json') -Raw | ConvertFrom-Json
$byId = @{}
foreach ($node in $nodes) { $byId.Add($node.node, $node) }
function Read-Word([byte[]]$Bytes, [int]$Offset) {
    return [uint32](([long]$Bytes[$Offset] -shl 24) -bor ([long]$Bytes[$Offset + 1] -shl 16) -bor
        ([long]$Bytes[$Offset + 2] -shl 8) -bor [long]$Bytes[$Offset + 3])
}

function Write-Word([byte[]]$Bytes, [int]$Offset, [uint32]$Value) {
    for ($i = 0; $i -lt 4; $i++) {
        $Bytes[$Offset + $i] = ($Value -shr (24 - 8 * $i)) -band 255
    }
}

function Get-SaveChecksum([byte[]]$Bytes) {
    [long]$sum = 0
    for ($i = 4; $i -lt 516; $i += 4) { $sum += Read-Word $Bytes $i }
    return [uint32]($sum -band 4294967295L)
}

function Find-Route([string]$From, [string]$To) {
    if ($From -eq $To) { return $From }
    foreach ($next in $byId[$From].next) {
        $tail = @(Find-Route $next $To)
        if ($tail.Count) { return @($From) + $tail }
    }
}

function Get-StoryHistoryDirectory([string]$ForClient) {
    $root = $ProfileDirectory
    if (!$root) {
        $root = [FrancoData]::CampaignDirectory($base, $false)
    }
    return Join-Path ([IO.Path]::GetFullPath($root)) '.hleig-story-history'
}

function Read-StoryHistory([string]$Directory) {
    if (!$Directory -or ![IO.Directory]::Exists($Directory)) { return }
    foreach ($file in [IO.Directory]::EnumerateFiles($Directory, '*.seen')) {
        $key = [IO.Path]::GetFileNameWithoutExtension($file)
        if ($key -cnotmatch '^[a-z0-9][a-z0-9_-]{0,63}$') { continue }
        try {
            if ([IO.File]::ReadAllText($file) -ceq $key) { $key }
        } catch [IO.IOException] {
            continue
        }
    }
}

function Assert-StoryJumpViewed([hashtable]$Target, [string]$Directory) {
    if (!$Target.Node -or !$byId.ContainsKey($Target.Node) -or !$Target.Event) {
        throw $navText.SelectCard
    }
    $key = ([string]$Target.Event).ToLowerInvariant()
    $node = $byId[$Target.Node]
    $events = @($node.events | ForEach-Object { [IO.Path]::GetFileNameWithoutExtension($_).ToLowerInvariant() })
    if ($node.next.Count -gt 1) { $events += 'choice-' + ([string]$node.node).ToLowerInvariant() }
    if ($key -notin $events -or $key -notin @(Read-StoryHistory $Directory)) {
        throw $navText.SeeFirst
    }
}

# The guest stores RIG progression at 0x1d4. These values match the
# original autosaves at the entry to each chapter on every campaign branch.
$checkpointRigProgress = @{
    '11' = 0; '12' = 0; '13' = 0; '14a' = 0; '14b' = 0; '15' = 0
    '2A1' = 1; '2A2' = 1; '2A3' = 1; '2A4' = 1; '2A5' = 1
    '2B1' = 1; '2B2' = 1; '2B3A' = 1; '2B3B' = 1; '2B4' = 1
    '3A1' = 3; '3A3B' = 3; '3A3c' = 3; '3A2' = 3; '3A3' = 3
    '3B1' = 3; '3B2' = 3; '3B3' = 3; '3B4' = 3
    '3C1' = 3; '3C2' = 3; '3C3' = 3; '3C4' = 3
    '3D1' = 3; '3D2' = 3; '3D4B' = 3; '3D4C' = 3; '3D3' = 3
    '41' = 7; '41B' = 7; '41C' = 7; '41D' = 7; '42' = 7
}

function New-CampaignCheckpoint([string]$Node, [string]$TargetClient) {
    if (!$byId.ContainsKey($Node)) { throw ($navText.UnknownNode -f $Node) }
    $routes = [Collections.Generic.SortedSet[uint32]]::new()
    foreach ($id in (Find-Route '11' $Node)) {
        [void]$routes.Add([Convert]::ToUInt32($byId[$id].key, 16))
    }
    $seed = Join-Path $base 'story-seed'
    $save = [IO.File]::ReadAllBytes((Join-Path $seed 'vt3_save.bin'))
    $header = [IO.File]::ReadAllBytes((Join-Path $seed 'SaveGame.header'))
    if ($save.Length -ne 2048 -or $header.Length -ne 328 -or
        (Read-Word $save 4) -ne 19 -or (Read-Word $save 12) -ne 500 -or
        (Read-Word $save 0) -ne (Get-SaveChecksum $save) -or
        (Read-Word $header 0) -ne 1 -or (Read-Word $header 4) -ne 1) {
        throw $navText.Template
    }
    [Array]::Clear($save, 0x1c, 0x1a0 - 0x1c)
    $offset = 0x1c
    foreach ($key in $routes) {
        Write-Word $save $offset $key
        $offset += 4
    }
    # Terminal saves reopen at the beginning. Resume the race just before the final film.
    $resumeNode = if ($Node -eq '42') { '41D' } else { $Node }
    Write-Word $save 0x1ec ([Convert]::ToUInt32($byId[$resumeNode].key, 16))
    Write-Word $save 0x1d4 $checkpointRigProgress[$resumeNode]
    Write-Word $save 0 (Get-SaveChecksum $save)

    $edition = [FrancoData]::EditionDirectory($TargetClient -eq 'Godot')
    $folder = Join-Path $edition "Story-Sessions\$TargetClient-$Node-$([guid]::NewGuid().ToString('N'))"
    foreach ($file in @($savePath, $headerPath)) {
        [void][IO.Directory]::CreateDirectory((Split-Path -Parent (Join-Path $folder $file)))
    }
    [IO.File]::WriteAllBytes((Join-Path $folder $headerPath), $header)
    [IO.File]::WriteAllBytes((Join-Path $folder $savePath), $save)
    return $folder
}

function Add-StoryCanvas([Windows.Forms.Control]$Container, [hashtable]$Selection,
    [Windows.Forms.Form]$Dialog, [switch]$SingleClient) {
    $document = Get-Content -LiteralPath (Join-Path $base 'campaign-canvas.json') -Raw | ConvertFrom-Json
    $ink = [Drawing.Color]::FromArgb(233, 241, 249)
    $background = [Drawing.Color]::FromArgb(15, 30, 38)
    $layout = [Windows.Forms.TableLayoutPanel]::new()
    $layout.Padding = [Windows.Forms.Padding]::new(10, 6, 10, 6)
    $layout.Font = [Drawing.Font]::new('Segoe UI', 13, [Drawing.FontStyle]::Regular, [Drawing.GraphicsUnit]::Pixel)
    $layout.BackColor = $background
    $layout.ForeColor = $ink
    $layout.Dock = 'Fill'
    $layout.ColumnCount = 1
    $layout.RowCount = 3
    [void]$layout.RowStyles.Add([Windows.Forms.RowStyle]::new('Absolute', 72))
    [void]$layout.RowStyles.Add([Windows.Forms.RowStyle]::new('Percent', 100))
    [void]$layout.RowStyles.Add([Windows.Forms.RowStyle]::new('Absolute', 46))
    $Container.Controls.Add($layout)

    $canvas = [Hleig.Navigation.CampaignCanvas]::new()
    $canvas.Dock = 'Fill'
    foreach ($kind in @('chase', 'virus', 'hardware')) {
        $canvas.LoadPuzzleIcon($kind, (Join-Path $base "campaign-icons\$kind.png"))
    }
    $canvas.SetDocument($document.width, $document.height, $document.card.width,
        $document.card.height, $document.card.gap)
    foreach ($chapter in $document.chapters) {
        $canvas.AddChapter($chapter.id, $chapter.x, $chapter.y, $chapter.w, $chapter.h)
        if ($chapter.detail) {
            $detail = $chapter.detail
            $canvas.SetChapterDetail($chapter.id, $detail.x, $detail.y, $detail.w, $detail.h)
            foreach ($node in $detail.nodes) {
                $canvas.AddDetailCheckpoint($chapter.id, $node.id, $node.x, $node.y, $node.w, $node.h)
            }
        }
        foreach ($node in $chapter.nodes) {
            $canvas.AddCheckpoint($node.id, $node.x, $node.y, $node.w, $node.h)
            foreach ($next in $node.next) { $canvas.AddLink($node.id, $next) }
            foreach ($card in $node.cards) {
                $preview = if ($card.kind -eq 'film') {
                    Join-Path $base "campaign-previews\$($card.label).jpg"
                } else { '' }
                $canvas.AddCard($node.id, $card.kind, $card.label, [int]$card.number, $preview)
            }
        }
    }

    $canvas.PrepareRoutes()
    $toolbar = [Hleig.Navigation.StoryToolbar]::new($canvas)
    $layout.Controls.Add($toolbar, 0, 0)
    $style = {
        param($button)
        $button.FlatStyle = 'Flat'
        $button.FlatAppearance.BorderSize = 0
        $button.FlatAppearance.MouseOverBackColor = [Drawing.Color]::FromArgb(58, 84, 108)
        $button.BackColor = [Drawing.Color]::FromArgb(33, 53, 74)
        $button.ForeColor = $ink
        $button.Cursor = [Windows.Forms.Cursors]::Hand
        $button.Height = 28
    }

    $layout.Controls.Add($canvas, 0, 1)

    $footer = [Windows.Forms.TableLayoutPanel]::new()
    $footer.Dock = 'Fill'
    $footer.ColumnCount = if ($SingleClient) { 3 } else { 4 }
    [void]$footer.ColumnStyles.Add([Windows.Forms.ColumnStyle]::new('Percent', 100))
    if (!$SingleClient) {
        [void]$footer.ColumnStyles.Add([Windows.Forms.ColumnStyle]::new('Absolute', 178))
    }
    $cancelWidth = [Math]::Max(88, [Windows.Forms.TextRenderer]::MeasureText($navText.Cancel, $Container.Font).Width + 26)
    $confirmWidth = [Math]::Max(152, [Windows.Forms.TextRenderer]::MeasureText($navText.Confirm, $Container.Font).Width + 28)
    [void]$footer.ColumnStyles.Add([Windows.Forms.ColumnStyle]::new('Absolute', $cancelWidth))
    [void]$footer.ColumnStyles.Add([Windows.Forms.ColumnStyle]::new('Absolute', $confirmWidth))
    $layout.Controls.Add($footer, 0, 2)
    $details = [Windows.Forms.Label]::new()
    $instructions = $navText.Drag
    $details.Text = $instructions
    $details.Dock = 'Fill'
    $details.AutoEllipsis = $true
    $details.TextAlign = 'MiddleLeft'
    $details.AccessibleName = $navText.Selection
    $footer.Controls.Add($details, 0, 0)
    $versions = [Windows.Forms.ComboBox]::new()
    $versions.DropDownStyle = 'DropDownList'
    $versions.AccessibleName = $navText.Version
    $versions.Items.AddRange(@($navText.GodotName, $navText.XboxName))
    $versions.SelectedIndex = [int]($Client -eq 'Xbox')
    if ($Client -eq 'Xbox' -and ![IO.File]::Exists((Join-Path $base 'Godot.exe'))) {
        $versions.Enabled = $false
    }
    if (!$SingleClient) {
        $versions.Dock = 'Fill'
        $footer.Controls.Add($versions, 1, 0)
    }
    $cancel = [Windows.Forms.Button]::new()
    $cancel.Text = $navText.Cancel
    $cancel.Dock = 'Fill'
    $cancel.Visible = $false
    & $style $cancel
    $footer.Controls.Add($cancel, ($footer.ColumnCount - 2), 0)
    $cancel.add_Click({ $canvas.ClearSelection() }.GetNewClosure())
    $jump = [Windows.Forms.Button]::new()
    $jump.Text = $navText.Confirm
    $jump.Visible = $false
    $jump.Dock = 'Fill'
    & $style $jump
    $jump.BackColor = [Drawing.Color]::FromArgb(118, 227, 210)
    $jump.ForeColor = [Drawing.Color]::FromArgb(10, 30, 35)
    $jump.FlatAppearance.MouseOverBackColor = [Drawing.Color]::FromArgb(164, 238, 226)
    $jump.FlatAppearance.MouseDownBackColor = [Drawing.Color]::FromArgb(99, 201, 187)
    $footer.Controls.Add($jump, ($footer.ColumnCount - 1), 0)

    $canvas.add_SelectionChanged({
        $confirming = $null -ne $canvas.SelectedNode
        $cancel.Visible = $confirming
        $jump.Visible = $confirming -and $canvas.SelectedAvailable
        $jump.Enabled = $canvas.SelectedAvailable
        $details.Text = if (!$confirming) { $instructions }
            elseif ($canvas.SelectedAvailable) { ($navText.JumpPrompt -f $canvas.SelectedCaption) }
            else { $canvas.SelectionRestriction }
    }.GetNewClosure())
    $canvas.SetStoryHistory([string[]]@(Read-StoryHistory (Get-StoryHistoryDirectory 'Xbox')))
    $jump.add_Click({
        if (!$canvas.SelectedAvailable) { return }
        $selectedClient = if ($versions.SelectedIndex -eq 1) { 'Xbox' } else { 'Godot' }
        $Selection.Value = @{ Client = $selectedClient; Node = $canvas.SelectedNode; Event = $canvas.SelectedEvent;
            Clock = [Diagnostics.Stopwatch]::StartNew() }
        if ($Dialog) { $Dialog.DialogResult = 'OK' }
    }.GetNewClosure())
    return @{ Jump = $jump; Canvas = $canvas }
}

function Show-StoryTree {
    $form = [Windows.Forms.Form]::new()
    $form.Text = "Dead Space Ignition Port  ·  " + $navText.StoryTree
    $form.ClientSize = [Drawing.Size]::new(1060, 680)
    $form.MinimumSize = [Drawing.Size]::new(650, 390)
    $form.StartPosition = 'CenterScreen'
    $selection = @{ Value = $null }
    $controls = Add-StoryCanvas $form $selection -SingleClient -Dialog $form
    $form.AcceptButton = $controls.Jump
    $result = $form.ShowDialog()
    $form.Dispose()
    if ($result -eq 'OK') { return $selection.Value }
}

function Initialize-WindowsUI {
    Add-Type -AssemblyName System.Windows.Forms
    Add-Type -AssemblyName System.Drawing
    [Windows.Forms.Application]::EnableVisualStyles()
}

function Show-Launcher {
    $settings = Join-Path ([FrancoData]::EditionDirectory($false)) 'assistant.enabled'
    $form = [Windows.Forms.Form]::new()
    $version = if ($Client -eq 'Godot') { $navText.GodotName } else { $navText.XboxName }
    $form.Text = "Dead Space Ignition Port  ·  $version"
    $form.ClientSize = [Drawing.Size]::new(420, 148)
    $form.BackColor = [Drawing.Color]::FromArgb(15, 30, 38)
    $form.ForeColor = [Drawing.Color]::FromArgb(224, 239, 241)
    $form.Font = [Drawing.Font]::new('Segoe UI', 9)
    $form.FormBorderStyle = 'FixedDialog'
    $form.StartPosition = 'CenterScreen'
    $form.MaximizeBox = $false
    $form.MinimizeBox = $false

    $options = [Windows.Forms.FlowLayoutPanel]::new()
    $options.Dock = 'Fill'
    $options.FlowDirection = 'TopDown'
    $options.WrapContents = $false
    $options.Padding = [Windows.Forms.Padding]::new(15)
    $form.Controls.Add($options)
    $enable = [Windows.Forms.CheckBox]::new()
    $enable.Text = $navText.Enable
    $enable.AutoSize = $true
    $enable.Checked = $EnableAssistant -or (Test-Path -LiteralPath $settings)
    $options.Controls.Add($enable)
    $hint = [Windows.Forms.Label]::new()
    $hint.Text = $navText.Hint
    $hint.AutoSize = $true
    $options.Controls.Add($hint)
    $play = [Windows.Forms.Button]::new()
    $play.Text = $navText.Play
    $play.FlatStyle = 'Flat'
    $play.FlatAppearance.BorderSize = 0
    $play.BackColor = [Drawing.Color]::FromArgb(118,227,210)
    $play.ForeColor = [Drawing.Color]::FromArgb(15,30,38)
    $play.Size = [Drawing.Size]::new(136, 34)
    $play.Margin = [Windows.Forms.Padding]::new(3, 12, 3, 3)
    $play.DialogResult = 'OK'
    $options.Controls.Add($play)
    $form.AcceptButton = $play
    $result = $form.ShowDialog()
    $checked = $enable.Checked
    $form.Dispose()
    if ($result -ne 'OK') { return $null }
    if ($checked) {
        [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($settings))
        [IO.File]::WriteAllText($settings, '1')
    }
    elseif (Test-Path -LiteralPath $settings) { [IO.File]::Delete($settings) }
    return @{ Enabled = $checked }
}

function Close-JumpLoading([hashtable]$Transition) {
    if ($Transition.View) {
        $Transition.View.Dispose()
        $Transition.View = $null
    }
}

function Complete-HostedStoryAttempt([hashtable]$Session) {
    $pending = $Session.Pending
    $active = Get-Item -LiteralPath (Join-Path $Session.ControlDirectory 'profile') -ErrorAction SilentlyContinue
    $activeTarget = if ($active -and $active.LinkType -eq 'Junction') { @($active.Target)[0] }
    if ($activeTarget -and [IO.Path]::GetFullPath($activeTarget) -eq $pending.Profile) {
        $Session.Lock.Dispose()
        $Session.Lock = $pending.Lock
    } else {
        $pending.Lock.Dispose()
    }
    $staged = Get-Item -LiteralPath (Join-Path $Session.ControlDirectory 'profile.next') -ErrorAction SilentlyContinue
    if ($staged -and $staged.LinkType -eq 'Junction') { [IO.Directory]::Delete($staged.FullName) }
    $Session.Pending = $null
}

function Stop-ExpiredDirectStoryAttempt([hashtable]$Session) {
    if ($Session.DirectClock -and $Session.DirectClock.ElapsedMilliseconds -ge $storyJumpLimitMs -and
        ![IO.File]::Exists($Session.Receipt) -and ![IO.File]::Exists($Session.Receipt + '.failed') -and
        ![IO.File]::Exists($Session.Receipt + '.cancel')) {
        [IO.File]::WriteAllText($Session.Receipt + '.cancel', 'timeout')
    }
}

function Show-CampaignAssistant([hashtable]$Session, [hashtable]$Transition) {
    $Process = $Session.Process
    $Ready = $Session.Ready
    $Skip = $Session.Skip
    $StoryReceipt = $Session.Receipt
    $form = [HleigAssistantPanel]::new()
    $form.Visible = $false
    $form.AccessibleName = $navText.Assistant
    $form.BackColor = [Drawing.Color]::FromArgb(15, 30, 38)
    $form.ForeColor = [Drawing.Color]::FromArgb(232, 240, 249)
    $form.Font = [Drawing.Font]::new('Segoe UI', 9)

    $hotkey = [HleigAssistantKey]::new()
    $hotkey.Text = $navText.Assistant
    $hotkey.AccessibleName = $navText.HotKey
    $hotkey.Dock = 'Fill'
    $form.Controls.Add($hotkey)

    $actions = [Windows.Forms.Panel]::new()
    $actions.Dock = 'Fill'
    $form.Controls.Add($actions)
    $header = [Windows.Forms.Label]::new()
    $header.Text = $navText.Assistant
    $header.Location = [Drawing.Point]::new(13, 13)
    $header.AutoSize = $true
    $actions.Controls.Add($header)
    $close = [HleigAssistantKey]::new()
    $close.Text = $navText.Hide
    $close.AccessibleName = $navText.HideKey
    $close.Location = [Drawing.Point]::new(111, 3)
    $close.Size = [Drawing.Size]::new(112, 36)
    $actions.Controls.Add($close)
    $skipButton = [Hleig.Navigation.StoryAction]::new()
    $skipButton.Text = $navText.Skip
    $skipButton.AccessibleDescription = $navText.SkipHint
    $skipButton.Location = [Drawing.Point]::new(10, 43)
    $skipButton.Size = [Drawing.Size]::new(206, 34)
    $skipButton.Enabled = $false
    $actions.Controls.Add($skipButton)
    $treeButton = [Hleig.Navigation.StoryAction]::new()
    $treeButton.Text = $navText.TreeButton
    $treeButton.Location = [Drawing.Point]::new(10, 83)
    $treeButton.Size = [Drawing.Size]::new(206, 34)
    $actions.Controls.Add($treeButton)
    foreach ($button in @($skipButton, $treeButton)) {
        $button.FlatStyle = 'Flat'
        $button.FlatAppearance.BorderSize = 0
        $button.FlatAppearance.MouseOverBackColor = [Drawing.Color]::FromArgb(53, 69, 91)
        $button.BackColor = [Drawing.Color]::FromArgb(29, 48, 58)
        $button.TextAlign = 'MiddleLeft'
        $button.Padding = [Windows.Forms.Padding]::new(8, 0, 0, 0)
        $button.Cursor = [Windows.Forms.Cursors]::Hand
    }

    $treeButton.BackColor = [Drawing.Color]::FromArgb(37, 83, 87)
    $treeButton.ForeColor = [Drawing.Color]::FromArgb(202, 253, 244)
    $treeButton.FlatAppearance.MouseOverBackColor = [Drawing.Color]::FromArgb(50, 104, 110)
    $state = @{ Mode = 0; Game = [IntPtr]::Zero; Story = $null; Canvas = $null; KeyDown = $false; PadDown = $false;
        Selection = @{ Value = $null }; Confirm = $null;
        Context = [Windows.Forms.ApplicationContext]::new(); Jump = $null; Status = $null;
        CloseDeadline = [DateTime]::MinValue; LastClose = [DateTime]::MinValue;
        NextLayout = [DateTime]::MinValue }
    $setMode = {
        param([int]$mode)
        $state.Mode = $mode
        $hotkey.Visible = $mode -eq 0
        $actions.Visible = $mode -eq 1
        if ($state.Story) {
            $state.Story.Visible = $mode -eq 2
            if ($mode -ne 2) { $state.Canvas.ClearSelection() }
        }
        $form.Place($state.Game, $mode)
    }
    $toggleAssistant = {
        if ($state.Mode -eq 0) { & $setMode 1 }
        else { & $setMode 0 }
    }
    $toggleFromClick = {
        & $toggleAssistant
        [HleigAssistantPanel]::ReturnFocus($state.Game)
    }
    $hotkey.add_MouseEnter({ if ($state.Mode -eq 0) { $form.SetOpacity(213) } })
    $hotkey.add_MouseLeave({ if ($state.Mode -eq 0) { $form.SetOpacity(154) } })
    $hotkey.add_Click({ & $toggleFromClick })
    $close.add_Click({ & $toggleFromClick })
    $form.add_CloseRequested({
        & $setMode 0
        [HleigAssistantPanel]::ReturnFocus($state.Game)
    })
    $skipButton.add_Click({
        if (!$Ready.WaitOne(0)) { return }
        [void]$Skip.Set()
        & $setMode 0
        [HleigAssistantPanel]::ReturnFocus($state.Game)
    })
    $treeButton.add_Click({
        if (!$state.Story) {
            $story = [Windows.Forms.Panel]::new()
            $story.Dock = 'Fill'
            $form.Controls.Add($story)
            $state.Story = $story
            $bar = [Windows.Forms.TableLayoutPanel]::new()
            $bar.Dock = 'Top'
            $bar.Height = 42
            $bar.ColumnCount = 3
            $bar.RowCount = 1
            [void]$bar.ColumnStyles.Add([Windows.Forms.ColumnStyle]::new('Absolute', 110))
            [void]$bar.ColumnStyles.Add([Windows.Forms.ColumnStyle]::new('Percent', 100))
            [void]$bar.ColumnStyles.Add([Windows.Forms.ColumnStyle]::new('Absolute', 118))
            $back = [Windows.Forms.Button]::new()
            $back.Text = $navText.Back
            $back.AccessibleName = $navText.BackHint
            $back.Dock = 'Fill'
            $back.FlatStyle = 'Flat'
            $back.FlatAppearance.BorderSize = 0
            $back.add_Click({
                & $setMode 1
                [HleigAssistantPanel]::ReturnFocus($state.Game)
            })
            $bar.Controls.Add($back, 0, 0)
            $state.Status = [Windows.Forms.Label]::new()
            $state.Status.Dock = 'Fill'
            $state.Status.TextAlign = 'MiddleCenter'
            $bar.Controls.Add($state.Status, 1, 0)
            $exitTree = [HleigAssistantKey]::new()
            $exitTree.Text = $navText.Hide
            $exitTree.AccessibleName = $navText.HideKey
            $exitTree.Dock = 'Fill'
            $exitTree.add_Click({ & $toggleFromClick })
            $bar.Controls.Add($exitTree, 2, 0)
            $storyControls = Add-StoryCanvas $story $state.Selection -SingleClient
            $state.Canvas = $storyControls.Canvas
            $state.Confirm = $storyControls.Jump
            $story.Controls.Add($bar)
        }
        $state.Canvas.SetStoryHistory([string[]]@(Read-StoryHistory (Get-StoryHistoryDirectory 'Xbox')))
        & $setMode 2
    })

    $timer = [Windows.Forms.Timer]::new()
    $timer.Interval = 20
    $leavingAudio = @{ Gate = $null }
    $timer.add_Tick({
        if ($Process.HasExited) { $timer.Stop(); $state.Context.ExitThread(); return }
        if ($Session.XboxLoading) {
            if (Update-XboxCheckpoint $Session $Transition) { return }
        }
        Stop-ExpiredDirectStoryAttempt $Session
        $now = [DateTime]::UtcNow
        if ($state.Selection.Value) {
            $selected = $state.Selection.Value
            $state.Selection.Value = $null
            if (!$leavingAudio.Gate) { $leavingAudio.Gate = [HleigJumpAudio]::new($Process.Id) }
            $state.Jump = $selected
            $state.CloseDeadline = $now.AddSeconds(12)
            $state.LastClose = $now.AddMilliseconds(-900)
            $Transition.View = [HleigAssistantPanel]::ShowJumpLoading($state.Game, $state.Jump.Node, $selected.Clock)
            if ($Client -eq 'Godot') {
                try {
                    if (!$Session.ControlDirectory -or !$selected.Event -or $Session.Pending) {
                        throw $navText.Unavailable
                    }
                    $Session.Pending = Request-HostedStoryReload $Session.ControlDirectory $selected
                    $form.Hide()
                    if ($Transition.View) { $Transition.View.KeepAbove($state.Game) }
                } catch {
                    Write-Warning "Could not prepare an in-window story jump. $($_.Exception.Message)"
                    $state.Status.Text = $navText.OpenFailed
                    $state.Jump = $null
                    Close-JumpLoading $Transition
                }
            } else {
                $form.Hide()
                $form.Detach()
            }
        }
        if ($Session.Pending) {
            $pending = $Session.Pending
            $expired = $pending.Clock.ElapsedMilliseconds -ge $storyJumpLimitMs
            $failure = [IO.File]::Exists($pending.Receipt + '.failed')
            if (!$pending.Failed -and !$expired -and !$failure -and [IO.File]::Exists($pending.Receipt)) {
                Complete-HostedStoryAttempt $Session
                $state.Jump = $null
                $state.Status.Text = ''
                & $setMode 0
                $form.Show()
                Close-JumpLoading $Transition
            } elseif (!$pending.Failed) {
                if (!$expired -and !$failure) {
                    if ($Transition.View) {
                        for ($stage = 3; $stage -ge 1; $stage--) {
                            if ([IO.File]::Exists($pending.Receipt + '.stage-' + $stage)) {
                                $Transition.View.SetStage($stage)
                                break
                            }
                        }
                    }
                    return
                }
                if ($expired) { [IO.File]::WriteAllText($pending.Receipt + '.cancel', 'timeout') }
                $pending.Failed = $true
                $state.Jump = $null
                $reason = if ($failure) { [IO.File]::ReadAllText($pending.Receipt + '.failed') } else { '' }
                $state.Status.Text = if ($expired -or $reason -eq 'timeout') {
                    $navText.TimedOut
                } else { $navText.OpenFailed }
                $state.Confirm.Enabled = $false
                $state.Canvas.Enabled = $false
                & $setMode 2
                $form.Show()
                Close-JumpLoading $Transition
            }
            if ($Session.Pending -and $pending.Failed -and [IO.File]::Exists($pending.Receipt + '.settled')) {
                Complete-HostedStoryAttempt $Session
                $state.Canvas.Enabled = $true
                $state.Confirm.Enabled = $true
            }
        }
        if ($state.Jump) {
            if ($leavingAudio.Gate) { $leavingAudio.Gate.Refresh() }
            if ($now -ge $state.CloseDeadline) {
                if ($leavingAudio.Gate) { $leavingAudio.Gate.Dispose(); $leavingAudio.Gate = $null }
                Close-JumpLoading $Transition
                $state.Jump = $null
                $state.Game = [IntPtr]::Zero
                $state.Status.Text = $navText.Closing
            } elseif (($now - $state.LastClose).TotalSeconds -ge 1) {
                $state.LastClose = $now
                $Process.Refresh()
                [void]$Process.CloseMainWindow()
            }
            if ($state.Jump) { return }
        }
        if ($now -ge $state.NextLayout) {
            $state.NextLayout = $now.AddMilliseconds(100)
            $handle = if ($Client -eq 'Godot') {
                [HleigAssistantPanel]::FindGodotWindow($Process.Id)
            } else {
                $Process.Refresh()
                $Process.MainWindowHandle
            }
            if (!$handle) { $state.KeyDown = $false; return }
            if ($state.Mode -eq 1) { $skipButton.Enabled = $Ready.WaitOne(0) }
            if ($state.Game -ne $handle) {
                $form.Attach($handle)
                $state.Game = $handle
                & $setMode $state.Mode
                $form.Show()
                if ($Transition.View -and $StoryReceipt) { $Transition.View.KeepAbove($handle) }
                else { Close-JumpLoading $Transition }
            } else {
                $form.Place($handle, $state.Mode)
            }
            if ($Transition.View -and $StoryReceipt -and [IO.File]::Exists($StoryReceipt)) {
                Close-JumpLoading $Transition
            }
        }
        $pressed = [HleigAssistantPanel]::TakeToggle($state.Game)
        $padPressed = $false
        if ($Client -eq 'Godot' -and $Session.ControlDirectory) {
            $padRequest = Join-Path $Session.ControlDirectory 'assistant-pad.request'
            if ([IO.File]::Exists($padRequest)) {
                try { [IO.File]::Delete($padRequest); $padPressed = $true } catch [IO.IOException] { }
            }
        } elseif ($Client -eq 'Xbox') {
            $padPressed = [HleigAssistantPanel]::AssistantChordHeld($state.Game)
        }
        if (($pressed -and !$state.KeyDown) -or ($padPressed -and !$state.PadDown)) { & $toggleAssistant }
        $state.PadDown = $padPressed
        $state.KeyDown = $pressed
    })
    try {
        $timer.Start()
        [Windows.Forms.Application]::Run($state.Context)
        return $state.Jump
    } finally {
        if ($Session.XboxLoading) { Finish-XboxCheckpoint $Session $Transition }
        $timer.Dispose()
        if ($leavingAudio.Gate) { $leavingAudio.Gate.Dispose() }
        $state.Context.Dispose()
        $form.Dispose()
    }
}

function Get-GameCommand([string]$Profile, [string]$Cache, [hashtable]$Target, [hashtable]$Transition) {
    if ($Client -eq 'Godot') {
        $window = @('--resolution', '1280x720')
        if ($Transition.View -and $Target.Event) {
            $bounds = $Transition.View.GameBounds
            $window = @('--resolution', "$($bounds.Width)x$($bounds.Height)",
                '--position', "$($bounds.X),$($bounds.Y)")
        }
        $arguments = @('--path', (Join-Path $base 'godot-host'), '--rendering-method', 'mobile',
            '--rendering-driver', 'd3d12') + $window + @('--',
            '--windows-campaign-independent', $game, $Profile, $Cache)
        if ($Target.Event) {
            $arguments += @($Target.Node, $Target.Event)
            if ($Transition.View) { $arguments += 'native-loading' }
        }
        return @{
            File = Join-Path $base 'Godot.exe'
            WorkingDirectory = $Cache
            Arguments = $arguments
        }
    }
    $runtime = Join-Path $base 'runtime'
    return @{
        File = Join-Path $runtime 'ds_ignition.exe'
        WorkingDirectory = $Cache
        Arguments = @("--title.game_root=$game", "--app.user_root=$Profile", "--app.cache_root=$Cache",
            '--kernel.license_mask=1', '--gpu.driver=d3d12', '--hid.mnk_mode=true',
            '--ui.fullscreen=false', '--ui.window_width=1280', '--ui.window_height=720',
            '--ui.aspect_ratio=16:9', '--gpu.frame_limit=60', '--gpu.resolution_scale_x=1',
            '--gpu.resolution_scale_y=1', '--gpu.xenos.swap_post_effect=none')
    }
}

function Open-HostedStoryControl([string]$Cache, [string]$Profile) {
    $directory = Join-Path $Cache "jump-control-$([guid]::NewGuid().ToString('N'))"
    [void][IO.Directory]::CreateDirectory($directory)
    try {
        [void](New-Item -ItemType Junction -Path (Join-Path $directory 'profile') -Target $Profile)
        return $directory
    } catch {
        [IO.Directory]::Delete($directory)
        return $null
    }
}

function Request-HostedStoryReload([string]$Control, [hashtable]$Target) {
    $profile = New-CampaignCheckpoint $Target.Node 'Godot'
    $cache = Join-Path $profile 'cache'
    [void][IO.Directory]::CreateDirectory($cache)
    $receipt = Join-Path $cache 'story-jump.ready'
    $lock = [IO.File]::Open((Join-Path $profile '.hleig-running.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
    $staged = Join-Path $Control 'profile.next'
    $request = Join-Path $Control 'jump.json'
    try {
        $budget = [math]::Max(0, $storyJumpLimitMs - $Target.Clock.ElapsedMilliseconds)
        if ($budget -le 0) { throw $navText.Budget }
        [void](New-Item -ItemType Junction -Path $staged -Target $profile)
        $json = @{ node = $Target.Node; event = $Target.Event; receipt = $receipt; budget_ms = $budget } |
            ConvertTo-Json -Compress
        [IO.File]::WriteAllText($request + '.next', $json)
        [IO.File]::Move($request + '.next', $request)
        return @{ Receipt = $receipt; Lock = $lock; Failed = $false; Profile = $profile; Clock = $Target.Clock }
    } catch {
        $lock.Dispose()
        [IO.File]::Delete($request + '.next')
        if ([IO.Directory]::Exists($staged)) { [IO.Directory]::Delete($staged) }
        throw
    }
}

function Close-MonitoredGame([hashtable]$Started) {
    $Started.Process.Dispose()
    if ($Started.Ready) { $Started.Ready.Dispose() }
    if ($Started.Skip) { $Started.Skip.Dispose() }
    $Started.Lock.Dispose()
    if ($Started.Pending) { $Started.Pending.Lock.Dispose() }
    if ($Started.ControlDirectory) {
        foreach ($name in @('profile', 'profile.next', 'profile.retired')) {
            $link = Get-Item -LiteralPath (Join-Path $Started.ControlDirectory $name) -ErrorAction SilentlyContinue
            if ($link -and $link.LinkType -eq 'Junction') { [IO.Directory]::Delete($link.FullName) }
        }
        foreach ($name in @('jump.json', 'jump.json.next')) {
            [IO.File]::Delete((Join-Path $Started.ControlDirectory $name))
        }
        [IO.Directory]::Delete($Started.ControlDirectory)
    }
}

function Watch-MonitoredGame([hashtable]$Started, [hashtable]$Transition) {
    try {
        $process = $Started.Process
        $next = if ($EnableAssistant) {
            Show-CampaignAssistant $Started $Transition
        } elseif ($Started.DirectClock) {
            while (!$process.HasExited -and $Started.DirectClock.ElapsedMilliseconds -lt $storyJumpLimitMs -and
                ![IO.File]::Exists($Started.Receipt) -and ![IO.File]::Exists($Started.Receipt + '.failed')) {
                Start-Sleep -Milliseconds 25
            }
            if (!$process.HasExited) { Stop-ExpiredDirectStoryAttempt $Started }
        }
        $process.WaitForExit()
        return @{ ExitCode = $process.ExitCode; Next = $next }
    } finally {
        Close-MonitoredGame $Started
    }
}

# In assistant mode, reuse the game's WinForms timer. A nested message pump
# during a second launch can leave the previous panel's events in the queue.
function Finish-XboxCheckpoint([hashtable]$Session, [hashtable]$Transition) {
    $pending = $Session.XboxLoading
    $Session.XboxLoading = $null
    try {
        if ($pending.Reader) { $pending.Reader.Dispose() }
    } finally {
        try {
            if ($pending.Audio) { $pending.Audio.Dispose() }
        } finally {
            Close-JumpLoading $Transition
        }
    }
}

function Update-XboxCheckpoint([hashtable]$Session, [hashtable]$Transition) {
    $pending = $Session.XboxLoading
    $process = $Session.Process
    if ($process.HasExited -or [DateTime]::UtcNow -ge $pending.Deadline -or $pending.Target.Clock.ElapsedMilliseconds -ge $storyJumpLimitMs) {
        Finish-XboxCheckpoint $Session $Transition
        return $false
    }
    try {
        if (!$pending.Audio) { $pending.Audio = [HleigJumpAudio]::new($process.Id) }
        $pending.Audio.Refresh()
        if (!$pending.Reader) {
            try {
                $stream = [IO.File]::Open($pending.Path, 'Open', 'Read', 'ReadWrite, Delete')
                $pending.Reader = [IO.StreamReader]::new($stream)
            } catch [IO.IOException] { }
        }
        if ($pending.Reader) {
            $pending.Tail += $pending.Reader.ReadToEnd()
            if ($pending.Tail.Contains('HLEIG_B4_STORY end=')) {
                Finish-XboxCheckpoint $Session $Transition
                return $false
            }
            if ($pending.Tail.Contains('HLEIG_B4_STORY prelude=') -or $pending.Tail.Contains('HLEIG_B4_STORY action=4')) {
                $pending.Stage = 3
            } elseif ($pending.Stage -eq 1 -and $pending.Tail.Contains('HLEIG_B4_STORY action=')) {
                $pending.Stage = 2
            }
            if ($pending.Tail.Length -gt 1024) { $pending.Tail = $pending.Tail.Substring($pending.Tail.Length - 128) }
        }
        $process.Refresh()
        $window = $process.MainWindowHandle
        if ($window) {
            if (!$Transition.View -or $Transition.View.IsDisposed) {
                $Transition.View = [HleigAssistantPanel]::ShowJumpLoading($window, $pending.Target.Node, $pending.Target.Clock)
            }
            if ($Transition.View) {
                $Transition.View.KeepAbove($window)
                $Transition.View.SetStage($pending.Stage)
            }
        }
        return $true
    } catch {
        Write-Warning "The loading indicator was closed. $($_.Exception.Message)"
        if ($Session.XboxLoading) { Finish-XboxCheckpoint $Session $Transition }
        return $false
    }
}

# Progress is bounded by the original selection clock. A late title still belongs to the player.
function Wait-XboxCheckpoint($Process, $Target, $Cache, $Transition) {
    $audio = $stream = $reader = $null
    $stage = 1
    $tail = ''
    $window = [IntPtr]::Zero
    try {
        $audio = [HleigJumpAudio]::new($Process.Id)
        while (!$Process.HasExited -and $Target.Clock.ElapsedMilliseconds -lt $storyJumpLimitMs) {
            $audio.Refresh()
            if (!$reader) {
                try {
                    $stream = [IO.File]::Open((Join-Path $Cache 'launcher.stderr.log'), 'Open', 'Read', 'ReadWrite, Delete')
                    $reader = [IO.StreamReader]::new($stream)
                } catch [IO.IOException] { }
            }
            if ($reader) {
                $tail += $reader.ReadToEnd()
                if ($tail.Contains('HLEIG_B4_STORY end=')) { break }
                if ($tail.Contains('HLEIG_B4_STORY prelude=') -or $tail.Contains('HLEIG_B4_STORY action=4')) {
                    $stage = 3
                } elseif ($stage -le 1 -and $tail.Contains('HLEIG_B4_STORY action=')) {
                    $stage = 2
                }
                if ($tail.Length -gt 1024) { $tail = $tail.Substring($tail.Length - 128) }
            }
            if (!$window) {
                $Process.Refresh()
                $window = $Process.MainWindowHandle
                if ($window) {
                    if (!$Transition.View -or $Transition.View.IsDisposed) {
                        $Transition.View = [HleigAssistantPanel]::ShowJumpLoading($window, $Target.Node, $Target.Clock)
                    }
                    if ($Transition.View) { $Transition.View.KeepAbove($window) }
                }
            }
            if ($Transition.View) { $Transition.View.SetStage($stage) }
            [Windows.Forms.Application]::DoEvents()
            Start-Sleep -Milliseconds 35
        }
    } catch {
        Write-Warning "The loading indicator was closed. $($_.Exception.Message)"
    } finally {
        if ($reader) { $reader.Dispose() }
        if ($stream) { $stream.Dispose() }
        if ($audio) { $audio.Dispose() }
        Close-JumpLoading $Transition
    }
}

function Clear-CampaignScoreEnvironment {
    foreach ($key in @(Get-ChildItem Env:HLEIG_LB_* -ErrorAction SilentlyContinue)) {
        [Environment]::SetEnvironmentVariable($key.Name, $null, 'Process')
    }
    $env:HLEIG_LB_MODE = 'off'
}

function Set-CampaignScoreEnvironment([bool]$NormalCampaign) {
    Clear-CampaignScoreEnvironment
    if (!$NormalCampaign) { return $false }
    try {
        $exe = Join-Path $base 'HLEIG-Online.exe'
        $assembly = [Reflection.Assembly]::LoadFile($exe)
        $provider = $assembly.GetType('CampaignScores', $true)
        $settings = [Diagnostics.ProcessStartInfo]::new()
        $active = $provider.GetMethod('Configure').Invoke($null, [object[]]@($settings, ($Client -eq 'Godot'), $true))
        if (!$active) { return $false }
        foreach ($name in @('HLEIG_LB_ORIGIN', 'HLEIG_LB_DEVICE', 'HLEIG_LB_TOKEN')) {
            $value = $settings.EnvironmentVariables[$name]
            if ([string]::IsNullOrWhiteSpace($value)) { throw 'Incomplete account configuration' }
            [Environment]::SetEnvironmentVariable($name, $value, 'Process')
        }
        $env:HLEIG_LB_MODE = 'active'
        return $true
    } catch {
        Clear-CampaignScoreEnvironment
        Write-Warning 'Account settings could not be read. Starting offline.'
        return $false
    }
}

function Invoke-GameSession([hashtable]$Target, [hashtable]$Transition) {
    $Node = $Target.Node
    if ($Node) { Assert-StoryJumpViewed $Target (Get-StoryHistoryDirectory 'Xbox') }
    $env:HLEIG_XBOX_HISTORY = $null
    $directory = if ($Node) { New-CampaignCheckpoint $Node $Client } else { $ProfileDirectory }
    if (!$directory) {
        $directory = [FrancoData]::CampaignDirectory($base, $false)
    }
    $profile = [IO.Path]::GetFullPath($directory)
    $cache = Join-Path $profile 'cache'
    [void][IO.Directory]::CreateDirectory($cache)
    if ($PrepareOnly) { return @{ Profile = $profile } }
    try {
        $lock = [IO.File]::Open((Join-Path $profile '.hleig-running.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
    } catch [IO.IOException] {
        throw $navText.Busy
    }
    $ready = $skip = $null
    $handedOff = $false
    try {
        $env:HLEIG_CAMPAIGN_PLAY_ENDING = if ($Node -eq '42') { '1' } else { $null }
        $env:HLEIG_CAMPAIGN_ASSISTANT = $null
        if ($env:HLEIG_CONTROLLER_VIBRATION -notin @('0','1')) {
            $settingsRoot = [FrancoData]::EditionDirectory(($Client -eq 'Godot'))
            $env:HLEIG_CONTROLLER_VIBRATION = if ([IO.File]::Exists((Join-Path $settingsRoot 'controller-vibration.off'))) { '0' } else { '1' }
        }
        if (!$Node) { $env:HLEIG_XBOX_HISTORY = Join-Path $profile '.hleig-story-history' }
        $env:HLEIG_CHECKPOINT_EVENT = $null
        $env:HLEIG_CHECKPOINT_PRELUDE = $null
        if ($Node -and $Target.Event -and $byId.ContainsKey($Node)) {
            $playlist = @($byId[$Node].events | ForEach-Object { [IO.Path]::GetFileNameWithoutExtension($_).ToLowerInvariant() })
            $eventId = ([string]$Target.Event).ToLowerInvariant()
            if ($byId[$Node].next.Count -gt 1) {
                $playlist = @($playlist[0], ("choice-" + $Node.ToLowerInvariant())) + @($playlist | Select-Object -Skip 1)
            }
            $eventIndex = [Array]::IndexOf($playlist, $eventId)
            if ($eventIndex -lt 0) { throw $navText.SelectCard }
            $env:HLEIG_CHECKPOINT_EVENT = $eventId
            $env:HLEIG_CHECKPOINT_PRELUDE = '|' + (($playlist | Select-Object -First $eventIndex) -join '|') + '|'
        }
        $control = if ($Client -eq 'Godot' -and $EnableAssistant) { Open-HostedStoryControl $cache $profile }
        $env:HLEIG_WINDOWS_STORY_CONTROL = $control
        $userRoot = if ($control) { Join-Path $control 'profile' } else { $profile }
        $gameCommand = Get-GameCommand $userRoot $cache $Target $Transition
        if ($Client -eq 'Xbox') {
            $vibration = if ($env:HLEIG_CONTROLLER_VIBRATION -eq '0') { 'false' } else { 'true' }
            $gameCommand.Arguments += @('--hid.drivers=xinput,sdl3', "--hid.vibration=$vibration")
        }
        if ($EnableAssistant) {
            $prefix = "Local\HLEIG-$([guid]::NewGuid().ToString('N'))"
            $ready = [Threading.EventWaitHandle]::new($false, 'ManualReset', "$prefix-ready")
            $skip = [Threading.EventWaitHandle]::new($false, 'AutoReset', "$prefix-skip")
            $env:HLEIG_CAMPAIGN_ASSISTANT = $prefix
        }
        $direct = $Client -eq 'Godot' -and $Target.Event
        if (!$PrepareOnly) {
            $args = $gameCommand.Arguments | ForEach-Object { '"{0}"' -f $_ }
            $scoring = $false
            try {
                $scoring = Set-CampaignScoreEnvironment (-not $Node -and -not $ProfileDirectory -and -not $StoryTree)
                $process = Start-Process -FilePath $gameCommand.File -WorkingDirectory $gameCommand.WorkingDirectory `
                    -ArgumentList $args -PassThru -RedirectStandardOutput (Join-Path $cache 'launcher.stdout.log') `
                    -RedirectStandardError (Join-Path $cache 'launcher.stderr.log')
            } finally {
                Clear-CampaignScoreEnvironment
            }
            [PortGameWindow]::Follow($process, $base, ($Client -eq 'Godot'))
            $receipt = if ($Client -eq 'Godot' -and $Target.Event) { Join-Path $cache 'story-jump.ready' }
            $started = @{ Process = $process; Ready = $ready; Skip = $skip; Lock = $lock; Receipt = $receipt;
                ControlDirectory = $control; Pending = $null;
                DirectClock = if ($direct) { $Target.Clock } }
            if ($Target.Event -and $Target.Clock -and $env:HLEIG_CHECKPOINT_EVENT) {
                if ($EnableAssistant) {
                    $started.XboxLoading = @{
                        Target = $Target; Path = (Join-Path $cache 'launcher.stderr.log')
                        Audio = $null; Reader = $null; Tail = ''; Stage = 1
                        Deadline = if ($Target.StartedUtcTicks) {
                            [DateTime]::new($Target.StartedUtcTicks, [DateTimeKind]::Utc).AddMilliseconds($storyJumpLimitMs)
                        } else { [DateTime]::UtcNow.AddMilliseconds($storyJumpLimitMs - $Target.Clock.ElapsedMilliseconds) }
                    }
                } else {
                    Wait-XboxCheckpoint $process $Target $cache $Transition
                }
            }
            $handedOff = $true
            return Watch-MonitoredGame $started $Transition
        }

    } finally {
        if (!$handedOff) {
            if ($ready) { $ready.Dispose() }
            if ($skip) { $skip.Dispose() }
            $lock.Dispose()
        }
    }
}

if ($StoryTree -or $LaunchUI -or $EnableAssistant) { Initialize-WindowsUI }
if ($LaunchUI) {
    $options = Show-Launcher
    if (!$options) { return }
    $EnableAssistant = $options.Enabled
}
if ($EnableAssistant -or $StoryTree) {
    $assistantUi = @'
using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Runtime.InteropServices;
using System.Windows.Forms;

public sealed class HleigJumpLoading : Form {
    private readonly Timer timer = new Timer { Interval = 100 };
    private readonly Font uiFont = new Font("Segoe UI", 10);
    private readonly Font titleFont = new Font("Segoe UI", 19, FontStyle.Bold);
    private readonly System.Diagnostics.Stopwatch clock;
    private readonly Label title;
    private readonly Label target;
    private readonly Label status;
    private readonly Panel progress;
    private readonly Label credit;
    private IntPtr ownerWindow;
    private const int LimitMilliseconds = 20000;
    private const int Done = 4;
    private int stage;
    private static readonly string[] ChineseStages = { "准备节点", "切换游戏会话", "正在载入节点", "等待首帧", "节点已就绪" };
    private static readonly string[] Stages = { "Preparing checkpoint", "Switching game session",
        "Opening checkpoint", "Waiting for the first frame", "Checkpoint ready" };
    public Rectangle GameBounds { get; private set; }

    public HleigJumpLoading(Rectangle bounds, string node, System.Diagnostics.Stopwatch stopwatch) {
        clock = stopwatch;
        GameBounds = bounds;
        Text = Hleig.Navigation.StoryLanguage.Pick("HLEIG Story Jump", "剧情跳转");
        ShowInTaskbar = false;
        FormBorderStyle = FormBorderStyle.None;
        StartPosition = FormStartPosition.Manual;
        Bounds = bounds;
        BackColor = Color.FromArgb(18, 28, 43);
        Font = uiFont;

        title = new Label {
            Text = Hleig.Navigation.StoryLanguage.Pick("Loading Story", "正在载入剧情"), ForeColor = Color.FromArgb(235, 241, 250),
            Font = titleFont,
            TextAlign = ContentAlignment.MiddleCenter
        };
        target = new Label {
            Text = Hleig.Navigation.StoryLanguage.Pick("Checkpoint ", "节点 ") + node, ForeColor = Color.FromArgb(166, 190, 208),
            TextAlign = ContentAlignment.MiddleCenter
        };
        progress = new Panel {
            BackColor = Color.FromArgb(44, 63, 82),
            AccessibleName = Hleig.Navigation.StoryLanguage.Pick("Story jump progress", "剧情跳转进度")
        };
        progress.Paint += (sender, args) => {
            using (var fill = new SolidBrush(Color.FromArgb(122, 228, 211)))
                args.Graphics.FillRectangle(fill, 0, 0, progress.Width * stage / Done, progress.Height);
        };
        status = new Label {
            ForeColor = Color.FromArgb(166, 190, 208),
            TextAlign = ContentAlignment.MiddleCenter,
            AccessibleName = Hleig.Navigation.StoryLanguage.Pick("Story jump status", "剧情跳转状态")
        };
        credit = new Label {
            Text = "@SomJs", ForeColor = Color.FromArgb(119, 137, 158),
            TextAlign = ContentAlignment.MiddleRight
        };
        Controls.AddRange(new Control[] { title, target, progress, status, credit });
        LayoutContents();
        timer.Tick += (sender, args) => {
            if (ownerWindow != IntPtr.Zero) HleigAssistantPanel.AlignJumpLoading(this, ownerWindow);
            UpdateStatus();
        };
        UpdateStatus();
        timer.Start();
    }

    protected override void OnResize(EventArgs e) {
        base.OnResize(e);
        if (credit != null) LayoutContents();
    }

    private void LayoutContents() {
        var area = ClientRectangle;
        int mid = area.Height / 2;
        int trackWidth = Math.Min(224, area.Width);
        title.Bounds = Rectangle.Intersect(area, new Rectangle(0, mid - 64, area.Width, 38));
        target.Bounds = Rectangle.Intersect(area, new Rectangle(0, mid - 21, area.Width, 24));
        progress.Bounds = Rectangle.Intersect(area,
            new Rectangle((area.Width - trackWidth) / 2, mid + 19, trackWidth, 5));
        status.Bounds = Rectangle.Intersect(area, new Rectangle(0, mid + 37, area.Width, 24));
        credit.Bounds = Rectangle.Intersect(area, new Rectangle(area.Width - 185, area.Height - 49, 160, 29));
        progress.Invalidate();
    }

    internal void SetGameBounds(Rectangle bounds) {
        if (GameBounds == bounds) return;
        GameBounds = bounds;
        Bounds = bounds;
    }

    public void SetStage(int observed) {
        if (observed <= stage || observed > Done) return;
        stage = observed;
        progress.Invalidate();
        UpdateStatus();
    }

    private void UpdateStatus() {
        var seconds = (Math.Max(0, LimitMilliseconds - clock.ElapsedMilliseconds) + 999) / 1000;
        var text = Hleig.Navigation.StoryLanguage.Chinese ?
            ChineseStages[stage] + "  ·  距超时 " + seconds + " 秒" :
            Stages[stage] + "  ·  " + seconds + "s until timeout";
        if (status.Text != text) status.Text = text;
    }

    protected override void Dispose(bool disposing) {
        if (disposing) timer.Dispose();
        base.Dispose(disposing);
        if (disposing) {
            titleFont.Dispose();
            uiFont.Dispose();
        }
    }

    protected override bool ShowWithoutActivation { get { return true; } }

    public void KeepAbove(IntPtr game) {
        ownerWindow = game;
        SetWindowLongPtr(Handle, -8, game);
        SetWindowPos(Handle, IntPtr.Zero, 0, 0, 0, 0, 0x13);
        HleigAssistantPanel.AlignJumpLoading(this, game);
    }

    [DllImport("user32.dll", EntryPoint = "SetWindowLongPtrW")]
    private static extern IntPtr SetWindowLongPtr(IntPtr window, int index, IntPtr value);
    [DllImport("user32.dll")]
    private static extern bool SetWindowPos(IntPtr window, IntPtr after, int x, int y, int w, int h, uint flags);

    protected override CreateParams CreateParams {
        get {
            var options = base.CreateParams;
            options.ExStyle |= 0x08000080; // No activation or Alt+Tab entry for the transition.
            return options;
        }
    }
}

public sealed class HleigJumpAudio : IDisposable {
    private readonly uint processId;
    private readonly System.Collections.Generic.Dictionary<string, Volume> muted =
        new System.Collections.Generic.Dictionary<string, Volume>();
    private readonly System.Diagnostics.Stopwatch clock = System.Diagnostics.Stopwatch.StartNew();
    private EndpointEnumerator endpoints;
    private long nextScan;
    private bool warned;

    public HleigJumpAudio(int processId) {
        this.processId = (uint)processId;
        try {
            var clsid = new Guid("BCDE0395-E52F-467C-8E3D-C4579291692E");
            endpoints = (EndpointEnumerator)Activator.CreateInstance(Type.GetTypeFromCLSID(clsid));
            Refresh();
        } catch (COMException error) { Warn(error); }
    }

    private void Warn(COMException error) {
        if (warned) return;
        warned = true;
        Console.Error.WriteLine("HLEIG_WINDOW_JUMP_AUDIO pid={0} error=0x{1:X8}", processId, error.HResult);
    }

    public void Refresh() {
        if (endpoints == null || clock.ElapsedMilliseconds < nextScan) return;
        nextScan = clock.ElapsedMilliseconds + 80;
        try {
            EndpointCollection devices;
            endpoints.EnumAudioEndpoints(0, 1, out devices);
            uint count;
            devices.GetCount(out count);
            for (uint index = 0; index < count; ++index) {
                try {
                    Endpoint device;
                    devices.Item(index, out device);
                    Guid iid = typeof(SessionManager).GUID;
                    object manager;
                    device.Activate(ref iid, 23, IntPtr.Zero, out manager);
                    MuteSessions((SessionManager)manager);
                } catch (COMException error) { Warn(error); }
            }
        } catch (COMException error) { Warn(error); }
    }

    private void MuteSessions(SessionManager manager) {
        SessionEnumerator sessions;
        manager.GetSessionEnumerator(out sessions);
        int count;
        sessions.GetCount(out count);
        for (int index = 0; index < count; ++index) {
            try {
                object candidate;
                sessions.GetSession(index, out candidate);
                var session = candidate as SessionControl;
                var volume = candidate as Volume;
                if (session == null || volume == null) continue;
                uint owner;
                if (session.GetProcessId(out owner) != 0 || owner != processId) continue;
                string instance;
                session.GetSessionInstanceIdentifier(out instance);
                if (muted.ContainsKey(instance)) continue;
                bool wasMuted;
                volume.GetMute(out wasMuted);
                if (wasMuted) continue;
                Guid context = Guid.Empty;
                volume.SetMute(true, ref context);
                muted.Add(instance, volume);
                Console.WriteLine("HLEIG_WINDOW_JUMP_AUDIO pid={0} action=mute", processId);
            } catch (COMException error) { Warn(error); }
        }
    }

    public void Dispose() {
        foreach (var volume in muted.Values) {
            try {
                Guid context = Guid.Empty;
                volume.SetMute(false, ref context);
                Console.WriteLine("HLEIG_WINDOW_JUMP_AUDIO pid={0} action=restore", processId);
            } catch (COMException error) { Warn(error); }
        }
        muted.Clear();
    }

    [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface EndpointEnumerator {
        void EnumAudioEndpoints(int flow, uint stateMask, out EndpointCollection devices);
    }

    [ComImport, Guid("0BD7A1BE-7A1A-44DB-8397-CC5392387B5E"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface EndpointCollection {
        void GetCount(out uint count);
        void Item(uint index, out Endpoint device);
    }

    [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface Endpoint {
        void Activate(ref Guid iid, uint context, IntPtr activation,
            [MarshalAs(UnmanagedType.IUnknown)] out object service);
    }

    [ComImport, Guid("77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface SessionManager {
        void GetAudioSessionControl(ref Guid session, uint flags, out IntPtr control);
        void GetSimpleAudioVolume(ref Guid session, uint flags, out IntPtr volume);
        void GetSessionEnumerator(out SessionEnumerator sessions);
    }

    [ComImport, Guid("E2F5BB11-0570-40CA-ACDD-3AA01277DEE8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface SessionEnumerator {
        void GetCount(out int count);
        void GetSession(int index, [MarshalAs(UnmanagedType.IUnknown)] out object session);
    }

    [ComImport, Guid("BFB7FF88-7239-4FC9-8FA2-07C950BE9C6D"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface SessionControl {
        void GetState(out int state);
        void GetDisplayName([MarshalAs(UnmanagedType.LPWStr)] out string name);
        void SetDisplayName([MarshalAs(UnmanagedType.LPWStr)] string name, ref Guid context);
        void GetIconPath([MarshalAs(UnmanagedType.LPWStr)] out string path);
        void SetIconPath([MarshalAs(UnmanagedType.LPWStr)] string path, ref Guid context);
        void GetGroupingParam(out Guid grouping);
        void SetGroupingParam(ref Guid grouping, ref Guid context);
        void RegisterAudioSessionNotification(IntPtr events);
        void UnregisterAudioSessionNotification(IntPtr events);
        void GetSessionIdentifier([MarshalAs(UnmanagedType.LPWStr)] out string identifier);
        void GetSessionInstanceIdentifier([MarshalAs(UnmanagedType.LPWStr)] out string identifier);
        [PreserveSig] int GetProcessId(out uint processId);
    }

    [ComImport, Guid("87CE5498-68D6-44E5-9215-6DA47EF883D8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface Volume {
        void SetMasterVolume(float value, ref Guid context);
        void GetMasterVolume(out float value);
        void SetMute([MarshalAs(UnmanagedType.Bool)] bool muted, ref Guid context);
        void GetMute([MarshalAs(UnmanagedType.Bool)] out bool muted);
    }
}

public sealed class HleigAssistantPanel : Panel {
    private int mode = -1;
    private Size shapeSize;
    public event EventHandler CloseRequested;

    public void Attach(IntPtr game) {
        IntPtr previous = SetThreadDpiAwarenessContext(GetWindowDpiAwarenessContext(game));
        try { SetParent(Handle, game); }
        finally {
            if (previous != IntPtr.Zero) SetThreadDpiAwarenessContext(previous);
        }
        IntPtr flags = GetWindowLongPtr(Handle, -20);
        SetWindowLongPtr(Handle, -20, new IntPtr(flags.ToInt64() | 0x80000));
        mode = -1;
    }

    public void Detach() {
        if (IsHandleCreated) SetParent(Handle, IntPtr.Zero);
    }

    public void Place(IntPtr game, int nextMode) {
        IntPtr previous = SetThreadDpiAwarenessContext(GetWindowDpiAwarenessContext(game));
        try { PlaceInGameClient(game, nextMode); }
        finally {
            if (previous != IntPtr.Zero) SetThreadDpiAwarenessContext(previous);
        }
    }

    private void PlaceInGameClient(IntPtr game, int nextMode) {
        Rect box;
        if (!GetClientRect(game, out box) || box.Right < 48 || box.Bottom < 48) return;
        Size desired;
        if (nextMode == 0) desired = new Size(Math.Min(box.Right - 16,
            Math.Max(112, 62 + TextRenderer.MeasureText("Assistant", Font).Width)),
            Math.Max(36, Font.Height + 10));
        else if (nextMode == 1) desired = new Size(226, 127);
        else desired = new Size(box.Right - 28, box.Bottom - 28);
        var bounds = new Rectangle(Math.Max(0, box.Right - desired.Width - 14),
            14, desired.Width, desired.Height);
        if (Bounds != bounds) Bounds = bounds;
        if (mode == nextMode && shapeSize == desired) return;
        mode = nextMode;
        shapeSize = desired;
        SetWindowPos(Handle, IntPtr.Zero, 0, 0, 0, 0, 0x0013);
        using (var path = new GraphicsPath()) {
            int corner = mode == 0 ? 16 : 22;
            int right = ClientSize.Width - corner;
            int bottom = ClientSize.Height - corner;
            path.AddArc(0, 0, corner, corner, 180, 90);
            path.AddArc(right, 0, corner, corner, 270, 90);
            path.AddArc(right, bottom, corner, corner, 0, 90);
            path.AddArc(0, bottom, corner, corner, 90, 90);
            path.CloseFigure();
            var previous = Region;
            Region = new Region(path);
            if (previous != null) previous.Dispose();
        }
        SetOpacity(mode == 0 ? (byte)154 : (byte)247);
    }

    public void SetOpacity(byte opacity) {
        if (IsHandleCreated) SetLayeredWindowAttributes(Handle, 0, opacity, 2);
    }

    protected override bool ProcessCmdKey(ref Message message, Keys keyData) {
        if (mode != 0 && keyData == Keys.Escape && CloseRequested != null) {
            CloseRequested(this, EventArgs.Empty);
            return true;
        }
        return base.ProcessCmdKey(ref message, keyData);
    }

    public static void ReturnFocus(IntPtr game) {
        uint target = GetWindowThreadProcessId(game, IntPtr.Zero);
        uint caller = GetCurrentThreadId();
        if (target == 0) return;
        bool attached = caller != target && AttachThreadInput(caller, target, true);
        try { SetFocus(game); }
        finally { if (attached) AttachThreadInput(caller, target, false); }
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct PadState {
        public uint Packet;
        public ushort Buttons;
        public byte LeftTrigger, RightTrigger;
        public short LX, LY, RX, RY;
    }

    [DllImport("xinput1_4.dll", EntryPoint = "XInputGetState")]
    private static extern uint ReadPad(uint index, out PadState state);
    public static bool ControllerChord(ushort buttons) {
        return (buttons & 0x0060) == 0x0060;
    }

    public static bool AssistantChordHeld(IntPtr game) {
        if (game == IntPtr.Zero || GetForegroundWindow() != game) return false;
        try {
            PadState state;
            return ReadPad(0, out state) == 0 && ControllerChord(state.Buttons);
        }
        catch (DllNotFoundException) { return false; }
        catch (EntryPointNotFoundException) { return false; }
    }

    public static bool IsToggleHeld(IntPtr game) {
        return GetForegroundWindow() == game && (GetAsyncKeyState(0x76) & 0x8000) != 0;
    }

    // B3.4: consume F7 with a low-level keyboard hook while the game owns the
    // foreground. Without this, the Xbox title also receives F7 and opens its
    // own Achievements/guide panel on every assistant toggle (mnk_mode=true).
    // If the hook cannot be installed, fall back to the original polling path.
    private const int WH_KEYBOARD_LL = 13;
    private const int WM_KEYDOWN = 0x0100;
    private const int WM_KEYUP = 0x0101;
    private const int WM_SYSKEYDOWN = 0x0104;
    private const int WM_SYSKEYUP = 0x0105;
    private const int VK_F7 = 0x76;
    private delegate IntPtr LowLevelKeyboardProc(int nCode, IntPtr wParam, IntPtr lParam);
    [StructLayout(LayoutKind.Sequential)]
    private struct KeyboardHookData {
        public uint vkCode;
        public uint scanCode;
        public uint flags;
        public uint time;
        public IntPtr extraInfo;
    }
    private static IntPtr hotkeyHook = IntPtr.Zero;
    private static LowLevelKeyboardProc hotkeyProc;
    private static IntPtr hotkeyGame = IntPtr.Zero;
    private static bool hotkeyDown;
    private static bool hotkeyPending;

    private static void LogHotkeyHook(string state) {
        try {
            var path = Environment.GetEnvironmentVariable("HLEIG_F7_HOOK_LOG");
            if (String.IsNullOrEmpty(path)) return;
            System.IO.File.AppendAllText(path, DateTime.UtcNow.ToString("o") + " " + state + Environment.NewLine);
        } catch { }
    }

    private static void InstallToggleHook(IntPtr game) {
        if (hotkeyHook != IntPtr.Zero) return;
        hotkeyProc = ToggleHookCallback;
        hotkeyHook = SetWindowsHookEx(WH_KEYBOARD_LL, hotkeyProc, GetModuleHandle(null), 0);
        if (hotkeyHook == IntPtr.Zero) {
            int error = Marshal.GetLastWin32Error();
            LogHotkeyHook("hook-install-failed error=" + error + " game=" + game.ToInt64() + " fallback=polling");
        } else {
            LogHotkeyHook("hook-installed handle=" + hotkeyHook.ToInt64() + " game=" + game.ToInt64());
        }
    }

    private static IntPtr ToggleHookCallback(int nCode, IntPtr wParam, IntPtr lParam) {
        if (nCode >= 0) {
            int message = wParam.ToInt32();
            if (message == WM_KEYDOWN || message == WM_KEYUP || message == WM_SYSKEYDOWN || message == WM_SYSKEYUP) {
                var data = (KeyboardHookData)Marshal.PtrToStructure(lParam, typeof(KeyboardHookData));
                if (data.vkCode == VK_F7) {
                    bool isDown = message == WM_KEYDOWN || message == WM_SYSKEYDOWN;
                    bool gameForeground = hotkeyGame != IntPtr.Zero && GetForegroundWindow() == hotkeyGame;
                    if (isDown) {
                        if (gameForeground) {
                            if (!hotkeyDown) { hotkeyDown = true; hotkeyPending = true; }
                            return new IntPtr(1);
                        }
                    } else {
                        // Consume key-up only when the matching key-down was consumed for the game.
                        if (hotkeyDown || gameForeground) {
                            hotkeyDown = false;
                            if (gameForeground) return new IntPtr(1);
                        }
                    }
                }
            }
        }
        return CallNextHookEx(hotkeyHook, nCode, wParam, lParam);
    }

    public static bool TakeToggle(IntPtr game) {
        if (game == IntPtr.Zero) {
            hotkeyGame = IntPtr.Zero;
            hotkeyDown = false;
            hotkeyPending = false;
            return false;
        }
        if (hotkeyHook == IntPtr.Zero) InstallToggleHook(game);
        if (hotkeyHook == IntPtr.Zero) return IsToggleHeld(game);
        if (hotkeyGame != game) {
            hotkeyGame = game;
            hotkeyDown = false;
            hotkeyPending = false;
            LogHotkeyHook("target game=" + game.ToInt64());
        }
        if (GetForegroundWindow() != game) {
            hotkeyDown = false;
            hotkeyPending = false;
            return false;
        }
        if (hotkeyPending) { hotkeyPending = false; return true; }
        return false;
    }

    public static IntPtr FindGodotWindow(int processId) {
        IntPtr best = IntPtr.Zero;
        long largest = 0;
        var windowClass = new System.Text.StringBuilder(64);
        EnumWindows((window, state) => {
            uint owner;
            ReadWindowProcessId(window, out owner);
            if (owner != (uint)processId || !IsWindowVisible(window)) return true;
            windowClass.Clear();
            if (GetClassName(window, windowClass, windowClass.Capacity) == 0 ||
                    !String.Equals(windowClass.ToString(), "Engine", StringComparison.Ordinal)) return true;
            Rect box;
            if (GetClientRect(window, out box) && box.Right > 0 && box.Bottom > 0) {
                long area = (long)box.Right * box.Bottom;
                if (area > largest) {
                    largest = area;
                    best = window;
                }
            }
            return true;
        }, IntPtr.Zero);
        return best;
    }

    public static HleigJumpLoading ShowJumpLoading(IntPtr game, string node, System.Diagnostics.Stopwatch clock) {
        IntPtr previous = SetThreadDpiAwarenessContext(GetWindowDpiAwarenessContext(game));
        try {
            var bounds = JumpClientBounds(game);
            if (bounds.IsEmpty) return null;
            var loading = new HleigJumpLoading(bounds, node, clock);
            loading.Show();
            loading.Update();
            return loading;
        } finally {
            if (previous != IntPtr.Zero) SetThreadDpiAwarenessContext(previous);
        }
    }

    internal static void AlignJumpLoading(HleigJumpLoading loading, IntPtr game) {
        IntPtr previous = SetThreadDpiAwarenessContext(GetWindowDpiAwarenessContext(game));
        try {
            var bounds = JumpClientBounds(game);
            if (!bounds.IsEmpty) loading.SetGameBounds(bounds);
        } finally {
            if (previous != IntPtr.Zero) SetThreadDpiAwarenessContext(previous);
        }
    }

    private static Rectangle JumpClientBounds(IntPtr game) {
        Rect box;
        var origin = new Point();
        if (!GetClientRect(game, out box) || !ClientToScreen(game, ref origin)) return Rectangle.Empty;
        return new Rectangle(origin.X, origin.Y, Math.Max(1, box.Right), Math.Max(1, box.Bottom));
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct Rect { public int Left, Top, Right, Bottom; }
    [DllImport("user32.dll")]
    private static extern bool GetClientRect(IntPtr handle, out Rect rect);
    [DllImport("user32.dll")]
    private static extern bool ClientToScreen(IntPtr window, ref Point origin);
    [DllImport("user32.dll")]
    private static extern IntPtr SetParent(IntPtr child, IntPtr parent);
    [DllImport("user32.dll")]
    private static extern IntPtr GetWindowDpiAwarenessContext(IntPtr window);
    [DllImport("user32.dll")]
    private static extern IntPtr SetThreadDpiAwarenessContext(IntPtr context);
    [DllImport("user32.dll", EntryPoint = "GetWindowLongPtrW")]
    private static extern IntPtr GetWindowLongPtr(IntPtr window, int index);
    [DllImport("user32.dll", EntryPoint = "SetWindowLongPtrW")]
    private static extern IntPtr SetWindowLongPtr(IntPtr window, int index, IntPtr value);
    [DllImport("user32.dll")]
    private static extern bool SetWindowPos(IntPtr window, IntPtr after, int x, int y,
        int width, int height, uint flags);
    [DllImport("user32.dll")]
    private static extern bool SetLayeredWindowAttributes(IntPtr window, uint key, byte alpha, uint flags);
    [DllImport("user32.dll")]
    private static extern uint GetWindowThreadProcessId(IntPtr window, IntPtr process);
    [DllImport("user32.dll", EntryPoint = "GetWindowThreadProcessId")]
    private static extern uint ReadWindowProcessId(IntPtr window, out uint process);
    private delegate bool WindowEnumerator(IntPtr window, IntPtr state);
    [DllImport("user32.dll")]
    private static extern bool EnumWindows(WindowEnumerator callback, IntPtr state);
    [DllImport("user32.dll")]
    private static extern bool IsWindowVisible(IntPtr window);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern int GetClassName(IntPtr window, System.Text.StringBuilder name, int capacity);
    [DllImport("kernel32.dll")]
    private static extern uint GetCurrentThreadId();
    [DllImport("user32.dll")]
    private static extern bool AttachThreadInput(uint caller, uint target, bool attach);
    [DllImport("user32.dll")]
    private static extern IntPtr SetFocus(IntPtr window);
    [DllImport("user32.dll")]
    private static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll")]
    private static extern short GetAsyncKeyState(int code);
    [DllImport("user32.dll", SetLastError = true)]
    private static extern IntPtr SetWindowsHookEx(int idHook, LowLevelKeyboardProc callback, IntPtr module, uint threadId);
    [DllImport("user32.dll")]
    private static extern bool UnhookWindowsHookEx(IntPtr hook);
    [DllImport("user32.dll")]
    private static extern IntPtr CallNextHookEx(IntPtr hook, int nCode, IntPtr wParam, IntPtr lParam);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern IntPtr GetModuleHandle(string moduleName);
}

public sealed class HleigAssistantKey : Button {
    public HleigAssistantKey() {
        Cursor = Cursors.Hand;
        TabStop = false;
        SetStyle(ControlStyles.UserPaint | ControlStyles.OptimizedDoubleBuffer, true);
    }

    protected override void OnPaint(PaintEventArgs e) {
        var g = e.Graphics;
        g.Clear(Color.FromArgb(27, 37, 51));
        int keyWidth = Math.Min(34, Math.Max(26, Width / 3));
        var key = new Rectangle(8, (Height - 22) / 2, keyWidth, 22);
        using (var fill = new SolidBrush(Color.FromArgb(65, 82, 105))) g.FillRectangle(fill, key);
        const TextFormatFlags centered = TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter;
        TextRenderer.DrawText(g, "F7", Font, key, Color.White, centered);
        var label = new Rectangle(key.Right + 7, 0, Width - key.Right - 14, Height);
        TextRenderer.DrawText(g, Text, Font, label, Color.FromArgb(229, 240, 255),
            TextFormatFlags.VerticalCenter | TextFormatFlags.NoPadding);
    }
}

'@
    $canvasUi = [IO.File]::ReadAllText((Join-Path $base 'CampaignCanvas.cs'))
    Add-Type -ReferencedAssemblies System.Windows.Forms,System.Drawing -TypeDefinition ($assistantUi + "
" + $canvasUi)
    [Hleig.Navigation.StoryLanguage]::Chinese = $navChinese
    [Hleig.Navigation.StoryLanguage]::PauseControl = ($Client -eq 'Godot')
}
$target = @{ Node = $SelectNode; Event = $null }
if ($ResumeEvent) {
    if (!$EnableAssistant -or !$SelectNode -or !$byId.ContainsKey($SelectNode) -or $StoryTree -or $LaunchUI) {
        throw $navText.SelectCard
    }
    $events = @($byId[$SelectNode].events | ForEach-Object { [IO.Path]::GetFileNameWithoutExtension($_) })
    if ($byId[$SelectNode].next.Count -gt 1) { $events += "choice-" + $SelectNode.ToLowerInvariant() }
    if ($ResumeEvent -notin $events) { throw $navText.SelectCard }
    $target.Event = $ResumeEvent
    $target.Clock = [Diagnostics.Stopwatch]::StartNew()
    $target.StartedUtcTicks = $JumpStartedUtcTicks
}
if ($StoryTree) {
    $selection = Show-StoryTree
    if (!$selection) { return }
    $Client = $selection.Client
    $SelectNode = $selection.Node
    $target = $selection
}
$transition = @{ View = $null }
try {
    if ($SelectNode -and $ProfileDirectory) { throw $navText.Independent }
    try {
        $game = [FrancoData]::Resolve($base, $false).Title
    } catch [IO.IOException] {
        throw $navText.DataRoot
    }
    if (!(Test-Path -LiteralPath (Join-Path $game 'default.xex') -PathType Leaf)) {
        throw $navText.NoData
    }
    do {
        $session = Invoke-GameSession $target $transition
        $target = $session.Next
        if ($target -and $target.Event -and $EnableAssistant) {
            # WinForms panels belong to the previous title's HWND. Start the next
            # session on its own STA, keeping the original launcher as its owner.
            $node = [string]$target.Node
            $event = [string]$target.Event
            if ($node -notmatch '^[0-9A-Za-z]+$' -or $event -notmatch '^[0-9A-Za-z_-]{1,64}$') {
                throw $navText.SelectCard
            }
            $started = [DateTime]::UtcNow.AddMilliseconds(-$target.Clock.ElapsedMilliseconds).Ticks
            $lang = if ($navChinese) { 'zh-CN' } else { 'en' }
            $args = @('-NoProfile','-STA','-ExecutionPolicy','Bypass','-File', ('"' + $PSCommandPath + '"'),
                '-EnableAssistant','-InterfaceLanguage',$lang,'-SelectNode',$node,'-ResumeEvent',$event,
                '-JumpStartedUtcTicks',[string]$started)
            $child = Start-Process -FilePath (Join-Path $PSHOME 'powershell.exe') -ArgumentList $args -WindowStyle Hidden -PassThru
            Close-JumpLoading $transition
            try {
                $child.WaitForExit()
                exit $child.ExitCode
            } finally { $child.Dispose() }
        }
    } while ($target)
    if ($PrepareOnly) { $session.Profile; return }
    exit $session.ExitCode
} catch {
    if (!$LaunchUI -and !$StoryTree) { throw }
    [void][Windows.Forms.MessageBox]::Show($_.Exception.Message, 'Dead Space Ignition Port')
    exit 1
} finally {
    Close-JumpLoading $transition
}

