"""External ESP32-CAM state and dashboard stream-source resolution.

Hardware split (per design): the camera is a separate module on the robot —
powered by and wired (UART) to the main ESP32, but streaming video over
WiFi after it joins the robot's AP (MJPEG on port 81). The UART link
carries only control/status:

- camera -> ESP32: ``{"cam":"hello","ip":"192.168.4.x"}`` announced on
  join, answered pings/status
- ESP32 -> RPi: the hello line is repeated on the main UART, where the
  RPi feedback hook feeds :func:`handle_cam_announce`
- RPi -> ESP32: T:901 (camera status) / T:902 (resolution); T:901
  responses are interpreted by :func:`handle_robot_feedback`

:func:`camera_source` decides what the dashboard shows: an explicit
settings override wins, then a fresh announced ESP32-CAM, else the
Raspberry Pi camera. Pure module — no Flask/serial imports, unit-tested
off-robot.
"""

import time

# Announced camera state; refreshed from UART messages.
CAMERA_STATE = {"present": False, "ip": "", "updated": 0.0, "probed": False}

STALE_AFTER_S = 120.0
ESPCAM_STREAM_PORT = 81


def stream_url_for(ip):
    return f"http://{ip}:{ESPCAM_STREAM_PORT}/stream"


def handle_cam_announce(data, now=None):
    """Consume one ``{"cam": ...}`` UART message. Returns True when the
    message was a camera announcement (caller should not process it as a
    T-code feedback)."""
    if not isinstance(data, dict) or "cam" not in data:
        return False
    kind = str(data.get("cam") or "")
    if kind in ("hello", "status", "pong", "announce"):
        CAMERA_STATE["present"] = True
        ip = str(data.get("ip") or "").strip()
        if ip:
            CAMERA_STATE["ip"] = ip
        CAMERA_STATE["updated"] = now if now is not None else time.time()
    elif kind == "bye":
        CAMERA_STATE["present"] = False
        CAMERA_STATE["updated"] = now if now is not None else time.time()
    return True


def handle_robot_feedback(data, now=None):
    """Interpret a T-code feedback line for camera state.

    T:901 is the camera-status response (``present``/``ip``/``age_ms``);
    explicit ``present: false`` marks the camera gone. Returns True when
    the line was consumed as camera state.
    """
    if not isinstance(data, dict) or data.get("T") != 901:
        return False
    CAMERA_STATE["probed"] = True
    if data.get("present"):
        CAMERA_STATE["present"] = True
        ip = str(data.get("ip") or "").strip()
        if ip:
            CAMERA_STATE["ip"] = ip
    else:
        CAMERA_STATE["present"] = False
    CAMERA_STATE["updated"] = now if now is not None else time.time()
    return True


def camera_source(cfg, cam_state, now=None):
    """Resolve the dashboard camera feed: {mode, present, stream_url}.

    Priority: settings override (``camera.espcam_url``) > announced
    ESP32-CAM with a fresh announcement (<= STALE_AFTER_S) > Pi camera
    (``stream_url`` empty = same-origin ``/video_feed``).
    """
    override = str(((cfg or {}).get("camera") or {}).get("espcam_url") or "").strip()
    if override:
        return {"mode": "espcam", "present": True, "stream_url": override}

    stamp = float(cam_state.get("updated") or 0.0)
    fresh = (now if now is not None else time.time()) - stamp <= STALE_AFTER_S
    if cam_state.get("present") and fresh and cam_state.get("ip"):
        return {
            "mode": "espcam",
            "present": True,
            "stream_url": stream_url_for(str(cam_state["ip"])),
        }
    return {"mode": "pi", "present": True, "stream_url": ""}


def resolve_via_controller(base, cfg, wait_s=0.6, now=None, sleep=time.sleep):
    """Active camera probe: send T:901 over the live transport and wait
    briefly for its feedback line (the firmware always answers, with
    ``present`` true or false). Falls back to the last known/announced
    state on timeout or when no controller is attached.

    Pure of I/O details: `base` is anything exposing ``base_json_ctrl``
    and ``base_data`` (BaseController, WifiBaseController or a fake in
    tests), so this runs off-robot in the unit suite.
    """
    t0 = now if now is not None else time.time()
    fresh = t0 - float(CAMERA_STATE.get("updated") or 0.0) <= STALE_AFTER_S

    # Cached answer (present or absent) inside the freshness window:
    # page loads must not block on a probe every time.
    if fresh and CAMERA_STATE.get("probed"):
        return camera_source(cfg, CAMERA_STATE, now=now)

    try:
        base.base_json_ctrl({"T": 901})
    except Exception:
        # Transport down: remember the miss so page loads do not each pay
        # a probe against a dead link; announce state (if fresh) still wins.
        CAMERA_STATE["probed"] = True
        CAMERA_STATE["updated"] = time.time()
        return camera_source(cfg, CAMERA_STATE, now=now)

    deadline = t0 + max(0.0, wait_s)
    while True:
        data = getattr(base, "base_data", None)
        if isinstance(data, dict) and data.get("T") == 901:
            handle_robot_feedback(data, now=now)
            return camera_source(cfg, CAMERA_STATE, now=now)
        if time.time() >= deadline:
            break
        sleep(0.02)
    # Timeout = no answer (controller detached): remember the miss for
    # STALE_AFTER_S so subsequent loads do not each pay the wait.
    CAMERA_STATE["probed"] = True
    CAMERA_STATE["updated"] = time.time()
    return camera_source(cfg, CAMERA_STATE, now=now)
