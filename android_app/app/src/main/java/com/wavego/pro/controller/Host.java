package com.wavego.pro.controller;

import android.app.Activity;

import org.json.JSONObject;

/** What every panel needs from the hosting activity. */
public interface Host {

    /** Sync window used by {@link #send(JSONObject)} for non-motion commands. */
    int DEFAULT_SYNC_MS = 500;

    RobotClient client();

    Prefs prefs();

    /**
     * Send one firmware command with {@link #DEFAULT_SYNC_MS}, logging the
     * request and any reply to the console panel.
     */
    default void send(JSONObject cmd) {
        send(cmd, DEFAULT_SYNC_MS);
    }

    /**
     * Send one firmware command to {@code POST /api/cmd} with the default
     * sync window, logging the request and any reply to the console panel.
     *
     * @param syncMs how long to wait for a {@code -T} echo from the firmware
     *               (0 = fire and forget, which is what motion needs).
     */
    void send(JSONObject cmd, int syncMs);

    /** Log a line to the console panel. */
    void log(String message);

    /** Short user-visible message (toast). */
    void toast(String message);

    /** Re-evaluate the header chip after a connect/test attempt. */
    void refreshHeader(boolean online);

    /** Persist the connection and point the client at the new base URL. */
    void saveConnection(String host, String port);

    Activity activity();
}
