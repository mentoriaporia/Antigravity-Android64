package com.agy.core;

import com.agy.runtime.RuntimeConfig;

/** Cross-component state shared by the service, the bridge and the UI. */
public final class CoreRuntimeState {

    private CoreRuntimeState() {
    }

    /** Published once the core answers on its loopback port. */
    public static volatile String serverUrl = null;
    public static volatile int httpsPort = RuntimeConfig.DEFAULT_HTTPS_PORT;
    public static volatile String csrfToken = null;

    /** Fail-closed startup error, surfaced to the UI instead of a hung splash. */
    public static volatile String lastError = null;
    /** True while an unexpected exit is being auto-restarted (transient, not fatal). */
    public static volatile boolean restarting = false;
    /** Bumped on every successful ready; the UI reloads the app when it changes. */
    public static volatile int readyGeneration = 0;

    /** True while CoreInstaller is unpacking or verifying runtime/web assets. */
    public static volatile boolean installing = false;
    /** Service & activity lifecycle state for smart WakeLock and idle shutdown. */
    public static volatile boolean serviceRunning = false;
    public static volatile boolean intentionalStop = false;
    public static volatile boolean uiInForeground = false;
    public static volatile boolean wakeLockHeld = false;
    public static volatile long lastAgentActivityMs = 0L;
    /** True only when the native vendor language_server binary is actively running. */
    public static volatile boolean nativeBinaryRunning = false;
}
