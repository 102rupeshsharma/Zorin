namespace ZorinBridge.Core;

/// <summary>Mouse and keyboard on the PC (Windows SendInput in the app, a recorder in tests).</summary>
public interface IPcInput
{
    void MouseMove(int dx, int dy);
    void MouseWheel(int steps);
    /// <summary>[button] 0 = left, 1 = right, 2 = middle.</summary>
    void MouseButton(int button, bool down);
    /// <summary>[vk] = Windows virtual-key code.</summary>
    void Key(int vk, bool down);
    void Type(string text);
}

/// <summary>Which phones may use the Wi-Fi link. Nothing a phone sends is used until the user allowed its address.</summary>
public enum LinkAccess { Allowed, Blocked, Ask }

/// <summary>One phone on the Wi-Fi link as the window shows it.</summary>
public sealed record LinkSessionView(string Address, int Player, bool Controller, string Name);

/// <summary>
/// 3.12.0: everything ZorinBridge does with the Wi-Fi link, without the socket (so it is tested without a network).
///  - A phone says HELLO. Unknown addresses are only accepted once the user clicked Allow (<see cref="Allow"/>);
///    until then the phone keeps asking and nothing it sends is used.
///  - Controller over Wi-Fi: the phone becomes a player in the <see cref="PadHub"/> (its own Xbox controller), and
///    game rumble goes back to it. Controller over Bluetooth: the link is a "companion" that receives the rumble of
///    the Xbox controller with the same player number.
///  - Mouse and keys: applied to the PC (only for allowed phones); held buttons/keys are released when the phone
///    goes quiet for <see cref="LinkProtocol.TimeoutMs"/> or says BYE.
/// Thread-safe.
/// </summary>
public sealed class LinkSessions(PadHub hub, IPcInput? pc, Action<string, byte[]> send, Func<string, LinkAccess> access, string pcName)
{
    private sealed class Session(string key, string address)
    {
        public string Key { get; } = key;
        public string Address { get; } = address;
        public int Player = 1;
        public bool Controller;
        public string Name = "ZORIN";
        public long LastHeard;
        public int LastReportSeq = -1, LastMouseSeq = -1, LastKeysSeq = -1, LastTextSeq = -1;
        public int MouseButtons;
        public HashSet<int> Keys = [];
        public string DeviceId => "wifi:" + Key;
    }

    private readonly object _lock = new();
    private readonly Dictionary<string, Session> _sessions = new();

    /// <summary>A phone connected or left, or asks to be allowed (any thread).</summary>
    public event Action? Changed;

    /// <summary>Addresses waiting for Allow / Block, with the name the phone gave.</summary>
    private readonly Dictionary<string, string> _pending = new();

    public IReadOnlyList<LinkSessionView> Sessions
    {
        get { lock (_lock) return _sessions.Values.OrderBy(s => s.Player).Select(s => new LinkSessionView(s.Address, s.Player, s.Controller, s.Name)).ToList(); }
    }

    public IReadOnlyList<(string Address, string Name)> Pending
    {
        get { lock (_lock) return _pending.Select(p => (p.Key, p.Value)).ToList(); }
    }

    /// <summary>The user answered the "allow this phone?" question (the phone's next HELLO then connects).</summary>
    public void Answered(string address)
    {
        lock (_lock) _pending.Remove(address);
        Changed?.Invoke();
    }

    /// <summary>
    /// One datagram from [key] (the sender's ip:port) at [address] (its ip). Replies are sent through the send callback.
    /// </summary>
    public void Handle(string key, string address, ReadOnlySpan<byte> d, long now)
    {
        var type = LinkProtocol.TypeOf(d);
        if (type == null) return;
        if (type == LinkProtocol.Discover)
        {
            if (access(address) != LinkAccess.Blocked) send(key, LinkProtocol.MakeOffer(pcName)); // blocked phones learn nothing
            return;
        }
        if (type == LinkProtocol.Hello) { OnHello(key, address, d, now); return; }

        Session? s;
        lock (_lock) { if (!_sessions.TryGetValue(key, out s)) return; s.LastHeard = now; } // unknown phone: silence makes it say HELLO again
        switch (type)
        {
            case LinkProtocol.Ping:
                if (d.Length >= 12) send(key, LinkProtocol.MakePong(d));
                break;
            case LinkProtocol.Report:
                if (!s.Controller) break;
                var seq = LinkProtocol.Seq(d);
                lock (_lock) { if (!LinkProtocol.IsNewer(seq, s.LastReportSeq)) break; s.LastReportSeq = seq; }
                var report = LinkProtocol.ReadReport(d);
                if (report != null) hub.OnReport(s.DeviceId, report);
                break;
            case LinkProtocol.Mouse:
                if (LinkProtocol.ReadMouse(d) is { } m) OnMouse(s, m);
                break;
            case LinkProtocol.Keys:
                var kseq = LinkProtocol.Seq(d);
                var keys = LinkProtocol.ReadKeys(d);
                if (keys != null) OnKeys(s, kseq, keys);
                break;
            case LinkProtocol.Text:
                var tseq = LinkProtocol.Seq(d);
                lock (_lock) { if (!LinkProtocol.IsNewer(tseq, s.LastTextSeq)) break; s.LastTextSeq = tseq; }
                var text = LinkProtocol.ReadText(d);
                if (!string.IsNullOrEmpty(text)) Safe(() => pc?.Type(text));
                break;
            case LinkProtocol.Bye:
                End(key);
                break;
        }
    }

    private void OnHello(string key, string address, ReadOnlySpan<byte> d, long now)
    {
        if (LinkProtocol.ReadHello(d) is not { } h) return;
        switch (access(address))
        {
            case LinkAccess.Blocked: return;
            case LinkAccess.Ask:
                bool isNew;
                lock (_lock) { isNew = !_pending.ContainsKey(address); _pending[address] = h.Name; }
                if (isNew) Changed?.Invoke();
                return; // no answer until the user allowed it: the phone keeps asking
        }
        Session? old;
        lock (_lock) _sessions.TryGetValue(key, out old);
        if (old != null && old.Controller != h.Controller) { End(key); old = null; } // the phone switched Bluetooth / Wi-Fi
        int player;
        if (old == null)
        {
            // the same phone came back from a new port (its link restarted without BYE): the old session must not keep
            // its player number, or the phone would come back as P2
            List<string> stale;
            lock (_lock) stale = _sessions.Values.Where(x => x.Address == address).Select(x => x.Key).ToList();
            foreach (var k in stale) End(k);
            var s = new Session(key, address) { Controller = h.Controller, Name = h.Name, LastHeard = now, Player = h.Player };
            if (h.Controller)
            {
                if (!hub.OnDeviceFound(s.DeviceId, h.Name, (l, w) => send(key, LinkProtocol.MakeRumble(l, w)))) return; // full or stopped
                s.Player = hub.PlayerOf(s.DeviceId) ?? h.Player;
            }
            else
            {
                hub.SetCompanion(key, h.Player, (l, w) => send(key, LinkProtocol.MakeRumble(l, w)));
            }
            lock (_lock) { _sessions[key] = s; _pending.Remove(address); }
            player = s.Player;
            Changed?.Invoke();
        }
        else
        {
            lock (_lock) old.LastHeard = now;
            player = old.Player;
        }
        send(key, LinkProtocol.MakeWelcome(player));
    }

    private void OnMouse(Session s, LinkProtocol.MouseMsg m)
    {
        int before;
        lock (_lock)
        {
            if (!LinkProtocol.IsNewer(m.Seq, s.LastMouseSeq)) return;
            s.LastMouseSeq = m.Seq;
            before = s.MouseButtons;
            s.MouseButtons = m.Buttons;
        }
        if (m.Dx != 0 || m.Dy != 0) Safe(() => pc?.MouseMove(m.Dx, m.Dy));
        if (m.Wheel != 0) Safe(() => pc?.MouseWheel(m.Wheel));
        for (var b = 0; b < 3; b++)
        {
            var was = (before & (1 << b)) != 0;
            var now = (m.Buttons & (1 << b)) != 0;
            var button = b;
            if (was != now) Safe(() => pc?.MouseButton(button, now));
        }
    }

    private void OnKeys(Session s, int seq, List<int> keys)
    {
        List<int> up, down;
        lock (_lock)
        {
            if (!LinkProtocol.IsNewer(seq, s.LastKeysSeq)) return;
            s.LastKeysSeq = seq;
            var next = keys.ToHashSet();
            up = s.Keys.Where(k => !next.Contains(k)).ToList();
            down = next.Where(k => !s.Keys.Contains(k)).ToList();
            s.Keys = next;
        }
        foreach (var k in up) Safe(() => pc?.Key(k, false));
        foreach (var k in down) Safe(() => pc?.Key(k, true));
    }

    private long _lastRepeat;

    /// <summary>Called a few times a second: drops silent phones, repeats running rumble about once a second.</summary>
    public void Tick(long now)
    {
        List<string> gone;
        lock (_lock) gone = _sessions.Values.Where(s => now - s.LastHeard > LinkProtocol.TimeoutMs).Select(s => s.Key).ToList();
        foreach (var k in gone) End(k);
        if (now - _lastRepeat >= 1_000) { _lastRepeat = now; hub.Tick(); }
    }

    /// <summary>Phone [key] is gone: release its keys and mouse buttons, unplug its controller.</summary>
    public void End(string key)
    {
        Session? s;
        lock (_lock) { if (!_sessions.Remove(key, out s)) return; }
        foreach (var k in s.Keys) Safe(() => pc?.Key(k, false));
        for (var b = 0; b < 3; b++) { var button = b; if ((s.MouseButtons & (1 << b)) != 0) Safe(() => pc?.MouseButton(button, false)); }
        if (s.Controller) hub.OnDeviceLost(s.DeviceId); else hub.RemoveCompanion(key);
        Changed?.Invoke();
    }

    /// <summary>Everything ends (Xbox mode off).</summary>
    public void EndAll()
    {
        List<string> keys;
        lock (_lock) keys = _sessions.Keys.ToList();
        foreach (var k in keys) End(k);
    }

    private static void Safe(Action a) { try { a(); } catch { /* a failed key press must never stop the link */ } }
}
