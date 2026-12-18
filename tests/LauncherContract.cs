using System;
using System.Diagnostics;
using System.IO;
using System.Net;

// Compile with the exact launcher sources. No UI, real user profile or game files needed.
internal static class LauncherContract
{
    static void Check(bool condition, string label)
    {
        if (!condition) throw new Exception(label);
    }

    static void CheckSettings(string root)
    {
        string path = Path.Combine(root, "settings.json");
        Check(!LeaderboardLauncher.HasServer, "fresh settings");
        File.WriteAllText(path, "{\"Mode\":0,\"Address\":\"https://unused.invalid\",\"Bound\":true,\"ProtectedToken\":\"invalid\"}");
        Check(!LeaderboardLauncher.HasServer, "retired preset upgrade");
        var process = new ProcessStartInfo();
        string[] keys = { "HLEIG_LB_ORIGIN", "HLEIG_LB_TOKEN", "HLEIG_LB_DEVICE" };
        foreach (var key in keys) process.EnvironmentVariables[key] = "must-not-propagate";
        LeaderboardLauncher.ConfigureGame(process, root);
        Check(process.EnvironmentVariables["HLEIG_LB_MODE"] == "off", "offline mode");
        foreach (var key in keys) Check(!process.EnvironmentVariables.ContainsKey(key), "leaked setting " + key);
        File.WriteAllText(path, "{\"Mode\":1,\"Address\":\"https://custom.invalid\"}");
        Check(LeaderboardLauncher.HasServer, "custom server lost");
        File.Delete(path);
    }

    static void CheckInvitation()
    {
        const string code = "ABCD2345EFGH";
        string address, invite;
        int port;
        Check(LanRoomOptions.TryInvitation("192.168.42.1:46321\r\n" + code, out address, out port, out invite)
            && address == "192.168.42.1" && port == 46321 && invite == code, "pasted invitation");
        foreach (var s in new[] { "192.168.42.1:65536", "0.0.0.0", "192.168.42.1:1 xyz", "192.168.42.1:1 " + code + " extra" })
            Check(!LanRoomOptions.TryInvitation(s, out address, out port, out invite), "invalid invitation " + s);
        var sender = IPAddress.Parse("192.168.42.1");
        var room = LanDiscovery.Parse("HLEIG1 46321 " + code + " hardware-crack 1", sender);
        Check(room != null && room.Endpoint == "192.168.42.1:46321" && room.Code == code, "advertisement");
        Check(LanDiscovery.Parse("HLEIG1 65536 " + code + " hardware-crack 1", sender) == null, "invalid advertisement");
    }

    public static int Main(string[] args)
    {
        try
        {
            string root = Environment.GetEnvironmentVariable("HLEIG_ONLINE_SETTINGS_DIR");
            Check(!String.IsNullOrWhiteSpace(root) && !Directory.Exists(root), "requires new test profile");
            Directory.CreateDirectory(root);
            CheckSettings(root);
            CheckInvitation();
            Console.WriteLine("PASS fresh / retired / custom settings, LAN invitation and discovery parser");
            bool reverse = args[1] == "godot";
            string fingerprint = new string('b', 64);
            var host = new RoomLobbyClient(args[0], "local-room-tests", new string('c', 64), fingerprint, null, reverse);
            var guest = new RoomLobbyClient(args[0], "local-room-tests", new string('d', 64), fingerprint, null, !reverse);
            var a = host.Quick(RoomLobbyClient.HardwareCrack, 1);
            var b = guest.Quick(RoomLobbyClient.HardwareCrack, 1);
            Check(a.slot == 1 && b.slot == 2 && a.room_id == b.room_id && a.matchmaking && b.matchmaking, "pair");
            Check(String.IsNullOrEmpty(a.invite) && String.IsNullOrEmpty(b.invite), "private invite in public match");
            Check(host.Compatible(a) && guest.Compatible(b), "compatibility");
            a = host.Ready(host.Refresh(a), true);
            b = guest.Ready(guest.Refresh(b), true);
            a = host.Act(host.Refresh(a), "start");
            b = guest.Refresh(b);
            Check(a.phase == "loading" && b.phase == a.phase && a.round == 1 && b.round == 1, "start");
            Console.WriteLine("PASS {0} host, quick match / ready / start / loading", args[1]);
            return 0;
        }
        catch (RoomServerError ex) { Console.Error.WriteLine(ex.Code); return 2; }
        catch (Exception ex) { Console.Error.WriteLine(ex); return 1; }
    }
}
