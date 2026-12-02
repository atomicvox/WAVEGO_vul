package com.wavego.pro.controller;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Telemetry panel: polls {@code GET /api/telemetry} while visible for battery,
 * joint positions, gait-engine state, host stats and the host error ring.
 */
public final class TelemetryPanel implements Panel {

    private static final long POLL_MS = 1500;
    /** Pack is 2S Li-ion: 6.0 V empty, 8.4 V full. */
    private static final double V_MIN = 6.0;
    private static final double V_MAX = 8.4;

    private final Host host;
    private final View root;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextView battery;
    private ProgressBar batteryBar;
    private TextView rpi;
    private TextView esp32;
    private TextView gait;
    private TextView joints;
    private TextView errors;

    private boolean polling;
    private boolean dirty = true;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!polling) return;
            if (dirty) {
                dirty = false;
                host.client().get("/api/telemetry", (body, err) -> {
                    if (body != null) render(body);
                });
            }
            handler.postDelayed(this, POLL_MS);
        }
    };

    public TelemetryPanel(Activity a, View root, Host host) {
        this.host = host;
        this.root = root;
        battery = root.findViewById(R.id.telBattery);
        batteryBar = root.findViewById(R.id.telBatteryBar);
        rpi = root.findViewById(R.id.telRpi);
        esp32 = root.findViewById(R.id.telEsp32);
        gait = root.findViewById(R.id.telGait);
        joints = root.findViewById(R.id.telJoints);
        errors = root.findViewById(R.id.telErrors);
    }

    public void onShown() {
        polling = true;
        dirty = true;
        handler.post(tick);
    }

    public void onHide() {
        polling = false;
        handler.removeCallbacks(tick);
    }

    private void render(String body) {
        try {
            JSONObject o = new JSONObject(body);

            double v = o.optDouble("battery", Double.NaN);
            if (!Double.isNaN(v) && v > 0) {
                battery.setText(String.format(java.util.Locale.US, "%.2f V", v));
                int pct = (int) Math.round(100 * (v - V_MIN) / (V_MAX - V_MIN));
                batteryBar.setProgress(Math.max(0, Math.min(100, pct)));
            } else {
                battery.setText("-- V");
                batteryBar.setProgress(0);
            }

            JSONObject r = o.optJSONObject("rpi");
            if (r != null) {
                rpi.setText("cpu      " + fmt(r, "cpu_load") + " %\n"
                        + "temp     " + fmt(r, "cpu_temp") + " \u00B0C\n"
                        + "ram      " + fmt(r, "ram_usage") + " %\n"
                        + "wifi     " + r.opt("wifi_rssi") + " dBm\n"
                        + "video    " + o.opt("video_fps") + " fps");
            }

            JSONObject e = o.optJSONObject("esp32_last");
            esp32.setText(e == null ? "no feedback yet" : pretty(e));

            JSONObject g = o.optJSONObject("gait_engine");
            if (g == null) {
                gait.setText("--");
            } else {
                StringBuilder sb = new StringBuilder();
                sb.append("last cmd  ").append(pretty(g.opt("last_cmd"))).append('\n');
                Object done = g.opt("last_done");
                sb.append("completed ").append(done == null || done == JSONObject.NULL
                        ? "not yet" : pretty(done));
                Object age = g.opt("age_s");
                sb.append("\nage       ").append(age == null ? "--" : age + " s");
                gait.setText(sb.toString());
            }

            JSONObject j = o.optJSONObject("joints");
            JSONArray fb = j == null ? null : j.optJSONArray("fb");
            if (fb == null || fb.length() == 0) {
                joints.setText("no joint data (T:106 poll running on the Pi)");
            } else {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < fb.length(); i++) {
                    sb.append(String.format(java.util.Locale.US, "%2d", i))
                            .append('=').append(fb.opt(i));
                    sb.append((i % 4 == 3) ? '\n' : "   ");
                }
                joints.setText(sb.toString().trim());
            }

            JSONArray errs = o.optJSONArray("errors");
            if (errs == null || errs.length() == 0) {
                errors.setText("none");
                errors.setTextColor(0xFF8FA3B5);
            } else {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < Math.min(5, errs.length()); i++) {
                    JSONObject er = errs.optJSONObject(i);
                    if (er == null) continue;
                    sb.append('[').append(er.optString("source")).append("] ")
                            .append(er.optString("msg")).append('\n');
                }
                errors.setText(sb.toString().trim());
                errors.setTextColor(0xFFFFC145);
            }
        } catch (Exception ex) {
            errors.setText("parse error: " + ex.getMessage());
        }
    }

    private static String fmt(JSONObject o, String key) {
        Object v = o.opt(key);
        return v == null || v == JSONObject.NULL ? "--" : String.valueOf(v);
    }

    private static String pretty(Object o) {
        if (o == null || o == JSONObject.NULL) return "--";
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            StringBuilder sb = new StringBuilder("{");
            java.util.Iterator<String> it = j.keys();
            boolean first = true;
            while (it.hasNext()) {
                String k = it.next();
                if (!first) sb.append(", ");
                first = false;
                sb.append(k).append('=').append(j.opt(k));
            }
            return sb.append('}').toString();
        }
        return String.valueOf(o);
    }
}
