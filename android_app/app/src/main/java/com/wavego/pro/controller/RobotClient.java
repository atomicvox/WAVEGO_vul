package com.wavego.pro.controller;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Minimal HTTP client for the Raspberry Pi control API.
 *
 * <p>Endpoints used (all documented in ugv_rpi/app.py):
 * <ul>
 *   <li>{@code POST /api/cmd}  – raw firmware JSON passthrough, e.g. {"T":111,...}</li>
 *   <li>{@code GET /api/status} – robot name, gait engine, ESP32 + Pi stats</li>
 *   <li>{@code GET /api/telemetry} – battery, joint positions, host error ring</li>
 *   <li>{@code GET /api/camera} – active camera source + stream URL</li>
 *   <li>{@code GET|POST /api/config} – whitelisted settings</li>
 *   <li>{@code GET|POST /api/cv} – detection mode / motion lock</li>
 *   <li>{@code GET /video_feed} – MJPEG (see {@link MjpegStream})</li>
 * </ul>
 *
 * <p>Every callback is delivered on the main thread.
 */
public final class RobotClient {

    public interface Callback {
        /** {@code body} may be non-null even when {@code error} is set (HTTP 4xx with a JSON message). */
        void onResult(String body, Exception error);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int TIMEOUT_MS = 6000;

    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private volatile String baseUrl = "";

    public void setBaseUrl(String url) {
        if (url == null) url = "";
        url = url.trim();
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        baseUrl = url;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public boolean isConfigured() {
        return !baseUrl.isEmpty();
    }

    /** GET {@code path} with no console logging (used by polling loops). */
    public void get(String path, Callback cb) {
        request("GET", path, null, cb);
    }

    /** POST {@code json} to {@code path} (used for /api/cmd, /api/config, /api/cv). */
    public void postJson(String path, String json, Callback cb) {
        request("POST", path, json, cb);
    }

    /** Send one firmware command object to /api/cmd. */
    public void sendCommand(JSONObject cmd, Callback cb) {
        postJson("/api/cmd", cmd.toString(), cb);
    }

    private void request(final String method, final String path,
                         final String body, final Callback cb) {
        io.execute(() -> {
            String out = null;
            Exception err = null;
            try {
                out = execute(method, path, body);
            } catch (Exception e) {
                err = e;
            }
            final String fOut = out;
            final Exception fErr = err;
            MAIN.post(() -> cb.onResult(fOut, fErr));
        });
    }

    private String execute(String method, String path, String body) throws Exception {
        String base = baseUrl;
        if (base.isEmpty()) {
            throw new IllegalStateException("No robot host configured");
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(base + path).openConnection();
        conn.setConnectTimeout(TIMEOUT_MS);
        conn.setReadTimeout(TIMEOUT_MS);
        conn.setRequestMethod(method);
        try {
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] data = body.getBytes(StandardCharsets.UTF_8);
                OutputStream os = conn.getOutputStream();
                os.write(data);
                os.close();
            }
            int code = conn.getResponseCode();
            InputStream is = (code >= 400) ? conn.getErrorStream() : conn.getInputStream();
            String text = readAll(is);
            if (code >= 400) {
                throw new HttpException(code, text);
            }
            return text;
        } finally {
            conn.disconnect();
        }
    }

    private static String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        try (InputStream in = is; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString("UTF-8");
        }
    }

    /** Carries the server's own error body so the UI can show it verbatim. */
    public static final class HttpException extends Exception {
        public final int code;
        public final String body;

        HttpException(int code, String body) {
            super("HTTP " + code);
            this.code = code;
            this.body = body == null ? "" : body;
        }
    }
}
