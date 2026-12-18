using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Web.Script.Serialization;

internal sealed class RoomPlayer
{
    public int slot { get; set; }
    public string lan_frontend { get; set; }
    public bool joined { get; set; }
    public bool ready { get; set; }
    public bool connected { get; set; }
    public bool loaded { get; set; }
}

internal sealed class RoomEnd
{
    public string reason { get; set; }
    public int? winner { get; set; }
    public string ranking { get; set; }
}

internal sealed class RoomSnapshot
{
    public string room_id { get; set; }
    public string invite { get; set; }
    public string phase { get; set; }
    public string mode { get; set; }
    public int level { get; set; }
    public int revision { get; set; }
    public int round { get; set; }
    public int slot { get; set; }
    public string compatibility { get; set; }
    public string transport { get; set; }
    public bool matchmaking { get; set; }
    public bool lan_admitted { get; set; }
    public RoomEnd end { get; set; }
    public RoomPlayer[] players { get; set; }

    internal RoomPlayer Local { get { return players[slot - 1]; } }
}

internal sealed class RoomServerError : IOException
{
    internal readonly string Code;
    internal RoomServerError(string code) : base("The room server rejected the request.") { Code = code; }
}

internal sealed class RoomLobbyClient
{
    internal const string TraceRoute = "trace-route";
    internal const string SystemOverride = "system-override";
    internal const string HardwareCrack = "hardware-crack";
    internal static readonly string[] Modes = { TraceRoute, SystemOverride, HardwareCrack };
    internal const int LevelCount = 5;
    private const int ResponseLimit = 16384;
    private const string RepeatPresentSetting = "HLEIG_ROOM_REPEAT_PRESENT";
    private static readonly string[] SimulationFiles = {
        "default.xex", "scripts/FrontEndScripts.sbn",
        "SoftwareHack/mp_1.hack", "SoftwareHack/mp_2.hack", "SoftwareHack/mp_3.hack",
        "SoftwareHack/Hack_3A_3B.hack", "SoftwareHack/Hack_3B_5.hack",
        "PacketAttack/mp_map1.tur", "PacketAttack/mp_map2.tur", "PacketAttack/mp_map3.tur",
        "PacketAttack/mp_map4.tur", "PacketAttack/mp_map5.tur",
        "HardwareCrack/mp_test1.crack", "HardwareCrack/mp_test2.crack", "HardwareCrack/mp_test3.crack",
        "HardwareCrack/mp_test4.crack", "HardwareCrack/mp_test5.crack"
    };
    private static readonly Regex InvitePattern = new Regex("\\A[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{12}\\z");
    private static readonly Regex RoomIdPattern = new Regex("\\A[0-9a-f]{32}\\z");
    private static readonly Regex FingerprintPattern = new Regex("\\A[0-9a-f]{64}\\z");
    private readonly string origin, token, hostKey, guestKey;
    private readonly string peerExecutable;
    private readonly bool godotMp1;
    private readonly string lanEndpoint;
    private readonly JavaScriptSerializer json = new JavaScriptSerializer();
    internal readonly string Compatibility;

    internal RoomLobbyClient(string origin, string token, string hostKey, string compatibility,
                             string peerExecutable = null, bool godotMp1 = false, string lanEndpoint = null)
    {
        this.origin = origin;
        this.token = token;
        this.hostKey = hostKey;
        this.peerExecutable = peerExecutable;
        this.godotMp1 = godotMp1;
        this.lanEndpoint = lanEndpoint;
        Compatibility = compatibility;
        var random = new byte[32];
        using (var rng = RandomNumberGenerator.Create()) rng.GetBytes(random);
        guestKey = Hex(random);
    }

    internal string Server { get { return lanEndpoint ?? origin; } }
    internal bool IsLan { get { return lanEndpoint != null; } }
    internal bool CanHost { get { return !String.IsNullOrEmpty(hostKey); } }
    internal bool CanRequestRanking { get { return CanHost && CanPeer; } }
    internal string[] SelectableModes { get { return godotMp1 ? new[] { HardwareCrack } : Modes; } }
    internal int SelectableLevels { get { return godotMp1 ? 1 : LevelCount; } }
    private bool CanPeer
    {
        get
        {
            var server = new Uri(origin);
            return !IsLan && File.Exists(peerExecutable) &&
                   (server.Scheme == "https" || server.Host == "127.0.0.1");
        }
    }

    private static string Hex(byte[] bytes)
    {
        return BitConverter.ToString(bytes).Replace("-", "").ToLowerInvariant();
    }

    internal static string Fingerprint(string data)
    {
        var description = new StringBuilder("HLEIG-ROOM-8\n");
        using (var sha = SHA256.Create())
        {
            foreach (string relative in SimulationFiles)
            {
                using (var source = File.OpenRead(Path.Combine(data, relative)))
                    description.Append(relative).Append(' ').Append(Hex(sha.ComputeHash(source))).Append('\n');
            }
            return Hex(sha.ComputeHash(Encoding.UTF8.GetBytes(description.ToString())));
        }
    }

    internal bool Compatible(RoomSnapshot room)
    {
        return room.compatibility == Compatibility && Array.IndexOf(SelectableModes, room.mode) >= 0 &&
               room.level >= 1 && room.level <= SelectableLevels;
    }

    internal RoomSnapshot Quick(string mode, int level)
    {
        if (!CanHost || IsLan) throw new RoomServerError("device_not_bound");
        return Post("quick", new Dictionary<string, object> {
            { "mode", mode }, { "level", level }, { "compatibility", Compatibility },
            { "peer", CanPeer }, { "guest_key", guestKey }, { "frontend", godotMp1 ? "godot" : "xbox" } }, false);
    }

    internal RoomSnapshot Create(string mode, int level, bool ranked = false)
    {
        return Post("create", new Dictionary<string, object> {
            { "mode", mode }, { "level", level }, { "compatibility", Compatibility },
            { "peer", CanPeer }, { "ranked", ranked && CanRequestRanking } }, false);
    }

    internal RoomSnapshot Join(string invite, bool ranked = false)
    {
        invite = NormalizeInvite(invite);
        if (!InvitePattern.IsMatch(invite)) throw new RoomServerError("invalid_invite");
        return Post("join", new Dictionary<string, object> {
            { "invite", invite }, { "compatibility", Compatibility }, { "peer", CanPeer },
            { "ranked", ranked && CanRequestRanking } }, true);
    }

    internal static string NormalizeInvite(string text)
    {
        return Regex.Replace(text, @"[\s-]+", "").ToUpperInvariant();
    }

    internal RoomSnapshot Refresh(RoomSnapshot room)
    {
        return Post("state", new Dictionary<string, object> { { "room_id", room.room_id } }, room.slot == 2);
    }

    internal RoomSnapshot Act(RoomSnapshot room, string action, object value = null, string mode = null)
    {
        var payload = new Dictionary<string, object> { { "room_id", room.room_id }, { "revision", room.revision } };
        if (action == "configure")
        {
            payload.Add("mode", mode ?? room.mode);
            payload.Add("level", value);
        }
        if (action == "ready") payload.Add("ready", value);
        if (action == "leave") payload.Add("round", room.round);
        return Post(action, payload, room.slot == 2);
    }

    internal RoomSnapshot Ready(RoomSnapshot selected, bool ready)
    {
        try { return Act(selected, "ready", ready); }
        catch (RoomServerError error)
        {
            if (error.Code != "room_changed") throw;
            var current = Refresh(selected);
            if (current.phase != "waiting" || current.round != selected.round ||
                current.mode != selected.mode || current.level != selected.level || !Compatible(current)) throw;
            return current.Local.ready == ready ? current : Act(current, "ready", ready);
        }
    }

    internal RoomPeerProcess OpenPeer(RoomSnapshot room)
    {
        if (room.transport != "negotiating") return null;
        try
        {
            return RoomPeerProcess.Start(peerExecutable, json.Serialize(new
            {
                origin, token, key = room.slot == 1 ? hostKey : guestKey, platform = "windows",
                room.room_id, room.round, room.slot, room.mode, room.level, room.compatibility,
            }));
        }
        catch (Exception error)
        {
            if (!(error is IOException) && !(error is System.ComponentModel.Win32Exception)) throw;
            var result = Post("peer-signal", new Dictionary<string, object> {
                { "room_id", room.room_id }, { "round", room.round }, { "direct", false } }, room.slot == 2);
            if (result.transport != "http") throw;
            return null;
        }
    }

    internal void ConfigureGame(ProcessStartInfo process, RoomSnapshot room, RoomPeerProcess peer = null)
    {
        if (!Compatible(room) || room.round < 1 || room.phase != "loading")
            throw new RoomServerError("incompatible_build");
        var env = process.EnvironmentVariables;
        env["HLEIG_ROOM_MODE"] = room.mode;
        env["HLEIG_ROOM_LEVEL"] = room.level.ToString(CultureInfo.InvariantCulture);
        env["HLEIG_ROOM_ORIGIN"] = peer == null ? origin : peer.Origin;
        env["HLEIG_ROOM_TOKEN"] = peer == null ? token : peer.Token;
        env["HLEIG_ROOM_ID"] = room.room_id;
        env["HLEIG_ROOM_KEY"] = peer == null ? (room.slot == 1 ? hostKey : guestKey) : peer.Token;
        env["HLEIG_ROOM_ROUND"] = room.round.ToString(CultureInfo.InvariantCulture);
        env["HLEIG_ROOM_SEAT"] = room.slot.ToString(CultureInfo.InvariantCulture);
        env["HLEIG_ROOM_DEVICE_PLATFORM"] = "windows";
        if (room.mode == SystemOverride && env[RepeatPresentSetting] == null &&
            HasRoomPresenter(process.WorkingDirectory))
            env[RepeatPresentSetting] = "1";
    }

    private static bool HasRoomPresenter(string runtime)
    {
        try
        {
            var marker = new FileInfo(Path.Combine(runtime, "room-repeat-present.sha256"));
            if (!marker.Exists || marker.Length != 65) return false;
            string expected = File.ReadAllText(marker.FullName).TrimEnd('\n');
            if (!FingerprintPattern.IsMatch(expected)) return false;
            using (var module = File.OpenRead(Path.Combine(runtime, "rexgpu.dll")))
            using (var sha = SHA256.Create())
                return Hex(sha.ComputeHash(module)) == expected;
        }
        catch (IOException) { return false; }
        catch (UnauthorizedAccessException) { return false; }
    }

    private RoomSnapshot Post(string action, Dictionary<string, object> payload, bool guest)
    {
        if (action == "create" || action == "join")
            payload[IsLan ? "lan_frontend" : "frontend"] = godotMp1 ? "godot" : "xbox";
        var request = (HttpWebRequest)WebRequest.Create(origin + "/v1/rooms/" + action);
        request.Proxy = null;
        request.AllowAutoRedirect = false;
        request.KeepAlive = false;
        request.Method = "POST";
        request.ContentType = "application/json; charset=utf-8";
        request.Timeout = 5000;
        request.ReadWriteTimeout = 3000;
        if (token.Length != 0) request.Headers[HttpRequestHeader.Authorization] = "Bearer " + token;
        if (guest) payload.Add("guest_key", guestKey);
        if (!guest || (action == "join" && payload.ContainsKey("ranked") && (bool)payload["ranked"]))
        {
            if (!CanHost) throw new RoomServerError("device_not_bound");
            request.Headers.Add("X-HLEIG-Platform", "windows");
            request.Headers.Add("X-HLEIG-Device", hostKey);
        }
        byte[] body = Encoding.UTF8.GetBytes(json.Serialize(payload));
        request.ContentLength = body.Length;
        try
        {
            using (var stream = request.GetRequestStream()) stream.Write(body, 0, body.Length);
            using (var response = (HttpWebResponse)request.GetResponse())
            {
                if (response.StatusCode != HttpStatusCode.OK) throw new RoomServerError("bad_response");
                var room = json.Deserialize<RoomSnapshot>(Read(response));
                if (room == null || !RoomIdPattern.IsMatch(room.room_id ?? "") ||
                    (action == "quick" ? (!room.matchmaking || room.slot < 1 || room.slot > 2) : room.slot != (guest ? 2 : 1)) || room.players == null || room.players.Length != 2 ||
                    room.players[0] == null || room.players[1] == null || room.players[0].slot != 1 ||
                    room.players[1].slot != 2 || !FingerprintPattern.IsMatch(room.compatibility ?? ""))
                    throw new RoomServerError("bad_response");
                return room;
            }
        }
        catch (WebException error)
        {
            using (var response = error.Response as HttpWebResponse)
            {
                if (response == null) throw;
                ErrorResponse payloadError = null;
                try { payloadError = json.Deserialize<ErrorResponse>(Read(response)); }
                catch (ArgumentException) { }
                catch (InvalidOperationException) { }
                throw new RoomServerError(payloadError != null && payloadError.error != null
                    ? payloadError.error.code : "bad_response");
            }
        }
    }

    private static string Read(HttpWebResponse response)
    {
        using (var stream = response.GetResponseStream())
        using (var reader = new StreamReader(stream, Encoding.UTF8))
        {
            var buffer = new char[ResponseLimit + 1];
            int count = reader.ReadBlock(buffer, 0, buffer.Length);
            if (count > ResponseLimit) throw new RoomServerError("bad_response");
            return new string(buffer, 0, count);
        }
    }

    private sealed class ErrorResponse { public ErrorDetail error { get; set; } }
    private sealed class ErrorDetail { public string code { get; set; } }
}
