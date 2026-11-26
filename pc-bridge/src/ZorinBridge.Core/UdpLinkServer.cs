using System.Collections.Concurrent;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace ZorinBridge.Core;

/// <summary>
/// 3.12.0: the Wi-Fi link's UDP socket (port <see cref="LinkProtocol.Port"/>), a receive thread and a timer.
/// All logic is in <see cref="LinkSessions"/>. Throws <see cref="SocketException"/> when the port is in use.
/// </summary>
public sealed class UdpLinkServer : IDisposable
{
    private readonly UdpClient _udp;
    private readonly ConcurrentDictionary<string, IPEndPoint> _endpoints = new();
    private readonly Timer _tick;
    private volatile bool _disposed;

    public LinkSessions Sessions { get; }

    public UdpLinkServer(PadHub hub, IPcInput? pc, Func<string, LinkAccess> access, string? pcName = null)
    {
        _udp = new UdpClient(AddressFamily.InterNetwork);
        _udp.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, false);
        _udp.Client.Bind(new IPEndPoint(IPAddress.Any, LinkProtocol.Port));
        _udp.EnableBroadcast = true;
        if (OperatingSystem.IsWindows())
        {
            // Windows reports "port unreachable" from an earlier send as an error on the NEXT receive; ignore it
            const int SioUdpConnReset = -1744830452;
            try { _udp.Client.IOControl(SioUdpConnReset, [0, 0, 0, 0], null); } catch { }
        }
        Sessions = new LinkSessions(hub, pc, Send, access, pcName ?? Environment.MachineName);
        new Thread(ReceiveLoop) { IsBackground = true, Name = "zorin-wifi", Priority = ThreadPriority.AboveNormal }.Start();
        _tick = new Timer(_ => { try { Sessions.Tick(Environment.TickCount64); } catch { } }, null, 250, 250);
    }

    private void Send(string key, byte[] data)
    {
        if (_disposed || !_endpoints.TryGetValue(key, out var ep)) return;
        try { _udp.Send(data, data.Length, ep); } catch { /* phone gone */ }
    }

    private void ReceiveLoop()
    {
        while (!_disposed)
        {
            try
            {
                var from = new IPEndPoint(IPAddress.Any, 0);
                var data = _udp.Receive(ref from);
                var key = from.ToString();
                _endpoints[key] = from;
                Sessions.Handle(key, from.Address.ToString(), data, Environment.TickCount64);
            }
            catch (ObjectDisposedException) { break; }
            catch (SocketException) when (!_disposed) { /* a broken datagram or a reset: keep listening */ }
            catch when (!_disposed) { }
            catch { break; }
        }
    }

    /// <summary>This PC's IPv4 addresses on active networks (what the user can type on the phone).</summary>
    public static List<string> LocalAddresses()
    {
        var list = new List<string>();
        try
        {
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                if (ni.Description.Contains("virtual", StringComparison.OrdinalIgnoreCase) || ni.Description.Contains("hyper-v", StringComparison.OrdinalIgnoreCase)) continue;
                foreach (var a in ni.GetIPProperties().UnicastAddresses)
                    if (a.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(a.Address)) list.Add(a.Address.ToString());
            }
        }
        catch { }
        return list.Distinct().ToList();
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        _tick.Dispose();
        try { Sessions.EndAll(); } catch { }
        try { _udp.Dispose(); } catch { }
    }
}
