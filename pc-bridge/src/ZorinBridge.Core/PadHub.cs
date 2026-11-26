using System.Text.RegularExpressions;

namespace ZorinBridge.Core;

/// <summary>One connected phone as the window shows it.</summary>
public sealed record PlayerView(string Id, int Player, string Name, int? XboxSlot, XboxState Current);

/// <summary>
/// Two (up to four) phones on one PC: every connected ZORIN gets its own Xbox controller.
/// The player number comes from the phone ("ZORIN Gamepad P2" → player 2, plain "ZORIN Gamepad" →
/// player 1); a phone without a free number takes the lowest free one. Each phone has its own
/// <see cref="BridgeEngine"/>, so player 1's buttons can never reach player 2's controller.
/// Thread-safe: every phone is read on its own thread.
/// </summary>
public sealed partial class PadHub(Func<IVirtualPad> createPad)
{
    public const int MaxPlayers = 4;

    private sealed record Entry(BridgeEngine Engine, IVirtualPad Pad, int Player, string Name);

    private readonly object _lock = new();
    private readonly Dictionary<string, Entry> _players = new();
    private bool _closed;

    /// <summary>A phone connected or disconnected, or a button/stick changed (any thread).</summary>
    public event Action? Changed;

    public int Count { get { lock (_lock) return _players.Count; } }

    /// <summary>Connected phones, by player number.</summary>
    public IReadOnlyList<PlayerView> Players
    {
        get
        {
            lock (_lock)
                return _players.OrderBy(p => p.Value.Player)
                    .Select(p => new PlayerView(p.Key, p.Value.Player, p.Value.Name, p.Value.Pad.XboxSlot, p.Value.Engine.Current))
                    .ToList();
        }
    }

    [GeneratedRegex(@"\bP([1-4])\s*$", RegexOptions.IgnoreCase)]
    private static partial Regex NumberedName();

    /// <summary>"ZORIN Gamepad P2" → 2, "ZORIN Gamepad" / "PS2 Gamepad" → 1, anything else → null.</summary>
    public static int? PlayerFromName(string? name)
    {
        if (name == null) return null;
        var m = NumberedName().Match(name.Trim());
        if (m.Success && DeviceMatcher.NameLooksLikeZorin(name)) return int.Parse(m.Groups[1].Value);
        return DeviceMatcher.NameLooksLikeZorin(name) ? 1 : null;
    }

    /// <summary>
    /// A phone appeared: plug in its own Xbox controller. False when full, already known or stopped.
    /// [rumbleOut] (3.12.0): sends game rumble to this phone (Bluetooth output report or Wi-Fi); null = cannot.
    /// </summary>
    public bool OnDeviceFound(string id, string? name, Action<byte, byte>? rumbleOut = null)
    {
        lock (_lock)
        {
            if (_closed || _players.ContainsKey(id) || _players.Count >= MaxPlayers) return false;
            var pad = createPad();
            var engine = new BridgeEngine(pad);
            engine.Changed += () => Changed?.Invoke();
            var taken = _players.Values.Select(p => p.Player).ToHashSet();
            var wanted = PlayerFromName(name);
            var player = wanted is int w && !taken.Contains(w) ? w : Enumerable.Range(1, MaxPlayers).First(n => !taken.Contains(n));
            // rumble goes to the phone itself and to a Wi-Fi link of the same player (Bluetooth controller + Wi-Fi link)
            engine.RumbleOut = (l, s) =>
            {
                rumbleOut?.Invoke(l, s);
                Action<byte, byte>[] extra;
                lock (_lock) extra = _companions.Values.Where(c => c.Player == player).Select(c => c.Rumble).ToArray();
                foreach (var c in extra) c(l, s);
            };
            _players[id] = new Entry(engine, pad, player, name ?? "ZORIN");
            engine.OnZorinFound(name);
        }
        Changed?.Invoke();
        return true;
    }

    /// <summary>The player number phone [id] was given, or null.</summary>
    public int? PlayerOf(string id) { lock (_lock) return _players.TryGetValue(id, out var e) ? e.Player : null; }

    // ------------------------------------------------------------------ 3.12.0 Wi-Fi companions

    private sealed record Companion(int Player, Action<byte, byte> Rumble);
    private readonly Dictionary<string, Companion> _companions = new();

    /// <summary>
    /// A phone whose controller goes over Bluetooth also has the Wi-Fi link open: it gets the rumble of the Xbox
    /// controller with the same player number.
    /// </summary>
    public void SetCompanion(string key, int player, Action<byte, byte> rumble)
    {
        lock (_lock) { if (!_closed) _companions[key] = new Companion(player, rumble); }
    }

    public void RemoveCompanion(string key) { lock (_lock) _companions.Remove(key); }

    /// <summary>About once a second: running rumble is sent again (the phone stops by itself without it).</summary>
    public void Tick()
    {
        List<BridgeEngine> engines;
        lock (_lock) engines = _players.Values.Select(p => p.Engine).ToList();
        foreach (var e in engines) e.RepeatRumble();
    }

    /// <summary>One report from phone [id]: goes only to that phone's Xbox controller.</summary>
    public void OnReport(string id, ReadOnlySpan<byte> data)
    {
        BridgeEngine? engine;
        lock (_lock) engine = _players.TryGetValue(id, out var e) ? e.Engine : null;
        engine?.OnReport(data); // a phone removed meanwhile has a closed engine: ignored there
    }

    /// <summary>Phone [id] disconnected: release its buttons, unplug its controller. The others keep playing.</summary>
    public void OnDeviceLost(string id)
    {
        Entry? gone;
        lock (_lock)
        {
            if (!_players.Remove(id, out gone)) return;
        }
        Release(gone);
        Changed?.Invoke();
    }

    /// <summary>Xbox mode off: every controller released and unplugged; nothing can be added afterwards.</summary>
    public void CloseAll()
    {
        List<Entry> all;
        lock (_lock)
        {
            _closed = true;
            all = _players.Values.ToList();
            _players.Clear();
        }
        foreach (var e in all) Release(e); // rumble stop still reaches Wi-Fi companions
        lock (_lock) _companions.Clear();
        if (all.Count > 0) Changed?.Invoke();
    }

    private static void Release(Entry e)
    {
        e.Engine.Close(); // neutral first, then unplug
        try { (e.Pad as IDisposable)?.Dispose(); } catch { }
    }
}
