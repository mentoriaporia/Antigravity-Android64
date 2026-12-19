package com.agy.core;

import android.app.Activity;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import com.agy.runtime.RuntimeManager;
import com.agy.shell.ShizukuBridge;
import com.agy.ui.MainActivity;
import com.agy.usb.UsbOtgBridgeServer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;

/**
 * Foreground host for the patched core (language_server). Manages smart
 * on-demand PARTIAL_WAKE_LOCK acquisition (releasing when idle in background),
 * notification Stop action, optional onTaskRemoved shutdown, and configurable
 * background idle shutdown while preserving active agent turns and agy-daemon jobs.
 */
public final class CoreServerService extends Service {

    private static final String TAG = "CoreServer";

    public static final String ACTION_STOP = "com.agy.core.ACTION_STOP";

    private static final long POWER_CHECK_INTERVAL_MS = 30_000L;
    private static final long AGENT_ACTIVITY_LEASE_MS = 90_000L;

    private static volatile CoreServerService runningInstance;
    private static final java.util.concurrent.atomic.AtomicBoolean relaunchInProgress =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private RuntimeManager runtime;
    private WakeLockHolder wakeLock;
    private OpenUrlWatcher openUrlWatcher;
    private CoreProcessSupervisor supervisor;
    private UsbOtgBridgeServer usbOtgBridge;

    private final Handler powerHandler = new Handler(Looper.getMainLooper());
    private long idleSinceMs = 0L;
    private boolean powerLoopActive = false;

    private final Runnable powerTick = new Runnable() {
        @Override
        public void run() {
            if (!powerLoopActive) {
                return;
            }
            evaluatePowerState();
            if (powerLoopActive) {
                powerHandler.postDelayed(this, POWER_CHECK_INTERVAL_MS);
            }
        }
    };

    /**
     * In-process notification from MainActivity / AndroidBridge to re-evaluate
     * WakeLock and idle shutdown immediately without invoking startService().
     */
    public static void notifyPowerStateChanged() {
        CoreServerService inst = runningInstance;
        if (inst != null) {
            inst.schedulePowerCheckNow();
        }
    }

    /** Cleanly stops CoreServerService and closes MainActivity if visible. */
    public static void requestStopAndExit(android.content.Context context) {
        CoreRuntimeState.intentionalStop = true;
        CoreServerService inst = runningInstance;
        if (inst != null) {
            inst.stopCleanly(true);
        } else if (context != null) {
            CoreServiceLauncher.stop(context);
            finishUiActivity();
        }
    }

    /**
     * Cleanly restarts CoreServerService (and language_server) in place and
     * lets MainActivity reload the WebView onto the new engine generation.
     * Used by upstream UI flows that require a relaunch (e.g. Gemini API Key).
     */
    public static void requestRelaunch(android.content.Context context) {
        if (context == null) {
            return;
        }
        if (!relaunchInProgress.compareAndSet(false, true)) {
            Log.i(TAG, "requestRelaunch: already in progress, ignoring duplicate request");
            return;
        }
        final android.content.Context appCtx = context.getApplicationContext();
        final int port = CoreRuntimeState.httpsPort > 0 ? CoreRuntimeState.httpsPort : 45157;
        CoreRuntimeState.serverUrl = null;
        new Handler(Looper.getMainLooper()).post(() -> {
            MainActivity act = MainActivity.activeActivity;
            if (act != null && !act.isFinishing() && !act.isDestroyed()) {
                act.prepareForCoreRestart();
            }
        });
        Thread t = new Thread(() -> {
            try {
                Log.i(TAG, "requestRelaunch: stopping CoreServerService");
                CoreRuntimeState.intentionalStop = true;
                CoreServiceLauncher.stop(appCtx);
                long deadline = System.currentTimeMillis() + 5000L;
                while (System.currentTimeMillis() < deadline) {
                    if (!CoreRuntimeState.serviceRunning && !CoreReadyProbe.isPortOpen(port, 150)) {
                        break;
                    }
                    try {
                        Thread.sleep(150L);
                    } catch (InterruptedException ignored) {
                        break;
                    }
                }
                try {
                    Thread.sleep(250L);
                } catch (InterruptedException ignored) {
                }
                Log.i(TAG, "requestRelaunch: starting CoreServerService");
                CoreRuntimeState.intentionalStop = false;
                CoreServiceLauncher.start(appCtx);
            } catch (Throwable ex) {
                Log.e(TAG, "requestRelaunch failed", ex);
                CoreRuntimeState.lastError = "Failed to relaunch core: "
                        + (ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
            } finally {
                relaunchInProgress.set(false);
            }
        }, "AgyCoreRelaunch");
        t.setDaemon(true);
        t.start();
    }

    private void schedulePowerCheckNow() {
        powerHandler.post(this::evaluatePowerState);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        runningInstance = this;
        CoreRuntimeState.serviceRunning = true;
        CoreRuntimeState.intentionalStop = false;

        runtime = new RuntimeManager(this);
        Log.i(TAG, "state paths: HOME=" + getFilesDir().getAbsolutePath()
                + " appData=" + runtime.getAppDataDir().getAbsolutePath()
                + " projects=" + runtime.getProjectsDir().getAbsolutePath()
                + " runtime=" + runtime.getRuntimeDir().getAbsolutePath());
        CoreRuntimeState.httpsPort = runtime.getHttpsPort();
        CoreRuntimeState.csrfToken = runtime.getCsrfToken();
        CoreRuntimeState.restarting = false;
        CoreRuntimeState.lastError = null;
        CoreRuntimeState.serverUrl = null;

        ForegroundNotification.start(this);
        wakeLock = new WakeLockHolder();

        openUrlWatcher = new OpenUrlWatcher(this);
        openUrlWatcher.start();

        usbOtgBridge = new UsbOtgBridgeServer(this);
        usbOtgBridge.start();

        supervisor = new CoreProcessSupervisor(this, runtime, openUrlWatcher);
        supervisor.start();

        new ShizukuBridge(this).applyBackgroundSurvivabilityTweaksAsync();

        powerLoopActive = true;
        idleSinceMs = 0L;
        evaluatePowerState();
        powerHandler.postDelayed(powerTick, POWER_CHECK_INTERVAL_MS);
    }

    @Override
    public void onDestroy() {
        powerLoopActive = false;
        powerHandler.removeCallbacksAndMessages(null);
        if (runningInstance == this) {
            runningInstance = null;
        }
        CoreRuntimeState.serviceRunning = false;

        // Intentional stop: the watchdog must not treat the exit as a crash.
        if (supervisor != null) {
            supervisor.stop();
        }
        if (usbOtgBridge != null) {
            usbOtgBridge.stop();
        }
        if (openUrlWatcher != null) {
            openUrlWatcher.stop();
        }
        if (wakeLock != null) {
            wakeLock.release();
        }
        CoreRuntimeState.wakeLockHeld = false;
        CoreRuntimeState.serverUrl = null;
        CoreRuntimeState.lastError = null;
        CoreRuntimeState.restarting = false;
        super.onDestroy();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            Log.i(TAG, "ACTION_STOP received from notification -> stopping CoreServerService");
            CoreRuntimeState.intentionalStop = true;
            stopCleanly(true);
            return START_NOT_STICKY;
        }
        CoreRuntimeState.intentionalStop = false;
        CoreRuntimeState.serviceRunning = true;
        if (!powerLoopActive) {
            powerLoopActive = true;
            idleSinceMs = 0L;
            powerHandler.removeCallbacks(powerTick);
            powerHandler.postDelayed(powerTick, POWER_CHECK_INTERVAL_MS);
        }
        ForegroundNotification.start(this);
        evaluatePowerState();
        return PowerPrefs.isKeepAwakeAlways(this) ? START_STICKY : START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        CoreRuntimeState.uiInForeground = false;
        if (PowerPrefs.isStopOnSwipe(this) && !hasActiveBackgroundWork()) {
            Log.i(TAG, "onTaskRemoved: idle and stopOnSwipe enabled -> stopping CoreServerService");
            CoreRuntimeState.intentionalStop = true;
            stopCleanly(false);
            return;
        }
        evaluatePowerState();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void stopCleanly(boolean closeActivity) {
        powerLoopActive = false;
        CoreRuntimeState.serviceRunning = false;
        powerHandler.removeCallbacksAndMessages(null);
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        stopSelf();
        if (closeActivity) {
            finishUiActivity();
        } else {
            parkUiActivity();
        }
    }

    private static void parkUiActivity() {
        final MainActivity act = MainActivity.activeActivity;
        if (act != null && !act.isFinishing() && !act.isDestroyed()) {
            act.onCoreStoppedCleanly();
        }
    }

    private static void finishUiActivity() {
        final Activity act = MainActivity.activeActivity;
        if (act != null && !act.isFinishing() && !act.isDestroyed()) {
            new Handler(Looper.getMainLooper()).post(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        act.finishAndRemoveTask();
                    } else {
                        act.finish();
                    }
                } catch (Throwable ignored) {
                }
            });
        }
    }

    private void evaluatePowerState() {
        if (!powerLoopActive) {
            return;
        }
        long now = System.currentTimeMillis();
        boolean keepAwakeAlways = PowerPrefs.isKeepAwakeAlways(this);
        boolean inForeground = CoreRuntimeState.uiInForeground;
        boolean activeWork = hasActiveBackgroundWork(now);
        boolean needWakeLock = keepAwakeAlways || inForeground || activeWork;

        if (wakeLock != null) {
            boolean wasHeld = wakeLock.isHeld();
            if (needWakeLock && !wasHeld) {
                wakeLock.acquire(this);
                Log.i(TAG, "wakelock acquired (fg=" + inForeground
                        + ", activeWork=" + activeWork + ", always=" + keepAwakeAlways + ")");
            } else if (!needWakeLock && wasHeld) {
                wakeLock.release();
                Log.i(TAG, "wakelock released (idle in background)");
            }
            CoreRuntimeState.wakeLockHeld = wakeLock.isHeld();
        }

        if (keepAwakeAlways || inForeground || activeWork) {
            idleSinceMs = 0L;
            return;
        }

        int idleTimeoutMin = PowerPrefs.getIdleTimeoutMinutes(this);
        if (idleTimeoutMin <= 0) {
            idleSinceMs = 0L;
            return;
        }

        if (idleSinceMs == 0L) {
            idleSinceMs = now;
            return;
        }

        long idleMs = now - idleSinceMs;
        if (idleMs >= idleTimeoutMin * 60_000L) {
            Log.i(TAG, "background idle timeout (" + idleTimeoutMin
                    + "m) reached with no active work -> stopping CoreServerService");
            CoreRuntimeState.intentionalStop = true;
            stopCleanly(false);
        }
    }

    private boolean hasActiveBackgroundWork() {
        return hasActiveBackgroundWork(System.currentTimeMillis());
    }

    private boolean hasActiveBackgroundWork(long now) {
        if (CoreRuntimeState.restarting) {
            return true;
        }
        long lastAgent = CoreRuntimeState.lastAgentActivityMs;
        if (lastAgent > 0L && (now - lastAgent) < AGENT_ACTIVITY_LEASE_MS) {
            return true;
        }
        return hasActiveAgyDaemonTasks(getFilesDir());
    }

    /**
     * Returns true only when agy-daemon has a live PID AND at least one enabled
     * scheduled task in ~/.gemini/antigravity-app/daemon/tasks.json.
     */
    private static boolean hasActiveAgyDaemonTasks(File filesDir) {
        try {
            File daemonDir = new File(filesDir, ".gemini/antigravity-app/daemon");
            File pidFile = new File(daemonDir, "daemon.pid");
            File tasksFile = new File(daemonDir, "tasks.json");
            if (!pidFile.isFile() || !tasksFile.isFile() || tasksFile.length() <= 2) {
                return false;
            }
            String pidText = readSmallUtf8(pidFile, 64).trim();
            if (pidText.isEmpty()) {
                return false;
            }
            int pid = Integer.parseInt(pidText);
            if (pid <= 0 || !new File("/proc/" + pid).exists()) {
                return false;
            }
            String tasksRaw = readSmallUtf8(tasksFile, 256 * 1024).trim();
            if (!tasksRaw.startsWith("[")) {
                return false;
            }
            JSONArray arr = new JSONArray(tasksRaw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item != null && item.optBoolean("enabled", true)) {
                    return true;
                }
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String readSmallUtf8(File f, int maxBytes) throws Exception {
        try (FileInputStream in = new FileInputStream(f);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
                if (total >= maxBytes) {
                    break;
                }
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
