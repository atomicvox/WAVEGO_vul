package com.wavego.pro.controller;

import android.app.Activity;
import android.graphics.Bitmap;
import android.view.View;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * Camera panel: MJPEG viewer (Pi camera via {@code /video_feed} or the
 * external ESP32-CAM via its announced URL), detection mode (T:/api/cv) and
 * pan/tilt (T:133).
 */
public final class CameraPanel implements Panel {

    private static final String[] CV_MODES = {
            "none", "motion", "face", "objects", "person",
            "color", "hand", "auto", "mp_face", "mp_pose"
    };

    private final Activity a;
    private final Host host;
    private final View root;
    private final MjpegStream stream = new MjpegStream();

    private ImageView image;
    private TextView placeholder;
    private TextView stats;
    private TextView sourceInfo;
    private Spinner cvMode;
    private Switch motionLock;
    private SeekBar seekPan;
    private SeekBar seekTilt;
    private TextView panValue;
    private TextView tiltValue;

    private int frameCount;
    private long windowStart;
    private int fps;

    public CameraPanel(Activity a, View root, Host host) {
        this.a = a;
        this.host = host;
        this.root = root;

        image = root.findViewById(R.id.cameraImage);
        placeholder = root.findViewById(R.id.cameraPlaceholder);
        stats = root.findViewById(R.id.cameraStats);
        sourceInfo = root.findViewById(R.id.cameraSourceInfo);
        cvMode = root.findViewById(R.id.cvMode);
        motionLock = root.findViewById(R.id.motionLock);
        seekPan = root.findViewById(R.id.seekPan);
        seekTilt = root.findViewById(R.id.seekTilt);
        panValue = root.findViewById(R.id.panValue);
        tiltValue = root.findViewById(R.id.tiltValue);

        cvMode.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, labels()));
        cvMode.setSelection(1);   // "motion" is a sensible default

        root.findViewById(R.id.btnStreamStart).setOnClickListener(v -> startStream());
        root.findViewById(R.id.btnStreamStop).setOnClickListener(v -> stopStream());
        root.findViewById(R.id.btnCvApply).setOnClickListener(v -> applyCvMode());
        root.findViewById(R.id.btnPtzCenter).setOnClickListener(v -> {
            seekPan.setProgress(180);
            seekTilt.setProgress(30);
            sendPtz();
        });

        motionLock.setOnCheckedChangeListener((btn, checked) ->
                host.client().postJson("/api/cv", Json.obj("motion_lock", checked).toString(),
                        (body, err) -> {
                            if (err != null) host.toast(shortErr(err));
                        }));

        DrivePanel.SimpleSeek panSeek = new DrivePanel.SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                panValue.setText((progress - 180) + "\u00B0");
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                sendPtz();
            }
        };
        seekPan.setOnSeekBarChangeListener(panSeek);

        seekTilt.setOnSeekBarChangeListener(new DrivePanel.SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                tiltValue.setText((progress - 30) + "\u00B0");
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                sendPtz();
            }
        });

        panValue.setText((seekPan.getProgress() - 180) + "\u00B0");
        tiltValue.setText((seekTilt.getProgress() - 30) + "\u00B0");
    }

    // ------------------------------------------------------------- lifecycle

    public void onShown() {
        refreshCameraSource();
        refreshCvMode();
    }

    public void onHide() {
        stopStream();
    }

    // -------------------------------------------------------------- stream

    private void refreshCameraSource() {
        host.client().get("/api/camera", (body, err) -> {
            if (body == null) {
                sourceInfo.setText(shortErr(err));
                return;
            }
            try {
                JSONObject cam = new JSONObject(body).optJSONObject("camera");
                if (cam == null) {
                    sourceInfo.setText("No camera info");
                    return;
                }
                boolean present = cam.optBoolean("present", false);
                String mode = cam.optString("mode", "?");
                String url = cam.optString("stream_url", "");
                if (!present) {
                    sourceInfo.setText("Camera not available (mode: " + mode + ")");
                } else if (url.isEmpty()) {
                    sourceInfo.setText("Pi camera \u00B7 " + host.client().getBaseUrl() + "/video_feed");
                } else {
                    sourceInfo.setText("ESP32-CAM \u00B7 " + url);
                }
            } catch (Exception e) {
                sourceInfo.setText("Unexpected camera response");
            }
        });
    }

    private void startStream() {
        host.client().get("/api/camera", (body, err) -> {
            if (body == null) {
                host.toast(shortErr(err));
                return;
            }
            String url = null;
            boolean present = false;
            try {
                JSONObject cam = new JSONObject(body).optJSONObject("camera");
                if (cam != null) {
                    present = cam.optBoolean("present", true);
                    String s = cam.optString("stream_url", "");
                    if (s.isEmpty()) {
                        url = host.client().getBaseUrl() + "/video_feed";
                    } else if (s.startsWith("/")) {
                        url = host.client().getBaseUrl() + s;
                    } else {
                        url = s;
                    }
                }
            } catch (Exception ignored) {
            }
            if (!present || url == null) {
                sourceInfo.setText("Camera not available");
                host.toast("Camera not available");
                return;
            }
            frameCount = 0;
            windowStart = System.currentTimeMillis();
            fps = 0;
            placeholder.setText("Connecting to stream\u2026");
            placeholder.setVisibility(View.VISIBLE);
            stream.start(url, listener);
        });
    }

    private void stopStream() {
        stream.stop();
        image.setImageDrawable(null);
        placeholder.setVisibility(View.VISIBLE);
        placeholder.setText(R.string.camera_placeholder);
        stats.setVisibility(View.GONE);
    }

    private final MjpegStream.Listener listener = new MjpegStream.Listener() {
        @Override
        public void onFrame(Bitmap frame) {
            a.runOnUiThread(() -> {
                image.setImageBitmap(frame);
                placeholder.setVisibility(View.GONE);
                stats.setVisibility(View.VISIBLE);

                long now = System.currentTimeMillis();
                frameCount++;
                if (now - windowStart >= 1000) {
                    fps = frameCount;
                    frameCount = 0;
                    windowStart = now;
                }
                stats.setText(fps + " fps \u00B7 " + frame.getWidth() + "\u00D7" + frame.getHeight());
            });
        }

        @Override
        public void onError(String message) {
            a.runOnUiThread(() -> {
                if (stream.isRunning()) {
                    placeholder.setText("Stream error: " + message);
                    placeholder.setVisibility(View.VISIBLE);
                }
            });
        }

        @Override
        public void onStopped() {
            a.runOnUiThread(() -> stats.setVisibility(View.GONE));
        }
    };

    // ------------------------------------------------------------------ CV

    private String[] labels() {
        String[] out = new String[CV_MODES.length];
        for (int i = 0; i < CV_MODES.length; i++) {
            String m = CV_MODES[i];
            out[i] = Character.toUpperCase(m.charAt(0)) + m.substring(1);
        }
        return out;
    }

    private void refreshCvMode() {
        host.client().get("/api/cv", (body, err) -> {
            if (body == null) return;
            try {
                JSONObject o = new JSONObject(body);
                String mode = o.optString("mode", null);
                if (mode != null) {
                    for (int i = 0; i < CV_MODES.length; i++) {
                        if (CV_MODES[i].equals(mode)) {
                            cvMode.setSelection(i);
                            break;
                        }
                    }
                }
                motionLock.setChecked(o.optBoolean("motion_lock", false));
            } catch (Exception ignored) {
            }
        });
    }

    private void applyCvMode() {
        String mode = CV_MODES[cvMode.getSelectedItemPosition()];
        host.client().postJson("/api/cv", Json.obj("mode", mode).toString(), (body, err) -> {
            if (err != null) host.toast(shortErr(err));
            else host.log("\u2190 cv mode = " + mode);
        });
    }

    // ----------------------------------------------------------------- PTZ

    private void sendPtz() {
        int x = seekPan.getProgress() - 180;    // -180..180 (yaw)
        int y = seekTilt.getProgress() - 30;    // -30..30   (pitch)
        host.send(Json.obj("T", 133, "X", x, "Y", y), 0);
    }

    static String shortErr(Exception e) {
        if (e instanceof RobotClient.HttpException) {
            RobotClient.HttpException h = (RobotClient.HttpException) e;
            return "HTTP " + h.code + (h.body.isEmpty() ? "" : " \u00B7 " + h.body);
        }
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }
}
