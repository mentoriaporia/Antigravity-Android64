package com.agy.core;

import android.content.Context;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.util.Log;

import com.agy.runtime.RuntimeManager;
import com.agy.runtime.RuntimePaths;
import com.agy.util.CoreUrl;
import com.agy.util.ErrorText;
import com.agy.util.ProcessUtils;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Supervises the core for its whole life. One pass = install, launch, wait for
 * ready, then block until exit. Intentional stops end the loop; an unexpected
 * exit is auto-restarted with exponential backoff up to MAX_RESTARTS, the
 * budget refilling after SUSTAINED_READY_MS of uptime.
 */
public final class CoreProcessSupervisor {

    private static final String TAG = "CoreProcessSupervisor";
    /** Serializes teardown and startup across supervisor instances so two cores never contend on the same port. */
    private static final Object LAUNCH_LOCK = new Object();

    private final Context appContext;
    private final RuntimeManager runtime;
    private final OpenUrlWatcher openUrlWatcher;

    private volatile Process process;
    private volatile boolean stopping = false;
    private Thread worker;

    public CoreProcessSupervisor(Context context, RuntimeManager runtime,
                                 OpenUrlWatcher openUrlWatcher) {
        this.appContext = context.getApplicationContext();
        this.runtime = runtime;
        this.openUrlWatcher = openUrlWatcher;
    }

    public void start() {
        stopping = false;
        worker = new Thread(this::runCore, "CoreServerThread");
        worker.start();
    }

    public void stop() {
        stopping = true;
        final Process proc = process;
        if (proc != null) {
            try {
                proc.destroy();
            } catch (Throwable ignored) {
            }
            Thread reaper = new Thread(
                    () -> ProcessUtils.terminateAndWait(proc, 450L, 450L),
                    "CoreStopReaper");
            reaper.setDaemon(true);
            reaper.start();
        }
        if (worker != null) {
            worker.interrupt();
        }
    }

    private void runCore() {
        synchronized (LAUNCH_LOCK) {
            runCoreLocked();
        }
    }

    private void runCoreLocked() {
        int attempt = 0;
        while (!stopping) {
            Writer log = CoreLogWriter.open(appContext.getFilesDir());
            try {
                CoreRuntimeState.lastError = null;
                CoreRuntimeState.restarting = false;
                runtime.installCore();
                if (!com.agy.runtime.CoreInstaller.hasCoreBinary(runtime)) {
                    // Open-source build without proprietary vendor ELF: serve Web UI & APIServer host cleanly.
                    CoreRuntimeState.nativeBinaryRunning = false;
                    CoreRuntimeState.lastError = null;
                    CoreRuntimeState.restarting = false;
                    CoreRuntimeState.readyGeneration++;
                    int port = runtime.getHttpsPort();
                    String csrf = runtime.getCsrfToken();
                    CoreRuntimeState.serverUrl = CoreUrl.startUrl(port, csrf);
                    Log.i(TAG, "standalone multi-provider host ready (vendor core binary absent): " + CoreUrl.startUrl(port));
                    CoreLogWriter.writeLine(log, "standalone multi-provider host ready on port " + port);
                    while (!stopping) {
                        ProcessUtils.sleep(500);
                    }
                    break;
                }
                ensurePortFreeBeforeLaunch(runtime.getHttpsPort(), log);
                if (stopping) {
                    break;
                }
                Process proc = CoreLauncher.launch(runtime, appContext.getFilesDir());
                process = proc;
                CoreRuntimeState.nativeBinaryRunning = true;

                final Writer streamWriter = log;
                Thread streamer = new Thread(() -> streamLog(proc, streamWriter), "CoreStreamThread");
                streamer.setDaemon(true);
                streamer.start();

                if (!waitForReady(proc, log)) {
                    if (stopping) {
                        break;
                    }
                    // Ready timeout / launch death is fatal: no blind auto-restart.
                    if (CoreRuntimeState.lastError == null) {
                        CoreRuntimeState.lastError =
                                "core did not become ready within " + CoreReadyProbe.READY_TIMEOUT_MS + "ms";
                        CoreLogWriter.writeLine(log, CoreRuntimeState.lastError);
                    }
                    destroy(proc);
                    break;
                }

                long readyAt = System.currentTimeMillis();
                try {
                    proc.waitFor();
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
                if (stopping) {
                    break;
                }

                int code = ProcessUtils.exitCode(proc);
                if (System.currentTimeMillis() - readyAt >= CoreRestartPolicy.SUSTAINED_READY_MS) {
                    attempt = 0;
                }
                CoreRuntimeState.serverUrl = null;
                attempt++;
                String tail = getLastLinesFromLog(appContext.getFilesDir(), 15);
                if (attempt > CoreRestartPolicy.MAX_RESTARTS) {
                    CoreRuntimeState.restarting = false;
                    CoreRuntimeState.lastError = "core crashed " + CoreRestartPolicy.MAX_RESTARTS
                            + " times; giving up (last exit code " + code + ")"
                            + (tail.isEmpty() ? "" : "\n--- core.log tail ---\n" + tail);
                    CoreLogWriter.writeLine(log, CoreRuntimeState.lastError);
                    break;
                }
                long delay = CoreRestartPolicy.delayFor(attempt);
                CoreRuntimeState.restarting = true;
                CoreRuntimeState.lastError = "core exited unexpectedly (code " + code
                        + "); restarting in " + (delay / 1000) + "s (attempt "
                        + attempt + "/" + CoreRestartPolicy.MAX_RESTARTS + ")"
                        + (tail.isEmpty() ? "" : "\n--- core.log tail ---\n" + tail);
                Log.w(TAG, CoreRuntimeState.lastError);
                CoreLogWriter.writeLine(log, CoreRuntimeState.lastError);
                CoreLogWriter.closeQuietly(log);
                log = null;
                sleepInterruptible(delay);
            } catch (Exception e) {
                if (stopping) {
                    break;
                }
                Log.e(TAG, "core start failed", e);
                CoreRuntimeState.lastError = ErrorText.describe(e);
                CoreLogWriter.writeLine(log, "core start failed: " + CoreRuntimeState.lastError);
                // install/launch failure: fail-closed, user retries from the splash.
                break;
            } finally {
                CoreLogWriter.closeQuietly(log);
            }
        }
    }

    private boolean waitForReady(Process proc, Writer log) {
        long start = System.currentTimeMillis();
        String csrf = runtime.getCsrfToken();
        int port = CoreRuntimeState.httpsPort;
        while (System.currentTimeMillis() - start < CoreReadyProbe.READY_TIMEOUT_MS) {
            if (stopping) {
                return false;
            }
            if (!ProcessUtils.isAlive(proc)) {
                int code = ProcessUtils.exitCode(proc);
                ProcessUtils.sleep(200);
                String lastLogs = getLastLinesFromLog(appContext.getFilesDir(), 10);
                CoreRuntimeState.lastError = "core process exited before it became ready (exit code " + code + ")"
                        + (lastLogs.isEmpty() ? "" : "\n--- core.log tail ---\n" + lastLogs);
                CoreLogWriter.writeLine(log, CoreRuntimeState.lastError);
                return false;
            }
            if (CoreReadyProbe.probeOnce(port)) {
                // Settle briefly and verify our newly spawned process is still alive
                // and owning the port (prevents false-ready against a dying socket).
                ProcessUtils.sleep(80);
                if (!ProcessUtils.isAlive(proc) || !CoreReadyProbe.isPortOpen(port, 200)) {
                    continue;
                }
                CoreRuntimeState.lastError = null;
                CoreRuntimeState.restarting = false;
                CoreRuntimeState.readyGeneration++;
                CoreRuntimeState.serverUrl = CoreUrl.startUrl(port, csrf);
                String safeUrl = CoreUrl.startUrl(port);
                Log.i(TAG, "core ready: " + safeUrl);
                CoreLogWriter.writeLine(log, "core ready: " + safeUrl);
                return true;
            }
        }
        return false;
    }

    private void streamLog(Process proc, Writer log) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(proc.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                Log.d(TAG, line);
                CoreLogWriter.writeLine(log, line);
                openUrlWatcher.handleStreamLine(line);
            }
        } catch (Exception e) {
            if (!stopping) {
                Log.w(TAG, "log stream ended", e);
            }
        }
    }

    private void sleepInterruptible(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (!stopping) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) {
                return;
            }
            ProcessUtils.sleep(Math.min(left, 250));
        }
    }

    private static void destroy(Process proc) {
        if (proc != null) {
            ProcessUtils.terminateAndWait(proc, 500L, 500L);
        }
    }

    /**
     * Reaps any orphaned same-UID {@code liblanguage_server.so} process holding {@code port}
     * and waits up to 2.5s for {@code 127.0.0.1:<port>} to close before spawning a new core.
     */
    private void ensurePortFreeBeforeLaunch(int port, Writer log) {
        List<Integer> stalePids = findSameUidCorePids(port);
        if (!stalePids.isEmpty()) {
            Log.w(TAG, "reaping stale same-UID core process(es) before launch: " + stalePids);
            CoreLogWriter.writeLine(log, "reaping stale core process(es) on port " + port + ": " + stalePids);
            signalPids(stalePids, OsConstants.SIGTERM);
            waitForPidsExit(stalePids, 450L);
            List<Integer> survivors = findSameUidCorePids(port);
            if (!survivors.isEmpty()) {
                signalPids(survivors, OsConstants.SIGKILL);
                waitForPidsExit(survivors, 450L);
            }
        }
        if (!CoreReadyProbe.isPortOpen(port, 120)) {
            return;
        }
        Log.w(TAG, "port " + port + " still busy; waiting for socket release");
        long deadline = System.currentTimeMillis() + 2500L;
        while (!stopping && System.currentTimeMillis() < deadline) {
            List<Integer> holders = findSameUidCorePids(port);
            if (!holders.isEmpty()) {
                signalPids(holders, OsConstants.SIGKILL);
            }
            if (!CoreReadyProbe.isPortOpen(port, 120)) {
                return;
            }
            ProcessUtils.sleep(60);
        }
    }

    private List<Integer> findSameUidCorePids(int port) {
        List<Integer> result = new ArrayList<>();
        try {
            int myUid = Os.getuid();
            int myPid = Os.getpid();
            String portStr = String.valueOf(port);
            String filesPath = appContext.getFilesDir().getAbsolutePath();
            File procDir = new File("/proc");
            String[] entries = procDir.list();
            if (entries == null) {
                return result;
            }
            for (String entry : entries) {
                if (entry == null || entry.isEmpty() || !Character.isDigit(entry.charAt(0))) {
                    continue;
                }
                int pid;
                try {
                    pid = Integer.parseInt(entry);
                } catch (NumberFormatException nfe) {
                    continue;
                }
                if (pid <= 1 || pid == myPid) {
                    continue;
                }
                File pidDir = new File(procDir, entry);
                try {
                    StructStat st = Os.stat(pidDir.getAbsolutePath());
                    if (st == null || st.st_uid != myUid) {
                        continue;
                    }
                } catch (Throwable ignored) {
                    continue;
                }
                String cmdline = readProcCmdline(new File(pidDir, "cmdline"));
                if (cmdline.isEmpty() || !cmdline.contains(RuntimePaths.CORE_NAME)) {
                    continue;
                }
                if (cmdline.contains("--https_server_port " + portStr + " ")
                        || cmdline.endsWith("--https_server_port " + portStr)
                        || (!cmdline.contains("--https_server_port") && cmdline.contains(filesPath))) {
                    result.add(pid);
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    private static String readProcCmdline(File cmdlineFile) {
        try (FileInputStream fis = new FileInputStream(cmdlineFile);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = fis.read(buf)) > 0) {
                for (int i = 0; i < n; i++) {
                    if (buf[i] == 0) {
                        buf[i] = ' ';
                    }
                }
                bos.write(buf, 0, n);
                if (bos.size() >= 8192) {
                    break;
                }
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void signalPids(List<Integer> pids, int sig) {
        for (Integer pid : pids) {
            if (pid != null && pid > 1) {
                try {
                    Os.kill(pid, sig);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void waitForPidsExit(List<Integer> pids, long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
        while (System.currentTimeMillis() < deadline) {
            boolean anyAlive = false;
            for (Integer pid : pids) {
                if (pid != null && new File("/proc/" + pid).exists()) {
                    anyAlive = true;
                    break;
                }
            }
            if (!anyAlive) {
                return;
            }
            ProcessUtils.sleep(35);
        }
    }

    private static String getLastLinesFromLog(java.io.File filesDir, int maxLines) {
        java.io.File logFile = new java.io.File(filesDir, "logs/core.log");
        if (!logFile.isFile()) {
            return "";
        }
        java.util.List<String> lines = new java.util.ArrayList<>();
        try (BufferedReader br = new BufferedReader(new java.io.FileReader(logFile))) {
            String l;
            while ((l = br.readLine()) != null) {
                lines.add(l);
                if (lines.size() > maxLines) {
                    lines.remove(0);
                }
            }
        } catch (Exception ignored) {
        }
        return String.join("\n", lines);
    }
}
