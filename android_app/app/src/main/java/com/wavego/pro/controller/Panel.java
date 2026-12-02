package com.wavego.pro.controller;

/** Lifecycle hook the activity calls when a tab becomes visible / hidden. */
public interface Panel {

    void onShown();

    void onHide();
}
