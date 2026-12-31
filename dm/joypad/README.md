# NX Pad

A phone app that plays as Joy-Cons (Switch 1) for a game nxnative runs on the Mac: a pair, the phone held sideways in both hands, or one Joy-Con on its own, held sideways or, where the game wants it so, upright with the phone standing up. The phone pairs once with a Mac, with a QR code or six digits a game on that Mac shows; after that it finds that Mac's games on the local network over Bonjour and joins them by itself. What you press goes over UDP, the phone's gyro and accelerometer are the Joy-Cons' six-axis sensor, and the game's rumble comes back to the phone's Taptic Engine. Several games open at once each keep their own session, and one button switches between them. It knows the game it joins and takes that game's own controller: how the phone is held, the layout, what each key does, the vibration ([Game profiles](#game-profiles)).

This folder is the iPhone app; [dm/joypad-android](../joypad-android/README.md) is the same app for Android. What this page says of pairing, playing, profiles and the protocol holds for both.

Status: pairing, joining, joining again after a game closes, switching between two games, the profiles, the layout editor and the motion test tried in the Simulator against [tools/pad_listen.py](tools/pad_listen.py), which stands in for a game; the Mac host's receiver tried by `dm/host/tests/t_netpad_host.py`; the vibration and the motion not yet tried on a phone. **Try the layout offline** shows the controller without a game.

- [What you need](#what-you-need)
- [Install the app on the iPhone](#install-the-app-on-the-iphone)
- [Get the Mac ready](#get-the-mac-ready)
- [Pair the iPhone with the Mac](#pair-the-iphone-with-the-mac)
- [Play](#play)
- [Game profiles](#game-profiles)
- [Several players](#several-players)
- [Motion and vibration](#motion-and-vibration)
- [Several games at once](#several-games-at-once)
- [Troubleshooting](#troubleshooting)
- [Try it without a game](#try-it-without-a-game)
- [Protocol](#protocol)
- [Host side](#host-side)
- [Files](#files)

## What you need

- An iPhone with iOS 26 or later, on the same Wi-Fi network as the Mac (not a guest network that keeps devices apart).
- A Mac with Xcode 27.2 (or later) and xcodegen (`brew install xcodegen`), and an Apple ID signed in to Xcode (Xcode > Settings > Accounts) to sign the app.
- A game packed with a host that has the NX Pad receiver: a Mac app built from this repository after NX Pad's pairing came in. An older app has no receiver, and the phone does not see it ([Troubleshooting](#troubleshooting)).

## Install the app on the iPhone

1. In this folder, `xcodegen generate`. It writes `NXPad.xcodeproj` and `Support/Info.plist` (git ignores both; run it again after adding or removing files).
2. Put your signing team and a bundle identifier of your own in `Support/Signing.local.xcconfig` (git ignores it too). The team ID is in Xcode > Settings > Accounts, or in a signing certificate's name:

   ```
   DEVELOPMENT_TEAM = ABCDE12345
   PRODUCT_BUNDLE_IDENTIFIER = com.yourname.nxpad
   ```

3. Optional, for the Wii Menu's own typeface: put your FOT-Rodin Pro DB as `Resources/Fonts/RodinPro-DB.otf` before `xcodegen generate` (git ignores the folder: the font is commercial and stays out of the repository). Without it the app uses the system's rounded face.
4. Connect the iPhone (USB, or the same network once it is paired with Xcode) and turn on Developer Mode on it the first time (Settings > Privacy & Security > Developer Mode).
5. Open `NXPad.xcodeproj`, pick the iPhone and run. From the command line instead, with the iPhone's identifier from `xcrun devicectl list devices`:

   ```
   xcodebuild -project NXPad.xcodeproj -scheme NXPad -configuration Release -destination 'id=<iPhone identifier>' -derivedDataPath build -allowProvisioningUpdates build
   xcrun devicectl device install app --device '<iPhone identifier>' build/Build/Products/Release-iphoneos/NXPad.app
   ```

The first time it looks for games, iOS asks for Local Network access: allow it, or the app finds nothing (Settings > Privacy & Security > Local Network turns it back on). Scanning a QR code inside the app asks for the camera. With a free Apple ID the app stops opening after 7 days: run it again from Xcode.

## Get the Mac ready

Nothing to turn on: **Phone controllers** in a game's settings window is **When a phone is paired** by default ([Phone controllers](../../docs/settings.md#phone-controllers)). A game listens for phones once some phone is paired with the Mac, and also while its pairing window is open. **Always** listens in every case; **Off** never by itself.

The first time a game listens, macOS may ask two things: whether the app may find devices on the local network, and (with the firewall on) whether it may accept incoming network connections. Allow both, or the phone finds the game but its datagrams never reach it.

## Pair the iPhone with the Mac

Once for each Mac, for every game on it:

1. Open a game on the Mac and choose **Controllers > Pair Phone (NX Pad)…** in its menu bar (⌘⇧N). A window shows a QR code and six digits.
2. On the iPhone, point the Camera app at the QR code and tap the NX Pad link, or open NX Pad, tap **Pair a Mac** and either **Scan the QR code** or type the six digits. Tapping a game whose Mac does not know this phone opens the same sheet.
3. The sheet shows **Paired with** followed by the Mac's name. The Mac's window lists the phone, and NX Pad joins the game.

The code is used once, and changes after five wrong tries and every 10 minutes; after 15 wrong tries the window takes only the QR code until it opens again. To unpair, use **Forget** beside the phone in the Mac's window, or Settings > **Paired Macs** > **Forget** on the phone. A phone the Mac forgot forgets that Mac too, and asks to pair again.

## Play

- From then on a paired Mac's game joins by itself: one that opens while NX Pad shows its games screen takes the phone to the controller. The games screen lists the open games and, greyed, the ones played before on the paired Macs; **✕** takes one of these off the list and **Clear closed games** all of them (their profiles stay, and a game comes back to the list when it opens). **Back to games** (in the menu) lets every game go; each joins again once it closes and opens again. Settings > **Join open games by themselves** turns this off: a game is then joined with a tap.
- How the phone is held, on the games screen or in the menu:
  - **Pair**: the left Joy-Con on the left half of the screen (stick, direction buttons, −, Capture, L and ZL at the top), the right one on the right half (A B X Y, stick, +, Home, R and ZR). The player lights, the game and the latency sit between them.
  - **Left Joy-Con** or **Right Joy-Con**: one Joy-Con held sideways across the screen, rail at the top with SL and SR, stick on the left. The game sees a single Joy-Con, as a real one held sideways; a game that only knows whole controllers reads it the way the host reads a sideways Joy-Con.
  - **Upright, with the phone standing up** (a switch under a single Joy-Con): the same Joy-Con held upright in one hand, as for a swing or a drum beat, the phone in portrait: L and ZL (or R and ZR) at the top, the stick and the buttons below in the Joy-Con's own order. NX Pad turns to it by itself when the game asks for upright Joy-Cons, and back.
  - One Joy-Con while the game takes only a pair: the phone looks and is held as that one, and the game gets a whole pair from it. The stick, L or R and ZL or ZR are then both Joy-Cons', the four buttons are A, B, X and Y by where they lie, − is +, and both move as the phone does.
- Fingers slide from key to key (rolling over the direction buttons, A to B), and a finger between two keys of the diamond presses both.
- A stick tilts from its centre when the thumb lands on the ring, and from where the thumb lands when it lands on the knob (or always, with **Floating sticks**). A short tap clicks it (L3 / R3); tap it, then touch it again and hold, to keep it clicked.
- Home held for two seconds opens the game's quit prompt.
- The lock button (a padlock) keeps a button pressed without the finger, for one held all the time such as the one that accelerates. In Mario Kart 8 Deluxe's profile it holds Go: one tap locks it, another lets it go. Elsewhere it locks the button you say: hold a button and tap the lock, or tap the lock and then the button. A locked button shows a padlock; a tap on it lets it go too, and so does leaving the app. What it holds can be picked for each game in the layout editor.
- The wings button (a bird; on Super Mario Party Jamboree's pair) makes the one phone both Joy-Cons in outstretched arms, for Paratroopa Flight School: turn the phone like a steering wheel to turn, lean it back or forward from how you held it to climb or dive, and move it up and down to flap. The two **Wing** keys flap without that: both together to fly up, one alone, tapped or held, for a sharp turn to a side. It goes on and off by itself as the flight starts and ends, and the button does it by hand.
- The gear opens the menu: the controller for this game, status, the open games, how the phone is held, settings, back to the games.
- Settings: paired Macs, the game profiles, and for the default controller the colours (**Wii**, the default, or a pair of real Joy-Con colours), size, stick dead zone, floating sticks, a tap on every press, the vibration, and whether the phone's motion is sent.
- The app speaks the phone's language when it has it: English and Spanish, English for the rest.
- The look is the Wii Menu's: pearl stripes, white channels, glossy pill buttons, sky blue for what is selected.

## Game profiles

The first time the phone joins a game it asks which controller to play it with, and the menu (**Controller for this game**) changes it at any time:

- **The game's own** (it has the game's name, such as Mario Kart 8 Deluxe): the profile NX Pad brings for it ([profiles/games.json](profiles/games.json)), with a word on each button of what it does. Only for the games in the table below.
- **Default**: the plain controller, as Settings has it.
- **Custom**: yours, for this game only. It starts as a copy of the one you were playing with, and the layout editor opens on it. **Change the buttons…** does the same from any of the three; the other two stay as they are, and you can go back to them without losing yours.

Each is kept on the phone under the game's title ID; changing one game never changes another. What counts for each setting of a custom controller is, in this order: what you changed, what the controller it started from says, your general settings.

Open a profile with the sliders button on the game's row (also while the game is closed), in the menu (**More for this game**), or in Settings > **Game profiles**. It holds:

- **How to hold the phone**: a pair, or one Joy-Con, held sideways or upright. With **Change by itself when the game asks** on, NX Pad changes to the controller the game takes at that moment, and back: Nintendo Switch Sports stays one upright Joy-Con throughout, also where it takes a pair, and Super Mario Party Jamboree wants that one Joy-Con upright in its motion modes: stand the phone up when the controller turns. A line on the controller says so.
- **Change the buttons…** opens the layout editor: drag a control, make it smaller or bigger (60 to 180 %), hide it. **What it does** changes a button: what it **Presses**, its name in the game, and how it works: only while you press it, locked with a tap until the next one, ten presses a second while it is held (**Turbo**, a bolt on the key), or both. Under **More** it can press more buttons at once (**Presses with it**). **Add and more** puts one more button where there is room, which may also **Shake the controller**. Each way to hold the phone has its own layout.
- **A shift button**, in the editor's **Add and more** (or **Make it a shift button** in any button's options): while it is held, every other button does what its **While Shift is held** says: the same as ever, another button, or nothing. The buttons show it while it is held. With **Locks with a tap** it switches between two sets of buttons.
- **What a stick does** (a stick's own options in the editor): go only side to side or only up and down, one direction at a time, or stay tilted when the thumb lifts until a tap lets it go. A direction can hold a button instead of moving the game's stick, from as far out as you say (**Make it A B X Y** or **the direction buttons** sets all four), and full tilt can hold one more button, to run for example.
- **A camera area**, in the editor's **Add and more**: a finger that lands anywhere on it and slides steers the stick (the right one in a pair, or the left one if you say so) for as long as it is down. With its own sensitivity, and either direction flipped.
- **The Switch's touch screen**, in the editor's **Add and more**: an area of the phone that is the console's screen in small, for games that take touches. A finger on it touches the game at the same spot, up to ten at once; a key lying over it keeps its own touches. The game's app must be built with a host that takes them; NX Pad says so when it does not.
- **Move a stick by tilting the phone**, in the editor's **Add and more**, for a game that reads no motion: **Steering wheel** turns the phone's tilt into the stick's left and right, **Aim** moves the stick while the phone turns. Always, or only while a button you choose is held; with its own sensitivity, and either direction flipped. The thumb still works, and the two add up. In a game that reads motion too, turn off **Send the phone's gyro** in its profile.
- Colours, size, sticks, vibration and motion, as in the settings.
- **Try it without the game** shows the controller with this profile; **Delete my controller for this game** goes back to the game's own, or to the default one.

The games NX Pad brings a profile for:

| Game | Players on one Mac | Held as | What it adds |
|---|---|---|---|
| Mario Kart 8 Deluxe | 1 to 4 | Right Joy-Con | Go, Brake, Item, Drift and Look back on the keys; the lock button holds Go; the engine's buzz turned down so bumps stand out |
| Mario Strikers: Battle League | 1 to 8 | Pair | Shoot, Pass, Tackle, Item, Dash, Lob and Switch on the keys; a **Dodge** key that shakes |
| Nintendo Switch Sports | 1 to 4 | One Joy-Con upright, which plays as the pair where the game takes one | OK, Back and Center (the aim, pointed at the screen again) on the keys; upright, ZL or ZR is a big key in the middle, under the thumb while you swing, for what is held in a swing: bowling's roll, golf's shot, a guard, a drop shot; the full vibration, as the swings live on it |
| Super Mario Party Jamboree | 1 to 4 | Pair | OK and Back on the keys; the wings button for Paratroopa Flight School |
| Super Mario Galaxy 2 | 1, or 2 with Co-Star | Pair | Jump, Spin, Crouch, Star Bits and Camera on the keys; a **Spin** key that shakes |
| Super Smash Bros. Ultimate | 1 to 8 | Pair | Attack, Special, Jump, Grab and Shield on the keys, as the game sets them by default |

One more game is one more entry in `games.json`: its title ID, name, players, `mode`, `tip`, `rumble` (`steady`, `hits`), and for each mode `labels`, `extras` (keys), `layout` (where a control goes) and `lock` (the button the lock button holds); `wings` for a game with a part flown with a Joy-Con in each hand, and `oneHand` for one whose pair is played with one hand too, so that a single Joy-Con stays when the game takes only pairs. Its words are English; `words` has them in the other languages. Both apps read the same file. Run `tools/vectors.sh` after a change to it.

## Several players

Each phone is one player, beside the other controllers the Mac has. Up to eight phones are linked to a game and as many play as the game takes; pair each phone once. The controller shows its player, how many the game takes, and says so when the game has no place for one more: the phone stays linked and plays when a place comes free. In a game for one player every phone drives player 1. A game that knows only how many controllers it accepts, not how many it wants in a mode, shows the most it accepts.

## Motion and vibration

**Test motion and vibration** (in the menu and in every profile) shows what the game would get: the six values of the gyroscope and the accelerometer, the steering angle, the samples a second, and a mark for each movement once the phone has seen it (tilt left, tilt right, twist, shake). Below it, four samples play through the same path as a game's rumble: an engine, bumps, a blast and a coin.

The picture stays the way it is turned from the first touch on the controller on (`AppModel.steady`), and in the motion test. A phone tilted far enough would turn it over otherwise: the held keys let go, and the sensors' sides swap. The menu lets it turn again.

One phone cannot move like two hands, and the packet has one stream of samples for both Joy-Cons. The wings (`Wings` in `MotionFrame.swift`) make that stream up from the phone's: gravity as two Joy-Cons that point ahead, face up, would have it, leaning 1.4 times as far as the phone does; the rates of that lean; and the flaps as rates about x and y, whose sums tell the left wing (−x−y) from the right one (y−x). They turn on by themselves while the game takes nothing but a pair (GAME's styles have bit 2 and none of bits 0, 3 and 4).

A Joy-Con's motor plays a low and a high tone, each with its own strength; a phone's does not. NX Pad splits what the game sends in two: what goes on (an engine) becomes a steady buzz that settles to **Steady buzz** of its strength after a moment, and what jumps up (a crash, a coin) becomes a tap of its own, as hard as **Hits** says and sharper the higher the tone.

## Several games at once

The phone stays linked to every open game of its paired Macs and keeps its player in each. The game shown gets the touches, the motion and the rumble; the others get a released controller. **⇄** beside the menu button goes to the next game, and the menu lists them all. A game that opens during play shows a line saying so; a game that closes is let go, and the phone goes on with the next one. A game that opens again before that gets the phone back at once, on another port too. Each game keeps how the phone is held.

## Troubleshooting

| What you see | Why | What to do |
|---|---|---|
| The games screen stays empty | The phone and the Mac are on different networks, NX Pad has no Local Network access, or the game does not listen | Same Wi-Fi for both; Settings > Privacy & Security > Local Network > NX Pad on; open the game's **Pair Phone…** window, which always listens |
| A game shows "update this game to play with NX Pad" | Its host speaks the first protocol, without pairing | Build the Mac app again from this repository |
| A game does not show at all, even with its pairing window open | Its host has no receiver: its log (`~/Library/Logs/nxnative/<title ID>.log`) has no `[nxpad]` line | Build the Mac app again from this repository |
| The game is listed but **Waiting for the game…** never ends | The Mac's firewall drops the phone's datagrams | Allow the game's incoming connections (System Settings > Network > Firewall > Options) |
| **Wrong code** | A typo, or the code changed | Type the code the window shows now; the QR code avoids typing |
| **No pairing window is open** | The code went to games whose window is closed | Open **Controllers > Pair Phone…** in the game first |
| **This Mac does not know this phone (any more)** | The Mac forgot the phone (**Forget**, or `paired.tsv` deleted) | Pair again |
| **This game has no place for another player now** | More controllers are linked than the game takes, or the mode takes fewer | Pick a mode for more players, or let another controller go; the phone plays when a place comes free |
| The controller changes by itself between a pair and one Joy-Con | The game asked for the other one | Turn **Change by itself when the game asks** off in the game's profile |
| Mario Kart drives by itself | The game's own Smart Steering and Auto-Accelerate are on | Turn both off in the game, where you pick the kart (**+**) |
| The controller is upside down | The phone was taken up the other way round after the first touch, and the picture no longer turns while it is played | Open the menu: the picture turns; or turn the phone round |
| The aim creeps to the side by itself (Android) | The phone's gyroscope reads a turn while it lies still | Lay the phone down for a few seconds with a game or the motion test open: NX Pad learns the error and takes it off |
| The controller lags | A busy or distant Wi-Fi network | The menu shows the latency; a 5 GHz network close to both helps |

On the Mac, the game's log names what happened with each phone in its `[nxpad]` lines; `DM_NXPAD_LOG=1` adds each phone's packets once a second.

## Try it without a game

On the Mac, on the same Wi-Fi:

```
python3 dm/joypad/tools/pad_listen.py --rumble
```

The phone lists the game "Test game" (`--hidden` keeps it off the network's list); the script prints a pairing code and the link the Mac's QR code would carry (open it in the Simulator with `xcrun simctl openurl booted '<link>'`), then what the phone holds, and with `--rumble` the phone rumbles while ZL (softly) or ZR (strongly) is held. `--state FILE` keeps its pairing across runs; a second one with `--port 48621 --title "Second game"` and the same `--state` is a second game on the same Mac. `--tid 0100152000022000 --title "Mario Kart 8 Deluxe"` makes the phone take that game's profile, `--players 4` says how many it takes, `--styles 0x1f,0x6,0x1a --every 8` changes the controllers it takes every 8 seconds, and `--use 0` leaves the phone without a place. With the macOS firewall on, run it with a Python the firewall lets in (`/usr/bin/python3` usually is).

## Protocol

NXPD version 2 (version 1 had no pairing). UDP datagrams on the local network, every number little-endian, floats IEEE 754 single precision. The host advertises Bonjour `_nxpad._udp` under the game's name (default port 48620) with the TXT keys `game` (the game's name), `v` (`2`), `mac` (the Mac's ID, 16 hex digits, the same for every game on it), `host` (the Mac's name) and `tid` (the game's title ID).

Every datagram starts with a 12-byte header:

| Offset | Size | Field |
|---|---|---|
| 0 | 4 | magic `NXPD` (0x4450584E) |
| 4 | 1 | version, 2 |
| 5 | 1 | kind |
| 6 | 2 | reserved, 0 |
| 8 | 4 | sequence number, per sender, wrapping |

A string is a length byte and that many bytes of UTF-8.

Phone to host:

| Kind | Name | Payload |
|---|---|---|
| 0x01 | HELLO | u64 client ID (random, kept across launches), u8 sides (bit 0 left Joy-Con, bit 1 right), u8 device (1 = Joy-Con), u8 features (bit 0 motion, bit 1 rumble), u8 reserved, string name (32 bytes at most); then, answering a CHALLENGE, 32 bytes HMAC-SHA256(key, "NXPD hello" ‖ u64 Mac ID ‖ u64 client ID ‖ the challenge's 16 bytes ‖ u8 sides) |
| 0x02 | INPUT | u64 sender time in ns, u8 sides, u8 extra buttons (bit 0 Home, bit 1 Capture), u16 reserved; left Joy-Con: u32 buttons, i16 stick x, i16 stick y; right Joy-Con: the same; u8 sample count n (0 to 4), 3 reserved bytes; n samples of u32 age in µs, f32 acceleration x y z, f32 rotation x y z |
| 0x03 | BYE | none |
| 0x04 | PING | u64 sender time in ns |
| 0x05 | PAIR | u64 client ID, u8 method (1 the six digits, 2 the QR code's token), 3 reserved bytes, 16 bytes nonce, 32 bytes proof = HMAC-SHA256(secret, "NXPD pair" ‖ u64 Mac ID ‖ u64 client ID ‖ nonce), string the phone's name; the secret is the six digits as text or the token's 16 bytes |
| 0x06 | TOUCH | u8 finger count n (0 to 10; 0 lifts every finger), then n fingers of u8 slot (0 to 15), u16 x, u16 y: a point of the game's touch screen, 65536 to the whole width or height from the top left. The whole set of fingers down, not changes. Only sent when WELCOME's flags have bit 2 |

Host to phone:

| Kind | Name | Payload |
|---|---|---|
| 0x81 | WELCOME | u8 player (0 to 7; 255 while the game waits for a first button press), u8 sides taken, u8 player lights (bit 0 the first light; 0 lets the phone show the Switch's pattern for the player), u8 flags (bit 0 the host takes motion, bit 1 it sends rumble, bit 2 it takes TOUCH), string game name |
| 0x82 | RUMBLE | two actuators, the left Joy-Con's then the right one's: f32 low-band amplitude, f32 low-band frequency (Hz), f32 high-band amplitude, f32 high-band frequency (Hz) |
| 0x83 | LIGHTS | u8 player lights |
| 0x84 | PONG | the PING's u64, as it came |
| 0x85 | KICK | u8 reason: 1 no free player, 2 the game is closing, 3 not supported, 4 this phone is not paired with the Mac |
| 0x86 | PAIRED | u8 result (0 paired, 1 wrong code, 2 no pairing window open in this game, 3 too many wrong codes: the Mac shows a new one), 7 reserved bytes, u64 Mac ID, 16 bytes nonce, 32 bytes confirmation = HMAC-SHA256(key, "NXPD paired" ‖ u64 Mac ID ‖ u64 client ID) (zeros unless paired), string the Mac's name, string the game's |
| 0x87 | CHALLENGE | u64 Mac ID, 16 bytes nonce the next HELLO answers |
| 0x88 | GAME | u8 the players the game takes (0 not known), u8 the players it wants now (0 not known), u8 the players in use, u8 phones linked, u8 what this phone does (0 the game does not use it, 1 it plays, 2 it drives player 1 with the others), u8 how it wants a single Joy-Con held (0 it has not said, 1 upright, 2 sideways: `SetNpadJoyHoldType`), 2 reserved bytes, u32 the controllers it takes, as `nn::hid::NpadStyleTag` bits (0 not known): 1 Pro Controller, 2 handheld, 4 a pair, 8 a left Joy-Con, 16 a right one |

The values are the Joy-Con's own, so the host can hand them to what its Joy-Con front ends already use ([dm_input.h](../host/dm_input.h)):

- Buttons are `nn::hid::NpadButton` bits, each on the Joy-Con it belongs to (the left one's direction buttons, L, ZL, −, its stick button and its rail buttons SL 24 and SR 25; the right one's A B X Y, R, ZR, +, its stick button, SL 26 and SR 27), as `jc1_joy_buttons` in [pad_jc1.h](../host/pad_jc1.h) makes them.
- Sticks are −32767 to 32767 with y up, in the upright Joy-Con's frame, also for a Joy-Con the phone draws sideways: the phone turns it back. One the phone draws upright goes as it is.
- Motion samples are in the upright frame of every Joy-Con the packet carries: x the short axis (to the right), y the long axis (toward the top), z out of the face; a pair is held upright, so both share it. Acceleration is the gravity direction in G, (0, 0, −1) face up; rotation is in rad/s. A sample was taken its age before the packet was sent.

Labels are their ASCII bytes, without a terminator. Both sides of a pairing keep key = HMAC-SHA256(secret, "NXPD key" ‖ u64 Mac ID ‖ u64 client ID ‖ the phone's nonce ‖ the Mac's nonce); the phone in its Keychain, the Mac in `paired.tsv` ([Host side](#host-side)). The Mac's QR code carries `nxpad://pair?v=2&m=<Mac ID>&k=<token, 32 hex digits>&a=<IPv4>&p=<port>&n=<Mac's name>&g=<game>`: the phone sends PAIR to that address and to the Mac's games it sees. A typed code goes to every game on the network that advertises a Mac ID; only the one whose window is open takes it.

What pairing protects: a phone that never paired, or a HELLO recorded and played back, takes no player. What it does not: the traffic is not hidden, INPUT is not signed (after a HELLO the host takes it from the phone's address), and someone on the same network who records a pairing by code can try the million codes against it offline (a QR token is too long for that).

The phone sends HELLO every 500 ms until WELCOME comes; the host answers a HELLO without the right answer with CHALLENGE (the same one while it is good, 10 s), and the phone sends HELLO again at once with the answer. The same CHALLENGE back after that answer is a refusal: the next HELLO then waits its 500 ms, and after three refusals in a row the phone takes it that the Mac holds another key for it and asks to pair again. When nothing comes for 3 s, or the game's Bonjour service went and came back while the game is silent, the phone looks the name up again and starts over on a new socket; after KICK 2 it starts over 1.5 s later, and goes on for as long as it keeps the game. It lets a game go once the Bonjour service has been away for 2 s and the game is silent too: a phone can lose sight of a service that is still there, and a game that answers is played on. A PAIR is sent again every 400 ms to a game that has not answered, for 4 s; the ways to one Mac (its address in the QR code, its Bonjour services) all get the same PAIR, and the host answers a PAIR it already answered with the same PAIRED, and counts a wrong one once. The host sends GAME after each WELCOME, when it changes, and every 2 s; a host from before GAME never does, and a phone that does not know it drops it: both play on, without the count and without following the game. Then INPUT goes on every change, again for 120 ms after it (a lost datagram costs nothing), at least every 100 ms as a heartbeat, and with each batch of motion samples (about 100 a second); a PING goes every second. TOUCH goes when a finger on the touch screen area lands, moves or lifts, again for 120 ms after it, and every 100 ms while one is down. A phone that hears nothing for 3 s says HELLO again. It sends a new HELLO when its mode changes, and BYE when it disconnects or goes to the background. A phone linked to several games sends each its own session; the games not shown get a released controller as their heartbeat.

## Host side

[pad_net_apple.m](../host/pad_net_apple.m) (the UDP socket, the Bonjour advertisement, the pairing and the phones), [pad_net.h](../host/pad_net.h) (the protocol and its HMACs, plain C on CommonCrypto, checked by `dm/host/tests/t_netpad.c`) and [pad_net_panel_mac.m](../host/pad_net_panel_mac.m) (the Pair Phone… window); `dm/host/tests/t_netpad_host.py` drives the receiver as a phone. `DM_NXPAD` (the Mac settings window's **Phone controllers**): `auto` (the default) listens when some phone is paired with this Mac, `1` always, `0` never by itself; the pairing window listens in every case. The Mac front end gives each phone a player slot as it does a Switch 2 controller ([front_mac.m](../host/front_mac.m), `netpad_*`); the iOS front end does not take phones yet.

- The Mac's ID and its paired phones are in `~/Library/Application Support/nxnative/nxpad/` (`host_id`, `paired.tsv`: client ID, key, when, name; owner-only), shared by every game on the Mac and read again when another game changed them. Deleting a line of `paired.tsv` unpairs that phone.
- The pairing window (Controllers > Pair Phone…, ⌘⇧N; `DM_NXPAD_PAIR_WINDOW=1` opens it at start): a six-digit code and a QR token, both used once, new after five wrong codes or 10 minutes; after 15 wrong codes since it opened only the QR code pairs. It lists the paired phones with **Forget** (which also lets one that plays now go, with KICK 4).
- A HELLO from a client ID `paired.tsv` does not hold gets KICK 4; from a paired one without the right answer, CHALLENGE; with it, the HELLO goes on as below.
- A HELLO from a new client ID takes a player slot named after the phone (the same phone coming back gets its player back), `dm_joy_attach(player, sides)`, and is answered with WELCOME: its player (255 while it waits for a first press, with Press a button to join) and the Switch's player lights. A HELLO with other sides attaches those; a phone the game has no player for gets KICK.
- INPUT: a sequence number older than the last one taken is dropped; each carried Joy-Con goes to `dm_joy_set`, the pad as one whole controller to `dm_pad_set_player` (`jc1_pad_input`: a pair is a Pro Controller, a single Joy-Con the one held sideways), each sample to `dm_motion_set_joy` for each Joy-Con and to `dm_motion_set_hid` for the pad (turned for a single Joy-Con). A sample's time on the host's clock is the packet's time minus its age plus the clocks' offset, the lowest seen (the quickest datagram), creeping up 1 µs a packet to follow their drift. Home goes to the hold-to-quit prompt, A and B to the prompts.
- PING is answered with PONG. BYE, or a second without a datagram, frees the slot and `dm_joy_attach(player, 0)`.
- GAME comes from `dm_game_players_get` and `dm_player_use` ([hle_hid.c](../host/hle_hid.c)): the styles and the players the game set in `nn::hid`, and the ones in use.
- Rumble: the player's haptics sink takes the game's two motors (with Rumble strength and cutoff applied); every 15 ms while they buzz the phone gets what each of its Joy-Cons plays (its own side in a pair, the stronger of the two alone), then three packets of silence.
- TOUCH: each phone's fingers go to the game's touch screen beside the Mac's own pointer, and are lifted when the phone goes.
- `DM_NXPAD_PORT` picks the port (48620; a taken one makes the system pick, as for a second game running); `DM_NXPAD_LOG=1` logs each phone's packets once a second; `DM_NXPAD_DIR` keeps the ID and paired phones elsewhere (the tests). The Mac app's Info.plist carries `NSLocalNetworkUsageDescription` and `NSBonjourServices` (dm/mac/pack_app.py).

## Files

- `project.yml`: the xcodegen project. `Support/Signing.xcconfig`: signing defaults (`Signing.local.xcconfig`, yours, overrides them).
- `Resources/Localizable.xcstrings`: the app's words in Spanish, by their English text, for both apps; `Resources/InfoPlist.xcstrings`: the permission questions. A new text in either app needs its Spanish there (the Android app's `WordsTest` checks).
- `Sources/App`: the app and its model (`AppModel.swift`: the open games' sessions, joining, switching, pairing).
- `Sources/Link`: the protocol and its HMACs (`Wire.swift`), the UDP session (`PadLink.swift`), a pairing (`PairAttempt.swift`) and the Bonjour browser (`HostBrowser.swift`).
- `Sources/Model`: the controller's buttons and modes (`Pad.swift`), the games' profiles (`Profiles.swift`, `ProfileStore.swift`), the paired Macs and their games (`PairStore.swift`, keys in the Keychain), the settings' keys.
- `Sources/Input`: the phone's motion (`MotionSource.swift`, `MotionFrame.swift`), the wings it stands for (`Wings`, there too), its vibration (`RumbleMixer.swift` decides, `RumblePlayer.swift` plays), the stick it moves (`GyroMath`, in `MotionFrame.swift`) and the keys that press other buttons, are locked, beat, shake or shift the others, with what a stick does besides tilting (`KeyMapper.swift`).
- `Sources/Layout`: where each control goes, for drawing and for touches alike.
- `Sources/UI`: the games screen (`ConnectView.swift`), the controller (`ControllerScreen.swift`, `PadViews.swift`, `TouchSurface.swift`), the pairing sheet and QR scanner (`PairView.swift`), the menu and settings (`SettingsForm.swift`), the choice of controller and the profiles (`ProfileViews.swift`), the layout editor (`LayoutEditor.swift`), the motion test (`MotionTestView.swift`) and the Wii Menu style (`WiiStyle.swift`, `PadTheme.swift`).
- `Resources/AppIcon.icon`: the icon, an Icon Composer file (Xcode 26 and later): the Wii U mark full bleed, its U (`Assets/Glyph.svg`, a glass layer) on the mark's blue. Nintendo's mark: fine on your own phone, not for an app published to others.
- `profiles/games.json`: the profiles NX Pad brings, for both apps. `profiles/vectors.json`: layouts, profiles, keys, sticks, vibration, motion and packets as this app's code computes them; the Android app's tests check against it. `tools/vectors.sh` writes it (`--check` tells whether it is up to date): run it after a change to the layout, the input or the protocol, and change the Kotlin code with it.
- `tools/pad_listen.py`: the stand-in receiver, pairing included.
