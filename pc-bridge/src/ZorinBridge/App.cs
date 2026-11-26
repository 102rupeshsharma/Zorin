using System.Drawing.Drawing2D;
using ZorinBridge.Core;

namespace ZorinBridge;

/// <summary>
/// ZorinBridge as an on/off app:
///  - open it → Xbox mode starts (PC games see an Xbox controller once the phone connects);
///  - close it (or click Stop) → Xbox mode stops and ZORIN is a normal controller again.
/// No tray, no start with Windows: when the window is closed, nothing of the bridge keeps running.
/// </summary>
public sealed class App : ApplicationContext
{
    public Settings Settings { get; } = Settings.Load();
    public XboxMode Mode { get; }
    public ZorinWatcher? Watcher { get; private set; }
    /// <summary>3.12.0: the Wi-Fi link (null while Xbox mode is off, or when its port could not be opened).</summary>
    public UdpLinkServer? Link { get; private set; }
    /// <summary>Why the Wi-Fi link could not start (null = fine).</summary>
    public string? LinkError { get; private set; }

    private readonly MainForm _form;

    public App()
    {
        // older versions (1.0.0/1.0.1) started with Windows into the tray; this version is started by hand
        try { Autostart.Enabled = false; } catch { }

        Mode = new XboxMode(
            createPad: () => new ViGEmPad(),
            startReading: StartReading, // every phone (Bluetooth or Wi-Fi) → its own Xbox controller
            driverInstalled: Drivers.ViGEmInstalled);
        _form = new MainForm(this);
        _form.FormClosed += (_, _) => { Mode.Stop(); ExitThread(); };
        MainForm = _form;
        Mode.Start();
        _form.Show();
    }

    /// <summary>Bluetooth phones (HID) and, since 3.12.0, phones over Wi-Fi. Disposing stops both.</summary>
    private IDisposable StartReading(PadHub hub)
    {
        var watcher = Watcher = new ZorinWatcher(hub);
        UdpLinkServer? link = null;
        try { link = new UdpLinkServer(hub, new WindowsPcInput(), Access); LinkError = null; }
        catch (Exception e) { LinkError = e is System.Net.Sockets.SocketException ? $"port {LinkProtocol.Port} is in use by another program" : e.Message; }
        Link = link;
        // without the Wi-Fi link nothing else repeats a running rumble for Bluetooth phones
        var rumbleTimer = link == null ? new System.Threading.Timer(_ => { try { hub.Tick(); } catch { } }, null, 1000, 1000) : null;
        return new Stopper(() =>
        {
            rumbleTimer?.Dispose();
            if (ReferenceEquals(Link, link)) Link = null;
            link?.Dispose();
            watcher.Dispose();
        });
    }

    private sealed class Stopper(Action stop) : IDisposable { public void Dispose() => stop(); }

    /// <summary>May the phone at [address] use the Wi-Fi link? Unknown phones are asked about in the window.</summary>
    private LinkAccess Access(string address)
    {
        lock (Settings)
        {
            if (Settings.AllowedPhones.Contains(address)) return LinkAccess.Allowed;
            if (Settings.BlockedPhones.Contains(address)) return LinkAccess.Blocked;
            return LinkAccess.Ask;
        }
    }

    /// <summary>The user clicked Allow / Block for a phone that wants to connect over Wi-Fi.</summary>
    public void AnswerPhone(string address, bool allow)
    {
        lock (Settings)
        {
            Settings.AllowedPhones.Remove(address); Settings.BlockedPhones.Remove(address);
            (allow ? Settings.AllowedPhones : Settings.BlockedPhones).Add(address);
            Settings.Save();
        }
        Link?.Sessions.Answered(address);
    }

    /// <summary>Forget every allowed / blocked phone (they are asked about again).</summary>
    public void ForgetPhones()
    {
        lock (Settings) { Settings.AllowedPhones.Clear(); Settings.BlockedPhones.Clear(); Settings.Save(); }
        Link?.Sessions.EndAll();
    }

    /// <summary>Round "Z" (ZORIN) icon in [color].</summary>
    public static Icon MakeIcon(Color color)
    {
        using var bmp = new Bitmap(32, 32);
        using (var g = Graphics.FromImage(bmp))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(Color.Transparent);
            using var b = new SolidBrush(color);
            g.FillEllipse(b, 1, 1, 30, 30);
            using var f = new Font("Segoe UI", 15f, FontStyle.Bold, GraphicsUnit.Pixel);
            var sz = g.MeasureString("Z", f);
            g.DrawString("Z", f, Brushes.White, (32 - sz.Width) / 2, (32 - sz.Height) / 2);
        }
        return Icon.FromHandle(bmp.GetHicon());
    }
}
