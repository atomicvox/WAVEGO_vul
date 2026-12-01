# espcam — external camera module for WAVEGO Pro

Firmware for a separate **ESP32-CAM** (AI-Thinker) riding on the robot:
powered by the main ESP32, joined to the robot's WiFi AP for video, and
wired (UART) for control/status. The robot's main ESP32 keeps its GPIO
UART to the Raspberry Pi as the default command path — this module only
adds the camera feed over WiFi.

```
                    WiFi (joins WAVEGO AP)
  ESP32-CAM ─────────────────────────────► browser <img src="…:81/stream">
      │ UART0 (GPIO1/3, 115200)                ▲
      │ hello/ping/status/res                  │ HTTP
      ▼                                        │
  main ESP32 ── GPIO UART (default) ── RPi ────┘
   T:901/T:902 report camera state    dashboard reads /api/camera
```

## Flash & wire

```sh
cd espcam
pio run -t upload          # over the module's U0 (GPIO1/3) USB-serial
pio device monitor
```

1. Flash **before** wiring GPIO1/3 to the robot (U0 is the flashing port).
2. Power the module from the robot's 5V/3V3 + GND.
3. The module joins `WAVEGO`/`12345678` (override with
   `-DCAM_WIFI_SSID=… -DCAM_WIFI_PASS=…` in `platformio.ini`) and prints
   `joined, ip=192.168.4.x`, announcing `{"cam":"hello","ip":…}` on UART.

## Endpoints (on the camera's IP, port 80/81)

| Route | What |
|---|---|
| `GET /` | status page + embedded live stream |
| `GET /status` | `{"firmware","present","ip","uptime_ms","psram_free","width","height"}` |
| `GET /stream` | multipart MJPEG (use in `<img src="http://<ip>:81/stream">`) |

## UART protocol (newline JSON, 115200)

| Send | Answer |
|---|---|
| `{"cmd":"ping"}` | `{"cam":"pong","ip":"…"}` |
| `{"cmd":"status"}` | the `/status` JSON |
| `{"cmd":"res","w":320,"h":240}` | `{"cam":"res","w":…,"h":…}` (nearest supported frame size) |

UART stays serviced **between stream frames**, so ping/status work while
a browser watches.

## Dashboard integration

The RPi dashboard resolves its feed automatically (`/api/camera`):

1. settings override `camera.espcam_url` (Settings > camera, or
   `PATCH /api/config {"camera.espcam_url":"http://…:81/stream"}`),
2. else a camera it has seen via T:901 / announce (fresh ≤ 120 s) at
   `http://<ip>:81/stream`,
3. else the Raspberry Pi camera (`/video_feed`).

An `ESP32-CAM` badge appears over the video when the external module is
the active source.

## Status

- Verified: firmware builds (`pio run`, esp32cam + pioarduino 53.03.13);
  MJPEG loop drains UART between frames; ESP-IDF `esp_camera` bundled
  with the pinned platform.
- Not hardware-verified yet (no module on the bench in this workspace):
  run `pio device monitor` after flashing and check for
  `camera: ready` + `joined, ip=…`.
