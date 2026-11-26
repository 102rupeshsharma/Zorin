namespace ZorinBridge.Core;

/// <summary>The virtual Xbox 360 controller games see (ViGEmBus in the app, a recorder in tests).</summary>
public interface IVirtualPad
{
    void Connect();
    void Submit(XboxState state);
    void Disconnect();
    /// <summary>Which Xbox controller number Windows gave it (1-4), when known.</summary>
    int? XboxSlot => null;
    /// <summary>3.12.0: called with (large motor, small motor) 0..255 when a game sets rumble (any thread).</summary>
    void SetRumbleHandler(Action<byte, byte>? handler) { }
}

/// <summary>Bridge status, shown in the tray and the setup window.</summary>
public enum BridgeStatus { WaitingForZorin, Active }

/// <summary>
/// The bridge itself: ZORIN reports in, Xbox controller states out.
///  - ZORIN found → the virtual Xbox controller is plugged in (centred).
///  - Every ZORIN report → the matching Xbox state, at once (no queue, no timer).
///  - ZORIN lost (phone disconnected, Bluetooth off, app closed) → everything is released first,
///    then the virtual controller is unplugged, so nothing can stay pressed in the game.
/// Thread-safe: reports come from the HID read thread, device changes from the scan thread.
/// </summary>
public sealed class BridgeEngine
{
    private readonly IVirtualPad _pad;
    private readonly object _lock = new();
    private XboxState _last = XboxState.Neutral;

    public BridgeEngine(IVirtualPad pad) => _pad = pad;

    public BridgeStatus Status { get; private set; } = BridgeStatus.WaitingForZorin;
    /// <summary>Name of the connected ZORIN (for the window), null when waiting.</summary>
    public string? DeviceName { get; private set; }
    public XboxState Current { get { lock (_lock) return _last; } }
    public long ReportsForwarded { get; private set; }
    public event Action? Changed;

    private bool _closed;

    // ------------------------------------------------------------------ 3.12.0 rumble back to the phone

    /// <summary>Where game rumble goes (the phone over Bluetooth and/or Wi-Fi). Set before ZORIN is found.</summary>
    public Action<byte, byte>? RumbleOut { get; set; }
    private int _rumble; // large << 8 | small; read/written without the lock (the driver calls in on its own thread)

    /// <summary>The rumble the game wants right now (large, small).</summary>
    public (byte Large, byte Small) Rumble { get { var r = Volatile.Read(ref _rumble); return ((byte)(r >> 8), (byte)r); } }

    /// <summary>A game set rumble on the virtual controller: forward it to the phone at once.</summary>
    public void OnRumble(byte large, byte small)
    {
        if (Status != BridgeStatus.Active) return;
        Volatile.Write(ref _rumble, (large << 8) | small);
        try { RumbleOut?.Invoke(large, small); } catch { /* phone gone: it stops by itself */ }
    }

    /// <summary>
    /// Called about once a second: a running rumble is sent again, so the phone keeps vibrating (it stops by itself
    /// a few seconds after the last message, in case the PC disappears).
    /// </summary>
    public void RepeatRumble()
    {
        var (l, s) = Rumble;
        if (Status != BridgeStatus.Active || (l | s) == 0) return;
        try { RumbleOut?.Invoke(l, s); } catch { }
    }

    private void StopRumble()
    {
        if (Interlocked.Exchange(ref _rumble, 0) == 0) return;
        try { RumbleOut?.Invoke(0, 0); } catch { }
    }

    /// <summary>Xbox mode switched off: release and unplug, and never plug in again (late scans are ignored).</summary>
    public void Close()
    {
        lock (_lock) _closed = true;
        OnZorinLost();
    }

    public void OnZorinFound(string? name)
    {
        lock (_lock)
        {
            if (_closed) return;
            if (Status == BridgeStatus.Active) { DeviceName = name; return; }
            _pad.SetRumbleHandler(OnRumble);
            _pad.Connect();
            _last = XboxState.Neutral;
            _pad.Submit(_last);
            Status = BridgeStatus.Active;
            DeviceName = name;
        }
        Changed?.Invoke();
    }

    /// <summary>One raw report from ZORIN (report ID first). Unknown reports are ignored.</summary>
    public void OnReport(ReadOnlySpan<byte> data)
    {
        var r = ZorinReport.Parse(data);
        if (r == null) return;
        var s = XboxMapper.Map(r.Value);
        bool changed;
        lock (_lock)
        {
            if (Status != BridgeStatus.Active) return;
            changed = s != _last;
            _last = s;
            _pad.Submit(s); // always submit: the phone already sends only real changes
            ReportsForwarded++;
        }
        if (changed) Changed?.Invoke();
    }

    public void OnZorinLost()
    {
        StopRumble(); // the phone must not keep vibrating for a controller that is gone
        lock (_lock)
        {
            if (Status != BridgeStatus.Active) return;
            _last = XboxState.Neutral;
            _pad.Submit(_last);  // release everything first...
            _pad.Disconnect();   // ...then unplug
            Status = BridgeStatus.WaitingForZorin;
            DeviceName = null;
        }
        Changed?.Invoke();
    }
}
