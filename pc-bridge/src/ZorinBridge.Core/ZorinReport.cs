namespace ZorinBridge.Core;

/// <summary>
/// One ZORIN input report, exactly as the phone sends it (see the Android app's HidDescriptor.kt):
/// Report ID 1, then 6 bytes:
///   byte 0: buttons 1-8 (bit 0 = button 1)
///   byte 1: buttons 9-12 (low nibble), hat switch / D-pad (high nibble: 0 = up, clockwise, 8 = released)
///   bytes 2-5: X, Y (left stick), Z, Rz (right stick), signed -127..127, Y positive = down
/// Windows hands it to us with the report ID in front, so a read is 7 bytes.
/// ZORIN 3.9.0 "Diagonal buttons for emulators" (opt-in) appends one byte: one bit per stick diagonal
/// (bit 0-3 = left ↖ ↗ ↙ ↘, bit 4-7 = right ↖ ↗ ↙ ↘), so that read is 8 bytes.
/// ZORIN 3.12.0 "Analog L2/R2 + vibration" (opt-in, and always over Wi-Fi) appends two more bytes: L2 and R2
/// trigger depth 0..255, after the diagonal byte. Each combination has its own length:
///   7 = standard, 8 = + diagonals, 9 = + triggers, 10 = + diagonals + triggers.
/// </summary>
public readonly record struct ZorinReport(int Buttons, int Hat, sbyte LeftX, sbyte LeftY, sbyte RightX, sbyte RightY, int Diagonals = 0,
    int LeftTrigger = 0, int RightTrigger = 0)
{
    /// <summary>Length with the report ID when the phone sends the diagonal buttons.</summary>
    public const int LengthWithIdExtended = 8;
    /// <summary>Length with the report ID when the phone sends the analog triggers (3.12.0).</summary>
    public const int LengthWithIdTriggers = 9;
    /// <summary>Length with the report ID with diagonal buttons and analog triggers (3.12.0).</summary>
    public const int LengthWithIdAll = 10;

    public const byte ReportId = 1;
    /// <summary>Report length with the leading report ID, as Windows delivers it.</summary>
    public const int LengthWithId = 7;
    public const int HatReleased = 8;

    /// <summary>The rumble output report ZORIN 3.12.0 accepts: report ID 2, strong motor, weak motor.</summary>
    public const byte RumbleReportId = 2;
    public const int RumbleReportLength = 3;

    public static readonly ZorinReport Neutral = new(0, HatReleased, 0, 0, 0, 0);

    public bool IsPressed(ZorinButton b) => (Buttons & (1 << ((int)b - 1))) != 0;

    /// <summary>
    /// Parses a report read from Windows (report ID first). Returns null for anything that is not a
    /// ZORIN gamepad report (wrong ID or length), so a stray report can never press buttons.
    /// </summary>
    public static ZorinReport? Parse(ReadOnlySpan<byte> data)
    {
        if (data.Length < LengthWithId || data[0] != ReportId) return null;
        int b0 = data[1], b1 = data[2];
        int hat = (b1 >> 4) & 0x0F;
        if (hat > 8) hat = HatReleased; // out of range = released (the descriptor declares a null state)
        var hasDiagonals = data.Length == LengthWithIdExtended || data.Length >= LengthWithIdAll;
        var triggerAt = data.Length >= LengthWithIdAll ? 8 : data.Length == LengthWithIdTriggers ? 7 : -1;
        return new ZorinReport(
            Buttons: b0 | ((b1 & 0x0F) << 8),
            Hat: hat,
            LeftX: (sbyte)data[3], LeftY: (sbyte)data[4], RightX: (sbyte)data[5], RightY: (sbyte)data[6],
            Diagonals: hasDiagonals ? data[7] : 0,
            LeftTrigger: triggerAt > 0 ? data[triggerAt] : 0,
            RightTrigger: triggerAt > 0 ? data[triggerAt + 1] : 0);
    }

    /// <summary>Builds the bytes the phone would send (tests and the self-test).</summary>
    public byte[] ToBytes(bool extended = false, bool triggers = false)
    {
        byte[] b =
        [
            ReportId, (byte)(Buttons & 0xFF), (byte)(((Buttons >> 8) & 0x0F) | ((Hat & 0x0F) << 4)),
            (byte)LeftX, (byte)LeftY, (byte)RightX, (byte)RightY,
        ];
        if (extended) b = [.. b, (byte)(Diagonals & 0xFF)];
        if (triggers) b = [.. b, (byte)Math.Clamp(LeftTrigger, 0, 255), (byte)Math.Clamp(RightTrigger, 0, 255)];
        return b;
    }
}

/// <summary>ZORIN's 12 buttons, by HID button number (same numbers as in the Android app).</summary>
public enum ZorinButton
{
    Square = 1, Cross = 2, Circle = 3, Triangle = 4,
    L1 = 5, R1 = 6, L2 = 7, R2 = 8,
    Select = 9, Start = 10, L3 = 11, R3 = 12,
}
