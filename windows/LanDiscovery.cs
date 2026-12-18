using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Text.RegularExpressions;

// Announcements only. Room admission is still controlled by the host.
internal static class LanDiscovery
{
    internal const int Port = 27879;
    internal sealed class Room
    {
        internal string Endpoint, Code, Mode, Level;
        public override string ToString() { return Endpoint + "   " + Mode + "   #" + Level; }
    }

    private static bool Network(IPAddress local, out uint mask)
    {
        mask = 0;
        foreach (var adapter in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (adapter.OperationalStatus != OperationalStatus.Up) continue;
            foreach (var ip in adapter.GetIPProperties().UnicastAddresses)
                if (ip.Address.Equals(local) && ip.IPv4Mask != null)
                {
                    mask = Bits(ip.IPv4Mask);
                    return mask != 0 && mask < 0xfffffffe;
                }
        }
        return false;
    }

    private static uint Bits(IPAddress address)
    {
        var bytes = address.GetAddressBytes();
        return ((uint)bytes[0] << 24) | ((uint)bytes[1] << 16) | ((uint)bytes[2] << 8) | bytes[3];
    }

    internal static Room Parse(string text, IPAddress sender)
    {
        var match = Regex.Match(text, @"\AHLEIG1 ([1-9][0-9]{0,4}) ([23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{12}) (hardware-crack|system-override|trace-route) ([1-5])\z");
        if (!match.Success || Int32.Parse(match.Groups[1].Value, CultureInfo.InvariantCulture) > 65535) return null;
        return new Room { Endpoint = sender + ":" + match.Groups[1].Value, Code = match.Groups[2].Value,
                          Mode = match.Groups[3].Value, Level = match.Groups[4].Value };
    }

    internal static bool Advertise(string endpoint, string code, string mode, int level)
    {
        string ip; int port; uint mask;
        if (!LanRoomOptions.TryEndpoint(endpoint, out ip, out port)) return false;
        var local = IPAddress.Parse(ip);
        try
        {
            if (!Network(local, out mask)) return false;
            uint b = Bits(local) | ~mask;
            var broadcast = new IPAddress(new byte[] { (byte)(b >> 24), (byte)(b >> 16), (byte)(b >> 8), (byte)b });
            var message = String.Format(CultureInfo.InvariantCulture, "HLEIG1 {0} {1} {2} {3}", port, code, mode, level);
            if (Parse(message, local) == null) return false;
            var bytes = Encoding.ASCII.GetBytes(message);
            using (var socket = new UdpClient(new IPEndPoint(local, 0)))
            {
                socket.EnableBroadcast = true;
                socket.Send(bytes, bytes.Length, new IPEndPoint(broadcast, Port));
            }
            return true;
        }
        catch (SocketException) { return false; }
        catch (NetworkInformationException) { return false; }
    }

    internal static List<Room> Listen(string ip)
    {
        var found = new Dictionary<string, Room>();
        var local = IPAddress.Parse(ip);
        uint mask;
        if (!Network(local, out mask)) return new List<Room>();
        using (var udp = new UdpClient(AddressFamily.InterNetwork))
        {
            var socket = udp.Client;
            socket.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            socket.Bind(new IPEndPoint(IPAddress.Any, Port));
            socket.ReceiveTimeout = 250;
            var watch = Stopwatch.StartNew();
            var body = new byte[128];
            EndPoint remote = new IPEndPoint(IPAddress.Any, 0);
            while (watch.ElapsedMilliseconds < 3000 && found.Count < 32)
            {
                try
                {
                    SocketFlags flags = SocketFlags.None;
                    IPPacketInformation packet;
                    int length = socket.ReceiveMessageFrom(body, 0, body.Length, ref flags, ref remote, out packet);
                    var sender = ((IPEndPoint)remote).Address;
                    if ((Bits(sender) & mask) != (Bits(local) & mask) ||
                        (Bits(packet.Address) | ~mask) != (Bits(local) | ~mask)) continue;
                    var room = Parse(Encoding.ASCII.GetString(body, 0, length), sender);
                    if (room != null) found[room.Endpoint] = room;
                }
                catch (SocketException error)
                {
                    if (error.SocketErrorCode != SocketError.TimedOut && error.SocketErrorCode != SocketError.MessageSize) throw;
                }
            }
        }
        return new List<Room>(found.Values);
    }
}
