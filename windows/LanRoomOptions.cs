using System;
using System.Drawing;
using System.Globalization;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Windows.Forms;

internal sealed class LanRoomOptions : Form
{
    private const int DefaultPort = 27878;
    private readonly ComboBox addresses = new ComboBox { Width = 420, DropDownStyle = ComboBoxStyle.DropDownList };
    private readonly TextBox endpoint = new TextBox { Width = 410, MaxLength = 96, Multiline = true, Height = 44 };
    private readonly NumericUpDown listenPort = new NumericUpDown { Minimum = 1, Maximum = 65535, Value = DefaultPort };
    private readonly bool chinese;
    internal readonly bool Hosting;
    internal string InterfaceAddress { get; private set; }
    internal string RemoteAddress { get; private set; }
    internal string InviteCode { get; private set; }
    internal int Port { get; private set; }

    private sealed class AddressChoice
    {
        internal string Name;
        internal string Address;
        public override string ToString() { return Name + " · " + Address; }
    }

    internal LanRoomOptions(bool chinese, bool hosting)
    {
        this.chinese = chinese;
        Hosting = hosting;
        Text = hosting ? T("创建局域网房间", "Host LAN room") : T("加入局域网房间", "Join LAN room");
        Font = SystemFonts.MessageBoxFont;
        AutoScaleMode = AutoScaleMode.Dpi;
        StartPosition = FormStartPosition.CenterParent;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        MinimizeBox = false;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;

        var layout = new FlowLayoutPanel { AutoSize = true, Dock = DockStyle.Fill, Padding = new Padding(16),
            FlowDirection = FlowDirection.TopDown, WrapContents = false };
        layout.Controls.Add(new Label { AutoSize = true, Text = T("本机网卡与 IPv4 地址", "Local adapter and IPv4 address") });
        layout.Controls.Add(addresses);
        foreach (var adapter in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (adapter.OperationalStatus != OperationalStatus.Up || adapter.NetworkInterfaceType == NetworkInterfaceType.Loopback)
                continue;
            foreach (var address in adapter.GetIPProperties().UnicastAddresses)
                if (address.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(address.Address))
                    addresses.Items.Add(new AddressChoice { Name = adapter.Name, Address = address.Address.ToString() });
        }
        if (addresses.Items.Count == 1) addresses.SelectedIndex = 0;
        layout.Controls.Add(new Label { AutoSize = true, Text = hosting
            ? T("监听端口", "Listen port") : T("房主 IPv4 或 IPv4:端口", "Host IPv4 or IPv4:port") });
        layout.Controls.Add(hosting ? (Control)listenPort : endpoint);
        var notice = new Label { AutoSize = true, MaximumSize = new Size(415, 0) };
        if (!hosting)
        {
            var find = new Button { AutoSize = true, Text = T("查找附近的房间", "Find nearby rooms") };
            var choices = new ListBox { Width = 410, Height = 78, Visible = false };
            notice.Text = T("可直接粘贴房主分享的地址和房间码。", "You can paste the entire invitation here.");
            layout.Controls.Add(find);
            layout.Controls.Add(choices);
            layout.Controls.Add(notice);
            addresses.SelectedIndexChanged += delegate { choices.Items.Clear(); choices.Visible = false; };
            choices.SelectedIndexChanged += delegate {
                var selected = choices.SelectedItem as LanDiscovery.Room;
                if (selected != null) endpoint.Text = selected.Endpoint + " " + selected.Code;
            };
            find.Click += async delegate {
                var connection = addresses.SelectedItem as AddressChoice;
                if (connection == null) { notice.Text = T("请先选择网卡。", "Select an adapter first."); return; }
                find.Enabled = false;
                choices.Items.Clear();
                choices.Visible = false;
                notice.Text = T("正在查找附近的房间…", "Listening for nearby rooms…");
                try {
                    var found = await System.Threading.Tasks.Task.Run(() => LanDiscovery.Listen(connection.Address));
                    if (IsDisposed || connection != addresses.SelectedItem) return;
                    foreach (var item in found) choices.Items.Add(item);
                    choices.Visible = found.Count != 0;
                    notice.Text = found.Count == 0 ? T("未发现房间，可手动输入地址。", "No rooms found. Enter an address to join.") :
                        T("选择房间后点击继续。", "Select a room and continue.");
                } catch (Exception) {
                    if (!IsDisposed) notice.Text = T("发现功能不可用，请手动输入地址。", "Discovery unavailable. Enter an address instead.");
                } finally { if (!IsDisposed) find.Enabled = true; }
            };
        }
        var start = new Button { AutoSize = true, Text = hosting ? T("开始监听", "Start listening") : T("继续", "Continue") };
        var cancel = new Button { AutoSize = true, Text = T("取消", "Cancel"), DialogResult = DialogResult.Cancel };
        var actions = new FlowLayoutPanel { AutoSize = true, WrapContents = false };
        actions.Controls.Add(start);
        actions.Controls.Add(cancel);
        layout.Controls.Add(actions);
        var error = new Label { AutoSize = true, MaximumSize = new Size(420, 0) };
        layout.Controls.Add(error);
        Controls.Add(layout);
        start.Enabled = addresses.Items.Count != 0;
        if (!start.Enabled) error.Text = T("没有可用的 IPv4 网卡。", "No active IPv4 adapter was found.");
        start.Click += delegate
        {
            var local = addresses.SelectedItem as AddressChoice;
            if (local == null)
            {
                error.Text = T("请先选择网卡。", "Choose a network adapter.");
                return;
            }
            string target = null;
            int port = (int)listenPort.Value;
            string code = "";
            if (!Hosting && !TryInvitation(endpoint.Text, out target, out port, out code))
            {
                error.Text = T("请输入有效的房主 IPv4 地址和端口。", "Enter a valid host IPv4 address and port.");
                return;
            }
            InviteCode = code;
            InterfaceAddress = local.Address;
            RemoteAddress = target;
            Port = port;
            DialogResult = DialogResult.OK;
        };
        AcceptButton = start;
        CancelButton = cancel;
    }

    internal static bool TryInvitation(string value, out string address, out int port, out string code)
    {
        var parts = System.Text.RegularExpressions.Regex.Split(value.Trim(), @"\s+");
        code = parts.Length == 2 ? RoomLobbyClient.NormalizeInvite(parts[1]) : "";
        return TryEndpoint(parts[0], out address, out port) && parts.Length <= 2 &&
            (parts.Length == 1 || System.Text.RegularExpressions.Regex.IsMatch(code, @"\A[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{12}\z"));
    }

    internal static bool TryEndpoint(string value, out string address, out int port)
    {
        address = null;
        port = DefaultPort;
        string[] parts = value.Trim().Split(':');
        var octets = parts[0].Split('.');
        IPAddress parsed;
        if (parts.Length > 2 || octets.Length != 4 ||
            !IPAddress.TryParse(parts[0], out parsed) || parsed.AddressFamily != AddressFamily.InterNetwork ||
            parsed.ToString() != parts[0] || parsed.GetAddressBytes()[0] >= 224 || parsed.Equals(IPAddress.Any))
            return false;
        if (parts.Length == 2 && (!Int32.TryParse(parts[1], NumberStyles.None, CultureInfo.InvariantCulture, out port) ||
                                port < 1 || port > 65535))
            return false;
        address = parsed.ToString();
        return true;
    }

    private string T(string zh, string en) { return chinese ? zh : en; }
}
