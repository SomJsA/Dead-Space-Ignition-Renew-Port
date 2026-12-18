using System;
using System.Diagnostics;
using System.Drawing;
using System.Threading.Tasks;
using System.Windows.Forms;

internal sealed class RoomLobby : Form
{
    private readonly RoomLobbyClient client;
    private readonly Func<Action<ProcessStartInfo>, Task<bool>> launch;
    private readonly bool chinese;
    private readonly Timer poll = new Timer { Interval = 900 };
    private readonly Label host = new Label { AutoSize = true };
    private readonly Label guest = new Label { AutoSize = true };
    private readonly Label status = new Label { AutoSize = true, MaximumSize = new Size(460, 0) };
    private readonly CheckBox ranking = new CheckBox { AutoSize = true };
    private readonly TextBox invite = new TextBox { Width = 150, MaxLength = 48, CharacterCasing = CharacterCasing.Upper };
    private readonly ComboBox mode = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Width = 135 };
    private readonly NumericUpDown level = new NumericUpDown { Minimum = 1, Maximum = RoomLobbyClient.LevelCount, Value = 1 };
    private readonly Button create = new Button { AutoSize = true }, join = new Button { AutoSize = true },
        copy = new Button { AutoSize = true }, paste = new Button { AutoSize = true }, configure = new Button { AutoSize = true },
        ready = new Button { AutoSize = true }, start = new Button { AutoSize = true },
        reset = new Button { AutoSize = true }, leave = new Button { AutoSize = true }, approve = new Button { AutoSize = true };
    private readonly Button quick = new Button { AutoSize = true };
    private readonly CheckBox advertise = new CheckBox { AutoSize = true, Visible = false };
    private bool broadcasting;
    private RoomSnapshot room;
    internal void SetInvite(string code) { if (room == null && !String.IsNullOrEmpty(code)) invite.Text = code; }

    private async void Announce()
    {
        var current = room;
        if (broadcasting || !advertise.Checked || !client.IsLan || current == null || current.slot != 1 ||
            current.phase != "waiting" || current.players[1].joined || String.IsNullOrEmpty(current.invite)) return;
        broadcasting = true;
        try {
            bool ok = await Task.Run(() => LanDiscovery.Advertise(client.Server, current.invite, current.mode, current.level));
            if (!ok && !IsDisposed) {
                advertise.Checked = false;
                status.Text = T("无法广播，请复制邀请。", "Broadcast unavailable. Copy the invitation instead.");
            }
        } finally { broadcasting = false; }
    }
    private bool busy, inGame;
    private int launchedRound;
    private RoomPeerProcess peer;

    internal RoomLobby(RoomLobbyClient client, bool chinese, Func<Action<ProcessStartInfo>, Task<bool>> launch)
    {
        this.client = client;
        this.chinese = chinese;
        this.launch = launch;
        Text = client.IsLan ? T("局域网直连", "LAN direct play") : T("异屏联机", "Online multiplayer");
        Font = SystemFonts.MessageBoxFont;
        AutoScaleMode = AutoScaleMode.Dpi;
        ClientSize = new Size(530, 364);
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        MinimizeBox = false;
        StartPosition = FormStartPosition.CenterParent;
        var layout = new FlowLayoutPanel { Dock = DockStyle.Fill, FlowDirection = FlowDirection.TopDown,
            Padding = new Padding(16), WrapContents = false };
        layout.Controls.Add(new Label { Text = client.Server, AutoSize = true });
        foreach (string available in client.SelectableModes)
            mode.Items.Add(available == RoomLobbyClient.TraceRoute ? T("路径追踪", "Trace Route") :
                           available == RoomLobbyClient.SystemOverride ? T("系统接管", "System Override") :
                           T("硬件破解", "Hardware Crack"));
        mode.SelectedIndex = 0;
        level.Maximum = client.SelectableLevels;
        layout.Controls.Add(Row(mode, new Label { Text = T("关卡", "Level"), AutoSize = true },
                                level, create, configure, quick));
        layout.Controls.Add(Row(new Label { Text = T("邀请码", "Invite code"), AutoSize = true }, invite, paste, join, copy));
        ranking.Text = T("申请榜单资格", "Request ranking eligibility");
        layout.Controls.Add(ranking);
        advertise.Text = T("向当前局域网广播房间码（仍需房主同意）", "Share code on this LAN (host approval required)");
        layout.Controls.Add(advertise);
        advertise.CheckedChanged += delegate { Announce(); };
        layout.Controls.Add(host);
        layout.Controls.Add(guest);
        layout.Controls.Add(Row(approve, ready, start, reset, leave));
        layout.Controls.Add(status);
        Controls.Add(layout);

        create.Text = client.IsLan ? T("创建房间", "Create room") : T("创建邀请", "Create invite");
        join.Text = T("加入", "Join");
        paste.Text = T("粘贴", "Paste");
        copy.Text = T("复制", "Copy");
        start.Text = T("开始比赛", "Start match");
        reset.Text = T("准备下一局", "Set up rematch");
        leave.Text = T("离开房间", "Leave room");
        approve.Text = T("接受加入", "Accept guest");
        quick.Text = T("快速匹配", "Quick match");
        quick.Click += async delegate
        {
            int selected = (int)level.Value;
            string selectedMode = SelectedMode;
            await UpdateRoom(() => client.Quick(selectedMode, selected));
        };
        ranking.CheckedChanged += delegate { Display(); };
        create.Click += async delegate
        {
            int selected = (int)level.Value;
            string selectedMode = SelectedMode;
            bool ranked = ranking.Checked;
            await UpdateRoom(() => client.Create(selectedMode, selected, ranked));
        };
        join.Click += async delegate
        {
            string code = invite.Text;
            bool ranked = ranking.Checked;
            await UpdateRoom(() => client.Join(code, ranked));
        };
        invite.TextChanged += delegate { Display(); };
        paste.Click += delegate
        {
            try
            {
                string value = Clipboard.GetText().Trim();
                if (client.IsLan) {
                    var parts = value.Split((char[])null, StringSplitOptions.RemoveEmptyEntries);
                    if (parts.Length > 1) value = parts[parts.Length-1];
                }
                invite.Text = RoomLobbyClient.NormalizeInvite(value);
            }
            catch (System.Runtime.InteropServices.ExternalException) { invite.Focus(); }
        };
        copy.Click += delegate
        {
            if (room == null || String.IsNullOrEmpty(room.invite)) return;
            try { Clipboard.SetText(client.IsLan ? client.Server + " " + room.invite : room.invite); }
            catch (System.Runtime.InteropServices.ExternalException) { invite.SelectAll(); invite.Focus(); }
        };
        configure.Click += async delegate { await Act("configure", (int)level.Value, SelectedMode); };
        ready.Click += async delegate { if (room != null) await Act("ready", !room.Local.ready); };
        start.Click += async delegate { await Act("start"); };
        reset.Click += async delegate { await Act("reset"); };
        leave.Click += async delegate { await Act("leave"); };
        approve.Click += async delegate { await Act("approve"); };
        poll.Tick += async delegate
        {
            Announce();
            var current = room;
            if (current != null) await UpdateRoom(() => client.Refresh(current));
        };
        FormClosing += async delegate(object sender, FormClosingEventArgs args)
        {
            if (room == null || args.CloseReason != CloseReason.UserClosing) return;
            args.Cancel = true;
            if (busy || inGame) return;
            await Act("leave");
            if (room == null && !IsDisposed) Close();
        };
        FormClosed += delegate { poll.Dispose(); ClosePeer(); };
        poll.Start();
        status.Text = client.IsLan ? (client.CanHost ? T("选择关卡并创建房间。", "Choose a level and create a room.") :
            T("输入房主分享的房间码。", "Enter the room code shared by the host.")) :
            client.CanHost ? T("建房或输入邀请码加入。", "Create a room or enter an invite.") :
            T("房主需先在排行榜设置绑定识别码。房客使用邀请码加入。",
              "Hosts bind an identification code in Leaderboard settings. Guests join with an invite.");
        Display();
    }

    private string T(string zh, string en) { return chinese ? zh : en; }
    private string SelectedMode
    {
        get { return client.SelectableModes[mode.SelectedIndex]; }
    }

    private static FlowLayoutPanel Row(params Control[] controls)
    {
        var panel = new FlowLayoutPanel { AutoSize = true, WrapContents = false, Margin = new Padding(0, 5, 0, 3) };
        panel.Controls.AddRange(controls);
        return panel;
    }

    private async Task Act(string action, object value = null, string selectedMode = null)
    {
        var current = room;
        if (current == null) return;
        await UpdateRoom(() =>
        {
            var result = action == "ready" ? client.Ready(current, (bool)value) :
                client.Act(current, action, value, selectedMode);
            return action == "leave" ? null : result;
        });
    }

    private async Task UpdateRoom(Func<RoomSnapshot> request)
    {
        if (inGame || busy || IsDisposed) return;
        busy = true;
        Display();
        try
        {
            var next = await Task.Run(request);
            if (IsDisposed) return;
            if (next == null || next.phase == "closed") launchedRound = 0;
            if (next != null && (room == null || room.level != next.level) &&
                next.level >= level.Minimum && next.level <= level.Maximum) level.Value = next.level;
            if (next != null && (room == null || room.mode != next.mode))
                mode.SelectedIndex = Math.Max(0, Array.IndexOf(client.SelectableModes, next.mode));
            room = next != null && next.phase != "closed" ? next : null;
            if (next != null && next.phase == "closed")
                status.Text = next.end != null && next.end.reason == "timeout"
                    ? T("房主连接超时，房间已关闭。", "The host timed out and the room closed.")
                    : T("房主已离开，房间已关闭。", "The host left and the room closed.");
            else status.Text = PhaseText();
            if (room != null && client.Compatible(room) && room.phase == "loading" &&
                room.round > launchedRound && !room.Local.loaded)
            {
                var ticket = room;
                launchedRound = ticket.round;
                if (ticket.transport == "negotiating")
                {
                    status.Text = T("正在与队友建立直连…", "Connecting directly to your teammate…");
                    peer = await Task.Run(() => client.OpenPeer(ticket));
                }
                if (IsDisposed) { ClosePeer(); return; }
                status.Text = client.IsLan ? T("局域网直连", "LAN") :
                    peer == null ? T("服务器转发", "Server relay") : T("WebRTC 通道", "WebRTC channel");
                Hide();
                inGame = await launch(process => client.ConfigureGame(process, ticket, peer));
                if (!inGame && !IsDisposed)
                {
                    ClosePeer();
                    Show();
                    await Task.Run(() => client.Act(ticket, "leave"));
                    room = null;
                    launchedRound = 0;
                    status.Text = T("游戏启动失败，已离开本局。", "Game launch failed. You left the match.");
                }
            }
        }
        catch (RoomServerError error)
        {
            RecoverLaunch();
            if (error.Code == "room_unavailable" || error.Code == "room_closed")
            {
                room = null;
                launchedRound = 0;
            }
            if (!IsDisposed) status.Text = ErrorText(error.Code);
        }
        catch (Exception)
        {
            RecoverLaunch();
            if (!IsDisposed) status.Text = room == null ? T("无法连接房间服务器。", "Could not reach the room server.") :
                T("连接中断，正在重新连接。", "Connection interrupted. Reconnecting.");
        }
        finally
        {
            busy = false;
            if (!IsDisposed) Display();
        }
    }

    internal bool Engaged { get { return room != null || busy; } }
    internal bool IsLan { get { return client.IsLan; } }

    private void ClosePeer()
    {
        if (peer == null) return;
        peer.Dispose();
        peer = null;
    }

    private void RecoverLaunch()
    {
        if (inGame || room == null || room.phase != "loading") return;
        ClosePeer();
        launchedRound = 0;
        if (!IsDisposed) Show();
    }

    internal async void GameExited(IWin32Window owner)
    {
        if (IsDisposed || !inGame) return;
        inGame = false;
        ClosePeer();
        Show(owner);
        var current = room;
        if (current != null) await UpdateRoom(() => client.Refresh(current));
    }

    private void Display()
    {
        bool available = !busy && !inGame;
        bool hosting = room != null && room.slot == 1;
        bool waiting = room != null && room.phase == "waiting";
        bool matching = room != null && client.Compatible(room);
        bool admitted = !client.IsLan || (room != null && room.lan_admitted);
        if (room != null)
        {
            string code = room.invite ?? "";
            if (invite.Text != code) invite.Text = code;
        }
        advertise.Visible = client.IsLan && hosting && waiting && !room.players[1].joined;
        if (room == null) advertise.Checked = false;
        invite.Visible = room == null || !room.matchmaking;
        invite.ReadOnly = room != null;
        invite.Enabled = available;
        level.Enabled = available && (room == null || (hosting && waiting && matching && !room.matchmaking));
        mode.Enabled = level.Enabled;
        quick.Visible = !client.IsLan && client.CanHost && room == null;
        quick.Enabled = available && !ranking.Checked;
        create.Enabled = available && room == null && client.CanHost;
        join.Visible = paste.Visible = room == null && !(client.IsLan && client.CanHost);
        join.Enabled = available && join.Visible && RoomLobbyClient.NormalizeInvite(invite.Text).Length == 12;
        paste.Enabled = available;
        ranking.Visible = room == null && client.CanRequestRanking;
        ranking.Enabled = available;
        AcceptButton = join.Enabled ? join : null;
        copy.Visible = room != null && !String.IsNullOrEmpty(room.invite);
        configure.Visible = hosting && waiting && !room.matchmaking;
        configure.Enabled = available && matching;
        configure.Text = T("应用选择", "Apply selection");
        ready.Visible = waiting;
        ready.Enabled = available && matching && admitted;
        ready.Text = room != null && room.Local.ready ? T("取消准备", "Cancel ready") : T("准备", "Ready");
        start.Visible = hosting && waiting;
        start.Enabled = available && start.Visible && matching && admitted && Array.TrueForAll(room.players, p => p.connected && p.ready);
        approve.Visible = client.IsLan && hosting && waiting && room.players[1].joined && !room.lan_admitted;
        approve.Enabled = available && approve.Visible && room.players[1].connected;
        reset.Visible = hosting && room.phase == "ended";
        reset.Enabled = available && matching;
        leave.Visible = room != null;
        leave.Enabled = available;
        host.Text = T("房主 · 槽 1", "Host · Slot 1") + "  " + PlayerText(0);
        guest.Text = T("房客 · 槽 2", "Guest · Slot 2") + "  " + PlayerText(1);
    }

    private string PlayerText(int index)
    {
        if (room == null || !room.players[index].joined) return T("空位", "Open");
        var player = room.players[index];
        if (!player.connected) return T("连接中断", "Disconnected");
        if (player.loaded) return T("已进场", "Loaded");
        return player.ready ? T("已准备", "Ready") : T("已连接", "Connected");
    }

    private string PhaseText()
    {
        if (room == null) return T("当前没有加入房间。", "You are out of the room.");
        if (!client.Compatible(room)) return T("游戏版本不同，请离开后使用相同版本建房。", "Game versions differ. Leave and use the same version.");
        switch (room.phase)
        {
            case "waiting":
                if (room.matchmaking && !room.players[1].joined)
                    return T("正在匹配相同玩法和关卡的玩家，可随时离开。", "Finding an opponent for this mode and level. Leave to cancel.");
                if (client.IsLan && room.players[1].joined && !room.lan_admitted)
                    return room.slot == 1 ? T("确认房客身份后接受加入。", "Accept the guest when you are ready to admit them.") :
                        T("等待房主同意加入。", "Waiting for the host to accept you.");
                return room.players[1].joined ? T("双方准备后，房主开始比赛。", "The host can start when both players are ready.") :
                    (client.IsLan ? T("复制房主地址和房间码，发给房客。", "Copy and share your address and room code.") :
                    T("把邀请码发给房客。", "Share the invite code with your guest."));
            case "loading": return T("正在同步加载关卡。", "Waiting for both games to load.");
            case "ended":
                if (room.end != null && room.end.reason == "finished")
                {
                    string result = room.end.winner == 0 ? T("本局平局。", "The round ended in a tie.") :
                        T("本局胜者为槽位 ", "Round winner: slot ") + room.end.winner;
                    if (room.end.ranking == "pending_review")
                        result += T(" 成绩已送审。", " Result queued for review.");
                    return result;
                }
                if (room.end != null && room.end.reason == "left")
                    return T("房客已离开。准备下一局后可重新邀请。", "The guest left. Set up a new round to invite someone.");
                if (room.end != null && room.end.reason == "timeout")
                    return T("房客连接超时。准备下一局后可重新邀请。", "The guest timed out. Set up a new round to invite someone.");
                if (room.end != null && room.end.reason == "load_timeout")
                    return T("进场超时。可准备下一局。", "Loading timed out. You can prepare another round.");
                return T("本局已结束，可以重新准备。", "The match ended. You can prepare another round.");
            default: return T("比赛进行中。", "Match in progress.");
        }
    }

    private string ErrorText(string code)
    {
        switch (code)
        {
            case "invalid_invite": case "invite_unavailable": return T("邀请码无效、已使用或已过期。", "The invite is invalid, used or expired.");
            case "incompatible_build": return T("请核对游戏版本。Godot 仅支持硬件破解第 1 关。", "Check versions. Godot supports Hardware Crack 1 only.");
            case "device_not_bound": return T("房主设备需先绑定识别码。", "Bind an identification code on the host device first.");
            case "room_changed": return T("房间状态已变化，正在刷新。", "The room changed. Refreshing.");
            case "room_unavailable": case "room_closed": return T("房间已关闭或当前席位已失效。", "The room closed or your seat expired.");
            case "players_not_ready": return T("双方需要在线并准备。", "Both players must be connected and ready.");
            case "lan_approval_required": return T("房主尚未同意加入。", "The host has not accepted the guest yet.");
            default: return T("房间服务器未接受操作。", "The room server did not accept the action.");
        }
    }
}
