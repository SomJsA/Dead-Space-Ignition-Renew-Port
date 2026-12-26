using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Globalization;
using System.IO;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;
using Microsoft.Win32;

internal sealed class LeaderboardLauncher
{
    // Serialized values: 0 retired preset, 1 user-defined server, 2 offline.
    public LeaderboardLauncher() { Mode = 2; }
    private static LeaderboardLauncher CustomOrOffline(LeaderboardLauncher saved)
    {
        return saved != null && saved.Mode == 1 && !String.IsNullOrWhiteSpace(saved.Address)
            ? saved : new LeaderboardLauncher();
    }
    internal static bool HasServer { get { return Load().Mode == 1; } }
    private static bool godotEdition;
    private static string Folder { get { return SettingsFolder(); } }
    private static string SettingsPath { get { return Path.Combine(Folder, "settings.json"); } }
    private static readonly JavaScriptSerializer Json = new JavaScriptSerializer();
    private static readonly byte[] TokenPurpose = Encoding.UTF8.GetBytes("HLEIG leaderboard token");
    private static readonly byte[] DevicePurpose = Encoding.UTF8.GetBytes("HLEIG leaderboard device");

    internal static void SetEdition(bool godot) { godotEdition = godot; }

    private static string SettingsFolder()
    {
        string configured = Environment.GetEnvironmentVariable("HLEIG_ONLINE_SETTINGS_DIR");
        if (!String.IsNullOrWhiteSpace(configured)) return Path.GetFullPath(configured);
        return Path.Combine(FrancoData.EditionDirectory(godotEdition), "Credentials");
    }

    internal static string OnlineGameProfile(bool godot)
    {
        return Path.Combine(FrancoData.EditionDirectory(godot), "Online");
    }

    private static string LegacyFolder
    {
        get { return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                                  "HLEIG-Ignition", "leaderboard"); }
    }

    private static bool CanMigrate { get { return false; } }

    public int Mode { get; set; }
    public string Address { get; set; }
    public string Token { get; set; }
    public string ProtectedToken { get; set; }
    public string Mask { get; set; }

    private bool Bound { get { return !String.IsNullOrEmpty(Mask); } }
    private string Origin { get { return Mode == 1 ? NormalizeOrigin(Address) : String.Empty; } }

    private byte[] SecretPurpose()
    {
        if (!Bound || !Mask.StartsWith("P", StringComparison.Ordinal)) return TokenPurpose;
        PlayerCenter(Origin);
        return Encoding.UTF8.GetBytes("SomJs grant v1\0" + Origin + "\0" + Mask
            + (godotEdition ? "\0godot" : "\0xbox"));
    }

    private static bool SomJsCredential(string raw)
    {
        return System.Text.RegularExpressions.Regex.IsMatch(raw, @"\A(?:SJ1-|sj[gsa]1_)",
            System.Text.RegularExpressions.RegexOptions.IgnoreCase | System.Text.RegularExpressions.RegexOptions.CultureInvariant);
    }

    private static LeaderboardLauncher Load()
    {
        string path = SettingsPath;
        bool migrate = !File.Exists(path) && CanMigrate;
        if (migrate) path = Path.Combine(LegacyFolder, "settings.json");
        if (!File.Exists(path)) return new LeaderboardLauncher();
        LeaderboardLauncher settings;
        try
        {
            settings = CustomOrOffline(Json.Deserialize<LeaderboardLauncher>(File.ReadAllText(path)));
            if (!String.IsNullOrWhiteSpace(settings.ProtectedToken))
                settings.Token = Encoding.UTF8.GetString(ProtectedData.Unprotect(
                    Convert.FromBase64String(settings.ProtectedToken), settings.SecretPurpose(), DataProtectionScope.CurrentUser));
            else if (SomJsCredential(settings.Token ?? "")) return new LeaderboardLauncher();
            if (settings.Bound && settings.Mask.StartsWith("P", StringComparison.Ordinal) && !settings.Paired)
                return new LeaderboardLauncher();
            if (!settings.Paired && SomJsCredential(settings.Token ?? "")) return new LeaderboardLauncher();
        }
        catch (CryptographicException) { return new LeaderboardLauncher(); }
        catch (FormatException) { return new LeaderboardLauncher(); }
        catch (ArgumentException) { return new LeaderboardLauncher(); }
        catch (InvalidOperationException) { return new LeaderboardLauncher(); }
        if (migrate) settings.Save();
        return settings;
    }

    private void Save()
    {
        Directory.CreateDirectory(Folder);
        string stage = Path.Combine(Folder, Guid.NewGuid().ToString("N") + ".tmp");
        try
        {
            string protectedToken = String.IsNullOrEmpty(Token) ? "" : Convert.ToBase64String(
                ProtectedData.Protect(Encoding.UTF8.GetBytes(Token), SecretPurpose(), DataProtectionScope.CurrentUser));
            File.WriteAllText(stage, Json.Serialize(new { Mode, Address, Mask, ProtectedToken = protectedToken }), Encoding.UTF8);
            if (File.Exists(SettingsPath)) File.Replace(stage, SettingsPath, null);
            else File.Move(stage, SettingsPath);
        }
        finally
        {
            if (File.Exists(stage)) File.Delete(stage);
        }
    }

    private static string NormalizeOrigin(string address)
    {
        if (String.IsNullOrWhiteSpace(address)) throw new FormatException();
        string raw = address.Trim();
        int start = raw.IndexOf("://", StringComparison.Ordinal);
        int slash = start < 0 ? -1 : raw.IndexOf('/', start + 3);
        string suffix = slash < 0 ? "" : raw.Substring(slash);
        bool mounted = suffix == "/hleig" || suffix == "/hleig/";
        Uri uri;
        if (start < 1 || raw.IndexOfAny(new[] { '?', '#', '@', '\\' }) >= 0
            || (!mounted && suffix != "" && suffix != "/")
            || !Uri.TryCreate(raw, UriKind.Absolute, out uri)
            || (uri.Scheme != "http" && uri.Scheme != "https") || String.IsNullOrEmpty(uri.Host)
            || uri.UserInfo.Length != 0 || uri.Query.Length != 0 || uri.Fragment.Length != 0
            || uri.Port == 0 || (mounted ? uri.AbsolutePath != suffix : uri.AbsolutePath != "/"))
            throw new FormatException();
        // Include the service name in saved settings, device identity and all API calls.
        return uri.GetLeftPart(UriPartial.Authority).ToLowerInvariant() + (mounted ? "/hleig" : "");
    }

    private bool Paired { get { return Bound && !String.IsNullOrEmpty(Token) && Token.StartsWith("sjg1_", StringComparison.Ordinal); } }

    private static string PlayerCenter(string address)
    {
        var uri = new Uri(NormalizeOrigin(address));
        if (uri.AbsolutePath != "/hleig" || (uri.Scheme != "https" && uri.Host != "127.0.0.1"))
            throw new FormatException();
        return uri.GetLeftPart(UriPartial.Authority) + "/accounts/";
    }

    private void Pair(string input, string root)
    {
        string code = input.Trim().ToUpperInvariant();
        if (!System.Text.RegularExpressions.Regex.IsMatch(code, @"\ASJ1(?:-[A-Z2-9]{5}){4}\z"))
            throw new FormatException();
        PlayerCenter(Origin);
        Token = "";
        var payload = new Dictionary<string, string> {
            { "game", "hleig" }, { "code", code }, { "platform", "windows" }, { "device", Device() }
        };
        var reply = Post("devices/redeem", Json.Serialize(payload), root);
        string grant = Convert.ToString(reply["token"]);
        string player = Convert.ToString(reply["public_id"]);
        string installation = Convert.ToString(reply["device_id"]);
        if (Convert.ToString(reply["game"]) != "hleig" ||
            !System.Text.RegularExpressions.Regex.IsMatch(grant, @"\Asjg1_[A-Za-z0-9_-]{43}\z") ||
            !System.Text.RegularExpressions.Regex.IsMatch(player, @"\AP[A-Z2-9]{10}\z") ||
            !System.Text.RegularExpressions.Regex.IsMatch(installation, @"\AD-[A-Z2-9]{10}\z"))
            throw new IOException();
        Token = grant;
        Mask = player + " / " + installation;
    }

    private static string NormalizeDigits(string input)
    {
        var digits = new StringBuilder(input.Length);
        for (int i = 0; i < input.Length; i++)
        {
            int digit = CharUnicodeInfo.GetDecimalDigitValue(input, i);
            if (digit < 0) throw new FormatException();
            digits.Append((char)('0' + digit));
            if (Char.IsSurrogatePair(input, i)) i++;
        }
        return digits.ToString();
    }

    private static bool ValidToken(string token)
    {
        if (token.Length > 512) return false;
        foreach (char value in token)
            if (value < 33 || value > 126) return false;
        return true;
    }

    private static string Hex(byte[] data)
    {
        return BitConverter.ToString(data).Replace("-", "").ToLowerInvariant();
    }

    private static byte[] DeviceSecret()
    {
        try
        {
            using (var registry = RegistryKey.OpenBaseKey(RegistryHive.LocalMachine, RegistryView.Registry64))
            using (var key = registry.OpenSubKey(@"SOFTWARE\Microsoft\Cryptography"))
            {
                Guid id;
                if (key != null && Guid.TryParse(key.GetValue("MachineGuid") as string, out id))
                {
                    using (var digest = SHA256.Create())
                        return digest.ComputeHash(Encoding.UTF8.GetBytes(
                            (godotEdition ? "hleig-windows-godot-device-v2\0" : "hleig-windows-device-v2\0") + id.ToString("D")));
                }
            }
        }
        catch (System.Security.SecurityException) { }
        catch (UnauthorizedAccessException) { }
        return InstallationSecret();
    }

    private static byte[] InstallationSecret()
    {
        Directory.CreateDirectory(Folder);
        var path = Path.Combine(Folder, "device-key.dpapi");
        if (!File.Exists(path))
        {
            string previous = Path.Combine(Folder, "device-key");
            if (CanMigrate && !File.Exists(previous)) previous = Path.Combine(LegacyFolder, "device-key");
            byte[] secret = File.Exists(previous) ? File.ReadAllBytes(previous) : new byte[32];
            if (!File.Exists(previous))
                using (var rng = RandomNumberGenerator.Create()) rng.GetBytes(secret);
            var stage = Path.Combine(Folder, Guid.NewGuid().ToString("N") + ".tmp");
            try
            {
                File.WriteAllBytes(stage, ProtectedData.Protect(secret, DevicePurpose, DataProtectionScope.CurrentUser));
                try { File.Move(stage, path); }
                catch (IOException) { if (!File.Exists(path)) throw; }
            }
            finally
            {
                if (File.Exists(stage)) File.Delete(stage);
            }
        }
        byte[] key = ProtectedData.Unprotect(File.ReadAllBytes(path), DevicePurpose, DataProtectionScope.CurrentUser);
        if (key.Length != 32) throw new IOException("Invalid leaderboard installation key.");
        return key;
    }

    private string Device()
    {
        using (var hmac = new HMACSHA256(DeviceSecret()))
            return Hex(hmac.ComputeHash(Encoding.ASCII.GetBytes(Origin)));
    }

    private string Credential(string root)
    {
        string token = Token ?? String.Empty;
        if (!ValidToken(token)) throw new FormatException();
        return token;
    }

    internal static bool HasPairedAccount { get { return Load().Paired; } }
    internal static void ConfigureGame(ProcessStartInfo game, string root)
    {
        foreach (var key in new[] { "HLEIG_LB_ORIGIN", "HLEIG_LB_DEVICE", "HLEIG_LB_TOKEN" })
            game.EnvironmentVariables.Remove(key);
        game.EnvironmentVariables["HLEIG_LB_MODE"] = "off";
        var saved = Load();
        if (!saved.Paired || saved.Mode != 1) return;
        game.EnvironmentVariables["HLEIG_LB_ORIGIN"] = saved.Origin;
        game.EnvironmentVariables["HLEIG_LB_DEVICE"] = saved.Device();
        game.EnvironmentVariables["HLEIG_LB_TOKEN"] = saved.Credential(root);
        game.EnvironmentVariables["HLEIG_LB_MODE"] = "active";
    }

    internal static RoomLobbyClient LoadRoomClient(string root, string data, bool godotMp1 = false)
    {
        var saved = Load();
        if (saved.Mode != 1) throw new RoomServerError("server_disabled");
        return new RoomLobbyClient(saved.Origin, saved.Credential(root),
            saved.Bound ? saved.Device() : null, RoomLobbyClient.Fingerprint(data),
            Path.Combine(root, "peer", "HLEIG-Peer.exe"), godotMp1);
    }

    private Dictionary<string, object> Post(string operation, string payload, string root)
    {
        bool deviceOperation = operation == "devices/redeem" || operation == "devices/release";
        string endpoint = deviceOperation ? PlayerCenter(Origin) + "v1/" : Origin + "/v2/xam/";
        var request = (HttpWebRequest)WebRequest.Create(endpoint + operation);
        request.Proxy = null;
        request.AllowAutoRedirect = false;
        request.KeepAlive = false;
        request.Timeout = 4000;
        request.ReadWriteTimeout = 2000;
        request.Method = "POST";
        request.ContentType = "application/json";
        request.Headers.Add("X-HLEIG-Platform", "windows");
        request.Headers.Add("X-HLEIG-Device", Device());
        string token = Credential(root);
        if (token.Length != 0) request.Headers[HttpRequestHeader.Authorization] = "Bearer " + token;
        var bytes = Encoding.UTF8.GetBytes(payload);
        request.ContentLength = bytes.Length;
        using (var output = request.GetRequestStream()) output.Write(bytes, 0, bytes.Length);
        using (var response = (HttpWebResponse)request.GetResponse())
        using (var stream = response.GetResponseStream())
        using (var reader = new StreamReader(stream, Encoding.UTF8))
        {
            var buffer = new char[4097];
            int count = reader.ReadBlock(buffer, 0, buffer.Length);
            if (response.StatusCode != HttpStatusCode.OK || count == buffer.Length) throw new IOException();
            return Json.Deserialize<Dictionary<string, object>>(new string(buffer, 0, count));
        }
    }

    private static bool HasStatus(Dictionary<string, object> reply, string expected)
    {
        object status;
        return reply != null && reply.TryGetValue("status", out status) && expected.Equals(status);
    }

    private void Unbind(string root)
    {
        if (Paired)
        {
            if (!HasStatus(Post("devices/release", "{}", root), "released")) throw new IOException();
            Token = "";
            Mode = 2;
            return;
        }
        if (!HasStatus(Post("unbind", "{}", root), "unbound")) throw new IOException();
    }

    private sealed class ReplacementRequired : IOException
    {
        public readonly string Ticket;
        public ReplacementRequired(string ticket) { Ticket = ticket; }
    }

    private void Bind(string digits, string root, string ticket)
    {
        string masked = digits.Length <= 6 ? "***"
            : digits.Substring(0, 3) + "***" + digits.Substring(digits.Length - 3);
        string code;
        using (var digest = SHA256.Create())
            code = Hex(digest.ComputeHash(Encoding.ASCII.GetBytes("hleig-code-v2\0" + Origin + "\0" + digits)));
        var payload = new Dictionary<string, string> { { "code_key", code }, { "masked_code", masked } };
        if (ticket != null) payload["replacement_ticket"] = ticket;
        var reply = Post("bind", Json.Serialize(payload), root);
        object value;
        if (HasStatus(reply, "replace_required") && reply.TryGetValue("replacement_ticket", out value))
        {
            var replacement = value as string;
            if (replacement != null && System.Text.RegularExpressions.Regex.IsMatch(replacement, "^[0-9a-f]{64}$"))
                throw new ReplacementRequired(replacement);
        }
        if (!HasStatus(reply, "bound")) throw new IOException();
        Mask = masked;
    }

    internal static void Show(Form parent, string root, bool chinese)
    {
        var saved = Load();
        using (var dialog = new Form {
            Text = chinese ? "公网联机与排行榜" : "Online play and leaderboards", ClientSize = new Size(590, 310),
            Font = parent.Font, BackColor = parent.BackColor, ForeColor = parent.ForeColor,
            AutoScaleMode = AutoScaleMode.Font,
            StartPosition = FormStartPosition.CenterParent, FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false, MinimizeBox = false
        })
        {
            bool bound = saved.Bound;
            var fields = new TableLayoutPanel { ColumnCount = 2, RowCount = 6, Dock = DockStyle.Fill,
                Padding = new Padding(18) };
            for (int i = 0; i < 4; ++i) fields.RowStyles.Add(new RowStyle(SizeType.Absolute, 40));
            fields.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            fields.RowStyles.Add(new RowStyle(SizeType.Absolute, 46));
            fields.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 33));
            fields.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 67));
            var mode = new ComboBox { Dock = DockStyle.Fill, DropDownStyle = ComboBoxStyle.DropDownList };
            mode.Items.AddRange(chinese ? new object[] { "关闭公网连接", "自定义服务器（旧版）", "玩家账号" }
                : new object[] { "Offline", "Custom server (legacy)", "Player account" });
            mode.SelectedIndex = saved.Paired ? 2 : saved.Mode == 1 ? 1 : 0;
            var origin = new TextBox { Dock = DockStyle.Fill, Text = saved.Address };
            var token = new TextBox { Dock = DockStyle.Fill, Text = saved.Paired ? "" : saved.Token, UseSystemPasswordChar = true };
            origin.TextChanged += delegate { token.Clear(); };
            var code = new TextBox { Dock = DockStyle.Fill, Text = saved.Mask };
            var status = new Label { Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleLeft,
                ForeColor = Color.FromArgb(181, 205, 212), AutoEllipsis = true };
            var action = new Button { AutoSize = true, Anchor = AnchorStyles.Right,
                MinimumSize = new Size(138, 36), FlatStyle = FlatStyle.Flat,
                ForeColor = parent.BackColor, BackColor = Color.FromArgb(116, 224, 205),
                Text = bound ? (chinese ? "注销本设备" : "Unbind this device")
                    : (chinese ? "保存／绑定" : "Save / bind") };
            action.FlatAppearance.BorderSize = 0;
            foreach (Control item in new Control[] { mode, origin, token, code })
            {
                item.BackColor = Color.FromArgb(33, 57, 68);
                item.ForeColor = parent.ForeColor;
                item.Margin = new Padding(4, 4, 0, 4);
            }
            AddRow(fields, 0, chinese ? "服务器" : "Server", mode);
            AddRow(fields, 1, chinese ? "服务器基址" : "Server base URL", origin);
            var tokenCaption = AddRow(fields, 2, chinese ? "自定义令牌" : "Custom token", token);
            var codeCaption = AddRow(fields, 3, chinese ? "数字识别码" : "Numeric code", code);
            fields.Controls.Add(status, 0, 4);
            fields.SetColumnSpan(status, 2);
            fields.Controls.Add(action, 1, 5);
            var center = new LinkLabel { Text = chinese ? "打开账号中心" : "Account Center",
                AutoSize = true, Anchor = AnchorStyles.Left, LinkColor = Color.FromArgb(116, 224, 205),
                ActiveLinkColor = Color.White, VisitedLinkColor = Color.FromArgb(116, 224, 205) };
            fields.Controls.Add(center, 0, 5);
            center.LinkClicked += delegate {
                try { Process.Start(new ProcessStartInfo(PlayerCenter(origin.Text) + (chinese ? "#zh" : "#en")) {
                    UseShellExecute = true }); }
                catch { status.Text = chinese ? "请先填写含 /hleig 的 HTTPS 地址。" : "Enter the HTTPS address including /hleig first."; }
            };
            Action update = delegate {
                bool account = mode.SelectedIndex == 2;
                mode.Enabled = !bound;
                origin.Enabled = !bound && mode.SelectedIndex != 0;
                token.Enabled = origin.Enabled;
                token.Visible = !account || !bound;
                code.Enabled = !bound && mode.SelectedIndex == 1;
                code.Visible = !account || bound;
                center.Visible = account;
                tokenCaption.Text = account && bound ? "" : account ? (chinese ? "一次性配对码" : "Pairing code")
                    : (chinese ? "自定义令牌" : "Custom token");
                codeCaption.Text = account ? (bound ? (chinese ? "游戏 / 设备编号" : "Game / device ID") : "")
                    : (chinese ? "数字识别码" : "Numeric code");
                action.Text = account ? (bound ? (chinese ? "撤销本机授权" : "Disconnect") : (chinese ? "连接账号" : "Connect"))
                    : bound ? (chinese ? "注销本设备" : "Unbind this device") : (chinese ? "保存／绑定" : "Save / bind");
                status.Text = account ? (bound
                    ? (chinese ? "在账号中心管理榜名和设备。撤销授权将保留成绩。" : "Manage names and devices in Account Center. Disconnecting keeps your scores.")
                    : (chinese ? "填写含 /hleig 的地址。请在账号中心生成配对码。"
                        : "Include /hleig. Get a one-time code in Account Center. Keep your password in the browser."))
                    : origin.Enabled ? (chinese ? "如地址含 /hleig，请保留它。不要加 /v1 或 /v2。"
                        : "Keep /hleig if supplied. Do not add /v1 or /v2.") : (chinese ? "公网服务已关闭。局域网仍可使用。" : "Online services are off. LAN remains available.");
            };
            update();
            mode.SelectedIndexChanged += delegate { token.Clear(); code.Clear(); update(); };
            action.Click += async delegate
            {
                bool account = mode.SelectedIndex == 2;
                action.Enabled = false;
                fields.Enabled = false;
                dialog.ControlBox = false;
                try
                {
                    if (bound)
                    {
                        await Task.Run(delegate { saved.Unbind(root); });
                        saved.Mask = "";
                    }
                    else
                    {
                        saved.Mode = mode.SelectedIndex == 0 ? 2 : 1;
                        saved.Address = origin.Text.Trim();
                        string entry = token.Text.Trim();
                        saved.Token = saved.Mode == 1 && !account ? entry : "";
                        saved.Mask = "";
                        string digits = saved.Mode == 2 || account ? "" : NormalizeDigits(code.Text);
                        if (saved.Mode == 1) saved.Address = NormalizeOrigin(saved.Address);
                        if (!ValidToken(saved.Token) || SomJsCredential(saved.Token)) throw new FormatException();
                        if (account)
                        {
                            await Task.Run(delegate { saved.Pair(entry, root); });
                        }
                        else if (digits.Length != 0)
                        {
                            string ticket = null;
                            for (;;)
                            {
                                try
                                {
                                    await Task.Run(delegate { saved.Bind(digits, root, ticket); });
                                    break;
                                }
                                catch (ReplacementRequired warning)
                                {
                                    var choice = MessageBox.Show(dialog,
                                        chinese ? "识别码已绑定 5 台设备。继续将移除最久未登录的设备，并清空该设备的排行榜成绩。"
                                            : "This code has five devices. Continuing removes the least recently signed-in device and erases its leaderboard scores.",
                                        chinese ? "替换已绑定设备？" : "Replace a bound device?",
                                        MessageBoxButtons.YesNo, MessageBoxIcon.Warning, MessageBoxDefaultButton.Button2);
                                    if (choice != DialogResult.Yes) return;
                                    ticket = warning.Ticket;
                                }
                            }
                        }
                    }
                    saved.Save();
                    dialog.Close();
                }
                catch (FormatException)
                {
                    status.Text = account ? (chinese ? "请检查含 /hleig 的 HTTPS 地址和 SJ1 配对码。" : "Check the HTTPS base including /hleig and your SJ1 code.")
                        : chinese ? "请检查地址、令牌及纯数字识别码。" : "Check the URL, token and digits-only code.";
                }
                catch (WebException error)
                {
                    using (var reply = error.Response as HttpWebResponse)
                        status.Text = account && reply != null && reply.StatusCode == HttpStatusCode.Unauthorized
                            ? (chinese ? "配对码无效或已过期。请重新生成。" : "Invalid or expired code. Generate a new one.")
                            : account && reply != null && reply.StatusCode == HttpStatusCode.Conflict
                            ? (chinese ? "请在账号安全中撤销一台设备后再配对。" : "Revoke a device under Account security before pairing.")
                            : reply != null && reply.StatusCode == HttpStatusCode.Conflict
                            ? (chinese ? "已达到设备上限，或本设备已绑定其他识别码。"
                                       : "Device limit reached, or this device is already bound.")
                            : (chinese ? "连接失败。请检查服务器及版本。" : "Check the connection and server version.");
                }
                catch (Exception)
                {
                    status.Text = chinese ? "无法保存排行榜设置。" : "Could not save leaderboard settings.";
                }
                finally
                {
                    if (!dialog.IsDisposed) { fields.Enabled = true; action.Enabled = true; dialog.ControlBox = true; }
                }
            };
            dialog.AcceptButton = action;
            dialog.Controls.Add(fields);
            dialog.ShowDialog(parent);
        }
    }

    private static Label AddRow(TableLayoutPanel fields, int row, string label, Control control)
    {
        var caption = new Label { Text = label, AutoSize = true, Anchor = AnchorStyles.Left };
        fields.Controls.Add(caption, 0, row);
        fields.Controls.Add(control, 1, row);
        return caption;
    }
}

// One credentials policy for the direct launcher and the F7 PowerShell host.
public static class CampaignScores
{
    public static bool Configure(ProcessStartInfo process, bool godot, bool normalCampaign)
    {
        var variables = process.EnvironmentVariables;
        foreach (string key in new System.Collections.ArrayList(variables.Keys))
            if (key.StartsWith("HLEIG_LB_", StringComparison.OrdinalIgnoreCase))
                variables.Remove(key);
        variables["HLEIG_LB_MODE"] = "off";
        if (!normalCampaign) return false;

        LeaderboardLauncher.SetEdition(godot);
        LeaderboardLauncher.ConfigureGame(process, String.Empty);
        return variables["HLEIG_LB_MODE"] == "active";
    }
}
