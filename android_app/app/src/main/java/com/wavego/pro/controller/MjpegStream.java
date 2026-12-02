package com.wavego.pro.controller;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Reads a multipart/x-mixed-replace JPEG stream (Flask's {@code /video_feed}
 * or the ESP32-CAM's {@code :81/stream}) on a background thread.
 *
 * <p>Instead of parsing MIME boundaries, the reader scans for the JPEG SOI
 * (FF D8) / EOI (FF D9) markers. That works for every boundary style the two
 * servers emit and survives partial reads, so a frame is never stitched
 * together from two different ones.
 *
 * <p>Thread ownership is tracked by identity rather than a shared boolean:
 * {@code stop()} followed straight after by {@code start()} used to let the
 * outgoing thread's {@code finally} clear the incoming thread's running flag
 * and kill the new stream. Every listener call and loop condition therefore
 * checks {@code worker == self}.
 */
public final class MjpegStream {

    public interface Listener {
        void onFrame(Bitmap frame);

        void onError(String message);

        void onStopped();
    }

    private static final int MAX_FRAME = 4 * 1024 * 1024;

    private volatile Thread worker;

    public synchronized void start(String streamUrl, Listener listener) {
        stop();
        Thread t = new Thread(() -> run(Thread.currentThread(), streamUrl, listener), "mjpeg");
        worker = t;
        t.setDaemon(true);
        t.start();
    }

    public synchronized void stop() {
        Thread t = worker;
        worker = null;
        if (t != null) t.interrupt();
    }

    public boolean isRunning() {
        return worker != null;
    }

    private void run(Thread self, String streamUrl, Listener listener) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(streamUrl).openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(10000);      // frames should keep arriving
            conn.setUseCaches(false);
            conn.setRequestProperty("Connection", "close");
            try (InputStream in = conn.getInputStream()) {
                byte[] chunk = new byte[8192];
                ByteArrayOutputStream frame = new ByteArrayOutputStream(64 * 1024);
                boolean inFrame = false;
                boolean prevFF = false;
                int n;
                while (worker == self && (n = in.read(chunk)) > 0) {
                    for (int i = 0; i < n && worker == self; i++) {
                        int b = chunk[i] & 0xFF;
                        if (!inFrame) {
                            if (prevFF && b == 0xD8) {
                                frame.reset();
                                frame.write(0xFF);
                                frame.write(0xD8);
                                inFrame = true;
                            }
                        } else {
                            frame.write(b);
                            if (prevFF && b == 0xD9) {
                                byte[] data = frame.toByteArray();
                                inFrame = false;
                                frame.reset();
                                BitmapFactory.Options o = new BitmapFactory.Options();
                                o.inPreferredConfig = Bitmap.Config.RGB_565;
                                Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                                if (bmp != null && worker == self) {
                                    listener.onFrame(bmp);
                                }
                            } else if (frame.size() > MAX_FRAME) {
                                // Not a JPEG after all (or a corrupt marker): resync.
                                inFrame = false;
                                frame.reset();
                            }
                        }
                        prevFF = (b == 0xFF);
                    }
                }
            } finally {
                conn.disconnect();
            }
            if (worker == self) listener.onError("Stream ended");
        } catch (Exception e) {
            if (worker == self) {
                listener.onError(e.getMessage() == null ? e.toString() : e.getMessage());
            }
        } finally {
            if (worker == self) {
                worker = null;
                listener.onStopped();
            }
        }
    }
}
