package com.wavego.pro.controller;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * Settings panel: connection (host/port), the RPi's whitelisted
 * {@code /api/config} settings, and two ESP32 system commands.
 */
public final class SettingsPanel implements Panel {

    /** dotted config key -> EditText id -> value kind expected by SPEC. */
    private static final Object[][] FIELDS = {
            {"video.default_res_w", R.id.setResW, "int"},
            {"video.default_res_h", R.id.setResH, "int"},
            {"video.default_quality", R.id.setQuality, "int"},
            {"args_config.max_speed", R.id.setMaxSpeed, "float"},
            {"args_config.slow_speed", R.id.setSlowSpeed, "float"},
            {"args_config.min_rate", R.id.setMinRate, "float"},
            {"args_config.mid_rate", R.id.setMidRate, "float"},
            {"args_config.max_rate", R.id.setMaxRate, "float"},
            {"base_config.robot_name", R.id.setName, "str"},
            {"camera.espcam_url", R.id.setCamUrl, "str"},
    };

    private final Activity a;
    private final Host host;
    private final View root;

    private EditText setHost;
    private EditText setPort;
    private TextView note;

    public SettingsPanel(Activity a, View root, Host host) {
        this.a = a;
        this.host = host;
        this.root = root;

        setHost = root.findViewById(R.id.setHost);
        setPort = root.findViewById(R.id.setPort);
        note = root.findViewById(R.id.settingsNote);

        setHost.setText(host.prefs().host());
        setPort.setText(host.prefs().port());

        root.findViewById(R.id.btnConnect).setOnClickListener(v -> applyConnection());
        root.findViewById(R.id.btnPresetHotspot).setOnClickListener(v -> {
            setHost.setText(Prefs.DEFAULT_HOST);
            setPort.setText(Prefs.DEFAULT_PORT);
            applyConnection();
        });

        root.findViewById(R.id.btnSettingsLoad).setOnClickListener(v -> load());
        root.findViewById(R.id.btnSettingsSave).setOnClickListener(v -> save());

        root.findViewById(R.id.btnReboot).setOnClickListener(v -> confirm(
                R.string.confirm_reboot_title, R.string.confirm_reboot_msg,
                () -> host.send(Json.obj("T", 600), 0)));

        root.findViewById(R.id.btnClearNvs).setOnClickListener(v -> confirm(
                R.string.confirm_nvs_title, R.string.confirm_nvs_msg,
                () -> host.send(Json.obj("T", 601), 800)));
    }

    public void onShown() {
        load();
    }

    public void onHide() {
    }

    // ------------------------------------------------------------ connection

    private void applyConnection() {
        String h = setHost.getText().toString().trim();
        String p = setPort.getText().toString().trim();
        if (h.isEmpty() || p.isEmpty()) {
            toast("Host and port are required");
            return;
        }
        host.saveConnection(h, p);
        note.setText("Connecting to " + h + ":" + p + "\u2026");
        host.client().get("/api/status", (body, err) -> {
            if (err != null) {
                note.setText("Cannot reach " + h + ":" + p + " \u00B7 "
                        + CameraPanel.shortErr(err));
                host.refreshHeader(false);
            } else {
                note.setText("Connected \u00B7 tap Load to read robot settings");
                host.refreshHeader(true);
            }
        });
    }

    // --------------------------------------------------------------- config

    private void load() {
        host.client().get("/api/config", (body, err) -> {
            if (body == null) {
                note.setText("Load failed \u00B7 " + CameraPanel.shortErr(err));
                return;
            }
            try {
                JSONObject settings = new JSONObject(body).optJSONObject("settings");
                if (settings == null) {
                    note.setText("No settings in response");
                    return;
                }
                int filled = 0;
                for (Object[] f : FIELDS) {
                    EditText et = root.findViewById((Integer) f[1]);
                    Object v = settings.opt((String) f[0]);
                    if (v != null && v != JSONObject.NULL) {
                        et.setText(String.valueOf(v));
                        filled++;
                    }
                }
                note.setText("Loaded " + filled + " settings from the robot");
            } catch (Exception e) {
                note.setText("Parse error \u00B7 " + e.getMessage());
            }
        });
    }

    private void save() {
        JSONObject patch = new JSONObject();
        int sent = 0;
        try {
            for (Object[] f : FIELDS) {
                String key = (String) f[0];
                String kind = (String) f[2];
                EditText et = root.findViewById((Integer) f[1]);
                String raw = et.getText().toString().trim();
                if (raw.isEmpty()) continue;
                if ("int".equals(kind)) {
                    patch.put(key, Integer.parseInt(raw));
                } else if ("float".equals(kind)) {
                    patch.put(key, Double.parseDouble(raw));
                } else {
                    patch.put(key, raw);
                }
                sent++;
            }
        } catch (NumberFormatException e) {
            note.setText("Fix the highlighted numeric field before saving");
            return;
        } catch (Exception e) {
            note.setText("Build patch failed: " + e.getMessage());
            return;
        }

        if (sent == 0) {
            note.setText("Nothing to save \u00B7 tap Load first");
            return;
        }

        host.log("\u2192 POST /api/config " + patch);
        host.client().postJson("/api/config", patch.toString(), (body, err) -> {
            if (body == null) {
                note.setText("Save failed \u00B7 " + CameraPanel.shortErr(err));
                host.log("\u2717 " + CameraPanel.shortErr(err));
                return;
            }
            try {
                JSONObject o = new JSONObject(body);
                if (o.optBoolean("success", false)) {
                    String applied = String.valueOf(o.opt("applied"));
                    note.setText("Saved " + applied + "\n"
                            + o.optString("note", ""));
                    host.log("\u2190 " + body);
                } else {
                    note.setText(o.optString("error", body));
                    host.log("\u2717 " + body);
                }
            } catch (Exception e) {
                note.setText(body);
            }
        });
    }

    // ------------------------------------------------------------- advanced

    private void confirm(int titleRes, int msgRes, Runnable onOk) {
        new AlertDialog.Builder(a)
                .setTitle(titleRes)
                .setMessage(msgRes)
                .setPositiveButton(R.string.btn_ok, (d, w) -> onOk.run())
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void toast(String msg) {
        Toast.makeText(a, msg, Toast.LENGTH_SHORT).show();
    }
}
