# DeckForge

Desk deck: display switching, OBS recording, PC monitor, market ticker and camera hand control.
Design and status: [docs/DESIGN.md](docs/DESIGN.md). Game cards (NFC) are not built yet.

A separate app from GridPilot; both can run at the same time (ports 8771 and 8770).

## PC
```
cd desktop
pip install -r requirements.txt
python -m deckforge serve
```
It prints the PC address and a pairing code. Windows may ask to allow Python through the firewall: allow private networks (this one-time step can need admin rights).

Later: `python -m deckforge tray`, and `python -m deckforge autostart on`.

Monitor names default to `G70D` (desk) and `T27` (playseat). To change them, create `desktop/config/deckforge.json`:
```
{"desk_monitor_id": "G70D", "playseat_monitor_id": "T27"}
```
If a switch leaves you without a picture: `python -m deckforge desk`.

## Phone
Open the `android` folder in Android Studio and press Run. Enter the PC address and code.

## OBS
In OBS: Tools > WebSocket Server Settings > Enable. Put the password in `desktop/config/deckforge.json`:
```
{"obs_password": "your password here"}
```
Restart DeckForge after changing it.

If OBS is closed, tapping record opens it. Optional settings in the same file:
```
{"obs_password": "...",
 "obs_path": "D:\\Apps\\obs-studio\\bin\\64bit\\obs64.exe",
 "recording_folder": "D:\\Videos\\DeckForge"}
```
Use double backslashes. `recording_folder` needs OBS 30 or newer, and it changes the folder set in OBS.

## Done when
- [ ] Tap starts a recording and the timer runs; hold for 2 s stops it.
- [ ] Starting, pausing and stopping in OBS show on the deck.
- [ ] With OBS closed, the deck says so, and recovers when OBS opens.
- [ ] Display switching still works.

## Ticker
Prices come from Yahoo Finance's unofficial address (no account needed, may stop working), every 60 s, and can be delayed.
To change the list, add this to `desktop/config/deckforge.json`, then restart DeckForge:
```
{"watchlist": [{"symbol": "^AEX", "name": "AEX"}, {"symbol": "ASML.AS", "name": "ASML"}]}
```
Keep your other settings in the same `{ }`. Symbols are as shown on finance.yahoo.com.

## Done when (PC monitor and ticker)
- [ ] CPU, GPU, temperature, RAM and VRAM change about once a second.
- [ ] Prices scroll, and roughly match finance.yahoo.com.
- [ ] Stopping DeckForge greys out the readings and marks prices stale.

## Hand tracking
The phone tracks your hands and sends only the landmark points to the PC, never video. The PC agent passes them to other programs.

### See it working
1. Start DeckForge with `python -m deckforge tray`.
2. Stand the phone facing you and tap **HANDS OFF** to start the camera; tap again to release it.
3. In the tray menu, choose **Open hand viewer (demo)**.

A window draws both hands, shows frames per second and marks a pinch.
Without the tray, run `python -m deckforge serve`, then `python hand_viewer.py` in a second window.

### Use the data in your own program
Connect a WebSocket to `ws://127.0.0.1:8773` and send `{"token": "..."}` using the text in `desktop/config/hub_token.txt`.
With **Hand data goes to** set to **Other apps**, each message holds the image size and up to two hands, each with its side,
score and 21 points (`image`, `world`, `smooth`, `smooth_world`). `desktop/hand_viewer.py` is a working example.

**FREEZE** on the phone pauses the stream. If left and right movement is reversed, add `"flip_x": true` to `deckforge.json`.

### Done when
- [ ] Your right hand is drawn in orange, your left in blue.
- [ ] The drawing follows your fingers.
- [ ] Touching thumb and index finger shows PINCH.
