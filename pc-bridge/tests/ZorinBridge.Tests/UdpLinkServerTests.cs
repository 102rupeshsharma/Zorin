using System.Net;
using System.Net.Sockets;
using ZorinBridge.Core;
using Xunit;

namespace ZorinBridge.Tests;

/// <summary>The real UDP server on this PC's loopback (skipped when the port is taken, e.g. ZorinBridge is open).</summary>
public class UdpLinkServerTests
{
    private static byte[] Receive(UdpClient c)
    {
        var from = new IPEndPoint(IPAddress.Any, 0);
        return c.Receive(ref from);
    }

    [Fact]
    public void DiscoverHelloReportAndRumbleOverARealSocket()
    {
        var pads = new List<RumblePad>();
        var hub = new PadHub(() => { var p = new RumblePad(); pads.Add(p); return p; });
        UdpLinkServer server;
        try { server = new UdpLinkServer(hub, new RecordingPc(), _ => LinkAccess.Allowed, "TEST-PC"); }
        catch (SocketException) { return; } // port in use on this machine: nothing to test here
        using (server)
        {
            using var phone = new UdpClient(new IPEndPoint(IPAddress.Loopback, 0));
            phone.Client.ReceiveTimeout = 3000;
            var pc = new IPEndPoint(IPAddress.Loopback, LinkProtocol.Port);

            phone.Send(LinkProtocol.MakeDiscover(), pc);
            Assert.Equal(LinkProtocol.Offer, LinkProtocol.TypeOf(Receive(phone)));

            phone.Send(LinkProtocol.MakeHello(1, true, "ZORIN Wi-Fi"), pc);
            Assert.Equal(LinkProtocol.Welcome, LinkProtocol.TypeOf(Receive(phone)));
            Assert.Equal(1, hub.Count);

            var cross = 1 << ((int)ZorinButton.Cross - 1);
            phone.Send(LinkProtocol.MakeReport(1, new ZorinReport(cross, 8, 0, 0, 0, 0).ToBytes()[1..]), pc);
            var deadline = Environment.TickCount64 + 2000;
            while (!pads[0].Seen.Has(XboxButtons.A) && Environment.TickCount64 < deadline) Thread.Sleep(5);
            Assert.True(pads[0].Seen.Has(XboxButtons.A));

            pads[0].GameRumble(180, 20);
            var r = Receive(phone);
            Assert.Equal(LinkProtocol.Rumble, LinkProtocol.TypeOf(r));
            Assert.Equal(180, r[4]);
        }
        Assert.Equal(0, hub.Count); // closing the server unplugs the Wi-Fi controller
    }
}
