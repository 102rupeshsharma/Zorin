# ZorinBridge (Windows)

Windows on/off app that turns the ZORIN phone controller (Bluetooth HID) into a virtual Xbox 360
controller via ViGEmBus, so XInput-only PC games work. User guide: see the main [README](../README.md#-pc-games-and-ports-zorinbridge).

- `src/ZorinBridge.Core`: report parsing, ZORIN → Xbox mapping, device picking, bridge engine (no Windows APIs, fully tested)
- `src/ZorinBridge`: WinForms app: HID reading (HidSharp), ViGEm client, XInput check, status window with Start/Stop
- `tests/ZorinBridge.Tests`: xUnit tests

```
dotnet test ZorinBridge.slnx
dotnet publish src/ZorinBridge/ZorinBridge.csproj -c Release -o out/publish   # single-file exe
out/publish/ZorinBridge.exe --selftest report.txt                              # checks on a real PC
```
