package com.wavego.pro.controller;

import android.content.Context;
import android.content.SharedPreferences;

/** Persisted connection settings. */
public final class Prefs {

    private static final String NAME = "wavego";
    // The RPi's documented hotspot fallback (README: AccessPopup / 1234567890
    // brings the UI up at 192.168.50.5:5000 when no known WiFi is available).
    public static final String DEFAULT_HOST = "192.168.50.5";
    public static final String DEFAULT_PORT = "5000";

    private final SharedPreferences sp;

    public Prefs(Context ctx) {
        sp = ctx.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public String host() {
        return sp.getString("host", DEFAULT_HOST);
    }

    public String port() {
        return sp.getString("port", DEFAULT_PORT);
    }

    public void saveConnection(String host, String port) {
        sp.edit().putString("host", host).putString("port", port).apply();
    }

    /** Base URL without a trailing slash, e.g. http://192.168.50.5:5000 */
    public String baseUrl() {
        String h = host().trim();
        if (h.startsWith("http://") || h.startsWith("https://")) {
            // user typed a full URL; keep it, drop any path
            int slash = h.indexOf("://", 3);
            int path = h.indexOf('/', slash < 0 ? 3 : slash + 3);
            return path > 0 ? h.substring(0, path) : h;
        }
        return "http://" + h + ":" + port().trim();
    }
}
