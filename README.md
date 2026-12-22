# ZORIN: your phone as a Bluetooth controller

**ZORIN** turns an Android phone into a simple **Bluetooth game controller** for a Windows PC. Windows
sees a normal game controller, so PCSX2 and other emulators can use it.

**There are two apps. Which one do you need?**

| You want to play… | Install |
|---|---|
| **Emulators** (PCSX2, PPSSPP, Dolphin, RetroArch…) | 📱 **ZORIN** on the phone. Nothing on the PC. |
| **PC games and ports** (Steam games, God of War 3 PC port, anything that wants an Xbox controller) | 📱 **ZORIN** on the phone **and** 💻 **ZorinBridge** on the PC |

Both downloads are at the [bottom of this page](#-download).

- Buttons in **4 styles**: **Real** (3D like a physical pad), **Simple** (flat), **Outline** (rings only) or
  **Glossy** (dark glossy console look), picked from live preview tiles
- Face buttons labelled **△ ○ ✕ □** (PS4 / PS5), **Y B A X** (Xbox) or **X A B Y** (Switch / 3DS)
- A clean screen while playing: **one ☰ button** on top opens Home, connection, Live, Edit, Settings, Gyro,
  Tilt and Stats
- **Gyro aiming** for shooters: turn the phone to aim. Switch it with **Gyro ON/OFF** in the controller's ☰ menu
- **Pure black background**: on AMOLED phones black pixels are switched off, which saves battery
- Move, resize and **delete** buttons freely, give any button **your own text** (e.g. L1 → "JUMP") and a
  **shape** (circle, square or rectangle), with up to **10 loadouts** (one per game, each with its own settings)
- **Two players**: two phones on one PC, e.g. Mortal Kombat player 1 vs player 2 ([guide](#-two-players-two-phones-one-pc))

## ⚡ In 30 seconds

1. Install **ZORIN** on your phone ([Download](#-download) at the bottom of this page).
2. Pair the phone with your laptop over Bluetooth (the laptop lists it as **ZORIN**).
3. In your emulator, bind each button once.
4. Every next time: open ZORIN → tap **Connect** → **Open Controller** → play.
5. Playing PC games or ports (not emulators)? Also install **ZorinBridge** on the PC
   ([guide](#-pc-games-and-ports-zorinbridge)). It makes ZORIN an Xbox controller.

The full guide below walks you through each step.

## 📖 Step-by-step guide (start here)

**What you need:**
- an **Android phone** (Android 9 or newer) with Bluetooth;
- a **Windows 10/11 laptop or PC** with Bluetooth (built in, or a USB Bluetooth dongle);
- an emulator, for example **PCSX2** for PlayStation 2 games.

Setup takes about 5 minutes the first time. After that you just open the app.

Hold the phone upright (portrait) for the app's menus. When you open the controller, the screen turns
sideways (landscape) by itself; when you leave the controller it turns back.

### Step 1: Install the app on your phone

1. Open this page **on your phone** and tap **⬇️ Download ZORIN** at the [bottom of this page](#-download).
2. When the download finishes, tap the notification (or open **Files → Downloads**) and tap `ZORIN.apk`.
3. If the phone asks, tap **Settings** → turn on **Allow from this source** → go back → **Install**.
4. If Play Protect warns *"unknown app"*, tap **More details → Install anyway**. It warns because the
   app is not from the Play Store.

### Step 2: Connect the phone to the laptop (first time only)

1. Turn **Bluetooth ON** on both the phone and the laptop.
2. Open **ZORIN** on the phone and tap **Allow** when it asks for Bluetooth access.
   The app renames the phone's Bluetooth name to **"ZORIN"** so you can find it easily.
3. Tap the big **Connect** button and press **Allow** on the popup (it makes the phone visible to
   the laptop for pairing). ZORIN never connects on its own: nothing happens until you tap Connect.
4. On the laptop: **Settings → Bluetooth & devices → Add device → Bluetooth**.
5. Click **ZORIN** in the list. A code appears on **both** screens: if it matches, press **Connect**
   on the laptop and **Pair** on the phone.
6. The app shows **Connected ✓**. Done!

> **Two or more laptops?** Pair each one once. After that, just turn on Bluetooth on the laptop you
> want and tap **Connect**: the phone tries the laptop used last, then your other laptops, until one
> answers. To pick one yourself, tap **Choose another laptop / pair a new one** under the Connect button:
> a list of your paired laptops with a **Connect** button on each, **Search for laptops** to find and pair
> a new one from the phone, and **Make this phone visible** to pair from the laptop instead.
> A laptop that **does not answer** (its pairing broke, e.g. it removed ZORIN) gets a **Pair again** button.

> **Used an older version before?** On the laptop, go to **Bluetooth & devices → ZORIN** (or
> "PS2 Gamepad") **→ ⋯ → Remove device**, then do Step 2 again. Needed only once.

### Step 3: Check that Windows sees the controller

1. On the laptop, press **Win + R**, type `joy.cpl` and press **Enter**.
2. Select **ZORIN** → **Properties**.
3. On the phone tap **Open Controller** → pick **Default** → press buttons and move the sticks.
   The numbers and the crosshair in the Windows window should light up and move.

### Step 4: Set it up in your emulator (once per emulator)

**PCSX2 (PlayStation 2):**
1. Keep the phone on the controller screen (PCSX2 only sees it while it is connected).
2. In PCSX2: **Settings → Controllers → Controller Port 1**, choose **DualShock 2**.
3. Click a box, for example **Cross**, then press that button on the phone. Repeat for every button,
   the D-pad and both sticks (move the stick in that direction). The device is listed as **SDL-0**.
4. Close the window: PCSX2 saves it. "Automatic mapping" doesn't work for this kind of controller,
   so bind each button by hand. More help: [PCSX2_CONFIGURATION.md](PCSX2_CONFIGURATION.md).

**Other emulators** (RetroArch, PPSSPP, DuckStation, Dolphin…): open the emulator's
**controller / input settings**, pick **ZORIN** (or the generic gamepad), and bind each button the same way.

### Step 5: Play

Every next time: turn on Bluetooth on both devices → open **ZORIN** → tap **Connect** (it connects
to the laptop you used last) → when it says **Connected ✓**, tap **Open Controller** → pick your loadout → play. **Keep the app open while you play** (Android stops
Bluetooth controllers that run in the background).

While playing, only **one button** sits at the top: **● P1 ☰**. The dot is green when inputs reach the PC
(red = not connected), and **P1/P2** shows which player this phone is. Tap it to open the menu:

| In the ☰ menu | What it does |
|---|---|
| **Connected: <laptop>** | Which laptop the controller is connected to, and your player number |
| **Home** | Back to the start screen |
| **Live** | Shows exactly what is being sent (for checking buttons) |
| **Edit** | Move, resize, hide and relabel buttons |
| **Settings** | Button style, face labels and gyro sensitivity |
| **Gyro ON / OFF** | Aim by turning the phone (blue = on). The menu stays open so you can see it switch |
| **Tilt ON / OFF** | Steer with the left stick by turning the phone like a steering wheel (racing games) |
| **Stats** | A small readout in the corner: reports per second, delay and phone battery |

Tap outside the menu, ✕ or **Back** to close it. While the menu is open nothing on the controller can be pressed.
Phones that had **Diagonal buttons** or **PC link over Wi-Fi** switched on in an earlier version also see
**Mapping** and **Mouse/Keys** here.

**Back** first closes whatever is open (the ☰ menu, then Settings). With nothing open, press **Back twice** to leave the
controller (one press only shows a hint, so you can't leave by accident).

**Tips while playing:**
- Lift your thumb off a stick and your character stops at once.
- Keep the phone within about 2 metres of the laptop, with nothing metal in between.
- Your phone's normal brightness slider works while playing. Lower brightness saves battery.

**Settings** (☰ → **Settings**; every choice is a preview tile, the controller behind changes at once, and it
is saved to the loadout in use):

| Setting | What it does |
|---|---|
| **Button style** | **Real** (3D), **Simple** (flat), **Outline** (rings only, uses the least battery) or **Glossy** (dark glossy console look) |
| **Face buttons** | **PS4 / PS5** (△ ○ ✕ □ in colour), **Xbox** (Y B A X) or **Switch / 3DS** (X A B Y in white). Only the labels change: every position sends the same signal, so your emulator bindings stay |
| **Gyro sensitivity** | How much the camera turns when you turn the phone (for **Gyro ON** in the ☰ menu) |
| **Invert gyro up/down** | Tilting the top edge towards you looks down instead of up; left/right stays the same. Only gyro aim; the touch sticks don't change |
| **Motion sensor** | The phone's motion for games that read motion (Wii U, Switch, 3DS, Wii emulators), all loadouts. See [Motion sensor](#-motion-sensor-motion-for-emulators) |

Tap **Close** to go back to playing. Button size, stick size, opacity and stick
sensitivity are on the start screen under **Customize** ([Step 6](#step-6-make-it-yours-optional)).

### Step 6: Make it yours (optional)

- **Button look:** **Settings → Button style**: Real, Simple, Outline or Glossy. **Face buttons**:
  △ ○ ✕ □, Y B A X or X A B Y. Your emulator bindings don't change.
- **Move or resize buttons:** **Edit** → drag a button. Tap it, then drag the **blue corner** to resize.
  Buttons may overlap. Press **Save**.
- **Delete or hide a button you don't need** (e.g. L1, L2, R1, R2): **Edit** → tap it → red **✕** (or **Hide**).
  It disappears and can't be pressed. To bring it back: **Edit** → **Deleted: + L2**. Deleting only removes it
  from this layout; the D-pad and the sticks can be deleted too.
- **Your own text on a button:** **Edit** → tap the button → type in **Text** (up to 6 characters, e.g.
  "JUMP", "FIRE", "KICK"). **Reset** gives the normal name back. Works on every button, including the face
  buttons. Only the text changes: the button sends the same signal, so emulator bindings stay.
- **Button shape:** **Edit** → tap the button → **Shape**: **○ Circle**, **□ Square** or **▭ Rectangle**. The
  highlighted one is the button's normal shape. Only the outline changes; the button's place, size and touch
  area stay the same (use the blue corner to make it bigger).
- **Turbo or toggle:** **Edit** → tap a button → **Press: Turbo** (pressed again and again while you hold it,
  about 12 times a second) or **Toggle** (one tap holds it down, the next tap lets go, e.g. "hold to run").
  A small orange dot marks these buttons.
- **Size, opacity and sticks:** on the start screen tap **Customize**: button size, stick size, opacity (all
  controls or one at a time), face button spacing, **Haptic feedback on press**, and for each stick its
  sensitivity, dead zone, response curve and floating or fixed centre.
- **One setup per game:** **Open Controller → New loadout** (up to **10**). Each keeps its own layout,
  hidden buttons, button style, face labels (e.g. △ ○ ✕ □ in one, Y B A X in another), sizes and gyro.
  A new loadout starts as a copy of the one you are using.

> **Buttons added in an earlier version** (extra buttons, combos, stick direction buttons) still work. New
> ones can't be added since 3.15.0. To remove one: **Edit** → tap it → red **✕** → **Save**.

### Updating ZORIN

Download the new version ([Download](#-download)) and install it over the old one. Your loadouts,
layouts and settings stay. You only need to pair again if the guide or the release notes say so.

> **Coming from ZORIN 3.14.1 or older, or from PadLink?** Uninstall the old app first: newer builds are signed
> with a different key, so Android refuses to install over it. Your loadouts start fresh. ZORIN is the new name
> of PadLink (and ZorinBridge of PadLink Bridge). Windows and PCSX2 keep showing the old name "PadLink" until
> you pair once more (**Bluetooth & devices → PadLink → Remove device**, then pair **ZORIN**). ZorinBridge takes
> over PadLink Bridge's settings by itself.

## 💻 PC games and ports: ZorinBridge

Emulators accept any controller, but many **PC games and ports only accept Xbox controllers**
(for example the **God of War 3 PC port**, most Steam games). They ignore ZORIN, even when it works
in `joy.cpl`. **ZorinBridge** is a small free Windows app that fixes this: while it is open, your
ZORIN becomes an **Xbox 360 controller** for games.

```
ZORIN (phone) ──Bluetooth──► ZorinBridge (PC) ──► Xbox 360 controller ──► any PC game
```

**It works like a switch:**

| ZorinBridge is… | Your phone is… | Use it for |
|---|---|---|
| **open** (green **XBOX MODE ON**) | an **Xbox controller** | PC games and ports |
| **closed** | a **normal controller**, exactly as before | PCSX2 and other emulators |

**First time only (5 minutes):**

1. Do Steps 1-3 above first (phone app installed, paired, visible in `joy.cpl`).
2. On the PC download **ZorinBridge.exe** ([Download](#-download), 52 MB). Put it somewhere it can
   stay, for example `Documents\ZORIN`. Tip: right-click it → **Send to → Desktop (create shortcut)**.
3. Double-click it. Windows may show **"Windows protected your PC"** (the app is new and not signed):
   click **More info → Run anyway**.
4. It says **DRIVER NEEDED**: click **Install driver** and allow the Windows prompt. This installs
   **ViGEmBus**, the free, widely used driver that creates Xbox controllers. Only once, only this one.
5. Click **Test**. "Test passed ✓" means Windows sees an Xbox controller.

**Every time you play a PC game:**

1. Open **ZorinBridge** on the PC.
2. On the phone: ZORIN → **Connect** → **Open Controller**.
3. The window shows a green **XBOX MODE ON**. Start your game. The buttons are already right:

| ZORIN | Xbox | ZORIN | Xbox |
|---|---|---|---|
| ✕ | A | L1 / R1 | LB / RB |
| ○ | B | L2 / R2 | LT / RT |
| □ | X | Select / Start | Back / Start |
| △ | Y | L3 / R3, D-pad, sticks | L3 / R3, D-pad, sticks |

4. **Done playing:** close the ZorinBridge window. Xbox mode stops and your phone is a normal
   controller again. (Or click **Stop Xbox mode** to switch it off without closing.)

**Playing PCSX2?** Keep ZorinBridge **closed**. Your PCSX2 buttons work as always.

How do I know which mode I am in? Look at the ZorinBridge window: **green XBOX MODE ON** = Xbox
controller. Window closed (not in the taskbar) = normal controller.

ZorinBridge does not start with Windows and does not run in the background: when its window is
closed, it is completely off. To remove it, delete the exe (the driver can stay; it does nothing on
its own, or remove **ViGEmBus** in Windows Settings → Apps).

## 👥 Two players (two phones, one PC)

Two friends, two Android phones, one PC: for example **Mortal Kombat**, player 1 against player 2.
Each phone is one controller. Works in **PS2 emulators** (normal controls) and in **PC games** (Xbox
controls with ZorinBridge). Up to 4 phones.

**First time only:**

1. Install **ZORIN** on both phones ([Download](#-download)).
2. **Phone 1:** leave it on **P1** (start screen → **Player**). Nothing changes for a phone you already
   use: it stays "ZORIN" on the PC.
3. **Phone 2:** on the start screen tap **P2**. The phone is now called **"ZORIN P2"**.
4. Pair **both** phones with the PC (Step 2 above, once for each phone). The PC lists **ZORIN** and
   **ZORIN P2**.

> Changed a phone to P2 **after** it was paired? On the PC remove it (Bluetooth & devices → the phone →
> Remove device) and pair it again, so Windows learns its new name.

**Every time:** on each phone: **Connect** → **Open Controller**. The ☰ button on top of the controller
shows **P1** (blue) or **P2** (red), so nobody grabs the wrong phone.

**PS2 games in PCSX2 (normal controls, ZorinBridge closed):**

1. PCSX2 → **Settings → Controllers**.
2. **Controller Port 1** → bind the buttons with **phone 1** in your hand (or pick "ZORIN Gamepad").
3. **Controller Port 2** → set it to **DualShock 2** and bind it with **phone 2** in your hand
   ("ZORIN Gamepad P2").
4. Start the game (e.g. Mortal Kombat) and choose 2 players / versus.

**PC games and ports (Xbox controls):**

1. Open **ZorinBridge** on the PC.
2. Connect both phones. The window shows **XBOX MODE ON · 2 PLAYERS** and one line per player:
   `P1 ● Xbox 1 …` and `P2 ● Xbox 2 …`.
3. Start the game. Player 1's phone is Xbox controller 1, player 2's phone is Xbox controller 2.
   Tip: connect phone 1 first, so the numbers match.

The game must support **2 players on one PC** (local versus / co-op / split screen). Fighting games and
many PS2 games do; some PC ports are single-player only, and no controller can change that.

## 🧭 Mapping every stick direction (3DS and other emulators)

Some emulators (for example 3DS emulators) have a box for each stick direction: **Left, Right, Up, Down**
and **Up Left, Up Right, Down Left, Down Right**, for the Circle Pad and the C-Stick.

**Do this:** don't fill the boxes one by one. Click **Set Analog Stick** and move ZORIN's left stick (Circle
Pad), then again with the right stick (C-Stick). The whole stick is bound and every direction, diagonals
included, just works, with smooth analog movement.

Filling the 8 boxes one by one does not work for the diagonals: a stick diagonal is two axes at once and each
box stores only one input, so dragging up-left into the "Up Left" box gives "Axis 1-" (the same as Up Right).

### Mapping mode (only on phones that had Diagonal buttons on before 3.15.0)

Mapping mode gives each of the 8 directions its own code. It needs **Diagonal buttons for emulators**, which
can no longer be switched on since 3.15.0. If it was on in an earlier version, it stays on and **☰ → Mapping**
is in the menu. While Mapping mode is on, dragging a joystick in any of the 8 directions sends exactly **one**
code, and every code is different:

| Drag the joystick | Left joystick (Circle Pad) | Right joystick (C-Stick) |
|---|---|---|
| ← Left | Axis 0− | Axis 2− |
| → Right | Axis 0+ | Axis 2+ |
| ↑ Up | Axis 1− | Axis 3− |
| ↓ Down | Axis 1+ | Axis 3+ |
| ↖ Up Left | Button 12 | Button 16 |
| ↗ Up Right | Button 13 | Button 17 |
| ↙ Down Left | Button 14 | Button 18 |
| ↘ Down Right | Button 15 | Button 19 |

**Every time you map controls:**
1. **☰ → Mapping**. An orange **MAPPING MODE** bar appears at the bottom.
2. In the emulator click a box (e.g. Circle Pad **Right**), then **drag the left joystick right** and let go.
   It shows **Axis 0+**; up-left shows **Button 12**. Do the same for all 8 boxes of the Circle Pad (left
   joystick) and the C-Stick (right joystick). Boxes filled before 3.10.1 that show the wrong sign (e.g.
   Right = "Axis 0-"): click them and drag again.
3. **☰ → Map ON** to switch it off and play. Leaving the controller also switches it off, and it is never
   on when the app starts.

While mapping, a light touch sends nothing (push the joystick at least halfway), a little wobble near the
edge between two directions does not change the code, the gyro is ignored, and all other buttons work as
usual. With Mapping mode off the joysticks are the normal smooth analog sticks.

Tip: an emulator whose 8 boxes are filled one by one treats the stick as 8-way (no slow walking with a
light touch; the emulator's **Modifier Scale** does slow walking). For a smooth analog stick use **Set
Analog Stick** instead.

Stick direction buttons added in an earlier version and set to **Own button** keep sending their diagonal
button. ZorinBridge 1.3.0 and newer turns a diagonal button into a real stick diagonal for Xbox games.

## 🛠️ Troubleshooting

| Problem | Fix |
|---|---|
| **ZORIN is not in the laptop's Bluetooth list** | On the phone tap **Choose another laptop / pair a new one** (under Connect) → **Make this phone visible**, then search again on the laptop within 2 minutes. |
| **Pairs, but never says Connected** | Laptop: **Bluetooth & devices → ZORIN → Remove device**. Phone: Bluetooth settings → forget the laptop. Then do Step 2 again. |
| **Connected, but the game doesn't react** | Check `joy.cpl` (Step 3). If it works there, bind the buttons in the emulator (Step 4). |
| **Works in `joy.cpl`, not in a PC game or port** (e.g. God of War 3 PC port) | That game only accepts Xbox controllers. Install **ZorinBridge** on the PC ([guide](#-pc-games-and-ports-zorinbridge)). |
| **Bridge: "Windows protected your PC"** | Click **More info → Run anyway**. The app is new and has no paid signing certificate. |
| **Bridge stays "WAITING FOR ZORIN"** | On the phone: **Connect**, then **Open Controller**. Check that ZORIN shows in `joy.cpl`. If the Bridge window shows **Show ZORIN**, click it (an older version hid ZORIN). |
| **Bridge: "Could not download" when clicking Install driver** | A short GitHub/internet problem. Click **Install driver** again after a minute (version **1.0.1** or newer also retries by itself). Or click **Yes** in the message: it opens the official download page; download the `.exe` there and run it. |
| **Bridge: "Unhandled exception … 504 (Gateway Time-out)"** | You have version 1.0.0. Download the newest ZorinBridge ([Download](#-download)), which fixes this. |
| **Bridge: Test failed** | Restart the PC once after installing the driver, then click **Test** again. |
| **Bridge: game reacts twice to one press / sees two controllers** | The game reads both ZORIN and the Xbox controller. In the game's settings pick the **Xbox** controller, or turn off its "generic / DirectInput controller" support. |
| **PCSX2 does not react after using the Bridge** | Close ZorinBridge. If its window showed **Show ZORIN**, open it once, click **Show ZORIN**, then close it. |
| **Bridge: game still sees nothing** | Start ZorinBridge and connect ZORIN **before** starting the game. Some games only look for controllers at start. |
| **Two players: both phones show as "ZORIN" on the PC** | The second phone must be **P2** (start screen → Player → P2). If it was paired before you changed it, remove it on the PC and pair it again. |
| **Two players: P1 and P2 swapped in a PC game** | Connect phone 1 first, then phone 2 (Windows numbers Xbox controllers in the order they appear). Or pick the controllers in the game's settings. |
| **Two players: the P buttons are greyed out** | You can only change the player while not connected. Close the controller, disconnect, then pick P1/P2. |
| **Mapping: Right shows "Axis 0-" / Down shows "Axis 1-" (all minus)** | Update to **3.10.1**: Azahar takes the first value it sees as the stick's rest position, and 3.10.0 jumped straight to full. Click those boxes again and drag. |
| **Emulator diagonal boxes show the same "Axis 1-" twice** | Use **Set Analog Stick** instead of filling the boxes one by one: [Mapping every stick direction](#-mapping-every-stick-direction-3ds-and-other-emulators). |
| **The character only walks in 8 directions / can't walk slowly** | The emulator's 8 boxes were filled one by one: use **Set Analog Stick** for a smooth stick. On a phone that still has Mapping mode: if the orange bar shows, tap ☰ → **Map ON** to switch it off. |
| **Two players: second phone does nothing in PCSX2** | Set **Controller Port 2** to DualShock 2 and bind its buttons with the second phone in your hand. |
| **Character keeps moving after I let go of the stick** | Update to **3.2.0** or newer (fixed: the app now sends stick movement at a rate the Bluetooth link can carry, and "stop" always goes first). If it still happens, move the phone closer to the laptop and turn off other Bluetooth devices you aren't using. |
| **Buttons feel slow / laggy** | Update to **3.2.0** or newer (touches go straight to Bluetooth, buttons never wait behind stick movement). USB 3 ports and hubs right next to a Bluetooth dongle can disturb it: use a USB 2 port or a short extension cable for the dongle. |
| **Settings: buttons don't react, can't scroll** | Update to **3.2.0** or newer (fixed). |
| **Stopped working after switching apps** | Go back to ZORIN: once you have tapped Connect, it reconnects by itself within a few seconds. Keep it open while playing. |
| **It always connects to the same laptop / I can't see my other laptop** | Update to **3.6.1** or newer: **Connect** now tries the laptop used last, then every other paired laptop, until one answers (8 seconds each). Just switch on Bluetooth on the laptop you want and tap Connect. To pick one yourself: **Choose another laptop / pair a new one** → **Connect** next to it. A laptop that isn't in the list: **Search for laptops** (on the laptop keep Settings → Bluetooth & devices → Add device open), then **Pair & connect**. |
| **PC says "ZORIN Connected", but the app says it cannot connect** | The laptop was paired as a plain **phone**, not as a game controller (happened with "Pair & connect" in 3.5.0-3.6.1). Update to **3.6.2**. Then on the laptop: Bluetooth & devices → **ZORIN** → **Remove device**, open **Add device**. On the phone: Choose a laptop → **Connect** next to it → **Pair again** (or forget the laptop in the phone's Bluetooth settings and use **Pair & connect**). In `joy.cpl` it must show as a game controller. |
| **"Cannot connect to RUPESH" / a laptop I used before never connects** | The pairing is broken on one side (usually the laptop removed ZORIN, but the phone still remembers the laptop). In **Choose a laptop** tap **Connect** next to it: after 8 seconds the app shows **"… did not answer"**. On the laptop remove **ZORIN** in Bluetooth & devices (if listed) and open **Add device**, then tap **Pair again** on the phone and confirm the code on both screens. If the phone says to do it in Bluetooth settings: tap ⚙ next to the laptop → Unpair, come back, **Search for laptops** → **Pair & connect**. |
| **Search finds nothing** | Allow **Nearby devices** when asked. On Android 9-11 also turn on **Location** (Android needs it for Bluetooth search). Keep the laptop's **Add device** window open while searching. |
| **Connect says "Waiting for the laptop…" for a long time** | Turn Bluetooth on on the laptop. If the laptop was never paired, add **ZORIN** on the laptop (Step 2). After 20 seconds the button comes back so you can try again. |
| **Gyro: small aim does nothing** | Raise **Gyro sensitivity** (☰ → Settings), or turn the phone a little faster. |
| **Gyro: up/down is the wrong way** | Turn on **Invert gyro up/down** (☰ → Settings), or use the game's own invert-look setting. |
| **Phone gets warm / battery drains** | Lower the phone's brightness and use **Outline** buttons. Battery saver is on by default. |
| **Old name "PS2 Gamepad" on the laptop** | Remove the device on the laptop and pair again (Step 2). |


### Screens

| Start screen (portrait) | Choose a laptop | Connected |
|---|---|---|
| <img src="docs/screenshots/01_home_connect.png" width="220"> | <img src="docs/screenshots/03_choose_laptop.png" width="220"> | <img src="docs/screenshots/02_home_connected.png" width="220"> |

| Real buttons (Y B A X) | Real buttons (△ ○ ✕ □) |
|---|---|
| ![Real](docs/screenshots/11_controller_real.png) | ![Real PlayStation](docs/screenshots/11b_controller_real_playstation.png) |
| **Simple buttons** | **Outline buttons** |
| ![Simple](docs/screenshots/11c_controller_simple.png) | ![Outline](docs/screenshots/11d_controller_outline.png) |
| **Settings inside the controller** | **Loadouts (one per game)** |
| ![Settings](docs/screenshots/08_controller_settings.png) | ![Loadouts](docs/screenshots/07_loadouts.png) |
| **Glossy buttons, PS4 / PS5 labels** | **Glossy buttons, Switch / 3DS labels** |
| ![Glossy PlayStation](docs/screenshots/11f_controller_glossy_playstation.png) | ![Glossy Switch](docs/screenshots/11g_controller_glossy_switch.png) |
| **The ☰ menu while playing** | **Style tiles in Settings (live preview)** |
| ![Menu](docs/screenshots/20_quick_menu.png) | ![Style tiles](docs/screenshots/08b_settings_style_tiles.png) |
| **Own text and shapes, L2 / R2 deleted** | **Text, shape, Turbo / Toggle and delete in Edit** |
| ![Own text and shapes](docs/screenshots/25_own_text_and_shapes.png) | ![Edit text and shape](docs/screenshots/26_edit_text_and_shape.png) |
| **Customize: size, opacity, sticks** | **Stick calibration (Customize → Calibrate / live test)** |
| ![Customize](docs/screenshots/14_customize.png) | ![Calibration](docs/screenshots/16_calibration.png) |

---

**Version 3.18.0** (phone) and **ZorinBridge 1.4.0** (PC). Phone: 575 automated tests (572 passed,
3 skipped). PC: 116 automated tests (all passed). Bluetooth, Wi-Fi and the motion sensors are mocked in
these tests; versions 3.12.0 to 3.18.0 have not yet been tried on a real phone and PC.
- Confirmed on real hardware by the developer (POCO F6 + Windows 11): registration, pairing,
  Windows game controller test (`joy.cpl`), PCSX2 with manual binding.
- ZorinBridge on the developer's PC with the real driver and the phone: Xbox mode on/off, and two Xbox
  controllers working side by side (player 1 and player 2 each with only their own button).
- Not yet confirmed on hardware: two real phones at once, gyro aiming, button styles, combo buttons,
  loadouts, the battery saver, and real PC games.
  See [TEST_REPORT.md](TEST_REPORT.md).

## 🎮 Works with emulators

Windows sees ZORIN as a standard (DirectInput / HID) game controller with 12 buttons, a D-pad and
two analog sticks. Bind it once in the emulator's controller settings:

- **PCSX2** (PS2): Settings → Controllers → bind each button ([PCSX2_CONFIGURATION.md](PCSX2_CONFIGURATION.md)).
- **RetroArch, PPSSPP, DuckStation, Dolphin** and other emulators with generic controller support:
  pick "ZORIN" in their controller settings and bind the buttons.
- Check it first in Windows: press Win+R → `joy.cpl` → ZORIN → Properties, and press buttons.
- Games that only accept Xbox (XInput) controllers don't see a generic controller. Add the game to
  **Steam** and turn on Steam Input for generic controllers, or use a tool such as x360ce.
- Games that read the controller's **motion** (Cemu, Dolphin, Ryujinx, Citra...): turn on the
  [Motion sensor](#-motion-sensor-motion-for-emulators).

## 🎯 Gyro aiming

Tap **☰** on top of the controller, then **Gyro OFF** to turn it **ON** (blue). Then turn the phone to aim:

- **How fast you turn the phone = how fast the camera turns.** Turn slowly for small corrections,
  turn quickly for big turns. Stop turning and the camera stops at once. You don't need to hold the
  phone at a "neutral" angle, and there is no recenter button.
- Left/right = turn the phone left/right (or roll it). Up/down = tilt the top edge towards you
  (look up) or away (look down).
- The right touch stick still works. While your thumb is on it, it wins; when you lift your thumb,
  the gyro takes over again.
- **Gyro sensitivity** (☰ → Settings): higher means less phone movement for the same camera turn.
- **Invert gyro up/down** (☰ → Settings): for players who aim "inverted". Left/right is not changed.
- Most games ignore very small stick movements, so ZORIN starts every real phone movement just past that
  point: slow, small aiming still moves the camera.
- The phone learns its own gyroscope drift by itself whenever you hold it still for a moment.
- Gyro is saved per loadout, so it can be on for shooters and off for other games. The sensors only
  run while the controller is open with gyro ON (not in Edit, not in the background).

Why this is better than the old gyro (1.3 to 2.x): the old one turned the phone's **tilt angle**
into a stick position, with a dead zone of a few degrees. On top of the game's own dead zone, small
aiming corrections did nothing until you tilted a lot, and then the camera jumped. In the simulated
play test, a 2° correction moved the camera 0° with the old method and 3.2° with the new one.

## 🌀 Motion sensor (motion for emulators)

Some games read the controller's own motion, for example aiming in **Breath of the Wild** and **The Wind Waker
HD**, the tilt puzzles in Breath of the Wild's shrines, or Mario Kart 8 tilt steering (Wii U in Cemu), and many
Switch, 3DS and Wii games. With the **Motion sensor** on, the emulator gets the phone's motion. Games that don't
read motion see no difference, and the buttons and sticks still go over Bluetooth as before. Nothing is needed on
the PC: no ZorinBridge, no driver, no firewall change.

1. **Phone:** ☰ → **Settings** → **Motion sensor** ON. Below it the phone shows its address, for example
   `192.168.1.23   port 26760`.
2. **Emulator (once):** type that address and port in its DSU / Cemuhook motion settings.
   - **Cemu:** **Options → Input settings** → **Controller 1** (Wii U GamePad) → **+** → API **DSUController**,
     **IP** = the phone's address, **Port** 26760 → pick the controller that appears → **Add**. Then select the new
     DSU entry → **Settings** → tick **Use motion** → **OK**. Keep your ZORIN controller in the list for the buttons.
   - **Other emulators** (Dolphin, Ryujinx, Citra, yuzu forks): look for **DSU**, **Cemuhook** or **Alternate input
     sources** in their controller settings and enter the same address and port.
3. When the emulator is connected, the phone says **"Connected: the emulator gets the motion."** Hold the phone in
   landscape with the screen towards you, like a Wii U GamePad.

- The phone and the PC must be on the same Wi-Fi (or the PC on the phone's hotspot). Guest Wi-Fi networks often
  block devices from reaching each other.
- If the router gives the phone a new address, the phone shows it: type it in the emulator again. "Reserve IP" in
  the router settings keeps it the same.
- The sensors only run while the controller is open and an emulator is listening. The phone only answers emulators
  that ask, sends only motion, on UDP port 26760, on your local network.
- **Only aiming?** [Gyro](#-gyro-aiming) needs no emulator setup: it moves the right stick. The Motion sensor is for
  games that need real motion, such as tilt puzzles.

## ✨ Turbo, toggle, tilt steering and stats

Everything here is **off until you turn it on**, so the controller works exactly as before.

| Feature | Where | What it does |
|---|---|---|
| **Turbo / Toggle** | Edit → tap a button → **Press: Turbo / Toggle** | Turbo repeats the button while you hold it (about 12 times a second). Toggle: one tap holds it down, the next tap lets go (e.g. "hold to run"). A small orange dot marks these buttons. |
| **Tilt steering** | ☰ → **Tilt** | Turn the phone like a steering wheel: the left stick steers (racing games). Hold the phone straight (both ends at the same height) to drive straight; full lock at 30° of turn. Touching the left stick still wins. |
| **Stats** | ☰ → **Stats** | A small readout: reports per second, in-app delay, phone battery. |

**Switched on in an earlier version?** Ghost mode, button feel (vibration level, click sound), turbo speed,
analog L2/R2 + game rumble, the tilt angles and **PC link over Wi-Fi** (rumble, ping, **☰ → Mouse/Keys**,
controller over Wi-Fi) keep working as they were set, but since 3.15.0 they have no switch any more.
For a phone with the PC link on: the first time it connects, ZorinBridge asks **Allow / Block**, and nothing it
sends is used until you click **Allow**. The link uses UDP port 47820 on your local network only.

## 🔋 Battery and heat

- **Pure black background** everywhere: AMOLED pixels stay off, and only the buttons light up.
  **Outline** buttons light up the fewest pixels.
- **Battery saver** is ON by default (since 3.15.0 there is no switch; a phone that turned it off in an
  earlier version keeps it off). While the controller is open, it limits the screen to **60 Hz** instead
  of 90/120 Hz and sends stick movement about 60 times a second instead of about 80. Buttons and "stick
  released" are always sent at once. Brightness is left to you: lower it with the phone's normal slider.
- No background work: the Bluetooth sender sleeps until a button changes, and the motion sensors
  only run while gyro aiming is ON in the open controller.

| Document | Contents |
|---|---|
| [INSTALLATION.md](INSTALLATION.md) | Install the APK, debug vs release builds, building from source |
| [BLUETOOTH_SETUP.md](BLUETOOTH_SETUP.md) | Compatibility findings, pairing with Windows, joy.cpl, troubleshooting |
| [PCSX2_CONFIGURATION.md](PCSX2_CONFIGURATION.md) | Button/axis mapping and PCSX2 binding |
| [TEST_REPORT.md](TEST_REPORT.md) | Automated results, what is mocked, the hardware test procedure |
| [BUG_REPORT.md](BUG_REPORT.md) | Every bug found, its root cause, fix and regression test |
| [RELEASE_NOTES.md](RELEASE_NOTES.md) | What changed in each version |
| [DEVELOPMENT_PROGRESS.md](DEVELOPMENT_PROGRESS.md) | Phase-by-phase history |

## Features

- **Bluetooth HID gamepad** using Android's public `BluetoothHidDevice` API (Android 9+):
  12 buttons, D-pad (hat switch) and two analog sticks, in one fixed report.
- **Layout:** D-pad, four face buttons (each one separate), L1 L2 R1 R2, Start, Select, L3, R3 and
  two analog sticks. Full multi-touch with per-finger tracking.
- **Button styles:** Real, Simple, Outline or Glossy, and △ ○ ✕ □, Y B A X or X A B Y labels. Only the look
  changes: every style sends the same buttons, so emulator bindings stay.
- **Never-stuck inputs:** everything is released on lift, cancel, app pause, focus loss,
  notification shade, back, loadout switch, layout editing, Bluetooth off and connection loss.
  A failed report is retried with the current state.
- **Loadouts (up to 10):** one saved setup per game. Each keeps its own layout, hidden buttons, sizes,
  opacity, button style, face labels, sticks and gyro.
- **Layout editor:** drag any control, resize it with the blue corner handle, overlap allowed; hide or
  delete controls, own text and shape, Turbo / Toggle. Layouts adapt to any screen size. Buttons added
  with an earlier version (extra buttons, combos, stick direction buttons) keep working.
- **Gyro aiming (right stick):** rotation speed to stick, game dead-zone fix, tiered smoothing (no
  lag on real turns), automatic drift learning, 200 Hz gyroscope, on/off in the ☰ menu.
- **Motion sensor:** the phone's gyroscope and accelerometer for emulators that read motion (DSU / Cemuhook
  protocol, UDP port 26760, local network only); buttons and sticks stay on Bluetooth.
- **Settings inside the controller:** button style, face labels, gyro sensitivity, invert gyro up/down, Motion sensor.
- **Customize screen:** button and stick size, opacity of all controls or of each one, face-button
  spacing, labels, haptics.
- **Analog settings per stick:** sensitivity, dead zone, max range, response curve, invert Y,
  fixed/floating centre, centre calibration with a live X/Y visualizer.
- **Diagnostics:** every input live, the last HID report, measured report rate and timing.

## Technology

Kotlin 2.1 · Jetpack Compose (BOM 2025.05) · Material 3 · coroutines/StateFlow · MVVM ·
Jetpack DataStore + kotlinx-serialization · AGP 8.13 · minSdk 28, targetSdk 35 · R8 for release.
Tests: JUnit 4, kotlinx-coroutines-test, Robolectric 4.14 + Compose UI test.

## Architecture

```
 Touch (Compose) ──► per-control pointer tracking (ui/controller/PointerTracking.kt)
        │                 D-pad · face buttons · sticks (StickMath) · buttons · combo buttons
        ▼
 ControllerInputManager  ── single source of truth for the controller state, locked; each
        │                   button/direction is held per control (combos never cut a real press)
        ▼  HidReportManager.encode()  (6-byte report, Report ID 1)
 HidDeviceManager        ── BluetoothHidDevice proxy · registerApp · callbacks (own thread)
        │                   sender thread: 4 ms pacing (8 ms in battery saver), axis-only coalescing, retry
        ▼
   Android Bluetooth stack ──► Windows HID game controller ──► PCSX2 / other emulators
```

Source layout: `bluetooth/` (HID layer), `controller/` (input manager, stick maths, layout engine),
`model/`, `settings/` (profiles, persistence), `permissions/`, `ui/` (screens), `ui/controller/` (controller UI).

## Known limitations

- **Keep the app in the foreground.** Android unregisters HID apps that go to the background;
  the app re-registers when you return. The controller screen keeps the display on.
- L2/R2 are digital (no pressure). Sticks are 8-bit with a circular range (diagonal ≈ ±90 per axis).
- No vibration from games (the HID report has no output/rumble report).
- On its own, Windows sees a generic (DirectInput) controller, not an Xbox (XInput) one. With
  **ZorinBridge** running, games see an Xbox 360 controller. No vibration in either case.
- Since 3.15.0 these can no longer be switched on: **Diagonal buttons** / Mapping mode, **analog L2/R2 + game
  rumble**, and **PC link over Wi-Fi** (mouse & keyboard, controller over Wi-Fi). Phones that had them on in
  an earlier version keep them.
- **Motion sensor:** the emulator has to be given the phone's address once (it cannot find the phone by
  itself), and the phone and PC must share a network.
- Only one app on the phone can be a HID device at a time.
- Two players need two phones (one ZORIN per phone), up to 4 on one PC. A phone switched to another
  player after pairing must be paired again so Windows shows its new name.

## 📥 Download

There are **two apps**. Download the phone app on your **phone** and the PC app on your **PC**.

### 📱 1. Phone app: needed by everyone

### **[⬇️ Download ZORIN for Android (v3.18.0, 2.8 MB)](https://raw.githubusercontent.com/102rupeshsharma/Zorin/main/download/ZORIN.apk?v=3.18.0)**

Tap the link **on your Android phone**, open the downloaded file and tap **Install**. The installer must say
**ZORIN** (version 3.18.0); if it shows an older version or says PadLink, you opened an old download: delete the
old `.apk` files in **Files → Download** and tap the link again. ZORIN 3.14.2 to 3.17.0 update in place: your
loadouts stay.

**Updating from 3.14.1 or earlier / PadLink?** Uninstall the older app first (this build is signed with a
different key, so it cannot install over it). Your loadouts start fresh.

**New in 3.18.0:** a cleaner D-pad: the round plate behind it is gone and its four buttons are bigger (it works
exactly as before). **Since 3.17.0:** **Invert gyro up/down** (☰ → Settings). **Since 3.16.0:** the **Motion
sensor**: games that read motion, such as Breath of the Wild's tilt puzzles in Cemu, get the phone's movement, with
no PC app ([how](#-motion-sensor-motion-for-emulators)). Details in the [release notes](RELEASE_NOTES.md).

SHA-256: `cb46515970656c3707c88e0bc0630bf6f06d7a7c6c8561f9ad1e6c0f663110c5`

### 💻 2. PC app: only for PC games and ports

### **[⬇️ Download ZorinBridge for Windows (v1.4.0, 52 MB)](https://raw.githubusercontent.com/102rupeshsharma/Zorin/main/download/ZorinBridge.exe?v=1.4.0)**

Click the link **on your Windows 10/11 PC** (64-bit). Not needed for PCSX2 or other emulators. Setup:
[PC games and ports: ZorinBridge](#-pc-games-and-ports-zorinbridge).

SHA-256: `6b6b7f161e062257b7c7a54188b3522900f25c992b3b2feb4338b87956b1bea0`
