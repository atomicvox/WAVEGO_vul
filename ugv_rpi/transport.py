"""ESP32 transport: GPIO UART primary, WiFi HTTP fallback.

The robot's command JSON (T-codes) is transport-independent: the same
`{"T":..., ...}` documents go to the ESP32 either as a UART line
(BaseController, default) or as an HTTP body to the ESP32's own web
server when the UART is not wired (WifiBaseController, fallback). Both
duck-type the BaseController surface used by app.py and the services
(send_command, gait_engine_ctrl, hooks), so the failsafe watchdog and
motion heartbeat behave identically on either path.

ESP32 side (wavego_pro_platformio): `POST /api/cmd` accepts the raw JSON
document and answers with the same feedback JSON the UART line would
carry; `GET /api/status` is the metadata probe (transport, camera, wifi).
"""

import json
import queue
import threading
import time

# The ESP32 softAP address (boot mission T:400 defaults: WAVEGO/12345678).
DEFAULT_ESP32_WIFI_URL = "http://192.168.4.1"

GAIT_ENGINE_CMD_TYPE = 117


def probe_wifi(base_url, timeout=1.5):
    """True when the ESP32 metadata API answers over WiFi."""
    import requests

    try:
        r = requests.get(f"{base_url.rstrip('/')}/api/status", timeout=timeout)
        return r.status_code == 200
    except Exception:
        return False


def select_transport(uart_ok, wifi_ok):
    """Pure decision: default GPIO UART, fall back to WiFi, else none.

    uart wins whenever it is available so a wired robot never silently
    changes its command path; WiFi is only used when the UART is gone.
    """
    if uart_ok:
        return "uart"
    if wifi_ok:
        return "wifi"
    return "none"


class WifiBaseController:
    """BaseController duck-type that sends the same JSON over HTTP."""

    def __init__(self, base_url=DEFAULT_ESP32_WIFI_URL, timeout=2.0):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self.connected = True
        self.motion_hook = None
        self.feedback_hook = None
        self.base_data = {}
        self.command_queue = queue.Queue()
        self.command_thread = threading.Thread(
            target=self._process_commands, daemon=True
        )
        self.command_thread.start()

    # -- command surface (mirrors BaseController) --

    def send_command(self, data):
        self.command_queue.put(data)

    def base_json_ctrl(self, input_json):
        self.send_command(input_json)

    def base_speed_ctrl(self, input_left, input_right):
        self.send_command({"T": 1, "L": input_left, "R": input_right})

    def gait_engine_ctrl(self, mode, speed, heading=None, height=None,
                         stride=None, distance=None):
        data = {"T": GAIT_ENGINE_CMD_TYPE, "mode": int(mode), "speed": float(speed)}
        if heading is not None:
            data["heading"] = float(heading)
        if height is not None:
            data["height"] = float(height)
        if stride is not None:
            data["stride"] = float(stride)
        if distance is not None:
            data["distance"] = float(distance)
        self.send_command(data)

    def gimbal_ctrl(self, input_x, input_y, input_speed, input_acceleration):
        self.send_command(
            {"T": 133, "X": input_x, "Y": input_y,
             "SPD": input_speed, "ACC": input_acceleration}
        )

    def base_oled(self, input_line, input_text):
        self.send_command(
            {"T": 202, "line": input_line + 1, "text": input_text, "update": 1}
        )

    def rgb_light(self, id, r, g, b):
        self.send_command({"T": 201, "set": [id, r, g, b]})

    def breath_light(self, _input_time):
        pass  # LED patterns are driven from the UI over the same T-codes

    def feedback_data(self):
        return self.base_data

    def gimbal_dev_close(self):
        pass

    # -- worker (same queue/thread semantics as BaseController) --

    def _process_commands(self):
        while True:
            data = self.command_queue.get()
            self._process_one(data)

    def _notify_motion(self, data):
        if self.motion_hook is None:
            return
        try:
            from base_ctrl import is_motion_command

            if is_motion_command(data):
                self.motion_hook(time.time())
        except Exception:
            pass

    def _notify_feedback(self, data):
        if self.feedback_hook is None:
            return
        try:
            if isinstance(data, dict) and "T" in data:
                self.feedback_hook(data)
        except Exception:
            pass

    def _process_one(self, data):
        """POST one command; motion hook still fires when the link is down
        so the heartbeat/failsafe semantics match the UART path."""
        import requests

        self._notify_motion(data)
        try:
            r = requests.post(
                f"{self.base_url}/api/cmd",
                data=json.dumps(data).encode("utf-8"),
                headers={"Content-Type": "application/json"},
                timeout=self.timeout,
            )
            r.raise_for_status()
            self.connected = True
            try:
                feedback = r.json()
            except Exception:
                feedback = None
            if isinstance(feedback, dict):
                self.base_data = feedback
                self._notify_feedback(feedback)
        except Exception:
            self.connected = False
