# Desktop Command Deck: Implementation Design

**Status:** Draft v4 for review (adds a generic hand data interface and phone power management)
**Based on:** Context Specification and a read-through of [gridpilot](https://github.com/mdameenh/gridpilot)
**Out of scope:** Enclosure

## 1. Summary

A separate, simple deck: NFC game cards, PC monitor, OBS recording, market ticker, Desk/Playseat switching and camera-based hand tracking that other desktop programs can use. It follows GridPilot's shape: a small Python tray agent on the PC and a plain Java app on the phone (OnePlus Nord 2 5G).

## 2. Architecture

```
NFC card -> Phone app  <-- JSON over WebSocket -->  Python tray agent
Camera   ->  (Java)                                 |- display.py  (reused)
             MediaPipe                              |- Steam launch
                                                    |- OBS
                                                    |- PC stats
                                                    |- Market prices
                                                    |- Hand hub --+-- hand viewer
                                                                  +-- other apps (later)
```

The phone sends requests ("card X", "start recording"). The PC holds the settings and decides what runs.

For hand control, the phone runs the tracking and sends only landmarks, never video. The hub in the agent publishes them as generic hand data; each application has its own adapter that maps them.

## 3. Reuse from GridPilot

Copy the modules into the new project so each deck can change independently. GridPilot itself stays untouched.

| GridPilot file | Use here |
|---|---|
| `display.py`, `test_display.py` | As is. Switches to one monitor (`G70D` or `T27`) and verifies it |
| `server.py` | Keep pairing, tokens and broadcast; replace the commands |
| `tray.py`, `config.py`, logging in `agent.py` | Rename and trim |
| `launcher.py` | Same pattern with `steam://rungameid/<appid>` |
| `recording.py` | Reuse the state idea only; it drives AC Analytics, not OBS |
| `Link.java`, `WebSocket.java` | Connection and reconnect, with new message types |
| `Ui.java`, `Painter.java`, `Theme.java` | Drawn screen, look and hold-to-confirm buttons |
| `MainActivity.java` | Connect screen, keep screen on, full screen |
| `build.sh` | Replace with Gradle (see below). Java code can stay |

**Build change:** MediaPipe and CameraX are Android libraries with native code and further dependencies. Adding them to a hand-written build script is impractical, so the app moves to Gradle. This needs to happen before Phase 1.

### Running beside GridPilot
Both agents can run on the same PC, so the new one needs:
- its own port (for example 8771, GridPilot uses 8770) and firewall rule
- its own app ID, instance lock, scheduled task name and paired-device file
- the display state read from Windows, because either app may change it

## 4. New parts

| Part | Simplest approach |
|---|---|
| NFC | Android reader mode plus the NFC permission. Read the card's ID only |
| Card mapping | `cards.json` on the PC: card ID, game name, Steam app ID |
| OBS | Built-in WebSocket server (OBS 28+), using the `obsws-python` package |
| PC stats | `nvidia-smi` (GPU) and the `psutil` package (CPU, RAM). No admin rights. No CPU temperature or game FPS for now |
| Ticker | Agent fetches prices from Yahoo Finance's unofficial address and sends them to the phone |
| Camera and tracking | CameraX plus MediaPipe Hand Landmarker, model file in app assets |
| Hand hub | `hands.py` in the agent: receives, checks, smooths and publishes generic hand data |
| Hand viewer | Small Tk window that draws the tracked hands |
| Charging control | Foreground service in the phone app that switches a smart plug |

## 5. Hand tracking

### On the phone
- 640x480 at up to 30 fps, front camera, phone on a stand facing you.
- GPU delegate with CPU fallback; video mode on one worker thread, dropping frames while busy.
- Camera preview off, screen dimmed.
- Camera runs only while tracking is switched on. The app must stay in the foreground.

### Message (phone to agent, over the existing WebSocket)

| Field | Content |
|---|---|
| `type` | `hands` |
| `v` | Message version |
| `image` | Width, height, mirrored |
| `seq`, `t` | Frame number and capture time (ms) |
| `hands[]` | Side (left/right), confidence, 21 image landmarks, 21 world landmarks |

Send only the newest frame. If the connection is busy, drop frames instead of queuing them.

### Hub (generic)
- Knows nothing about any particular application.
- Handles stale data and tracking loss.
- Publishes raw and One Euro smoothed data to local subscribers. A slow subscriber must not delay the others.
- Listens on localhost only and requires a token.

### Consumers
Other programs on the PC connect to the hub's local stream. The hand viewer is the included example.

### Controls
- **Phone switch:** hand tracking on/off. Off means the camera is released.
- **Tray menu "Hand data goes to":** None or Other apps. Choosing never turns the camera on.
- **Deck buttons:** recenter and freeze.

### Safety behaviour
Tracking starts off after every app launch.

## 6. Phone power management

A normal (non-rooted) Android app cannot stop charging, so the charger is switched instead.

- Phone runs from a wall charger on a smart plug with a local API (for example Shelly), not from PC USB. The plug has a fixed IP address.
- **The phone app controls the plug directly over Wi-Fi**, so charging control works with the PC off.
- A foreground service keeps monitoring running; battery optimisation is turned off for DeckForge.
- Plug off at 70%, on at 40% (adjustable).
- Too hot (start with 40 C): charging off, tracking paused, warning shown. Below 40% the phone still charges once it has cooled.
- Fail-safe: each "off" command tells the plug to turn itself back on after 2 hours. The app renews it while the battery is above 40%.
- The deck shows battery level, charging state and a warning if the plug is unreachable.
- Heat reduction: preview off, screen dimmed, camera off when not tracking.

## 7. Phases

### Phase 0: Checks
- Nord 2 reads the cards reliably; note where to tap.
- OBS start and stop from a script.
- `nvidia-smi` reports GPU temperature, load and VRAM; `psutil` reports CPU load and RAM.
- A test app shows MediaPipe fps and inference time. **Target: 25 fps or more with two hands, still holding after 20 minutes.**

Display switching already works, so it needs no new test.

**Results so far (2026-12-26):** OBS and GPU/CPU/RAM readings pass. Tracking on a Redmi 9S (CPU) averaged 14.6 fps (minimum 11.7) at 36 C over 25 minutes. Still to test: Nord 2 tracking and NFC.

### Phase 1: Skeleton with display switching
- Copy the GridPilot base; move the app to Gradle; pair and connect.
- DESK / PLAYSEAT button (hold to switch) showing the active monitor.

**Done when:** switching works from the new phone app, with GridPilot also running.

**Done (2026-12-26):** all four checks passed.

### Phase 2: OBS recording
- Start, hold to stop, elapsed time, "OBS not running" state.

**Done when:** the deck matches OBS, including changes made in OBS itself.

### Phase 3: Game cards
- Register a card, then detect, 3-second countdown with Cancel, launch.
- Unknown card shows an error. A repeated read does not relaunch.

**Done when:** each registered card launches the right game once.

**Built (2026-12-28), awaiting test.** Installed Steam games only, read from Steam's own files. Cards are linked by their factory ID (nothing is written) and stored in `cards.json` on the PC; games start with `steam://rungameid/<appid>`.

### Phase 4: PC monitor
- CPU load, GPU load and temperature, RAM and VRAM about once a second; stale values greyed out.

### Phase 5: Market ticker
- Watchlist in settings, scrolling ticker, data age shown.

### Phase 6: Hand tracking
- Phone switch, landmark messages, hand hub, tray menu, local stream and hand viewer.

**Built (2026-12-27).** The phone app works; the viewer and the left/right fix await testing. The local stream uses port 8773.

**Done when:** the viewer follows both hands without visible jitter at rest.

### Phase 8: Polish
- Card animation, dimming and burn-in protection, demo mode, tests, setup notes.

**Built (2026-12-29), awaiting test.** New deck screen with history lines and animated card screens, idle dimming, away clock and pixel shift.

Reserve the ticker's space on screen from Phase 1.

### Assistant button
**Built (2026-12-29), awaiting test.** Opens the local Open WebUI page (Ollama, qwen3.5 9b) in an app window on the PC. No voice commands or automated tasks for now.

## 8. Improvements

1. **Hold to confirm** for display switch and stop recording, as in GridPilot.
2. **ID-only cards:** no commands stored on the card.
3. **Protect the phone:** it stays plugged in, so limit charging (see section 6) and check for battery swelling. Tracking adds heat.
4. **Delayed market data** is enough for version 1.
5. **Later:** instant replay and screenshot through the same OBS connection.
6. **Later:** a PC-side tracker (WiLoR or HaMeR on the RTX 5070 Ti) if phone tracking is not good enough.

## 9. Open decisions

| Decision | Suggested default |
|---|---|
| CPU temperature and game FPS | Left out; both need extra tools or permissions |
| Market data source | Yahoo Finance unofficial address (default chosen 2026-12-27); replaceable |
| Phase order | Game cards (Phase 3) and later phases deferred; 4 and 5 built first |
| Name and repository | A new DeckForge repository |
| Phone placement | Stand, facing you; confirm in Phase 0 |
| Wi-Fi or USB for hand data | Try Wi-Fi first; `adb reverse` over USB if it stutters |
| Charging control | Smart plug controlled by the phone; plug model to be chosen |
| Which phase adds charging control? | Phase 1 or later; it does not depend on the PC |
| Build hand control earlier? | Keep after the deck features; Phase 0 checks reduce the risk |
