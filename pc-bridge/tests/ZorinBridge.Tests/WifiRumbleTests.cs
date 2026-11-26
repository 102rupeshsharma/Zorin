using ZorinBridge.Core;
using Xunit;

namespace ZorinBridge.Tests;

/// <summary>A virtual Xbox controller whose game rumble the test sets by hand.</summary>
internal sealed class RumblePad : IVirtualPad
{
    public XboxState Seen = XboxState.Neutral;
    public bool Plugged;
    private Action<byte, byte>? _rumble;
    public void Connect() => Plugged = true;
    public void Submit(XboxState s) => Seen = s;
    public void Disconnect() => Plugged = false;
    public void SetRumbleHandler(Action<byte, byte>? handler) => _rumble = handler;
    /// <summary>The game sets rumble.</summary>
    public void GameRumble(byte large, byte small) => _rumble?.Invoke(large, small);
}

internal sealed class RecordingPc : IPcInput
{
    public readonly List<string> Events = [];
    public void MouseMove(int dx, int dy) => Events.Add($"move {dx},{dy}");
    public void MouseWheel(int steps) => Events.Add($"wheel {steps}");
    public void MouseButton(int button, bool down) => Events.Add($"button {button} {(down ? "down" : "up")}");
    public void Key(int vk, bool down) => Events.Add($"key {vk} {(down ? "down" : "up")}");
    public void Type(string text) => Events.Add($"type {text}");
}

/// <summary>3.12.0 reports: analog triggers, each layout told apart by its length.</summary>
public class TriggerReportTests
{
    [Fact]
    public void NineBytesCarryTheTriggers()
    {
        var r = ZorinReport.Parse(new byte[] { 1, 0, 0x80, 0, 0, 0, 0, 120, 255 })!.Value;
        Assert.Equal(120, r.LeftTrigger);
        Assert.Equal(255, r.RightTrigger);
        Assert.Equal(0, r.Diagonals); // not mistaken for the diagonal byte
    }

    [Fact]
    public void TenBytesCarryDiagonalsAndTriggers()
    {
        var r = ZorinReport.Parse(new byte[] { 1, 0, 0x80, 0, 0, 0, 0, 0b0000_0001, 40, 50 })!.Value;
        Assert.Equal(1, r.Diagonals);
        Assert.Equal(40, r.LeftTrigger);
        Assert.Equal(50, r.RightTrigger);
    }

    [Fact]
    public void OlderLayoutsAreUnchanged()
    {
        var eight = ZorinReport.Parse(new byte[] { 1, 0, 0x80, 0, 0, 0, 0, 0b1000_0000 })!.Value;
        Assert.Equal(0b1000_0000, eight.Diagonals);
        Assert.Equal(0, eight.LeftTrigger);
        Assert.Equal(ZorinReport.Neutral, ZorinReport.Parse(new byte[] { 1, 0, 0x80, 0, 0, 0, 0 })!.Value);
    }

    [Fact]
    public void RoundTripWithTriggers()
    {
        var r = new ZorinReport(3, 2, 10, -20, 30, -40, 0b0101, 77, 200);
        Assert.Equal(r, ZorinReport.Parse(r.ToBytes(extended: true, triggers: true))!.Value);
        Assert.Equal(r with { Diagonals = 0 }, ZorinReport.Parse(r.ToBytes(triggers: true))!.Value);
    }

    [Theory]
    [InlineData(false, 0, 0)]
    [InlineData(true, 0, 255)]      // digital L2 only: a full press, as before
    [InlineData(true, 90, 90)]      // analog finger on L2 (the phone also presses the button): the depth counts
    [InlineData(false, 140, 140)]
    public void TriggerMapping(bool pressed, int analog, int expected)
    {
        var buttons = pressed ? 1 << ((int)ZorinButton.L2 - 1) : 0;
        var s = XboxMapper.Map(new ZorinReport(buttons, ZorinReport.HatReleased, 0, 0, 0, 0, LeftTrigger: analog));
        Assert.Equal(expected, s.LeftTrigger);
    }

    [Fact]
    public void MatcherAcceptsTheNewShapes()
    {
        foreach (var len in new[] { 9, 10 })
            Assert.True(DeviceMatcher.Score(new HidCandidate("p", "Phone", 1, 2, true, len)) > 0, len.ToString());
    }
}

/// <summary>3.12.0 game rumble back to the phone.</summary>
public class RumbleTests
{
    [Fact]
    public void GameRumbleReachesThePhoneAndStopsWhenItLeaves()
    {
        var pad = new RumblePad();
        var hub = new PadHub(() => pad);
        var got = new List<(byte, byte)>();
        hub.OnDeviceFound("bt1", "ZORIN Gamepad", (l, s) => got.Add((l, s)));
        pad.GameRumble(200, 40);
        Assert.Equal(((byte)200, (byte)40), got[^1]);

        hub.Tick(); // a running rumble is repeated
        Assert.Equal(2, got.Count);
        Assert.Equal(((byte)200, (byte)40), got[^1]);

        hub.OnDeviceLost("bt1");
        Assert.Equal(((byte)0, (byte)0), got[^1]); // the phone is told to stop
    }

    [Fact]
    public void StoppedRumbleIsNotRepeated()
    {
        var pad = new RumblePad();
        var hub = new PadHub(() => pad);
        var got = new List<(byte, byte)>();
        hub.OnDeviceFound("bt1", "ZORIN Gamepad", (l, s) => got.Add((l, s)));
        pad.GameRumble(0, 0);
        var n = got.Count;
        hub.Tick();
        Assert.Equal(n, got.Count);
    }

    [Fact]
    public void WifiCompanionOfTheSamePlayerGetsTheRumble()
    {
        var pads = new List<RumblePad>();
        var hub = new PadHub(() => { var p = new RumblePad(); pads.Add(p); return p; });
        hub.OnDeviceFound("bt1", "ZORIN Gamepad");      // P1 over Bluetooth, no rumble channel
        hub.OnDeviceFound("bt2", "ZORIN Gamepad P2");   // P2
        var p1 = new List<(byte, byte)>();
        var p2 = new List<(byte, byte)>();
        hub.SetCompanion("wifi-a", 1, (l, s) => p1.Add((l, s)));
        hub.SetCompanion("wifi-b", 2, (l, s) => p2.Add((l, s)));
        pads[1].GameRumble(90, 0); // player 2's game rumble
        Assert.Empty(p1);
        Assert.Equal(((byte)90, (byte)0), p2.Single());
        hub.RemoveCompanion("wifi-b");
        pads[1].GameRumble(10, 10);
        Assert.Single(p2);
    }
}

/// <summary>3.12.0 Wi-Fi link logic, without a network.</summary>
public class LinkSessionTests
{
    private readonly List<(string To, byte[] Data)> _sent = [];
    private readonly Dictionary<string, LinkAccess> _access = new();
    private readonly List<RumblePad> _pads = [];
    private readonly PadHub _hub;
    private readonly RecordingPc _pc = new();
    private readonly LinkSessions _link;
    private const string Phone = "192.168.1.33:50000";
    private const string Ip = "192.168.1.33";

    public LinkSessionTests()
    {
        _hub = new PadHub(() => { var p = new RumblePad(); _pads.Add(p); return p; });
        _link = new LinkSessions(_hub, _pc, (to, d) => _sent.Add((to, d)), ip => _access.GetValueOrDefault(ip, LinkAccess.Ask), "GAMING-PC");
    }

    private byte? LastType => _sent.Count == 0 ? null : LinkProtocol.TypeOf(_sent[^1].Data);
    private void Handle(byte[] d, long now = 0) => _link.Handle(Phone, Ip, d, now);

    [Fact]
    public void DiscoverIsAnsweredWithThePcName()
    {
        Handle(LinkProtocol.MakeDiscover());
        Assert.Equal(LinkProtocol.Offer, LastType);
        Assert.Equal("GAMING-PC", System.Text.Encoding.UTF8.GetString(_sent[^1].Data, 4, _sent[^1].Data.Length - 4));
    }

    [Fact]
    public void AnUnknownPhoneMustBeAllowedFirst()
    {
        Handle(LinkProtocol.MakeHello(1, true, "ZORIN Wi-Fi"));
        Assert.Empty(_sent);                          // no answer yet
        Assert.Equal(0, _hub.Count);                  // no controller
        Assert.Equal(Ip, _link.Pending.Single().Address);
        Handle(LinkProtocol.MakeReport(1, new ZorinReport(2, 8, 0, 0, 0, 0).ToBytes()[1..]));
        Assert.Empty(_sent);                          // nothing it sends is used

        _access[Ip] = LinkAccess.Allowed;             // the user clicked Allow
        _link.Answered(Ip);
        Handle(LinkProtocol.MakeHello(1, true, "ZORIN Wi-Fi")); // the phone asks again
        Assert.Equal(LinkProtocol.Welcome, LastType);
        Assert.Equal(1, _hub.Count);
        Assert.Empty(_link.Pending);
    }

    [Fact]
    public void BlockedPhonesAreIgnored()
    {
        _access[Ip] = LinkAccess.Blocked;
        Handle(LinkProtocol.MakeHello(1, true, "ZORIN Wi-Fi"));
        Assert.Empty(_sent);
        Assert.Empty(_link.Pending);
        Assert.Equal(0, _hub.Count);
    }

    [Fact]
    public void ControllerOverWifiDrivesItsOwnXboxControllerInOrder()
    {
        _access[Ip] = LinkAccess.Allowed;
        Handle(LinkProtocol.MakeHello(2, true, "ZORIN Wi-Fi P2"));
        Assert.Equal(2, _sent[^1].Data[4]); // player 2
        var cross = 1 << ((int)ZorinButton.Cross - 1);
        Handle(LinkProtocol.MakeReport(5, new ZorinReport(cross, 8, 0, 0, 0, 0, LeftTrigger: 99).ToBytes(triggers: true)[1..]));
        Assert.True(_pads[0].Seen.Has(XboxButtons.A));
        Assert.Equal(99, _pads[0].Seen.LeftTrigger);
        // an older datagram arriving late must not press A again after the release
        Handle(LinkProtocol.MakeReport(6, new ZorinReport(0, 8, 0, 0, 0, 0).ToBytes()[1..]));
        Handle(LinkProtocol.MakeReport(5, new ZorinReport(cross, 8, 0, 0, 0, 0).ToBytes()[1..]));
        Assert.False(_pads[0].Seen.Has(XboxButtons.A));
    }

    [Fact]
    public void RumbleGoesBackOverWifi()
    {
        _access[Ip] = LinkAccess.Allowed;
        Handle(LinkProtocol.MakeHello(1, true, "ZORIN Wi-Fi"));
        _pads[0].GameRumble(255, 128);
        Assert.Equal(LinkProtocol.Rumble, LastType);
        Assert.Equal(new byte[] { 255, 128 }, _sent[^1].Data[4..]);
    }

    [Fact]
    public void PingIsEchoed()
    {
        _access[Ip] = LinkAccess.Allowed;
        Handle(LinkProtocol.MakeHello(1, false, "ZORIN Wi-Fi"));
        Handle(LinkProtocol.MakePing(123456789));
        Assert.Equal(LinkProtocol.Pong, LastType);
        Assert.Equal(LinkProtocol.MakePing(123456789)[4..], _sent[^1].Data[4..]);
    }

    [Fact]
    public void MouseAndKeysAreAppliedOnceAndReleasedWhenThePhoneGoesQuiet()
    {
        _access[Ip] = LinkAccess.Allowed;
        Handle(LinkProtocol.MakeHello(1, false, "ZORIN Wi-Fi"), now: 0);
        Handle(LinkProtocol.MakeMouse(1, 5, -3, 0, 1), now: 10);  // move + left down
        Handle(LinkProtocol.MakeMouse(1, 5, -3, 0, 1), now: 11);  // duplicate: ignored
        Handle(LinkProtocol.MakeMouse(2, 0, 0, 2, 1), now: 20);   // wheel, still held
        Handle(LinkProtocol.MakeKeys(3, 0x57), now: 30);          // W down
        Handle(LinkProtocol.MakeKeys(4, 0x57, 0x10), now: 40);    // + Shift
        Handle(LinkProtocol.MakeKeys(4, 0x57, 0x10), now: 41);    // repeat: nothing new
        Handle(LinkProtocol.MakeText(5, "gg"), now: 50);
        Assert.Equal(["move 5,-3", "button 0 down", "wheel 2", "key 87 down", "key 16 down", "type gg"], _pc.Events);

        _link.Tick(50 + LinkProtocol.TimeoutMs + 1); // silence
        Assert.Contains("key 87 up", _pc.Events);
        Assert.Contains("key 16 up", _pc.Events);
        Assert.Contains("button 0 up", _pc.Events);
        Assert.Empty(_link.Sessions);
    }

    [Fact]
    public void WifiControllerIsUnpluggedWhenThePhoneLeaves()
    {
        _access[Ip] = LinkAccess.Allowed;
        Handle(LinkProtocol.MakeHello(1, true, "ZORIN Wi-Fi"));
        Assert.Equal(1, _hub.Count);
        Handle(LinkProtocol.MakeBye());
        Assert.Equal(0, _hub.Count);
        Assert.False(_pads[0].Plugged);
    }

    [Fact]
    public void SwitchingToBluetoothTurnsTheSessionIntoACompanion()
    {
        _access[Ip] = LinkAccess.Allowed;
        Handle(LinkProtocol.MakeHello(1, true, "ZORIN Wi-Fi"));
        Assert.Equal(1, _hub.Count);
        Handle(LinkProtocol.MakeHello(1, false, "ZORIN Wi-Fi"));
        Assert.Equal(0, _hub.Count); // the Wi-Fi controller is gone (the phone now plays over Bluetooth)
        Assert.False(_link.Sessions.Single().Controller);
    }

    [Theory]
    [InlineData(1, 0, true)]
    [InlineData(0, 1, false)]
    [InlineData(0, 65535, true)]   // wraps
    [InlineData(5, -1, true)]      // nothing yet
    public void SequenceNumbers(int seq, int last, bool newer) => Assert.Equal(newer, LinkProtocol.IsNewer(seq, last));
}

/// <summary>3.12.0 Wi-Fi link: a phone whose link restarted keeps its player number.</summary>
public class LinkReconnectTests
{
    [Fact]
    public void APhoneComingBackFromANewPortKeepsPlayerOne()
    {
        var hub = new PadHub(() => new RumblePad());
        var sent = new List<(string, byte[])>();
        var link = new LinkSessions(hub, null, (k, d) => sent.Add((k, d)), _ => LinkAccess.Allowed, "PC");
        link.Handle("10.0.0.5:40000", "10.0.0.5", LinkProtocol.MakeHello(1, true, "ZORIN Wi-Fi"), 0);
        Assert.Equal(1, hub.PlayerOf("wifi:10.0.0.5:40000"));
        // the app restarted its link (new socket, no BYE)
        link.Handle("10.0.0.5:40001", "10.0.0.5", LinkProtocol.MakeHello(1, true, "ZORIN Wi-Fi"), 100);
        Assert.Equal(1, hub.Count);
        Assert.Equal(1, hub.PlayerOf("wifi:10.0.0.5:40001"));
        Assert.Equal(1, sent[^1].Item2[4]); // WELCOME player 1, not 2
    }

    [Fact]
    public void BlockedPhonesDoNotEvenLearnThePcName()
    {
        var hub = new PadHub(() => new RumblePad());
        var sent = new List<(string, byte[])>();
        var link = new LinkSessions(hub, null, (k, d) => sent.Add((k, d)), _ => LinkAccess.Blocked, "PC");
        link.Handle("10.0.0.9:1", "10.0.0.9", LinkProtocol.MakeDiscover(), 0);
        Assert.Empty(sent);
    }
}

/// <summary>The ZORIN brand (formerly PadLink): phones still named the old way are found and numbered.</summary>
public class RebrandTests
{
    [Theory]
    [InlineData("ZORIN Gamepad", 1)]
    [InlineData("ZORIN Gamepad P2", 2)]
    [InlineData("PadLink Gamepad P2", 2)]   // paired before the rename
    [InlineData("PS2 Gamepad", 1)]
    public void OldAndNewNames(string name, int player) => Assert.Equal(player, PadHub.PlayerFromName(name));

    [Fact]
    public void AnOldPadLinkPhoneIsStillPicked() =>
        Assert.NotNull(DeviceMatcher.Pick([new HidCandidate("p", "PadLink", 0x1234, 1, true, 7)]));
}
