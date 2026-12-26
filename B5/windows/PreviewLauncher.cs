using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Text;
using System.Globalization;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;

internal sealed partial class PreviewLauncher : Form
{
    private readonly string root = AppDomain.CurrentDomain.BaseDirectory;
    private readonly bool godotRoom;
    private readonly CheckBox captions = new CheckBox { Checked = true, AutoSize = true };
    private readonly CheckBox assistant = new CheckBox { AutoSize = true };
    private readonly ComboBox interfaceLanguage = Choice();
    private readonly ComboBox captionLanguage = Choice();
    private readonly Button localPlay = new Button { Height = 40, Dock = DockStyle.Fill };
    private bool HasCampaign { get { return !godotRoom || File.Exists(Path.Combine(root, "Start-Campaign-Navigation.ps1")); } }
    private readonly Button play = new Button { Height = 40, Dock = DockStyle.Fill };
    private readonly Button importData = new Button { Dock = DockStyle.Fill };
    private readonly Button selectData = new Button { Dock = DockStyle.Fill };
    private readonly Button importSave = new Button { Dock = DockStyle.Fill };
    private readonly Button openProfile = new Button { Dock = DockStyle.Fill };
    private readonly Label dataStatus = new Label { Dock = DockStyle.Fill, AutoEllipsis = true };
#if HLEIG_REMOTE_LEADERBOARD
    private readonly Button leaderboard = new Button { Dock = DockStyle.Fill };
    private readonly Button multiplayer = new Button { Dock = DockStyle.Fill };
    private readonly Button hostLan = new Button { Dock = DockStyle.Fill };
    private readonly Button joinLan = new Button { Dock = DockStyle.Fill };
    private RoomLobby roomLobby;
#endif
    private readonly CheckBox controllerVibration = new CheckBox { AutoSize = true, Anchor = AnchorStyles.Left };
    private readonly Label title = new Label { AutoSize = true, UseCompatibleTextRendering = true };
    private readonly Label interfaceLabel = new Label { AutoSize = true };
    private readonly Label captionLabel = new Label { AutoSize = true };
    private readonly Label status = new Label { AutoSize = true };
    private readonly Timer timer = new Timer { Interval = 35 };
    private readonly PrivateFontCollection fonts = new PrivateFontCollection();
    private readonly object clock = new object();
    private string movie;
    private int milliseconds = -1;
    private Process game;
    private bool starting;
    private string godotTicket;
    private CaptionWindow overlay;
    private List<Cue> track = new List<Cue>();
    private string trackMovie;

    [STAThread]
    private static void Main(string[] args)
    {
        SetProcessDPIAware();
        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        string directory = AppDomain.CurrentDomain.BaseDirectory;
        // Do not auto-migrate the player's legacy online identity into a beta profile.
        if (String.IsNullOrWhiteSpace(Environment.GetEnvironmentVariable("HLEIG_DOCUMENTS_ROOT")))
            Environment.SetEnvironmentVariable("HLEIG_DOCUMENTS_ROOT", FrancoData.DocumentsRoot());
        bool godot = Array.IndexOf(args, "--godot-room") >= 0 || Directory.Exists(Path.Combine(directory, "godot-host"));
#if HLEIG_REMOTE_LEADERBOARD
        LeaderboardLauncher.SetEdition(godot);
#endif
        Application.Run(new PreviewLauncher(godot));
    }

    private PreviewLauncher(bool godotRoom)
    {
        this.godotRoom = godotRoom;
        BuildBetaLayout();
        if (!godotRoom)
        {
            localPlay.Click += async delegate
            {
                if (MessageBox.Show(this,
                    Chinese ? "请连接两只手柄。在游戏主菜单选 Multiplayer，按提示用第二只手柄加入。使用独立档案，不联网。"
                            : "Connect two controllers. Select Multiplayer at the main menu and join with the second controller. Uses a separate offline profile.",
                    localPlay.Text, MessageBoxButtons.OKCancel, MessageBoxIcon.Information) == DialogResult.OK)
                    await StartGame(null, true);
            };
        }
#if HLEIG_REMOTE_LEADERBOARD
        leaderboard.Click += delegate { LeaderboardLauncher.Show(this, root, Chinese); };
        multiplayer.Click += async delegate {
            try {
                if (!LeaderboardLauncher.HasServer) LeaderboardLauncher.Show(this, root, Chinese);
                if (LeaderboardLauncher.HasServer) await OpenRoomLobby(null);
            } catch (Exception) { status.Text = Chinese ? "无法读取服务器设置。" : "Cannot read server settings."; }
        };
        hostLan.Click += async delegate { await OpenLanRoom(true); };
        joinLan.Click += async delegate { await OpenLanRoom(false); };
#endif
        interfaceLanguage.SelectedIndex = CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "zh" ? 0 : 1;
        ReadSettings();
        assistant.Checked = HasCampaign && File.Exists(AssistantPath);
        controllerVibration.Checked = !File.Exists(VibrationOffPath);
        ApplyLanguage();
        interfaceLanguage.SelectedIndexChanged += delegate { ApplyLanguage(); SaveSettings(); };
        captionLanguage.SelectedIndexChanged += delegate { SaveSettings(); };
        captions.CheckedChanged += delegate { captionLanguage.Enabled = captions.Checked; SaveSettings(); };
        assistant.CheckedChanged += delegate { SaveAssistant(); };
        controllerVibration.CheckedChanged += delegate { SaveControllerVibration(); };
        captionLanguage.Enabled = captions.Checked;
        importData.Click += async delegate { await ImportGameData(); };
        selectData.Click += delegate { SelectExistingData(); };
        importSave.Click += delegate { ImportOldSave(); };
        openProfile.Click += delegate { OpenProfile(); };
        play.Click += async delegate { await StartCampaign(); };
        timer.Tick += delegate { PollGame(); };
        FormClosed += delegate { ClearGodotTicket(); if (overlay != null) overlay.Dispose(); fonts.Dispose(); };
    }

    private static ComboBox Choice()
    {
        var box = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Dock = DockStyle.Top };
        box.Items.AddRange(new object[] { "简体中文", "English" });
        box.SelectedIndex = 0;
        return box;
    }

    private bool Chinese { get { return interfaceLanguage.SelectedIndex == 0; } }
    private string EditionDirectory { get { return FrancoData.EditionDirectory(godotRoom); } }
    private string SettingsPath { get { return Path.Combine(EditionDirectory, "launcher-settings.txt"); } }
    private string AssistantPath { get { return Path.Combine(EditionDirectory, "assistant.enabled"); } }
    private string VibrationOffPath { get { return Path.Combine(EditionDirectory, "controller-vibration.off"); } }

    private void SaveControllerVibration()
    {
        try
        {
            Directory.CreateDirectory(EditionDirectory);
            if (controllerVibration.Checked) File.Delete(VibrationOffPath);
            else File.WriteAllText(VibrationOffPath, "1");
        }
        catch (Exception error)
        {
            if (!(error is IOException) && !(error is UnauthorizedAccessException)) throw;
            status.Text = Chinese ? "无法保存手柄振动设置" : "Could not save controller vibration";
        }
    }

    private string DataPath
    {
        get { return FrancoData.Resolve(root, true).Root; }
    }
    private string TitleRoot
    {
        get { return FrancoData.Resolve(root, true).Title; }
    }

    private void ReadSettings()
    {
        string path = File.Exists(SettingsPath) ? SettingsPath : Path.Combine(root, "launcher-settings.txt");
        if (!File.Exists(path)) return;
        try
        {
            var fields = File.ReadAllLines(path);
            if (fields.Length != 3) return;
            interfaceLanguage.SelectedIndex = fields[0] == "en" ? 1 : 0;
            captionLanguage.SelectedIndex = fields[1] == "en" ? 1 : 0;
            captions.Checked = fields[2] != "off";
        }
        catch (IOException) { }
    }

    private void SaveSettings()
    {
        try
        {
            Directory.CreateDirectory(EditionDirectory);
            File.WriteAllLines(SettingsPath, new[] { Chinese ? "zh-CN" : "en",
                captionLanguage.SelectedIndex == 0 ? "zh-CN" : "en", captions.Checked ? "on" : "off" });
        }
        catch (IOException) { status.Text = Chinese ? "无法保存设置" : "Could not save settings"; }
        catch (UnauthorizedAccessException) { status.Text = Chinese ? "无法保存设置" : "Could not save settings"; }
    }

    private void SaveAssistant()
    {
        try
        {
            Directory.CreateDirectory(EditionDirectory);
            if (assistant.Checked) File.WriteAllText(AssistantPath, "1");
            else File.Delete(AssistantPath);
        }
        catch (IOException) { status.Text = Chinese ? "无法保存助手设置" : "Could not save the assistant setting"; }
        catch (UnauthorizedAccessException) { status.Text = Chinese ? "无法保存助手设置" : "Could not save the assistant setting"; }
    }

    private void ApplyLanguage()
    {
        importData.Text = Chinese ? "导入 Franco.marker" : "Import Franco.marker";
        selectData.Text = Chinese ? "选择已有游戏数据" : "Locate game data";
        importSave.Text = Chinese ? "导入旧存档" : "Import campaign save";
        openProfile.Text = Chinese ? "打开我的资料目录" : "Open my data folder";
        interfaceLabel.Text = Chinese ? "启动器语言" : "Launcher language";
        captionLabel.Text = Chinese ? "剧情字幕语言" : "Subtitle language";
        captions.Text = Chinese ? "显示剧情字幕" : "Show story subtitles";
        assistant.Text = Chinese ? "启用助手" : "Enable assistant";
        localPlay.Text = Chinese ? "同屏双人" : "Local multiplayer";
        play.Text = Chinese ? "开始战役" : "Play campaign";
#if HLEIG_REMOTE_LEADERBOARD
        leaderboard.Text = Chinese ? "账号与排行榜" : "Account and leaderboards";
        multiplayer.Text = Chinese ? "公网联机" : "Online multiplayer";
        hostLan.Text = Chinese ? "创建局域网房间" : "Host LAN room";
        joinLan.Text = Chinese ? "加入局域网房间" : "Join LAN room";
#endif
        LocalizeBetaLayout();
        RefreshDataStatus();
    }

    private void RefreshDataStatus()
    {
        UpdateCaptionOptions();
        try
        {
            var location = FrancoData.Resolve(root, true);
            dataStatus.Text = File.Exists(Path.Combine(location.Title, "default.xex"))
                ? (Chinese ? "游戏数据 · " : "Game data · ") + location.Root
                : Chinese ? "请导入 Franco.marker 或选择已有游戏数据" : "Import Franco.marker or locate your game data";
        }
        catch (IOException error) { dataStatus.Text = error.Message; }
    }

    private async Task ImportGameData()
    {
        using (var dialog = new OpenFileDialog { Filter = "Franco.marker|*.marker|All files|*.*" })
        {
            if (dialog.ShowDialog(this) != DialogResult.OK) return;
            string file = dialog.FileName;
            EnableLaunchControls(false);
            starting = true;
            status.Text = Chinese ? "正在安装游戏数据…" : "Installing game data…";
            try
            {
                await Task.Run(() => InstallData(file));
                FrancoData.SelectDirectory(FrancoData.DataDirectory());
                status.Text = Chinese ? "游戏数据已就绪" : "Game data is ready";
            }
            catch (Exception error) { status.Text = error.Message; }
            finally { starting = false; EnableLaunchControls(true); RefreshDataStatus(); }
        }
    }

    private void InstallData(string file)
    {
        var info = new ProcessStartInfo("powershell.exe", "-NoProfile -ExecutionPolicy Bypass -File " +
            Quote(Path.Combine(root, "Install-Franco-Data.ps1")) + " -Package " + Quote(file))
            { UseShellExecute = false, CreateNoWindow = true, RedirectStandardError = true };
        using (var process = Process.Start(info))
        {
            string error = process.StandardError.ReadToEnd();
            process.WaitForExit();
            if (process.ExitCode != 0) throw new IOException(error.Trim());
        }
    }

    private void SelectExistingData()
    {
        using (var dialog = new FolderBrowserDialog { ShowNewFolderButton = false,
            Description = Chinese ? "选择已解压并包含 Franco.marker 的文件夹" : "Choose the extracted folder containing Franco.marker" })
        {
            if (dialog.ShowDialog(this) != DialogResult.OK) return;
            try { FrancoData.SelectDirectory(dialog.SelectedPath); status.Text = ""; }
            catch (Exception error) { status.Text = error.Message; }
            RefreshDataStatus();
        }
    }

    private void ImportOldSave()
    {
        using (var dialog = new FolderBrowserDialog { ShowNewFolderButton = false,
            Description = Chinese ? "选择此版本以前的 userdata 存档目录" : "Choose this frontend's previous userdata folder" })
        {
            if (dialog.ShowDialog(this) != DialogResult.OK) return;
            try
            {
                status.Text = FrancoData.ImportCampaign(dialog.SelectedPath, godotRoom)
                    ? (Chinese ? "存档已导入" : "Save imported")
                    : (Chinese ? "已有战役存档，已保留" : "The current campaign save was kept");
            }
            catch (Exception error) { status.Text = error.Message; }
        }
    }

    private void OpenProfile()
    {
        try
        {
            Directory.CreateDirectory(EditionDirectory);
            Process.Start(new ProcessStartInfo(EditionDirectory) { UseShellExecute = true });
        }
        catch (Exception error) { status.Text = error.Message; }
    }

    private async Task StartCampaign(bool storyTree = false)
    {
        if (!HasCampaign) return;
        if (!storyTree && !godotRoom && (!assistant.Checked || !File.Exists(Path.Combine(root, "Start-Campaign-Navigation.ps1")))) { await StartGame(); return; }
        if (game != null || starting) return;
#if HLEIG_REMOTE_LEADERBOARD
        if (roomLobby != null && roomLobby.Engaged) return;
#endif
        try
        {
            PrepareGameData();
            string arguments = "-NoProfile -STA -ExecutionPolicy Bypass -File " +
                Quote(Path.Combine(root, "Start-Campaign-Navigation.ps1")) + " -Client " +
                (godotRoom ? "Godot" : "Xbox") + (assistant.Checked ? " -EnableAssistant" : "") +
                (storyTree ? " -StoryTree" : "") + " -InterfaceLanguage " + (Chinese ? "zh-CN" : "en");
            var command = new ProcessStartInfo("powershell.exe", arguments)
                { WorkingDirectory = root, UseShellExecute = false, CreateNoWindow = true };
            ConfigureEngineData(command);
            if (overlay != null) { overlay.Dispose(); overlay = null; }
            game = Process.Start(command);
            EnableLaunchControls(false);
            timer.Start();
            Hide();
        }
        catch (Exception error) { status.Text = error.Message; }
    }

    private void ConfigureEngineData(ProcessStartInfo info)
    {
        info.EnvironmentVariables["HLEIG_CONTROLLER_VIBRATION"] = controllerVibration.Checked ? "1" : "0";
        if (!godotRoom) return;
        string directory = Path.Combine(EditionDirectory, "Engine");
        Directory.CreateDirectory(directory);
        info.EnvironmentVariables["APPDATA"] = directory;
    }

    private Font LoadFont(string name, float size)
    {
        string path;
        try { path = Path.Combine(DataPath, "fonts", name); }
        catch (IOException) { return new Font("Microsoft YaHei UI", size); }
        if (File.Exists(path))
        {
            try
            {
                using (var collection = new PrivateFontCollection())
                {
                    collection.AddFontFile(path);
                    string family = collection.Families[0].Name;
                    foreach (FontFamily known in fonts.Families)
                        if (known.Name == family) return new Font(known, size);
                    fonts.AddFontFile(path);
                    foreach (FontFamily known in fonts.Families)
                        if (known.Name == family) return new Font(known, size);
                }
            }
            catch (ArgumentException) { }
        }
        return new Font("Microsoft YaHei UI", size);
    }



    private void PrepareGameData()
    {
        if (File.Exists(Path.Combine(TitleRoot, "default.xex"))) return;
        throw new IOException(Chinese ? "请导入 Franco.marker 或选择已解压的游戏数据目录。" :
            "Import Franco.marker or select an existing game data folder.");
    }

    private void EnableLaunchControls(bool enabled)
    {
        stories.Enabled = play.Enabled = enabled && HasCampaign;
        localPlay.Enabled = enabled;
        controllerVibration.Enabled = enabled;
        importData.Enabled = selectData.Enabled = importSave.Enabled = enabled;
#if HLEIG_REMOTE_LEADERBOARD
        multiplayer.Enabled = hostLan.Enabled = joinLan.Enabled = enabled;
        leaderboard.Enabled = enabled;
#endif
    }

#if HLEIG_REMOTE_LEADERBOARD
    private async Task OpenLanRoom(bool hosting)
    {
        if (roomLobby != null)
        {
            roomLobby.Activate();
            return;
        }
        using (var options = new LanRoomOptions(Chinese, hosting))
            if (options.ShowDialog(this) == DialogResult.OK) await OpenRoomLobby(options);
    }

    private async Task OpenRoomLobby(LanRoomOptions lanOptions)
    {
        if (game != null || starting) return;
        if (roomLobby != null)
        {
            roomLobby.Activate();
            return;
        }
        starting = true;
        EnableLaunchControls(false);
        status.Text = Chinese ? "正在准备联机数据…" : "Preparing multiplayer…";
        RoomPeerProcess lanProcess = null;
        try
        {
            var client = await Task.Run(delegate
            {
                PrepareGameData();
                if (lanOptions != null)
                {
                    string fingerprint = RoomLobbyClient.Fingerprint(TitleRoot);
                    string executable = Path.Combine(root, "peer", "HLEIG-Peer.exe");
                    string displayedAddress = lanOptions.Hosting ? lanOptions.InterfaceAddress : lanOptions.RemoteAddress;
                    string endpoint = displayedAddress + ":" + lanOptions.Port.ToString(CultureInfo.InvariantCulture);
                    var ticket = new JavaScriptSerializer().Serialize(new {
                        transport = "lan", role = lanOptions.Hosting ? "host" : "guest",
                        @interface = lanOptions.InterfaceAddress, address = lanOptions.RemoteAddress,
                        port = lanOptions.Port,
                    });
                    lanProcess = RoomPeerProcess.Start(executable, ticket, true);
                    return new RoomLobbyClient(lanProcess.Origin, lanProcess.Token,
                        lanOptions.Hosting ? lanProcess.Token : null, fingerprint, executable, godotRoom, endpoint);
                }
                return LeaderboardLauncher.LoadRoomClient(root, TitleRoot, godotRoom);
            });
            if (IsDisposed) return;
            roomLobby = new RoomLobby(client, Chinese, StartGame);
            var lobbyProcess = lanProcess;
            roomLobby.FormClosed += delegate { roomLobby = null; if (lobbyProcess != null) lobbyProcess.Dispose(); };
            lanProcess = null;
            roomLobby.Show(this);
            if (lanOptions != null && !lanOptions.Hosting) roomLobby.SetInvite(lanOptions.InviteCode);
            status.Text = "";
        }
        catch (Exception)
        {
            if (!IsDisposed)
                status.Text = lanOptions == null
                    ? (Chinese ? "无法打开联机房间。请检查服务器设置及游戏数据。" : "Check the server settings and game data.")
                    : (Chinese ? "无法打开局域网大厅。请检查游戏数据、所选网卡和端口。" :
                        "Could not open the LAN lobby. Check the game data, selected adapter and port.");
        }
        finally
        {
            if (lanProcess != null) lanProcess.Dispose();
            starting = false;
            if (!IsDisposed) EnableLaunchControls(true);
        }
    }
#endif

    private Task<bool> StartGame(Action<ProcessStartInfo> configure = null) { return StartGame(configure, false); }

    private async Task<bool> StartGame(Action<ProcessStartInfo> configure, bool local)
    {
        if (game != null || starting) return false;
#if HLEIG_REMOTE_LEADERBOARD
        if (configure == null && roomLobby != null && roomLobby.Engaged)
        {
            status.Text = Chinese ? "请先离开联机房间。" : "Leave your online room first.";
            return false;
        }
#endif
        starting = true;
        EnableLaunchControls(false);
        status.Text = Chinese ? "正在准备游戏数据…" : "Preparing game data…";
        string language = captionLanguage.SelectedIndex == 0 ? "zh-CN" : "en";
        try
        {
            if (configure == null) await Task.Run((Action)PrepareGameData);
            if (IsDisposed) return false;
                var runtime = Path.Combine(root, "runtime");
            string profile;
#if HLEIG_REMOTE_LEADERBOARD
            if (configure != null)
                profile = roomLobby != null && roomLobby.IsLan
                    ? Path.Combine(EditionDirectory, "LAN") : LeaderboardLauncher.OnlineGameProfile(godotRoom);
            else
#endif
                profile = local ? Path.Combine(EditionDirectory, "LocalMultiplayer") : FrancoData.CampaignDirectory(root, godotRoom);
            string cache = Path.Combine(profile, "cache");
            Directory.CreateDirectory(cache);
            if (configure != null || local) PrepareOnlineProfile(profile, cache);
            var info = new ProcessStartInfo(Path.Combine(runtime, "ds_ignition.exe"),
                Quote("--title.game_root=" + TitleRoot) + " " + Quote("--app.user_root=" + profile) +
                " " + Quote("--lan.chinese_font=" + Path.Combine(DataPath, "fonts", "SweiShearSansCJKsc-Regular-story.ttf")) +
                " --kernel.license_mask=1 --hid.mnk_mode=true --ui.fullscreen=false --ui.window_width=1280" +
                " --ui.window_height=720 --ui.aspect_ratio=16:9 --gpu.frame_limit=60 --gpu.resolution_scale_x=1" +
                " --gpu.resolution_scale_y=1 --gpu.xenos.swap_post_effect=none")
                { UseShellExecute = false, WorkingDirectory = cache, RedirectStandardOutput = true };
            info.Arguments += " " + Quote("--app.cache_root=" + cache)
                + " --hid.drivers=xinput,sdl3 --hid.vibration=" + (controllerVibration.Checked ? "true" : "false");
            if (local)
            {
                info.Arguments = info.Arguments.Replace("--hid.mnk_mode=true", "--hid.mnk_mode=false");
                foreach (string key in new System.Collections.ArrayList(info.EnvironmentVariables.Keys))
                    if (key.StartsWith("HLEIG_ROOM_", StringComparison.OrdinalIgnoreCase) ||
                        key.StartsWith("HLEIG_LB_", StringComparison.OrdinalIgnoreCase))
                        info.EnvironmentVariables.Remove(key);
                info.EnvironmentVariables["HLEIG_LB_MODE"] = "off";
            }
            if (godotRoom)
            {
                info.FileName = Path.Combine(root, "Godot.exe");
                info.WorkingDirectory = cache;
                info.Arguments = "--path " + Quote(Path.Combine(root, "godot-host")) +
                    " --rendering-method gl_compatibility -- --windows-live " + Quote(TitleRoot) +
                    " " + Quote(profile) + " " + Quote(cache) + " --mp1-room";
            }
            info.EnvironmentVariables["HLEIG_PC_SUBTITLE_CLOCK"] = captions.Checked ? "1" : "0";
#if HLEIG_REMOTE_LEADERBOARD
            try
            {
                // Never authorize scores in local, LAN, or online multiplayer.
                CampaignScores.Configure(info, godotRoom, !local && configure == null);
            }
            catch (Exception)
            {
                MessageBox.Show(this, Chinese ? "排行榜设置无法读取，将离线启动。"
                    : "Leaderboard settings could not be loaded. Starting offline.", Text);
            }
#endif
            info.EnvironmentVariables.Remove("HLEIG_XBOX_HISTORY");
            if (configure == null && !local && !godotRoom)
                info.EnvironmentVariables["HLEIG_XBOX_HISTORY"] = Path.Combine(profile, ".hleig-story-history");
            if (configure != null) configure(info);
            if (godotRoom) StageGodotTicket(info, profile);
            ConfigureEngineData(info);
            if (overlay != null) overlay.Dispose();
            overlay = new CaptionWindow(LoadFont("SweiShearSansCJKsc-Regular-story.ttf", 18), language);
            lock (clock) { movie = null; milliseconds = -1; }
            trackMovie = null;
            game = new Process { StartInfo = info };
            game.OutputDataReceived += ReadClock;
            game.Start();
            PortGameWindow.Follow(game, root, godotRoom);
            game.BeginOutputReadLine();
            timer.Start();
            Hide();
            return true;
        }
        catch (Exception error)
        {
            ClearGodotTicket();
            if (game != null) { game.Dispose(); game = null; }
            status.Text = Chinese ? "无法启动游戏" : "Could not start the game";
            MessageBox.Show(this, error.Message, Text, MessageBoxButtons.OK, MessageBoxIcon.Error);
            return false;
        }
        finally
        {
            starting = false;
            if (game == null && !IsDisposed) EnableLaunchControls(true);
        }
    }

    private void PrepareOnlineProfile(string profile, string cache)
    {
        Directory.CreateDirectory(cache);
        string seed = Path.Combine(root, "story-seed");
        string content = Path.Combine(profile, "B13EBABEBABEBABE", "58410A7B");
        string data = Path.Combine(content, "00000001", "SaveGame", "vt3_save.bin");
        string header = Path.Combine(content, "Headers", "00000001", "SaveGame.header");
        string dataSeed = Path.Combine(seed, "vt3_save.bin");
        string headSeed = Path.Combine(seed, "SaveGame.header");
        if (!ProfileSize(dataSeed, 2048) || !ProfileSize(headSeed, 328))
            throw new IOException(Chinese ? "联机初始存档不完整，请重新解压程序包。" :
                "The multiplayer starter is incomplete. Extract a clean copy of the program.");
        if (!(File.Exists(data) && File.Exists(header)))
        {
            if (!MatchesOrMissing(data, dataSeed) || !MatchesOrMissing(header, headSeed)) throw ProfileError();
            CopyMissing(headSeed, header);
            CopyMissing(dataSeed, data);
        }
        if (!ProfileSize(data, 2048) || !ProfileSize(header, 328)) throw ProfileError();
    }

    private IOException ProfileError()
    {
        return new IOException(Chinese ? "多人存档不完整，已保留原文件。请先备份再恢复。" :
            "Multiplayer save is incomplete. Original files preserved. Back up before restoring.");
    }

    private static bool ProfileSize(string file, long size)
    {
        return File.Exists(file) && new FileInfo(file).Length == size;
    }

    private static bool MatchesOrMissing(string path, string seed)
    {
        if (!File.Exists(path)) return true;
        if (!ProfileSize(path, new FileInfo(seed).Length)) return false;
        byte[] a = File.ReadAllBytes(path), b = File.ReadAllBytes(seed);
        for (int i = 0; i < a.Length; ++i) if (a[i] != b[i]) return false;
        return true;
    }

    private static void CopyMissing(string source, string output)
    {
        if (File.Exists(output)) return;
        Directory.CreateDirectory(Path.GetDirectoryName(output));
        string stage = output + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            File.Copy(source, stage);
            try { File.Move(stage, output); }
            catch (IOException) { if (!File.Exists(output)) throw; }
        }
        finally { File.Delete(stage); }
    }

    private void StageGodotTicket(ProcessStartInfo info, string profile)
    {
        var env = info.EnvironmentVariables;
        var path = Path.Combine(profile, "mp1-room-ticket.json");
        var ticket = new JavaScriptSerializer().Serialize(new
        {
            origin = env["HLEIG_ROOM_ORIGIN"], token = env["HLEIG_ROOM_TOKEN"],
            room = env["HLEIG_ROOM_ID"], key = env["HLEIG_ROOM_KEY"],
            round = Int32.Parse(env["HLEIG_ROOM_ROUND"], CultureInfo.InvariantCulture),
            seat = Int32.Parse(env["HLEIG_ROOM_SEAT"], CultureInfo.InvariantCulture),
            device_platform = "windows", mode = "hardware-crack", level = 1,
        });
        using (var stream = new FileStream(path, FileMode.CreateNew, FileAccess.Write))
        {
            godotTicket = path;
            using (var writer = new StreamWriter(stream, new UTF8Encoding(false))) writer.Write(ticket);
        }
    }

    private void ClearGodotTicket()
    {
        if (godotTicket == null) return;
        try { File.Delete(godotTicket); }
        catch (IOException) { }
        godotTicket = null;
    }

    private static string Quote(string value) { return "\"" + value + "\""; }

    private void ReadClock(object sender, DataReceivedEventArgs args)
    {
        string line = args.Data;
        if (line == null || !line.StartsWith("HLEIG_CAPTION ", StringComparison.Ordinal)) return;
        lock (clock)
        {
            if (line.StartsWith("HLEIG_CAPTION start ", StringComparison.Ordinal))
            {
                movie = Path.GetFileNameWithoutExtension(line.Substring(20));
                milliseconds = -1;
            }
            else if (line.StartsWith("HLEIG_CAPTION time ", StringComparison.Ordinal))
            {
                int value;
                if (int.TryParse(line.Substring(19), out value)) milliseconds = value;
            }
            else if (line == "HLEIG_CAPTION end") { movie = null; milliseconds = -1; }
        }
    }

    private void PollGame()
    {
        if (game.HasExited)
        {
            ClearGodotTicket();
            if (overlay != null) overlay.Hide();
            timer.Stop();
            int exitCode = game.ExitCode;
            game.Dispose();
            game = null;
            status.Text = exitCode == 0 ? "" : (Chinese ? "游戏已退出，代码 " : "Game exited with code ") + exitCode;
            EnableLaunchControls(true);
            Show();
#if HLEIG_REMOTE_LEADERBOARD
            if (roomLobby != null) roomLobby.GameExited(this);
#endif
            return;
        }
        if (overlay == null) return;
        string name;
        int position;
        lock (clock) { name = movie; position = milliseconds; }
        if (name == null) { overlay.Hide(); trackMovie = null; return; }
        if (trackMovie != name)
        {
            trackMovie = name;
            track = Cue.Load(Path.Combine(DataPath, "host_movies",
                name + "." + overlay.Language + ".srt"));
        }
        var cue = track.Find(item => item.Start <= position && position < item.End);
        IntPtr hwnd = GetForegroundWindow();
        uint pid;
        GetWindowThreadProcessId(hwnd, out pid);
        if (cue == null || pid != game.Id) { overlay.Hide(); return; }
        Rect client;
        var origin = new Point(0, 0);
        if (GetClientRect(hwnd, out client) && ClientToScreen(hwnd, ref origin))
            overlay.Render(cue.Text, new Rectangle(origin, new Size(client.Right, client.Bottom)));
    }

    private sealed class Cue
    {
        public int Start, End;
        public string Text;

        public static List<Cue> Load(string path)
        {
            var result = new List<Cue>();
            if (!File.Exists(path)) return result;
            foreach (string block in Regex.Split(File.ReadAllText(path).Replace("\r", "").Trim(), "\n\n+"))
            {
                string[] lines = block.Split(new[] { '\n' }, 3);
                if (lines.Length != 3) continue;
                string[] times = lines[1].Split(new[] { " --> " }, StringSplitOptions.None);
                TimeSpan start, end;
                if (times.Length == 2 && ParseTime(times[0], out start) && ParseTime(times[1], out end))
                    result.Add(new Cue { Start = (int)start.TotalMilliseconds, End = (int)end.TotalMilliseconds,
                                         Text = lines[2] });
            }
            return result;
        }

        private static bool ParseTime(string text, out TimeSpan time)
        {
            return TimeSpan.TryParseExact(text, @"hh\:mm\:ss\,fff", CultureInfo.InvariantCulture, out time);
        }
    }

    private sealed class CaptionWindow : Form
    {
        public readonly string Language;
        private readonly Label label;
        public CaptionWindow(Font font, string language)
        {
            Language = language;
            FormBorderStyle = FormBorderStyle.None;
            ShowInTaskbar = false;
            StartPosition = FormStartPosition.Manual;
            BackColor = Color.Black;
            TopMost = true;
            Opacity = 0.87;
            label = new Label { Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleCenter,
                ForeColor = Color.White, Font = font, UseCompatibleTextRendering = true, Padding = new Padding(10) };
            Controls.Add(label);
        }
        protected override bool ShowWithoutActivation { get { return true; } }
        protected override CreateParams CreateParams
        {
            get { var p = base.CreateParams; p.ExStyle |= 0x080000a0; return p; }
        }
        public void Render(string text, Rectangle gameBounds)
        {
            int width = Math.Max(120, (int)(gameBounds.Width * 0.82));
            if (label.Text != text) label.Text = text;
            int height = Math.Max(40, label.GetPreferredSize(new Size(width, 0)).Height);
            var next = new Rectangle(gameBounds.Left + (gameBounds.Width - width) / 2,
                gameBounds.Bottom - Math.Max(16, gameBounds.Height / 18) - height, width, height);
            if (Bounds != next) Bounds = next;
            if (!Visible) Show();
        }
    }

    [StructLayout(LayoutKind.Sequential)] private struct Rect { public int Left, Top, Right, Bottom; }
    [DllImport("user32.dll")] private static extern bool SetProcessDPIAware();
    [DllImport("user32.dll")] private static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr hwnd, out uint pid);
    [DllImport("user32.dll")] private static extern bool GetClientRect(IntPtr hwnd, out Rect rect);
    [DllImport("user32.dll")] private static extern bool ClientToScreen(IntPtr hwnd, ref Point point);
}
