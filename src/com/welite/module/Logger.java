package com.welite.module;

import android.util.Log;

import de.robv.android.xposed.XposedBridge;

final class Logger {
    private static final String TAG = "WeLite";

    private Logger() {}

    static void i(String msg) {
        String line = "[" + TAG + "] " + msg;
        Log.i(TAG, msg);
        try {
            XposedBridge.log(line);
        } catch (Throwable ignored) {}
    }

    static void w(String msg) {
        String line = "[" + TAG + "][W] " + msg;
        Log.w(TAG, msg);
        try {
            XposedBridge.log(line);
        } catch (Throwable ignored) {}
    }

    static void e(String msg, Throwable t) {
        Log.e(TAG, msg, t);
        try {
            XposedBridge.log("[" + TAG + "][E] " + msg);
            if (t != null) {
                XposedBridge.log(t);
            }
        } catch (Throwable ignored) {}
    }
}
