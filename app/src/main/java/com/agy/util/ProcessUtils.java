package com.agy.util;

import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/** Process helpers: interrupts, liveness and bounded wait/drain. */
public final class ProcessUtils {

    private ProcessUtils() {
    }

    public static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static boolean isAlive(Process proc) {
        try {
            proc.exitValue();
            return false;
        } catch (IllegalThreadStateException stillRunning) {
            return true;
        }
    }

    public static int exitCode(Process proc) {
        try {
            return proc.exitValue();
        } catch (IllegalThreadStateException stillRunning) {
            return -1;
        }
    }

    /** Drains stdout then waits up to {@code timeout}; true when it exited in time. */
    public static boolean drainAndWait(Process p, long timeout, TimeUnit unit) {
        try (InputStream in = p.getInputStream()) {
            StreamDrain.drain(in);
        } catch (Exception ignored) {
        }
        try {
            return p.waitFor(timeout, unit);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Sends SIGTERM, waits up to {@code graceMs}, then forces kill and waits {@code forceWaitMs}. */
    public static void terminateAndWait(Process proc, long graceMs, long forceWaitMs) {
        if (proc == null) {
            return;
        }
        try {
            proc.destroy();
        } catch (Throwable ignored) {
        }
        if (waitUntilDead(proc, graceMs)) {
            return;
        }
        try {
            java.lang.reflect.Method forcible = Process.class.getMethod("destroyForcibly");
            forcible.invoke(proc);
        } catch (Throwable fallback) {
            try {
                proc.destroy();
            } catch (Throwable ignored) {
            }
        }
        waitUntilDead(proc, forceWaitMs);
    }

    private static boolean waitUntilDead(Process proc, long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
        while (isAlive(proc)) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0L) {
                return !isAlive(proc);
            }
            try {
                Thread.sleep(Math.min(40L, left));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return !isAlive(proc);
            }
        }
        return true;
    }
}
