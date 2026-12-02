package com.wavego.pro.controller;

import android.app.Activity;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * Single-activity host: a header chip that shows connectivity, five panels
 * switched by the bottom tab bar, and the {@link Host} plumbing every panel
 * uses to reach the Raspberry Pi.
 *
 * <p>There is deliberately no Fragment/AndroidX usage — panels are plain
 * objects over inflated layouts, which keeps the APK dependency-free.
 */
public class MainActivity extends Activity implements Host {

    private static final int ON = 0xFF00E5A0;
    private static final int OFF = 0xFFFF5A5F;
    private static final int IDLE = 0xFF8FA3B5;

    private Prefs prefs;
    private RobotClient client;
    private LogAdapter logAdapter;

    private TextView headerHost;
    private View headerDot;

    private Panel[] panels;
    private View[] panelViews;
    private Button[] tabs;
    private int current = -1;
    private boolean visible = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = new Prefs(this);
        client = new RobotClient();
        client.setBaseUrl(prefs.baseUrl());
        logAdapter = new LogAdapter(this);

        headerHost = findViewById(R.id.headerHost);
        headerDot = findViewById(R.id.headerStatusDot);

        FrameLayout container = findViewById(R.id.panelContainer);
        LayoutInflater inf = LayoutInflater.from(this);
        View vDrive = inf.inflate(R.layout.panel_drive, container, false);
        View vCamera = inf.inflate(R.layout.panel_camera, container, false);
        View vTele = inf.inflate(R.layout.panel_telemetry, container, false);
        View vSettings = inf.inflate(R.layout.panel_settings, container, false);
        View vConsole = inf.inflate(R.layout.panel_console, container, false);

        panels = new Panel[]{
                new DrivePanel(this, vDrive, this),
                new CameraPanel(this, vCamera, this),
                new TelemetryPanel(this, vTele, this),
                new SettingsPanel(this, vSettings, this),
                new ConsolePanel(this, vConsole, this, logAdapter)
        };
        panelViews = new View[]{vDrive, vCamera, vTele, vSettings, vConsole};
        for (View v : panelViews) {
            v.setVisibility(View.GONE);
            container.addView(v);
        }

        tabs = new Button[]{
                findViewById(R.id.tabDrive),
                findViewById(R.id.tabCamera),
                findViewById(R.id.tabTelemetry),
                findViewById(R.id.tabSettings),
                findViewById(R.id.tabConsole)
        };
        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            tabs[i].setOnClickListener(v -> select(idx));
        }

        findViewById(R.id.headerRefresh).setOnClickListener(v -> probe());

        select(0);
        refreshHeader(false);
        probe();
    }

    // ------------------------------------------------------------- tabs

    private void select(int index) {
        if (index == current) return;
        if (current >= 0) {
            panels[current].onHide();
            panelViews[current].setVisibility(View.GONE);
            tabs[current].setSelected(false);
            tabs[current].setTextColor(IDLE);
        }
        current = index;
        panelViews[index].setVisibility(View.VISIBLE);
        tabs[index].setSelected(true);
        tabs[index].setTextColor(ON);
        if (visible) {
            panels[index].onShown();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!visible) {
            visible = true;
            if (current >= 0) panels[current].onShown();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (visible) {
            visible = false;
            if (current >= 0) panels[current].onHide();
        }
    }

    // ------------------------------------------------------------ header

    private void probe() {
        headerDot.setBackgroundColor(0xFFFFC145);
        headerHost.setText(prefs.baseUrl() + " \u00B7 connecting\u2026");
        client.get("/api/status", (body, err) -> {
            if (err != null) {
                refreshHeader(false);
                log("\u2717 /api/status " + CameraPanel.shortErr(err));
                return;
            }
            try {
                JSONObject o = new JSONObject(body);
                String name = o.optString("robot_name", "robot");
                headerDot.setBackgroundColor(ON);
                headerHost.setText(name + " \u00B7 " + prefs.baseUrl() + " \u00B7 online");
                log("\u2190 /api/status " + body);
            } catch (Exception e) {
                refreshHeader(false);
                log("\u2717 /api/status: " + e.getMessage());
            }
        });
    }

    @Override
    public void refreshHeader(boolean online) {
        headerDot.setBackgroundColor(online ? ON : OFF);
        headerHost.setText(prefs.baseUrl() + (online ? " \u00B7 online" : " \u00B7 offline"));
    }

    // -------------------------------------------------------------- Host

    @Override
    public RobotClient client() {
        return client;
    }

    @Override
    public Prefs prefs() {
        return prefs;
    }

    @Override
    public void send(JSONObject cmd, int syncMs) {
        final String req = cmd.toString();
        log("\u2192 " + req);
        String path = "/api/cmd" + (syncMs > 0 ? "?sync_ms=" + syncMs : "");
        client.postJson(path, req, (body, err) -> {
            if (err != null) {
                String m = CameraPanel.shortErr(err);
                log("\u2717 " + m);
                toast(m);
                return;
            }
            if (body == null || body.isEmpty()) return;
            // {"success":true,...,"response":null} is the normal no-reply case
            // and would drown the log; only surface real feedback or errors.
            if (body.contains("\"error\"") || body.contains("\"response\":{")) {
                log("\u2190 " + body);
            }
        });
    }

    @Override
    public void log(String message) {
        runOnUiThread(() -> logAdapter.add(message));
    }

    @Override
    public void toast(String message) {
        runOnUiThread(() -> Toast.makeText(MainActivity.this, message,
                Toast.LENGTH_SHORT).show());
    }

    @Override
    public Activity activity() {
        return this;
    }

    /** Save the connection and point the client at the new base URL. */
    @Override
    public void saveConnection(String host, String port) {
        prefs.saveConnection(host, port);
        client.setBaseUrl(prefs.baseUrl());
    }
}
