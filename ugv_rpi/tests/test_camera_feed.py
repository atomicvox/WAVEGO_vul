"""ESP32-CAM stream-source tests (pure module, no network/hardware).

Priority contract: settings override > fresh announced/probed ESP32-CAM
> Raspberry Pi camera; announce and T:901 feedback both feed the state.
"""

import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from camera_feed import (
    CAMERA_STATE,
    camera_source,
    handle_cam_announce,
    handle_robot_feedback,
    resolve_via_controller,
)


def _reset(**kw):
    CAMERA_STATE.clear()
    CAMERA_STATE.update(
        {"present": False, "ip": "", "updated": 0.0, "probed": False, **kw}
    )


# ── announcements ─────────────────────────────────────────────────────


def test_hello_announce_populates_state():
    _reset()
    assert handle_cam_announce({"cam": "hello", "ip": "192.168.4.77"}, now=1000.0) is True
    assert CAMERA_STATE["present"] is True
    assert CAMERA_STATE["ip"] == "192.168.4.77"
    assert CAMERA_STATE["updated"] == 1000.0


def test_non_camera_dict_passes_through():
    _reset()
    assert handle_cam_announce({"T": -117, "done": True}) is False
    assert handle_cam_announce("not a dict") is False


def test_bye_marks_absent():
    _reset(present=True, ip="192.168.4.77", updated=1000.0)
    handle_cam_announce({"cam": "bye"}, now=1100.0)
    assert CAMERA_STATE["present"] is False


# ── T:901 feedback ────────────────────────────────────────────────────


def test_t901_positive_feedback():
    _reset()
    assert handle_robot_feedback({"T": 901, "present": True, "ip": "192.168.4.9"}, now=500.0)
    assert CAMERA_STATE["present"] is True
    assert CAMERA_STATE["ip"] == "192.168.4.9"
    assert CAMERA_STATE["probed"] is True


def test_t901_negative_feedback_marks_absent_but_probed():
    _reset()
    handle_robot_feedback({"T": 901, "present": False, "ip": ""}, now=500.0)
    assert CAMERA_STATE["present"] is False
    assert CAMERA_STATE["probed"] is True  # absence is remembered


def test_other_t_codes_ignored():
    _reset()
    assert handle_robot_feedback({"T": -117, "done": True}) is False


# ── source resolution priority ────────────────────────────────────────


def test_settings_override_wins():
    _reset()
    cfg = {"camera": {"espcam_url": "http://10.0.0.5:81/stream"}}
    src = camera_source(cfg, CAMERA_STATE, now=100.0)
    assert src == {
        "mode": "espcam",
        "present": True,
        "stream_url": "http://10.0.0.5:81/stream",
    }


def test_fresh_announced_espcam_stream_url():
    _reset(present=True, ip="192.168.4.77", updated=950.0)
    src = camera_source({}, CAMERA_STATE, now=1000.0)
    assert src["mode"] == "espcam"
    assert src["stream_url"] == "http://192.168.4.77:81/stream"


def test_stale_announcement_falls_back_to_pi():
    _reset(present=True, ip="192.168.4.77", updated=0.0)
    src = camera_source({}, CAMERA_STATE, now=10000.0)
    assert src["mode"] == "pi"
    assert src["stream_url"] == ""  # same-origin /video_feed


def test_no_camera_is_pi():
    _reset()
    src = camera_source({}, CAMERA_STATE, now=100.0)
    assert src == {"mode": "pi", "present": True, "stream_url": ""}


# ── active probe via the controller ───────────────────────────────────


class _FakeBase:
    """Duck-typed controller: answers T:901 on the next poll."""

    def __init__(self, answer, fail=False):
        self.base_data = {}
        self._answer = answer
        self._fail = fail
        self.sent = []

    def base_json_ctrl(self, data):
        if self._fail:
            raise RuntimeError("no transport")
        self.sent.append(data)
        self.base_data = self._answer  # the reply lands before next poll


def test_probe_asks_t901_and_reads_answer():
    _reset()
    base = _FakeBase({"T": 901, "present": True, "ip": "192.168.4.21"})
    src = resolve_via_controller(base, {}, wait_s=0.3, now=1000.0, sleep=lambda s: None)
    assert base.sent == [{"T": 901}]
    assert src["mode"] == "espcam"
    assert src["stream_url"] == "http://192.168.4.21:81/stream"


def test_probe_timeout_remembers_absence_for_the_window():
    _reset()
    base = _FakeBase({}, fail=True)  # even sending raises
    src1 = resolve_via_controller(base, {}, wait_s=0.0, now=1000.0, sleep=lambda s: None)
    assert src1["mode"] == "pi"
    assert CAMERA_STATE["probed"] is True

    # Second call inside the freshness window: no probe attempt (fake would
    # send again, and sent must stay empty).
    src2 = resolve_via_controller(base, {}, wait_s=0.0, now=1010.0, sleep=lambda s: None)
    assert src2["mode"] == "pi"
    assert base.sent == []


def test_probe_uses_cache_when_fresh():
    _reset(present=True, ip="192.168.4.33", updated=995.0, probed=True)
    base = _FakeBase({}, fail=True)  # would raise if contacted
    src = resolve_via_controller(base, {}, wait_s=0.3, now=1000.0, sleep=lambda s: None)
    assert base.sent == []
    assert src["stream_url"] == "http://192.168.4.33:81/stream"


def test_settings_key_registered():
    from settings_api import SPEC

    assert "camera.espcam_url" in SPEC
