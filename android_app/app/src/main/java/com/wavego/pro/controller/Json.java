package com.wavego.pro.controller;

import org.json.JSONObject;

/** Tiny helper so call sites stay readable: {@code obj("T", 111, "FB", 0)}. */
public final class Json {

    private Json() {
    }

    public static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i + 1 < kv.length; i += 2) {
                o.put(String.valueOf(kv[i]), kv[i + 1]);
            }
        } catch (Exception ignored) {
            // keys are string literals and values are primitives: cannot fail
        }
        return o;
    }
}
