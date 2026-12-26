using System;
using System.IO;

public sealed class FrancoData
{
    public const string MarkerName = "Franco.marker";
    public const string MarkerVersion = "HLEIG-FRANCO-DATA-1";
    public readonly string Root;
    public readonly string Title;

    private FrancoData(string root, string title)
    {
        Root = root;
        Title = title;
    }

    private static FrancoData At(string root)
    {
        return new FrancoData(root, Path.Combine(root, "x360rs_verified", "58410A7B"));
    }

    public static string DocumentsRoot()
    {
        string configured = Environment.GetEnvironmentVariable("HLEIG_DOCUMENTS_ROOT");
        if (!String.IsNullOrWhiteSpace(configured)) return Path.GetFullPath(configured);
        string documents = Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments);
        if (String.IsNullOrWhiteSpace(documents)) throw new IOException("Windows Documents is unavailable.");
        return Path.Combine(documents, "HLEIG", "PrivateTest");
    }

    public static string DataDirectory()
    {
        string configured = Environment.GetEnvironmentVariable("HLEIG_GAME_DATA_HOME");
        if (!String.IsNullOrWhiteSpace(configured)) return Path.GetFullPath(configured);
        string local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        return Path.Combine(local, "HLEIG", "GameData", "Franco");
    }

    public static string EditionDirectory(bool godot) { return Path.Combine(DocumentsRoot(), godot ? "Godot" : "Xbox"); }

    private static string SelectedDataFile() { return Path.Combine(DocumentsRoot(), "game-data-location.txt"); }

    public static void SelectDirectory(string directory)
    {
        var data = ReadMarked(Path.GetFullPath(directory));
        var path = SelectedDataFile();
        Directory.CreateDirectory(Path.GetDirectoryName(path));
        string temporary = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            File.WriteAllText(temporary, data.Root);
            if (File.Exists(path)) File.Replace(temporary, path, null);
            else File.Move(temporary, path);
        }
        finally { File.Delete(temporary); }
    }

    public static string CampaignDirectory(string program, bool godot)
    {
        string target = Path.Combine(EditionDirectory(godot), "Campaign");
        var legacy = Path.Combine(program, godot ? "userdata" : "userdata-xbox");
        if (File.Exists(SaveFile(legacy)) && !File.Exists(SaveFile(target))) ImportCampaign(legacy, godot);
        return target;
    }

    private static string SaveFile(string profile)
    {
        return Path.Combine(profile, @"B13EBABEBABEBABE\58410A7B\00000001\SaveGame\vt3_save.bin");
    }

    private static string SaveHeader(string profile)
    {
        return Path.Combine(profile, @"B13EBABEBABEBABE\58410A7B\Headers\00000001\SaveGame.header");
    }

    public static bool ImportCampaign(string source, bool godot)
    {
        if (!File.Exists(SaveFile(source)) || !File.Exists(SaveHeader(source)))
            throw new IOException("The selected folder does not contain a complete HLEIG save.");
        string target = Path.Combine(EditionDirectory(godot), "Campaign");
        if (File.Exists(SaveFile(target))) return false;
        string history = Path.Combine(source, ".hleig-story-history");
        if (Directory.Exists(history))
            foreach (string file in Directory.EnumerateFiles(history, "*.seen"))
                CopyMissing(file, Path.Combine(target, ".hleig-story-history", Path.GetFileName(file)));
        CopyMissing(SaveHeader(source), SaveHeader(target));
        CopyMissing(SaveFile(source), SaveFile(target));
        return true;
    }

    private static void CopyMissing(string source, string target)
    {
        if (File.Exists(target)) return;
        Directory.CreateDirectory(Path.GetDirectoryName(target));
        string temporary = target + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            File.Copy(source, temporary);
            try { File.Move(temporary, target); }
            catch (IOException) { if (!File.Exists(target)) throw; }
        }
        finally { File.Delete(temporary); }
    }

    private static FrancoData ReadMarked(string root)
    {
        var marker = new FileInfo(Path.Combine(root, MarkerName));
        if (!marker.Exists || marker.Length > 128 || File.ReadAllText(marker.FullName).Trim() != MarkerVersion)
            throw new IOException("Invalid Franco.marker in " + root);
        var data = At(root);
        if (!File.Exists(Path.Combine(data.Title, "default.xex")))
            throw new IOException("The Franco data directory is incomplete: " + root);
        return data;
    }

    public static FrancoData Resolve(string programDirectory, bool preferChinese)
    {
        string program = Path.GetFullPath(programDirectory);
        var english = At(Path.Combine(program, "xbox360-preview-data-v1"));
        var chinese = At(Path.Combine(program, "xbox360-preview-data-zh-cn-v3"));
        var primary = preferChinese ? chinese : english;
        var secondary = preferChinese ? english : chinese;
        var legacy = File.Exists(Path.Combine(primary.Title, "default.xex")) ||
                     !File.Exists(Path.Combine(secondary.Title, "default.xex")) ? primary : secondary;

        string titleOverride = Environment.GetEnvironmentVariable("HLEIG_TITLE_ROOT");
        if (!String.IsNullOrWhiteSpace(titleOverride))
        {
            string title = Path.GetFullPath(titleOverride);
            var parent = Directory.GetParent(title);
            string root = parent != null && parent.Parent != null &&
                          String.Equals(parent.Name, "x360rs_verified", StringComparison.OrdinalIgnoreCase)
                ? parent.Parent.FullName : legacy.Root;
            return new FrancoData(root, title);
        }

        string rootOverride = Environment.GetEnvironmentVariable("HLEIG_DATA_ROOT");
        if (!String.IsNullOrWhiteSpace(rootOverride)) return ReadMarked(Path.GetFullPath(rootOverride));

        string selected = SelectedDataFile();
        if (File.Exists(selected))
        {
            string selectedDirectory = File.ReadAllText(selected).Trim();
            if (Path.IsPathRooted(selectedDirectory) && Directory.Exists(selectedDirectory))
                return ReadMarked(selectedDirectory);
        }
        var sibling = new DirectoryInfo(program).Parent;
        var candidates = new[] { DataDirectory(), Path.Combine(program, "Franco"),
                                  sibling == null ? program : Path.Combine(sibling.FullName, "Franco"),
                                  program };
        foreach (string directory in candidates)
        {
            var marker = new FileInfo(Path.Combine(directory, MarkerName));
            if (!marker.Exists) continue;
            // The unopened archive shares the marker name and may sit beside the executable.
            if (String.Equals(directory, program, StringComparison.OrdinalIgnoreCase) && marker.Length > 128) continue;
            return ReadMarked(directory);
        }
        return legacy;
    }
}

// Shared by the launcher and navigation entry point. Only receives this launch's
// child process object. Title and icon updates never activate a window.
public static class PortGameWindow
{
    private const string User = "user32.dll";
    [System.Runtime.InteropServices.DllImport(User)]
    private static extern uint GetWindowThreadProcessId(IntPtr window, out uint process);
    [System.Runtime.InteropServices.DllImport(User, EntryPoint="SendMessageTimeoutW", CharSet=System.Runtime.InteropServices.CharSet.Unicode)]
    private static extern IntPtr SetTitle(IntPtr window, uint message, IntPtr param, string text, uint flags, uint timeout, out IntPtr result);
    [System.Runtime.InteropServices.DllImport(User, EntryPoint="SendMessageTimeoutW")]
    private static extern IntPtr SetIcon(IntPtr window, uint message, IntPtr param, IntPtr icon, uint flags, uint timeout, out IntPtr result);
    [System.Runtime.InteropServices.DllImport("shell32.dll", CharSet=System.Runtime.InteropServices.CharSet.Unicode)]
    private static extern uint ExtractIconEx(string file, int index, out IntPtr large, out IntPtr small, uint count);
    [System.Runtime.InteropServices.DllImport(User)]
    private static extern bool DestroyIcon(IntPtr icon);

    public static void Follow(System.Diagnostics.Process child, string root, bool godot)
    {
        int id = child.Id;
        DateTime started;
        try { started = child.StartTime; }
        catch (InvalidOperationException) { return; }
        catch (System.ComponentModel.Win32Exception) { return; }
        string expected = Path.GetFullPath(Path.Combine(root, godot ? "Godot.exe" : @"runtime\ds_ignition.exe"));
        string label = "Dead Space Ignition Port · " + (godot ? "Godot" : "Xbox");
        System.Threading.ThreadPool.QueueUserWorkItem(delegate
        {
            IntPtr large = IntPtr.Zero, small = IntPtr.Zero, last = IntPtr.Zero;
            try
            {
                using (var app = System.Diagnostics.Process.GetProcessById(id))
                {
                    if (app.StartTime != started ||
                        !String.Equals(app.MainModule.FileName, expected, StringComparison.OrdinalIgnoreCase)) return;
                    ExtractIconEx(Path.Combine(root, "HLEIG-Online.exe"), 0, out large, out small, 1);
                    do
                    {
                        app.Refresh();
                        IntPtr handle = app.MainWindowHandle;
                        uint owner;
                        if (handle == IntPtr.Zero || GetWindowThreadProcessId(handle, out owner) == 0 || owner != id) continue;
                        IntPtr result;
                        string title = app.MainWindowTitle;
                        // A restarted Xbox session can already have received its native
                        // title by the first poll. Only accept the known game windows.
                        bool nativeTitle = !godot &&
                            title.StartsWith("ds_ignition [rexglue-", StringComparison.OrdinalIgnoreCase);
                        if (title.Length != 0 && title != label && !nativeTitle &&
                            title.IndexOf("Ignition", StringComparison.OrdinalIgnoreCase) < 0 &&
                            title.IndexOf("Godot", StringComparison.OrdinalIgnoreCase) < 0) continue;
                        if (title != label) SetTitle(handle, 12, IntPtr.Zero, label, 2, 120, out result);
                        if (last == handle) continue;
                        if (small != IntPtr.Zero && SetIcon(handle, 128, IntPtr.Zero, small, 2, 120, out result) == IntPtr.Zero) continue;
                        if (large != IntPtr.Zero && SetIcon(handle, 128, new IntPtr(1), large, 2, 120, out result) == IntPtr.Zero) continue;
                        last = handle;
                    } while (!app.WaitForExit(last == IntPtr.Zero ? 200 : 1400));
                }
            }
            catch (ArgumentException) { }
            catch (InvalidOperationException) { }
            catch (System.ComponentModel.Win32Exception) { }
            finally
            {
                if (small != IntPtr.Zero) DestroyIcon(small);
                if (large != IntPtr.Zero && large != small) DestroyIcon(large);
            }
        });
    }
}
