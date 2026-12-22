package com.welite.module;

import android.util.Log;

final class Logger {
    private static final String TAG = "WeLite";

    private Logger() {}

    static void i(String msg) {
        Log.i(TAG, msg);
        try {
            XposedCompat.logInfo(msg);
        } catch (Throwable ignored) {}
    }

    static void w(String msg) {
        Log.w(TAG, msg);
        try {
            XposedCompat.logWarn(msg);
        } catch (Throwable ignored) {}
    }

    static void e(String msg, Throwable t) {
        Log.e(TAG, msg, t);
        try {
            XposedCompat.logError(msg, t);
        } catch (Throwable ignored) {}
    }
}
