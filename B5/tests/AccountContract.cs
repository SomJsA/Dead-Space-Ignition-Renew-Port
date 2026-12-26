using System;
using System.Diagnostics;
using System.IO;
using System.Reflection;
using System.Text;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.ComponentModel;
using System.Net;

// Disposable test profile. The pairing code is supplied only through stdin.
internal static class AccountContract
{
    [DllImport("kernel32.dll", SetLastError=true)] static extern IntPtr LoadLibrary(string file);
    [DllImport("kernel32.dll", SetLastError=true)] static extern bool FreeLibrary(IntPtr library);

    static Type account;
    static Type campaign;
    static void Check(bool ok, string label)
    {
        if (!ok) throw new InvalidOperationException(label);
    }

    static object Invoke(object receiver, string action, params object[] args)
    {
        var flags = BindingFlags.NonPublic | (receiver == null ? BindingFlags.Static : BindingFlags.Instance);
        return account.GetMethod(action, flags).Invoke(receiver, args);
    }

    static bool Configure(ProcessStartInfo process, bool godot, bool allow)
    {
        return (bool)campaign.GetMethod("Configure").Invoke(null, new object[] { process, godot, allow });
    }

    static ProcessStartInfo CheckProfile(bool godot, bool allow, bool expected)
    {
        var child = new ProcessStartInfo { UseShellExecute = false, CreateNoWindow = true };
        child.EnvironmentVariables["HLEIG_LB_ORIGIN"] = "inherited";
        child.EnvironmentVariables["HLEIG_LB_DEVICE"] = "inherited";
        child.EnvironmentVariables["HLEIG_LB_TOKEN"] = "inherited";
        Check(Configure(child, godot, allow) == expected, "unexpected campaign mode");
        var env = child.EnvironmentVariables;
        Check(env["HLEIG_LB_MODE"] == (expected ? "active" : "off"), "unexpected mode");
        foreach (string item in new [] { "HLEIG_LB_ORIGIN", "HLEIG_LB_TOKEN", "HLEIG_LB_DEVICE" })
            Check(expected ? !String.IsNullOrEmpty(env[item]) && env[item] != "inherited" : !env.ContainsKey(item), item);
        return child;
    }

    static void RunNative(ProcessStartInfo child, string checker, string mode)
    {
        child.FileName = checker;
        child.Arguments = mode;
        child.WorkingDirectory = Path.GetDirectoryName(checker);
        using (var proc = Process.Start(child))
        {
            Check(proc.WaitForExit(20000), "native timeout");
            Check(proc.ExitCode == 0, "native " + mode);
        }
    }

    static int Main(string[] args)
    {
        try
        {
            var folder = Path.GetFullPath(args[0]);
            var checker = Path.GetFullPath(args[1]);
            var origin = args[2];
            bool godot = args[3] == "Godot";
            var action = args[4];
            var assembly = Assembly.LoadFile(Path.Combine(folder, "HLEIG-Online.exe"));
            account = assembly.GetType("LeaderboardLauncher", true);
            campaign = assembly.GetType("CampaignScores", true);
            Invoke(null, "SetEdition", godot);
            var path = Environment.GetEnvironmentVariable("HLEIG_ONLINE_SETTINGS_DIR");
            Check(!String.IsNullOrEmpty(path), "missing isolated profile");
            Check(origin.StartsWith("http://127.0.0.1:") && origin.EndsWith("/hleig"), "local only");
            if (action == "open")
            {
                var library = LoadLibrary(Path.Combine(folder, "rexxam.dll"));
                if (library == IntPtr.Zero) throw new Win32Exception();
                Check(FreeLibrary(library), "unload");
                RunNative(CheckProfile(godot, true, false), checker, "off");
                CheckProfile(godot, false, false);
                foreach (var invalid in new [] { "https://example.org", "http://example.org/hleig",
                    "https://example.org/other", "https://bad.invalid/hleig?query", "https://example.org/hleig#bad" })
                {
                    try { Invoke(null, "PlayerCenter", invalid); throw new Exception("accepted invalid address"); }
                    catch (TargetInvocationException error)
                    { Check(error.InnerException is FormatException, "address"); }
                }
                Check((string)Invoke(null, "PlayerCenter", "https://example.org/hleig") == "https://example.org/accounts/",
                      "account endpoint");
                return 0;
            }
            var settings = Invoke(null, "Load");
            if (action == "pair")
            {
                account.GetProperty("Mode").SetValue(settings, 1, null);
                account.GetProperty("Address").SetValue(settings, origin, null);
                string code = Console.ReadLine();
                Invoke(settings, "Pair", code, folder);
                Invoke(settings, "Save");
                string json = File.ReadAllText(Path.Combine(path, "settings.json"));
                Check(!json.Contains(code) && !json.Contains("sjg1_"), "plaintext credentials");
                var first = CheckProfile(godot, true, true);
                Check(first.EnvironmentVariables["HLEIG_LB_ORIGIN"] == origin, "service prefix");
                CheckProfile(godot, false, false);
                CheckProfile(!godot, true, false);
                return 0;
            }
            if (action == "disconnect")
            {
                Invoke(settings, "Unbind", folder);
                account.GetProperty("Mask").SetValue(settings, "", null);
                Invoke(settings, "Save");
                CheckProfile(godot, true, false);
                return 0;
            }
            if (action == "login")
            {
                var response = (Dictionary<string, object>)Invoke(settings, "Post", "login", "{}", folder);
                Check((string)response["status"] == "logged_in", "login");
                return 0;
            }
            var verified = CheckProfile(godot, true, true);
            Check(verified.EnvironmentVariables["HLEIG_LB_ORIGIN"] == origin, "changed endpoint");
            RunNative(verified, checker, action);
            return 0;
        }
        catch (Exception error)
        {
            var reason = error.InnerException ?? error;
            Console.Error.WriteLine(reason.GetType().Name + " " + reason.Message);
            return 1;
        }
    }
}
