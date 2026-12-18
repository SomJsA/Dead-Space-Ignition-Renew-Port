using System;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Text.RegularExpressions;
using System.Web.Script.Serialization;

internal sealed class RoomPeerProcess : IDisposable
{
    private readonly Process process;
    internal readonly string Origin, Token;

    public sealed class Reply
    {
        public string transport { get; set; }
        public int port { get; set; }
        public string token { get; set; }
    }

    private RoomPeerProcess(Process process, Reply reply)
    {
        this.process = process;
        Origin = "http://127.0.0.1:" + reply.port.ToString(CultureInfo.InvariantCulture);
        Token = reply.token;
    }

    internal static RoomPeerProcess Start(string executable, string ticket, bool lan = false)
    {
        if (!File.Exists(executable)) throw new IOException("Peer runtime is missing.");
        var info = new ProcessStartInfo(executable) { UseShellExecute = false, CreateNoWindow = true,
            WorkingDirectory = Path.GetDirectoryName(executable), RedirectStandardInput = true,
            RedirectStandardOutput = true };
        var process = Process.Start(info);
        bool connected = false;
        try
        {
            process.StandardInput.WriteLine(ticket);
            process.StandardInput.Flush();
            var line = process.StandardOutput.ReadLineAsync();
            if (!line.Wait(20000) || String.IsNullOrEmpty(line.Result))
                throw new IOException("Peer setup did not respond.");
            Reply reply = new JavaScriptSerializer().Deserialize<Reply>(line.Result);
            if (!lan && reply != null && reply.transport == "http") return null;
            if (reply == null || reply.transport != (lan ? "lan" : "peer") || reply.port < 1 || reply.port > 65535 ||
                !Regex.IsMatch(reply.token ?? "", @"\A[0-9a-f]{64}\z"))
                throw new IOException("Invalid peer setup response.");
            connected = true;
            return new RoomPeerProcess(process, reply);
        }
        finally
        {
            if (!connected) Stop(process);
        }
    }

    public void Dispose() { Stop(process); }

    private static void Stop(Process process)
    {
        using (process)
        {
            try { process.StandardInput.Close(); }
            catch (IOException) { }
            if (!process.WaitForExit(4500)) process.Kill();
        }
    }
}
