using System;
using System.Drawing;
using System.IO;
using System.Windows.Forms;

// One native launcher for the two desktop frontends. Network actions never run on load.
internal sealed partial class PreviewLauncher
{
    private static readonly Color Ink = Color.FromArgb(14, 27, 35);
    private static readonly Color Surface = Color.FromArgb(23, 41, 51);
    private static readonly Color ButtonFill = Color.FromArgb(33, 57, 68);
    private static readonly Color TextLight = Color.FromArgb(236, 245, 246);
    private static readonly Color TextFaint = Color.FromArgb(181, 205, 212);
    private static readonly Color Mint = Color.FromArgb(116, 224, 205);
    private readonly TableLayoutPanel extra = Grid(2, 38);
    private readonly Button guide = new Button(), back = new Button();
    private readonly Label hint = new Label(), guideTitle = new Label();
    private readonly Label[] guideHeads = { new Label(), new Label(), new Label(), new Label() };
    private readonly Label[] guideSteps = { new Label(), new Label(), new Label(), new Label() };
    private readonly Label versionLabel = new Label();
    private readonly Label storyHeading = new Label();
    private readonly Label netHeading = new Label();
    private readonly Label serverHeading = new Label();
    private readonly Button stories = new Button();
    private readonly ToolTip detailsTip = new ToolTip { AutoPopDelay = 10000 };
    private readonly TableLayoutPanel dataActions = new TableLayoutPanel();

    private static void SetLabel(Label label, Color color, ContentAlignment alignment)
    {
        label.AutoSize = false;
        label.AutoEllipsis = true;
        label.Dock = DockStyle.Fill;
        label.Margin = new Padding(3, 0, 3, 0);
        label.TextAlign = alignment;
        label.ForeColor = color;
        label.UseMnemonic = false;
    }

    private static TableLayoutPanel Grid(int columns, params int[] heights)
    {
        var panel = new TableLayoutPanel { Dock = DockStyle.Fill, Margin = Padding.Empty,
            Padding = Padding.Empty, ColumnCount = columns, RowCount = heights.Length };
        for (int i=0; i<columns; ++i) panel.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f/columns));
        foreach (int h in heights) panel.RowStyles.Add(new RowStyle(SizeType.Absolute, h));
        return panel;
    }

    private static void PaintButton(Button button, bool primary)
    {
        button.FlatStyle = FlatStyle.Flat;
        button.FlatAppearance.BorderSize = 1;
        button.FlatAppearance.BorderColor = primary ? Mint : Color.FromArgb(57, 83, 94);
        button.FlatAppearance.MouseOverBackColor = primary ? Color.FromArgb(157, 239, 222) : Color.FromArgb(46, 79, 91);
        button.FlatAppearance.MouseDownBackColor = primary ? Color.FromArgb(88, 200, 182) : Ink;
        button.UseVisualStyleBackColor = false;
        button.BackColor = primary ? Mint : ButtonFill;
        button.ForeColor = primary ? Ink : TextLight;
        button.Dock = DockStyle.Fill;
        button.Margin = new Padding(3, 4, 3, 4);
    }

    private void BuildBetaLayout()
    {
        SuspendLayout();
        BackColor = Ink;
        ForeColor = TextLight;
        Font = new Font("Segoe UI", 10, FontStyle.Regular);
        StartPosition = FormStartPosition.CenterScreen;
        Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        AutoScaleDimensions = new SizeF(96, 96);
        AutoScaleMode = AutoScaleMode.Dpi;
        ClientSize = new Size(716, 559);
        MinimumSize = new Size(520, 360);
        MaximizeBox = false;
        AutoScroll = true;

        var body = Grid(1, 62, 32, 50, 15, 241, 12, 42, 38, 37);
        body.Dock = DockStyle.Top;
        body.Height = 559;
        body.MinimumSize = new Size(650, 559);
        body.Padding = new Padding(24, 14, 24, 16);
        var heading = Grid(2, 62);
        heading.ColumnStyles[0].Width = 73;
        heading.ColumnStyles[1].Width = 27;
        SetLabel(title, TextLight, ContentAlignment.MiddleLeft);
        title.Font = new Font("Segoe UI Semibold", 21, FontStyle.Regular);
        title.UseCompatibleTextRendering = false;
        SetLabel(versionLabel, Mint, ContentAlignment.MiddleRight);
        versionLabel.Font = new Font("Segoe UI Semibold", 10, FontStyle.Regular);
        versionLabel.Text = godotRoom ? "GODOT   /   B5-W1" : "XBOX   /   B5-W1";
        heading.Controls.Add(title, 0, 0);
        heading.Controls.Add(versionLabel, 1, 0);
        body.Controls.Add(heading, 0, 0);
        SetLabel(dataStatus, TextFaint, ContentAlignment.MiddleLeft);
        dataStatus.TextChanged += delegate { detailsTip.SetToolTip(dataStatus, dataStatus.Text); };
        body.Controls.Add(dataStatus, 0, 1);
        dataActions.Dock = DockStyle.Fill;
        dataActions.Margin = Padding.Empty;
        dataActions.RowCount = 1;
        dataActions.ColumnCount = 3;
        foreach (int w in new[] {34, 33, 33}) dataActions.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, w));
        dataActions.Controls.Add(importData, 0, 0);
        dataActions.Controls.Add(selectData, 1, 0);
        dataActions.Controls.Add(openProfile, 2, 0);
        body.Controls.Add(dataActions, 0, 2);

        var panels = Grid(2, 241);
        var campaign = Grid(2, 35, 54, 44, 44, 34);
        var rooms = Grid(2, 35, 54, 44, 34, 44);
        foreach (var panel in new[] {campaign, rooms})
        {
            panel.Padding = new Padding(13, 9, 13, 13);
            panel.BackColor = Surface;
        }
        campaign.Margin = new Padding(0, 0, 6, 0);
        rooms.Margin = new Padding(6, 0, 0, 0);
        foreach (Label label in new[] {storyHeading, netHeading, serverHeading})
            SetLabel(label, label == serverHeading ? TextFaint : Mint, ContentAlignment.MiddleLeft);
        storyHeading.Font = netHeading.Font = new Font("Segoe UI Semibold", 11, FontStyle.Regular);
        campaign.Controls.Add(storyHeading, 0, 0); campaign.SetColumnSpan(storyHeading, 2);
        campaign.Controls.Add(play, 0, 1); campaign.SetColumnSpan(play, 2);
        campaign.Controls.Add(stories, 0, 2); campaign.SetColumnSpan(stories, 2);
        campaign.Controls.Add(importSave, 0, 3);
        if (godotRoom) campaign.SetColumnSpan(importSave, 2);
        else campaign.Controls.Add(localPlay, 1, 3);
        campaign.Controls.Add(assistant, 0, 4); campaign.SetColumnSpan(assistant, 2);
        assistant.Anchor = AnchorStyles.Left;
        stories.Click += async delegate { await StartCampaign(true); };

        rooms.Controls.Add(netHeading, 0, 0); rooms.SetColumnSpan(netHeading, 2);
        rooms.Controls.Add(hostLan, 0, 1); rooms.SetColumnSpan(hostLan, 2);
        rooms.Controls.Add(joinLan, 0, 2); rooms.SetColumnSpan(joinLan, 2);
        rooms.Controls.Add(serverHeading, 0, 3); rooms.SetColumnSpan(serverHeading, 2);
        rooms.Controls.Add(leaderboard, 0, 4);
        rooms.Controls.Add(multiplayer, 1, 4);
        panels.Controls.Add(campaign, 0, 0);
        panels.Controls.Add(rooms, 1, 0);
        body.Controls.Add(panels, 0, 4);
        foreach (var button in new[] {importData, selectData, openProfile, play, stories, importSave, localPlay,
                                       hostLan, joinLan, leaderboard, multiplayer})
            PaintButton(button, button == play);
        play.Font = new Font("Segoe UI Semibold", 11, FontStyle.Regular);

        var settings = Grid(4, 42);
        SetLabel(interfaceLabel, TextFaint, ContentAlignment.MiddleLeft);
        PaintButton(guide, false);
        foreach (ComboBox combo in new[] {interfaceLanguage, captionLanguage})
        {
            combo.Dock = DockStyle.None;
            combo.Anchor = AnchorStyles.Left | AnchorStyles.Right;
            combo.FlatStyle = FlatStyle.Flat;
            combo.BackColor = ButtonFill;
            combo.ForeColor = TextLight;
        }
        settings.Controls.Add(interfaceLabel, 0, 0); settings.Controls.Add(interfaceLanguage, 1, 0);
        controllerVibration.ForeColor = TextLight;
        settings.Controls.Add(controllerVibration, 2, 0);
        settings.Controls.Add(guide, 3, 0);
        body.Controls.Add(settings, 0, 6);
        captions.Anchor = AnchorStyles.Left;
        extra.Controls.Add(captions, 0, 0);
        extra.Controls.Add(captionLanguage, 1, 0);
        SetLabel(hint, TextFaint, ContentAlignment.MiddleLeft);
        var stack = new Panel { Dock = DockStyle.Fill, Margin = Padding.Empty };
        stack.Controls.Add(extra);
        stack.Controls.Add(hint);
        assistant.CheckedChanged += delegate { UpdateCaptionOptions(); };
        body.Controls.Add(stack, 0, 7);
        SetLabel(status, Mint, ContentAlignment.MiddleLeft);
        status.TextChanged += delegate { detailsTip.SetToolTip(status, status.Text); };
        body.Controls.Add(status, 0, 8);
        AddGuide(body);
        Controls.Add(body);
        FormClosed += delegate { detailsTip.Dispose(); };
        ResumeLayout(true);
    }

    private void UpdateCaptionOptions()
    {
        bool available = false;
        if (!godotRoom && !assistant.Checked)
        {
            try
            {
                string folder = Path.Combine(DataPath, "host_movies");
                if (Directory.Exists(folder))
                {
                    foreach (string file in Directory.EnumerateFiles(folder, "*.srt", SearchOption.TopDirectoryOnly))
                    {
                        if (file.EndsWith(".en.srt", StringComparison.OrdinalIgnoreCase)
                           || file.EndsWith(".zh-CN.srt", StringComparison.OrdinalIgnoreCase))
                        {
                            available = true;
                            break;
                        }
                    }
                }
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }
        extra.Visible = available;
        hint.Visible = !available;
    }

    private void AddGuide(TableLayoutPanel body)
    {
        var page = Grid(1, 60, 92, 98, 122, 105, 42);
        page.Dock = DockStyle.Top;
        page.Height = 559;
        page.MinimumSize = new Size(650, 559);
        page.Padding = new Padding(24, 14, 24, 16);
        // Scale both visible panels once on creation, before hiding the second page.
        Load += delegate { page.Hide(); };
        SetLabel(guideTitle, TextLight, ContentAlignment.MiddleLeft);
        guideTitle.Font = new Font("Segoe UI Semibold", 18, FontStyle.Regular);
        page.Controls.Add(guideTitle, 0, 0);
        for (int i = 0; i < guideSteps.Length; ++i)
        {
            var row = Grid(2, new int[] {92, 98, 122, 105}[i] - 8);
            row.ColumnStyles[0].Width = 23;
            row.ColumnStyles[1].Width = 77;
            row.Margin = new Padding(0, 0, 0, 8);
            row.BackColor = Surface;
            SetLabel(guideHeads[i], Mint, ContentAlignment.MiddleLeft);
            SetLabel(guideSteps[i], TextLight, ContentAlignment.MiddleLeft);
            guideHeads[i].Padding = new Padding(14, 0, 0, 0);
            guideSteps[i].Padding = new Padding(0, 0, 12, 0);
            row.Controls.Add(guideHeads[i], 0, 0);
            row.Controls.Add(guideSteps[i], 1, 0);
            page.Controls.Add(row, 0, i+1);
        }
        PaintButton(back, true);
        page.Controls.Add(back, 0, 5);
        Controls.Add(page);
        guide.Click += delegate {
            body.Hide();
            page.Show();
            back.Select();
            AutoScrollPosition = Point.Empty;
            CancelButton = back;
        };
        back.Click += delegate {
            CancelButton = null;
            page.Hide();
            body.Show();
            guide.Select();
            AutoScrollPosition = Point.Empty;
        };
    }

    private void LocalizeGuide()
    {
        string edition = godotRoom ? "Godot" : "Xbox";
        guide.Text = Chinese ? "快速指南" : "Quick guide";
        back.Text = Chinese ? "返回启动器" : "Back to launcher";
        guideTitle.Text = guide.Text + "    /    " + edition;
        hint.Text = Chinese
            ? "两个版本可共用游戏数据。战役存档和联机资料分开保存。"
            : "Both editions share game data. Campaign and multiplayer saves stay separate.";
        guideHeads[0].Text = Chinese ? "01   游戏数据" : "01   Game data";
        guideSteps[0].Text = Chinese
            ? "首次启动时导入自己的 Franco.marker。已解压过，点“选择已有游戏数据”并选中含 Franco.marker 的目录，另一版本可沿用。"
            : "Import your own Franco.marker once. If already unpacked, choose Locate game data and select the folder containing Franco.marker. Both editions can use that folder.";
        guideHeads[1].Text = Chinese ? "02   剧情树" : "02   Story tree";
        guideSteps[1].Text = (Chinese
            ? "打开剧情树，选章节，再点卡片并确认跳转。跳转使用独立存档。"
            : "Choose a chapter, select a card and confirm the jump. Jumps use separate saves. ")
            + (godotRoom
                ? (Chinese ? "先在战役中看过相应剧情、分支或小游戏才能跳转。" : "Visit each film, choice or minigame in the campaign to unlock it.")
                : (Chinese ? "看过影片、分支或小游戏后才可跳转。启用助手后，按 F7 可跳过当前小游戏。" : "Visit each event to unlock it. Enable the assistant and press F7 to skip the current minigame."));
        guideHeads[2].Text = Chinese ? "03   局域网" : "03   LAN";
        guideSteps[2].Text = Chinese
            ? "两台设备选择能互通的网卡。房主创建房间，私下分享地址、端口和邀请码。另一方加入，房主点“接受加入”。双方准备后由房主开始硬件破解 1。局域网无需账号。"
            : "Choose adapters on the same network. Host a room and share the address, port and invite privately. The guest joins, then the host selects Accept guest. Both players ready up before the host starts Hardware Crack 1. No LAN account required.";
        guideHeads[3].Text = Chinese ? "04   升级" : "04   Updates";
        guideSteps[3].Text = (Chinese
            ? "更新时把程序解压到新目录。点“打开存档目录”备份本版资料。公网默认关闭。使用账号与排行榜配对。"
            : "Extract updates to a new folder. Use Open save folder to back up this edition. Online play is off by default. Pair under Account and leaderboards.") +
            Environment.NewLine + (Chinese ? "文档" : "Documents") + @"\HLEIG\PrivateTest\" + edition;
    }

    private void LocalizeBetaLayout()
    {
        LocalizeGuide();
        Text = "Dead Space Ignition Port · " + (godotRoom ? "Godot" : "Xbox") + " B5-W1";
        title.Text = "Dead Space Ignition Port";
        storyHeading.Text = Chinese ? "故事模式" : "Story";
        netHeading.Text = Chinese ? "局域网  /  硬件破解 1" : "LAN  /  Hardware Crack 1";
        stories.Text = Chinese ? "剧情树" : "Story tree";
        serverHeading.Text = Chinese ? "公网服务（可选）" : "Online services (optional)";
        controllerVibration.Text = Chinese ? "手柄振动" : "Controller rumble";
        detailsTip.SetToolTip(assistant, Chinese ? "按 F7 或同时按下两根摇杆展开或收起助手。"
            : "Press F7 or click both sticks to show or hide the assistant.");
        interfaceLanguage.AccessibleName = Chinese ? "界面语言" : "Interface language";
        captionLanguage.AccessibleName = Chinese ? "剧情字幕语言" : "Story subtitle language";
        importSave.Text = Chinese ? "导入存档" : "Import save";
        openProfile.Text = Chinese ? "打开存档目录" : "Open save folder";
        localPlay.Text = Chinese ? "同屏双人" : "Two controllers";
        assistant.Text = Chinese ? "启用助手    F7" : "Enable assistant    F7";
        leaderboard.Text = Chinese ? "账号与排行榜" : "Account and leaderboards";
        multiplayer.Text = Chinese ? "进入大厅" : "Open lobby";
    }
}
