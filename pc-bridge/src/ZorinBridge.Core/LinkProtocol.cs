using System.Buffers.Binary;
using System.Text;

namespace ZorinBridge.Core;

/// <summary>
/// ZORIN 3.12.0 Wi-Fi link (same format as the Android app's LinkProtocol.kt; keep both in step).
/// UDP, every datagram: 'P' 'L' [version] [type] payload, numbers big-endian.
/// Phone → PC: DISCOVER, HELLO(player, flags, name), REPORT(seq, report), PING(time), MOUSE(seq, dx, dy, wheel, buttons),
/// KEYS(seq, count, keys), TEXT(seq, text), BYE. PC → phone: OFFER(name), WELCOME(player), PONG(time), RUMBLE(strong, weak).
/// REPORT / MOUSE buttons / KEYS carry the complete current state and are repeated, so a lost datagram is corrected.
/// </summary>
public static class LinkProtocol
{
    public const int Port = 47820;
    public const byte Version = 1;

    public const byte Discover = 0x10, Hello = 0x01, Report = 0x02, Ping = 0x03, Mouse = 0x04, Keys = 0x05, Text = 0x06, Bye = 0x07;
    public const byte Offer = 0x90, Welcome = 0x81, Rumble = 0x82, Pong = 0x83;
    public const byte FlagController = 0x01;
    /// <summary>A phone silent this long is gone: everything it held is released.</summary>
    public const long TimeoutMs = 3_000;
    public const int MaxKeys = 8;

    private static byte[] Header(byte type, int payload)
    {
        var b = new byte[4 + payload];
        b[0] = (byte)'P'; b[1] = (byte)'L'; b[2] = Version; b[3] = type;
        return b;
    }

    /// <summary>The message type, or null for anything that is not a ZORIN datagram of this version.</summary>
    public static byte? TypeOf(ReadOnlySpan<byte> d) =>
        d.Length >= 4 && d[0] == 'P' && d[1] == 'L' && d[2] == Version ? d[3] : null;

    public static byte[] MakeOffer(string pcName)
    {
        var n = Encoding.UTF8.GetBytes(pcName.Length > 64 ? pcName[..64] : pcName);
        var b = Header(Offer, n.Length); n.CopyTo(b, 4); return b;
    }

    public static byte[] MakeWelcome(int player) { var b = Header(Welcome, 1); b[4] = (byte)player; return b; }

    public static byte[] MakeRumble(byte strong, byte weak) { var b = Header(Rumble, 2); b[4] = strong; b[5] = weak; return b; }

    public static byte[] MakePong(ReadOnlySpan<byte> ping)
    {
        var b = Header(Pong, 8);
        ping.Slice(4, 8).CopyTo(b.AsSpan(4));
        return b;
    }

    public readonly record struct HelloMsg(int Player, bool Controller, string Name);
    public readonly record struct MouseMsg(int Seq, int Dx, int Dy, int Wheel, int Buttons);

    public static HelloMsg? ReadHello(ReadOnlySpan<byte> d)
    {
        if (d.Length < 6) return null;
        var name = Encoding.UTF8.GetString(d[6..]);
        return new HelloMsg(Math.Clamp((int)d[4], 1, 4), (d[5] & FlagController) != 0, name.Length > 64 ? name[..64] : name);
    }

    public static int Seq(ReadOnlySpan<byte> d) => d.Length >= 6 ? BinaryPrimitives.ReadUInt16BigEndian(d[4..]) : -1;

    /// <summary>The gamepad report in a REPORT message, with the HID report ID put in front (as Windows delivers it).</summary>
    public static byte[]? ReadReport(ReadOnlySpan<byte> d)
    {
        var len = d.Length - 6;
        if (len < 6 || len > 9) return null;
        var r = new byte[len + 1];
        r[0] = ZorinReport.ReportId;
        d[6..].CopyTo(r.AsSpan(1));
        return r;
    }

    public static MouseMsg? ReadMouse(ReadOnlySpan<byte> d)
    {
        if (d.Length < 12) return null;
        return new MouseMsg(Seq(d), BinaryPrimitives.ReadInt16BigEndian(d[6..]), BinaryPrimitives.ReadInt16BigEndian(d[8..]),
            (sbyte)d[10], d[11] & 0x07);
    }

    public static List<int>? ReadKeys(ReadOnlySpan<byte> d)
    {
        if (d.Length < 7) return null;
        var n = Math.Min((int)d[6], MaxKeys);
        if (d.Length < 7 + 2 * n) return null;
        var keys = new List<int>(n);
        for (var i = 0; i < n; i++)
        {
            var vk = BinaryPrimitives.ReadUInt16BigEndian(d[(7 + 2 * i)..]);
            if (vk is >= 1 and <= 254) keys.Add(vk);
        }
        return keys;
    }

    public static string? ReadText(ReadOnlySpan<byte> d) => d.Length < 6 ? null : Encoding.UTF8.GetString(d[6..]);

    /// <summary>Sequence numbers wrap at 65536: true when [seq] is newer than [last] (-1 = nothing yet).</summary>
    public static bool IsNewer(int seq, int last)
    {
        if (last < 0) return true;
        var diff = (seq - last) & 0xFFFF;
        return diff is >= 1 and <= 0x7FFF;
    }

    // ---- what the phone sends (tests)
    public static byte[] MakeDiscover() => Header(Discover, 0);
    public static byte[] MakeHello(int player, bool controller, string name)
    {
        var n = Encoding.UTF8.GetBytes(name);
        var b = Header(Hello, 2 + n.Length); b[4] = (byte)player; b[5] = controller ? FlagController : (byte)0; n.CopyTo(b, 6); return b;
    }
    public static byte[] MakeReport(int seq, ReadOnlySpan<byte> reportWithoutId)
    {
        var b = Header(Report, 2 + reportWithoutId.Length);
        BinaryPrimitives.WriteUInt16BigEndian(b.AsSpan(4), (ushort)seq); reportWithoutId.CopyTo(b.AsSpan(6)); return b;
    }
    public static byte[] MakePing(long time) { var b = Header(Ping, 8); BinaryPrimitives.WriteInt64BigEndian(b.AsSpan(4), time); return b; }
    public static byte[] MakeMouse(int seq, int dx, int dy, int wheel, int buttons)
    {
        var b = Header(Mouse, 8);
        BinaryPrimitives.WriteUInt16BigEndian(b.AsSpan(4), (ushort)seq);
        BinaryPrimitives.WriteInt16BigEndian(b.AsSpan(6), (short)dx); BinaryPrimitives.WriteInt16BigEndian(b.AsSpan(8), (short)dy);
        b[10] = (byte)(sbyte)wheel; b[11] = (byte)buttons; return b;
    }
    public static byte[] MakeKeys(int seq, params int[] keys)
    {
        var b = Header(Keys, 3 + 2 * keys.Length);
        BinaryPrimitives.WriteUInt16BigEndian(b.AsSpan(4), (ushort)seq); b[6] = (byte)keys.Length;
        for (var i = 0; i < keys.Length; i++) BinaryPrimitives.WriteUInt16BigEndian(b.AsSpan(7 + 2 * i), (ushort)keys[i]);
        return b;
    }
    public static byte[] MakeText(int seq, string text)
    {
        var t = Encoding.UTF8.GetBytes(text);
        var b = Header(Text, 2 + t.Length); BinaryPrimitives.WriteUInt16BigEndian(b.AsSpan(4), (ushort)seq); t.CopyTo(b, 6); return b;
    }
    public static byte[] MakeBye() => Header(Bye, 0);
}
