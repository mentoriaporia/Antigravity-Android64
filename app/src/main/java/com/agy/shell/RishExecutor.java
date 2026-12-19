package com.agy.shell;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.Map;

/**
 * Executes privileged shell commands directly in-process via {@link ShizukuBinderClient}
 * (Sui, official Shizuku, and all Shizuku forks) with automatic fallback to CLI {@code rish}
 * (such as {@code agy-adb-bridge}'s local Wireless Debugging wrapper in {@code usr/bin/rish}).
 */
public final class RishExecutor {

    private final Context appContext;
    private final RishLocator locator;

    public RishExecutor(Context context) {
        this.appContext = context.getApplicationContext();
        this.locator = new RishLocator(context);
    }

    /** Runs {@code cmd} as shell/root. Returns combined stdout/stderr; errors start with {@code error:}. */
    public String exec(String cmd) {
        if (cmd == null || cmd.trim().isEmpty()) {
            return "error: empty command";
        }

        // Fast path: direct Binder IPC to Sui, official Shizuku, or any Shizuku fork
        ShizukuBinderClient.ExecResult direct =
                ShizukuBinderClient.execInProcess(appContext, cmd, 8000L);
        if (!direct.isTransportUnavailable()) {
            if (direct.exitCode != 0 && direct.output.isEmpty()) {
                return "error: rish exited " + direct.exitCode;
            }
            return direct.output;
        }

        // Fallback: CLI rish binary (e.g. usr/bin/rish from agy-adb-bridge or runtime/bin/rish)
        File rish = locator.rishBinary();
        if (!rish.isFile()) {
            return "error: " + (direct.error != null ? direct.error
                    : ("bundled rish not found at " + rish.getAbsolutePath()));
        }
        if (!rish.canExecute()) {
            return "error: rish not executable: " + rish.getAbsolutePath()
                    + " (Sui/Shizuku may be unavailable)";
        }
        ProcessBuilder pb = new ProcessBuilder(
                rish.getAbsolutePath(),
                "-c",
                "env -u LD_LIBRARY_PATH " + cmd);
        pb.redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.remove("LD_LIBRARY_PATH");
        env.put("RISH_APPLICATION_ID", appContext.getPackageName());
        env.put("RISH_NO_STDIN", "1");
        env.put("RISH_TIMEOUT", String.valueOf(ShizukuBinderClient.DEFAULT_IN_PROCESS_TIMEOUT_MS / 1000L));
        pb.directory(appContext.getFilesDir());
        Process process = null;
        try {
            process = pb.start();
            // Never hold stdin open for non-interactive exec(cmd)
            try {
                process.getOutputStream().close();
            } catch (Throwable ignored) {
            }
            final Process proc = process;
            final StringBuilder out = new StringBuilder();
            Thread readerThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            synchronized (out) {
                                out.append(line).append('\n');
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }, "RishExecReader");
            readerThread.setDaemon(true);
            readerThread.start();

            final int[] codeBox = new int[]{-1};
            final boolean[] doneBox = new boolean[]{false};
            Thread waitThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        codeBox[0] = proc.waitFor();
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    } finally {
                        doneBox[0] = true;
                    }
                }
            }, "RishExecWait");
            waitThread.setDaemon(true);
            waitThread.start();
            waitThread.join(ShizukuBinderClient.DEFAULT_IN_PROCESS_TIMEOUT_MS + 2000L);
            if (!doneBox[0]) {
                proc.destroy();
                readerThread.join(250L);
                String partial;
                synchronized (out) {
                    partial = out.toString().trim();
                }
                return partial.isEmpty()
                        ? ("error: rish timed out after " + (ShizukuBinderClient.DEFAULT_IN_PROCESS_TIMEOUT_MS / 1000L) + "s")
                        : partial;
            }
            readerThread.join(2000L);
            int code = codeBox[0];
            String text;
            synchronized (out) {
                text = out.toString().trim();
            }
            if (code != 0 && text.isEmpty()) {
                return "error: rish exited " + code;
            }
            return text;
        } catch (Exception e) {
            return "error: " + e.getMessage();
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }
}
