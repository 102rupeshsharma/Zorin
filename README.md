# ZORIN: your phone as a Bluetooth controller

**ZORIN** turns an Android phone into a game controller for a Windows PC: for **PCSX2** and other emulators, and
(with the small **ZorinBridge** app) for PC games.

![ZORIN controller](docs/screenshots/11_controller_real.png)

## ⚡ Setup (once, about 5 minutes)

**You need:** an Android phone (Android 9 or newer) and a Windows 10/11 PC, both with Bluetooth.

1. **Install:** open this page on your phone and tap **Download ZORIN** ([Download](#-download)). Open the file and
   tap **Install** (if the phone warns about an unknown app: **Settings → Allow from this source**, or
   **More details → Install anyway**).
2. **Pair:** open **ZORIN**, tap **Allow**, then **Connect** → **Allow**. On the PC: **Settings → Bluetooth &
   devices → Add device → Bluetooth → ZORIN**. If the code matches on both screens, press **Connect** / **Pair**.
3. **Check (optional):** on the PC press **Win + R**, type `joy.cpl`, open **ZORIN → Properties** and press buttons
   on the phone.
4. **Emulator:** in its controller settings click each box and press that button on the phone.
   PCSX2: **Settings → Controllers → Port 1 → DualShock 2** ([more help](PCSX2_CONFIGURATION.md)).

## 🎮 Play

Every time: turn on Bluetooth → open **ZORIN** → **Connect** → **Open Controller** → pick a loadout → play.
**Keep the app open while you play.**

Tap **☰** at the top of the controller for everything else:

| Want to… | Where |
|---|---|
| Change the look (Real, Simple, Outline, Glossy) or the face labels | ☰ → **Settings** |
| Aim by turning the phone | ☰ → **Gyro**; sensitivity and invert up/down in ☰ → **Settings** |
| Steer by tilting the phone (racing games) | ☰ → **Tilt** |
| Move, resize or hide buttons | ☰ → **Edit** |
| Save a setup per game (loadouts) | **Open Controller** → **+ New loadout** |
| Play with two phones | second phone: pick **P2** on the start screen before pairing |

## 🌀 Motion sensor (motion for emulators)

For games that read the controller's own motion, such as Breath of the Wild's tilt puzzles in **Cemu**. No PC app
needed; the phone and the PC must be on the same Wi-Fi.

1. Phone: ☰ → **Settings** → **Motion sensor** ON. It shows an address, for example `192.168.1.23   port 26760`.
2. Emulator (once): enter that address and port in its **DSU / Cemuhook** settings.
   Cemu: **Options → Input settings → +** → API **DSUController** → IP and Port → **Add** → **Settings** →
   tick **Use motion**.
3. The phone says **Connected**. Done.

## 💻 PC games and ports: ZorinBridge

Many PC games only accept Xbox controllers. While **ZorinBridge** (Windows) is open, ZORIN is an Xbox controller.
Not needed for emulators.

1. Download **ZorinBridge.exe** ([Download](#-download)) and open it. If Windows warns: **More info → Run anyway**.
2. First time only: click **Install driver** (the free ViGEmBus driver), then **Test**.
3. Every time: open ZorinBridge → on the phone **Connect** → **Open Controller** → start the game.
4. Done playing (or using PCSX2): close ZorinBridge.

## 🛠️ Troubleshooting

| Problem | Fix |
|---|---|
| ZORIN is not in the PC's Bluetooth list | Phone: **Choose another laptop / pair a new one → Make this phone visible**, then search again on the PC. |
| Pairs, but never connects | PC: **Bluetooth & devices → ZORIN → Remove device**, then pair again (Setup step 2). |
| Connected, but the game does nothing | Check `joy.cpl` (Setup step 3), then bind the buttons in the emulator (step 4). |
| A PC game ignores ZORIN | It wants an Xbox controller: use [ZorinBridge](#-pc-games-and-ports-zorinbridge). |
| Stopped after switching apps | Go back to ZORIN: it reconnects by itself. Keep it open while playing. |

More help: [Bluetooth setup](BLUETOOTH_SETUP.md) · [PCSX2](PCSX2_CONFIGURATION.md) · [Release notes](RELEASE_NOTES.md)

## 📥 Download

There are **two apps**. Download the phone app on your **phone** and the PC app on your **PC**.

### 📱 1. Phone app: needed by everyone

### **[⬇️ Download ZORIN for Android (v3.19.0, 2.8 MB)](https://raw.githubusercontent.com/102rupeshsharma/Zorin/main/download/ZORIN.apk?v=3.19.0)**

Tap the link **on your Android phone**, open the downloaded file and tap **Install**. The installer must say
**ZORIN** (version 3.19.0); if it shows an older version or says PadLink, you opened an old download: delete the
old `.apk` files in **Files → Download** and tap the link again. ZORIN 3.14.2 to 3.18.0 update in place: your
loadouts stay.

**Updating from 3.14.1 or earlier / PadLink?** Uninstall the older app first (this build is signed with a
different key, so it cannot install over it). Your loadouts start fresh.

**New in 3.19.0:** the D-pad is one cross like a real D-pad, in every button style, and each arm shows when it is
pressed (it works exactly as before). **Since 3.17.0:** **Invert gyro up/down** (☰ → Settings). **Since 3.16.0:**
the **Motion sensor**: games that read motion, such as Breath of the Wild's tilt puzzles in Cemu, get the phone's
movement, with no PC app ([how](#-motion-sensor-motion-for-emulators)). Details in the
[release notes](RELEASE_NOTES.md).

SHA-256: `6dcc06948a9a589fd9243cf84c7e15ad8341c43b96198f7eeb6e07b713dc8c35`

### 💻 2. PC app: only for PC games and ports

### **[⬇️ Download ZorinBridge for Windows (v1.4.0, 52 MB)](https://raw.githubusercontent.com/102rupeshsharma/Zorin/main/download/ZorinBridge.exe?v=1.4.0)**

Click the link **on your Windows 10/11 PC** (64-bit). Not needed for PCSX2 or other emulators. Setup:
[PC games and ports: ZorinBridge](#-pc-games-and-ports-zorinbridge).

SHA-256: `6b6b7f161e062257b7c7a54188b3522900f25c992b3b2feb4338b87956b1bea0`
