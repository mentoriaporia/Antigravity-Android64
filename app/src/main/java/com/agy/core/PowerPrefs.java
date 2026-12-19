package com.agy.core;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persists background service & WakeLock power preferences:
 * - keepAwakeAlways (default false): hold PARTIAL_WAKE_LOCK 24/7 even when idle.
 * - stopOnSwipe (default false): stop CoreServerService on onTaskRemoved() if idle.
 * - idleTimeoutMinutes (default 15): auto-stop CoreServerService after N idle minutes
 *   in background with no active agent turns or agy-daemon jobs (0 = never).
 */
public final class PowerPrefs {

    private static final String PREFS_NAME = "agy_power_prefs";
    private static final String KEY_KEEP_AWAKE_ALWAYS = "keep_awake_always";
    private static final String KEY_STOP_ON_SWIPE = "stop_on_swipe";
    private static final String KEY_IDLE_TIMEOUT_MIN = "idle_timeout_minutes";

    public static final int DEFAULT_IDLE_TIMEOUT_MINUTES = 15;

    private PowerPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isKeepAwakeAlways(Context context) {
        if (context == null) return false;
        try {
            return prefs(context).getBoolean(KEY_KEEP_AWAKE_ALWAYS, false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isStopOnSwipe(Context context) {
        if (context == null) return false;
        try {
            return prefs(context).getBoolean(KEY_STOP_ON_SWIPE, false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static int getIdleTimeoutMinutes(Context context) {
        if (context == null) return DEFAULT_IDLE_TIMEOUT_MINUTES;
        try {
            int raw = prefs(context).getInt(KEY_IDLE_TIMEOUT_MIN, DEFAULT_IDLE_TIMEOUT_MINUTES);
            return clampIdleMinutes(raw);
        } catch (Throwable ignored) {
            return DEFAULT_IDLE_TIMEOUT_MINUTES;
        }
    }

    public static int clampIdleMinutes(int minutes) {
        if (minutes <= 0) return 0;
        if (minutes <= 5) return 5;
        if (minutes <= 15) return 15;
        if (minutes <= 30) return 30;
        return 60;
    }

    public static void save(Context context, boolean keepAwakeAlways,
                            boolean stopOnSwipe, int idleTimeoutMinutes) {
        if (context == null) return;
        try {
            prefs(context).edit()
                    .putBoolean(KEY_KEEP_AWAKE_ALWAYS, keepAwakeAlways)
                    .putBoolean(KEY_STOP_ON_SWIPE, stopOnSwipe)
                    .putInt(KEY_IDLE_TIMEOUT_MIN, clampIdleMinutes(idleTimeoutMinutes))
                    .apply();
        } catch (Throwable ignored) {
        }
    }
}
