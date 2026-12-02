# WAVEGO Pro — Android controller

An Android app for driving the WAVEGO Pro, watching its camera, changing
settings and poking the firmware — talking to the **Raspberry Pi**
(`ugv_rpi`), not directly to the ESP32.

```
phone  ──HTTP──▶  Raspberry Pi (:5000)  ──UART──▶  ESP32 mainboard
       └─MJPEG─▶  /video_feed  (Pi camera or external ESP32-CAM)
```

## Tabs

| Tab | What it does |
|---|---|
| **Drive** | 8-way d-pad (press to drive, release = universal stop `T:111`), Stand `T:110`, stand height `T:114`, gait-engine card `T:117` (mode / speed / heading / distance), StayLow · Handshake · Jump · Steady on/off `T:112` |
| **Camera** | MJPEG viewer via `/api/camera` → `/video_feed` or the ESP32-CAM URL, fps overlay, detection mode + motion lock (`/api/cv`), pan/tilt `T:133` |
| **Telemetry** | 1.5 s poll of `/api/telemetry`: battery + bar, Pi CPU/temp/RAM/RSSI, ESP32 last feedback, gait-engine state, the 12 joint positions, host error ring |
| **Settings** | host/port + one-tap hotspot preset, Load/Save of the 10 whitelisted `/api/config` keys, Reboot `T:600` and Clear NVS `T:601` (both behind confirm dialogs) |
| **Console** | free-form JSON to `/api/cmd`, quick-command chips, timestamped log of everything sent and received |

## Talking to the robot

| App action | HTTP call |
|---|---|
| any firmware command | `POST /api/cmd?sync_ms=N` body `{"T":…}` |
| status probe (header chip) | `GET /api/status` |
| telemetry poll | `GET /api/telemetry` |
| camera source | `GET /api/camera` |
| video | `GET /video_feed` (or absolute ESP32-CAM URL) |
| settings load/save | `GET` / `POST /api/config` |
| detection mode | `GET` / `POST /api/cv` |

**`sync_ms` is used selectively.** The Pi blocks that long waiting for the
firmware's `-T` echo, so motion (`T:110/111/112/114/117/133`) always sends
`sync_ms=0` — the response must never gate the next d-pad event. Commands
that *do* reply (`T:105/106/108/109/113/207/600/601`, unknown codes) send
`sync_ms=500…800` so their feedback or error reaches the console log.

## Connecting

1. Join the robot's WiFi (hotspot `AccessPopup` / `1234567890` brings the UI
   up at `192.168.50.5:5000`, which is the app's default).
2. Open **Settings** → *Hotspot 192.168.50.5* or type your own host:port →
   **Connect**. The header chip turns green and shows the robot's name.
3. Android will warn that this network has no internet — choose *Stay
   connected*. The app uses cleartext HTTP by design (`usesCleartextTraffic`),
   since the robot's API is plain HTTP on a LAN with no internet.

## Building

The project has **zero third-party dependencies** — HTTP, JSON and the UI are
all from `android.jar` — so the only downloads are the Android Gradle Plugin
and the SDK.

**Android Studio:** *Open* this `android_app` folder and Run.

**Command line:**

```bash
cd android_app
./gradlew assembleDebug          # APK: app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Requirements: JDK 17+, Android SDK (compileSdk 34), `minSdk 26`.

## Design notes

- **Single activity, no Fragments/AndroidX** — the five panels are plain
  objects over inflated layouts. Keeps the APK at ~94 KB and the build free of
  AndroidX/Compose artifacts.
- **MJPEG** is decoded by scanning for JPEG SOI/EOI markers rather than MIME
  boundaries, so it works against both Flask's `/video_feed` and the
  ESP32-CAM's `:81/stream` and can never splice two frames together.
  Frames are read as `RGB_565` to halve bitmap memory.
- **`MjpegStream` tracks the worker by thread identity**, not a shared flag,
  so Stop→Start in quick succession cannot let the outgoing thread's cleanup
  kill the incoming stream.
- All callbacks are marshalled to the main thread; network work runs on a
  3-thread executor.

## Not implemented (yet)

- **Photo / video capture** — the Pi only exposes those through the
  Socket.IO `{"A": code}` channel (`app.py::handle_socket_cmd`), which has no
  HTTP equivalent. Everything else has an HTTP route.
- **WebRTC** (`POST /offer`) — MJPEG covers the "view camera" requirement.
- Firmware async events (`T:-117` gait completion, `T:1001` telemetry) are
  serial-side only; the app reads the equivalent state from
  `/api/telemetry` instead.

## Verification status

Built and linted on this machine: `assembleDebug` ✅, `lintDebug` **0 errors**
(109 style/i18n warnings), APK badging checked with `aapt2`.
**Runtime against a real robot has not been exercised** — no Android device
was attached during development and the Pi was not on this network. The HTTP
contract was cross-checked line-by-line against `ugv_rpi/app.py`.
