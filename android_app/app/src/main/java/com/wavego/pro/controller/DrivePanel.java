package com.wavego.pro.controller;

import android.app.Activity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * Drive panel: d-pad, stand height, parametric gait engine (T:117) and the
 * T:112 action functions.
 *
 * <p>The d-pad is press-and-hold: ACTION_DOWN sends the vector, ACTION_UP /
 * ACTION_CANCEL sends {@code {"T":111,"FB":0,"LR":0}}, which the firmware
 * documents as the universal stop.
 */
public final class DrivePanel implements Panel {

    private final Host host;
    private final View root;

    private TextView heightValue;
    private SeekBar seekHeight;
    private Spinner gaitMode;
    private SeekBar seekSpeed;
    private TextView speedValue;
    private SeekBar seekHeading;
    private TextView headingValue;
    private EditText inputDistance;

    public DrivePanel(Activity a, View root, Host host) {
        this.host = host;
        this.root = root;
        bindDpad(a);
        bindHeight(a);
        bindGait(a);
        bindFunctions(a);
    }

    public void onShown() {
    }

    public void onHide() {
    }

    // ---------------------------------------------------------------- d-pad

    private void bindDpad(Activity a) {
        hold(R.id.dpadUP, 1, 0);
        hold(R.id.dpadDOWN, -1, 0);
        hold(R.id.dpadLEFT, 0, -1);
        hold(R.id.dpadRIGHT, 0, 1);
        hold(R.id.dpadUL, 1, -1);
        hold(R.id.dpadUR, 1, 1);
        hold(R.id.dpadDL, -1, -1);
        hold(R.id.dpadDR, -1, 1);

        View stop = a.findViewById(R.id.dpadSTOP);
        stop.setOnClickListener(v -> drive(0, 0));

        a.findViewById(R.id.btnStand).setOnClickListener(v ->
                host.send(Json.obj("T", 110), 0));
    }

    /** Press to drive, release to stop. */
    private void hold(int id, int fb, int lr) {
        View v = root.findViewById(id);
        v.setOnTouchListener((view, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.setPressed(true);
                    drive(fb, lr);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.setPressed(false);
                    drive(0, 0);
                    return true;
                default:
                    return true;
            }
        });
    }

    private void drive(int fb, int lr) {
        // sync 0: the HTTP response must never gate the next d-pad event.
        host.send(Json.obj("T", 111, "FB", fb, "LR", lr), 0);
    }

    // -------------------------------------------------------------- height

    private void bindHeight(Activity a) {
        heightValue = a.findViewById(R.id.heightValue);
        seekHeight = a.findViewById(R.id.seekHeight);
        seekHeight.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                heightValue.setText((75 + progress) + " mm");
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                host.send(Json.obj("T", 114, "h", 75 + sb.getProgress()), 0);
            }
        });
        heightValue.setText((75 + seekHeight.getProgress()) + " mm");
    }

    // ----------------------------------------------------------- gait card

    private void bindGait(Activity a) {
        gaitMode = a.findViewById(R.id.gaitMode);
        gaitMode.setSelection(1);   // WALK is the firmware's verified anchor

        seekSpeed = a.findViewById(R.id.seekSpeed);
        speedValue = a.findViewById(R.id.speedValue);
        seekSpeed.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                speedValue.setText(String.format(java.util.Locale.US, "%.2f", progress / 100f));
            }
        });

        seekHeading = a.findViewById(R.id.seekHeading);
        headingValue = a.findViewById(R.id.headingValue);
        seekHeading.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                headingValue.setText((progress - 180) + "\u00B0");
            }
        });

        inputDistance = a.findViewById(R.id.inputDistance);

        a.findViewById(R.id.btnEngineStart).setOnClickListener(v -> {
            int mode = gaitMode.getSelectedItemPosition();          // 0 crawl,1 walk,2 run
            float speed = seekSpeed.getProgress() / 100f;
            int heading = seekHeading.getProgress() - 180;
            int distance = parseInt(inputDistance.getText().toString(), 0);
            host.send(Json.obj("T", 117,
                    "mode", mode,
                    "speed", (double) speed,
                    "heading", heading,
                    "height", 95,
                    "stride", 0,
                    "distance", distance), 0);
        });

        a.findViewById(R.id.btnEngineStop).setOnClickListener(v -> drive(0, 0));
    }

    // ----------------------------------------------------------- functions

    private void bindFunctions(Activity a) {
        fn(a, R.id.fnStayLow, 1);
        fn(a, R.id.fnHandshake, 2);
        fn(a, R.id.fnJump, 3);
        fn(a, R.id.fnSteadyOn, 4);
        fn(a, R.id.fnSteadyOff, 5);
    }

    private void fn(Activity a, int id, int func) {
        a.findViewById(id).setOnClickListener(v ->
                host.send(Json.obj("T", 112, "func", func), 0));
    }

    static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    /** SeekBar listener with the two callbacks most panels do not need. */
    static class SimpleSeek implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
        }

        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }
}
