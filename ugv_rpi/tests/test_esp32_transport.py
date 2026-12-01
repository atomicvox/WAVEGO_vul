"""Transport selection tests: GPIO UART primary, WiFi HTTP fallback.

Covers the pure decision function, the metadata probe, and the
WifiBaseController command path (success, link-down semantics, hooks)
with a faked HTTP layer — no network in the suite.
"""

import json
import os
import sys
import time
import types

# Make ugv_rpi/ importable regardless of pytest invocation cwd (same
# pattern as test_cv_camera.py).
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from transport import (
    DEFAULT_ESP32_WIFI_URL,
    WifiBaseController,
    probe_wifi,
    select_transport,
)


# ── decision ──────────────────────────────────────────────────────────


def test_uart_wins_when_available():
    assert select_transport(uart_ok=True, wifi_ok=True) == "uart"
    assert select_transport(uart_ok=True, wifi_ok=False) == "uart"


def test_wifi_falls_back_when_uart_absent():
    assert select_transport(uart_ok=False, wifi_ok=True) == "wifi"


def test_none_when_both_down():
    assert select_transport(uart_ok=False, wifi_ok=False) == "none"


# ── probe ─────────────────────────────────────────────────────────────


def _fake_requests(monkeypatch, get=None, post=None):
    mod = types.ModuleType("requests")
    if get:
        mod.get = get
    if post:
        mod.post = post
    monkeypatch.setitem(sys.modules, "requests", mod)
    return mod


def test_probe_wifi_true_on_200(monkeypatch):
    resp = types.SimpleNamespace(status_code=200)
    _fake_requests(monkeypatch, get=lambda url, timeout=1.5: resp)
    assert probe_wifi(DEFAULT_ESP32_WIFI_URL) is True


def test_probe_wifi_false_on_error(monkeypatch):
    def boom(url, timeout=1.5):
        raise ConnectionError("no route to host")

    _fake_requests(monkeypatch, get=boom)
    assert probe_wifi("http://192.168.4.1") is False


def test_probe_wifi_strips_trailing_slash(monkeypatch):
    seen = {}

    def get(url, timeout=1.5):
        seen["url"] = url
        return types.SimpleNamespace(status_code=200)

    _fake_requests(monkeypatch, get=get)
    probe_wifi("http://192.168.4.1/")
    assert seen["url"] == "http://192.168.4.1/api/status"


# ── command path ─────────────────────────────────────────────────────


def _post_ok_factory(captured):
    def post(url, data=None, headers=None, timeout=None):
        captured.append((url, json.loads(data), headers, timeout))
        return types.SimpleNamespace(
            status_code=200,
            raise_for_status=lambda: None,
            json=lambda: {"T": -117, "done": True},
        )

    return post


def test_send_command_posts_same_json_and_returns_feedback(monkeypatch):
    captured = []
    _fake_requests(monkeypatch, post=_post_ok_factory(captured))

    base = WifiBaseController("http://192.168.4.1", timeout=2.0)
    feedbacks = []
    base.feedback_hook = feedbacks.append
    base.send_command({"T": 117, "mode": 0, "speed": 0.5})

    deadline = time.time() + 3
    while not captured and time.time() < deadline:
        time.sleep(0.01)

    assert captured, "command never posted"
    url, body, headers, timeout = captured[0]
    assert url == "http://192.168.4.1/api/cmd"
    assert body == {"T": 117, "mode": 0, "speed": 0.5}
    assert headers["Content-Type"] == "application/json"
    assert timeout == 2.0

    deadline = time.time() + 3
    while not feedbacks and time.time() < deadline:
        time.sleep(0.01)
    assert feedbacks and feedbacks[0]["T"] == -117
    assert base.connected is True


def test_link_down_keeps_motion_heartbeat(monkeypatch):
    """Same failsafe semantics as the UART path: a dead link must not stop
    the motion hook from recording heartbeats (the watchdog reads them)."""
    def boom(url, data=None, headers=None, timeout=None):
        raise ConnectionError("wifi down")

    _fake_requests(monkeypatch, post=boom)

    base = WifiBaseController("http://192.168.4.1")
    beats = []
    base.motion_hook = beats.append
    base.send_command({"T": 1, "L": 10, "R": 10})  # motion command

    deadline = time.time() + 3
    while not beats and time.time() < deadline:
        time.sleep(0.01)

    assert beats, "motion hook must fire even when the link is down"
    assert base.connected is False


def test_gait_engine_ctrl_builds_t117(monkeypatch):
    captured = []
    _fake_requests(monkeypatch, post=_post_ok_factory(captured))

    base = WifiBaseController("http://192.168.4.1")
    base.gait_engine_ctrl(1, 0.6, heading=45.0, distance=2.0)

    deadline = time.time() + 3
    while not captured and time.time() < deadline:
        time.sleep(0.01)

    body = captured[0][1]
    assert body["T"] == 117
    assert body["mode"] == 1
    assert body["speed"] == 0.6
    assert body["heading"] == 45.0
    assert body["distance"] == 2.0
