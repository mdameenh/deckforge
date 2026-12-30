# DeckForge

Desk deck: display switching, OBS recording, PC monitor, market ticker and camera hand control.
Design and status: [docs/DESIGN.md](docs/DESIGN.md). NFC game cards start Steam games.

A separate app from GridPilot; both can run at the same time (ports 8771 and 8770).

## PC
```
cd desktop
pip install -r requirements.txt
python -m deckforge serve
```
It prints the PC address and a pairing code. Windows may ask to allow Python through the firewall: allow private networks (this one-time step can need admin rights).

Later: `python -m deckforge tray`.

### Start at sign-in
In PowerShell (no admin rights), from the `desktop` folder that holds `.venv`:
```powershell
$dir = (Get-Location).Path
$action = New-ScheduledTaskAction -Execute "$dir\.venv\Scripts\pythonw.exe" -Argument "-m deckforge tray" -WorkingDirectory $dir
$trigger = New-ScheduledTaskTrigger -AtLogOn -User "$env:USERDOMAIN\$env:USERNAME"
$settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -ExecutionTimeLimit ([TimeSpan]::Zero)
Register-ScheduledTask -TaskName "DeckForge" -Action $action -Trigger $trigger -Settings $settings
```
`Start-ScheduledTask DeckForge` runs it now; `Unregister-ScheduledTask DeckForge` removes it.

Monitor names default to `G70D` (desk) and `T27` (playseat). To change them, create `desktop/config/deckforge.json`:
```
{"desk_monitor_id": "G70D", "playseat_monitor_id": "T27"}
```
If a switch leaves you without a picture: `python -m deckforge desk`.

## Assistant button
**ASSISTANT** on the deck shows the [Open WebUI desktop app](https://github.com/open-webui/desktop) on the PC,
starting it if needed. It is found through its Start menu entry. If yours is elsewhere, set `assistant_app`
to its path in `deckforge.json`. Restart DeckForge after installing the app.

Without the desktop app (or with `"assistant_app": "none"`), the button opens `assistant_url`
(default `http://localhost:8080`) in an Edge or Chrome window without tabs.

## The deck screen
- **Readings:** the last minute of CPU, GPU and temperature as lines; memory as bars. Temperature turns amber at 73 °C, red at 83 °C.
- **Hold** Desk or Playseat to switch, and hold the record tile to stop.
- After 3 minutes without a touch or a card the screen dims; the first touch only wakes it.
- When the PC has been away for a minute, only a slowly drifting clock is shown.
- The picture shifts a few pixels each minute against burn-in.

To try the screen without switching monitors or starting games: `python -m deckforge serve --demo`.
The app uses the Outfit font (SIL Open Font License, in `assets/fonts/OFL.txt`).

## Phone
Open the `android` folder in Android Studio and press Run. Enter the PC address and code.

## Game cards
Needs a phone with NFC, switched on.

1. Tap **GAMES** on the deck. It lists the Steam games installed on the PC.
2. Pick one, then hold a card to the back of the phone.
3. Later, hold that card to the phone: a 3-second countdown with **Cancel**, then the game starts.

Only the card's factory ID is read; nothing is written to it. Links are saved in `desktop/config/cards.json`, so back that up.
Steam is found automatically. If not, set `"steam_path": "D:\\Steam"` in `deckforge.json`.

### Done when
- [ ] The list matches your installed games.
- [ ] A linked card starts the right game once; Cancel stops it.
- [ ] A card left on the phone does not start the game again.
- [ ] Linking a used card asks before replacing.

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
