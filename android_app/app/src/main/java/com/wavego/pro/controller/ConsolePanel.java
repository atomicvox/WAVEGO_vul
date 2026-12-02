package com.wavego.pro.controller;

import android.app.Activity;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.LinearLayout;

import org.json.JSONObject;

/** Console panel: raw JSON to {@code /api/cmd} plus the full command log. */
public final class ConsolePanel implements Panel {

    private static final String[][] QUICK = {
            {"Battery", "{\"T\":207}"},
            {"Joints", "{\"T\":106}"},
            {"Camera", "{\"T\":901}"},
            {"Stand", "{\"T\":110}"},
            {"Stop", "{\"T\":111,\"FB\":0,\"LR\":0}"},
            {"WiFi info", "{\"T\":401}"},
    };

    private final Host host;
    private final View root;
    private final LogAdapter adapter;

    private EditText input;

    public ConsolePanel(Activity a, View root, Host host, LogAdapter adapter) {
        this.host = host;
        this.root = root;
        this.adapter = adapter;

        input = root.findViewById(R.id.consoleInput);
        ListView list = root.findViewById(R.id.consoleLog);
        list.setAdapter(adapter);

        root.findViewById(R.id.btnSend).setOnClickListener(v -> send());
        root.findViewById(R.id.btnClearLog).setOnClickListener(v -> adapter.clear());

        LinearLayout chips = root.findViewById(R.id.consoleChips);
        for (String[] q : QUICK) {
            Button b = new Button(a);
            b.setText(q[0]);
            b.setTextColor(0xFFE8EEF4);
            b.setTextSize(12);
            b.setBackgroundResource(R.drawable.bg_button);
            b.setPadding(dp(14), dp(8), dp(14), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, dp(6), 0);
            b.setLayoutParams(lp);
            b.setOnClickListener(v -> input.setText(q[1]));
            chips.addView(b);
        }
    }

    public void onShown() {
        input.requestFocus();
    }

    public void onHide() {
    }

    private void send() {
        String text = input.getText().toString().trim();
        if (TextUtils.isEmpty(text)) {
            host.toast("Enter a JSON command first");
            return;
        }
        JSONObject cmd;
        try {
            cmd = new JSONObject(text);
        } catch (Exception e) {
            host.log("\u2717 invalid JSON: " + e.getMessage());
            return;
        }
        host.send(cmd, 800);
    }

    private int dp(int v) {
        return Math.round(v * root.getResources().getDisplayMetrics().density);
    }
}
