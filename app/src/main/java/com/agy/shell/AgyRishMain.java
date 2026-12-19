package com.agy.shell;

import android.os.IBinder;
import android.os.Looper;
import android.system.Os;

import java.io.File;
import java.io.FileDescriptor;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Universal {@code /system/bin/app_process} CLI entry point for {@code rish}.
 * Works seamlessly with Sui (Magisk / KernelSU / APatch), official Shizuku,
 * and all third-party Shizuku forks without hardcoding {@code moe.shizuku.privileged.api}
 * or requiring external APK DEX loading.
 *
 * <p>Supports leading wrapper options before {@code /system/bin/sh} arguments:
 * <ul>
 *   <li>{@code -n} / {@code --no-stdin}: close remote stdin immediately (also {@code RISH_NO_STDIN=1}).</li>
 *   <li>{@code --keep-stdin}: forward stdin even for non-interactive {@code -c} on a TTY (also {@code RISH_KEEP_STDIN=1}).</li>
 *   <li>{@code -T <sec>} / {@code --timeout <sec>}: wall-clock timeout in seconds, {@code 0} disables
 *       (also {@code RISH_TIMEOUT}; defaults to 120s for {@code -c}, 0 for interactive sessions).</li>
 * </ul>
 */
public final class AgyRishMain {

    private static final long DEFAULT_CMD_TIMEOUT_SEC = 120L;

    private AgyRishMain() {
    }

    public static void main(String[] args) {
        if (Looper.getMainLooper() == null) {
            Looper.prepareMainLooper();
        }
        if (args == null) {
            args = new String[0];
        }

        boolean forceNoStdin = isTruthyEnv("RISH_NO_STDIN");
        boolean forceKeepStdin = isTruthyEnv("RISH_KEEP_STDIN");
        Long explicitTimeoutSec = parseTimeoutEnv("RISH_TIMEOUT");

        List<String> shArgs = new ArrayList<>(args.length);
        int i = 0;
        while (i < args.length) {
            String a = args[i];
            if ("-n".equals(a) || "--no-stdin".equals(a)) {
                forceNoStdin = true;
                i++;
            } else if ("--keep-stdin".equals(a)) {
                forceKeepStdin = true;
                i++;
            } else if ("-T".equals(a) || "--timeout".equals(a)) {
                if (i + 1 >= args.length) {
                    System.err.println("rish: " + a + " requires a timeout in seconds.");
                    System.err.flush();
                    System.exit(2);
                    return;
                }
                Long parsed = parseSeconds(args[i + 1]);
                if (parsed == null) {
                    System.err.println("rish: invalid timeout: " + args[i + 1]);
                    System.err.flush();
                    System.exit(2);
                    return;
                }
                explicitTimeoutSec = parsed;
                i += 2;
            } else if (a.startsWith("--timeout=")) {
                Long parsed = parseSeconds(a.substring("--timeout=".length()));
                if (parsed == null) {
                    System.err.println("rish: invalid timeout: " + a);
                    System.err.flush();
                    System.exit(2);
                    return;
                }
                explicitTimeoutSec = parsed;
                i++;
            } else {
                for (; i < args.length; i++) {
                    shArgs.add(args[i]);
                }
            }
        }

        String pkg = ShizukuBinderClient.resolveCallingPackage(null);
        IBinder binder = ShizukuBinderClient.acquireBinder(null, pkg, 850L);

        if (shArgs.size() == 1 && "--agy-status".equals(shArgs.get(0))) {
            boolean alive = binder != null && binder.pingBinder();
            int uid = alive ? ShizukuBinderClient.getServerUid(binder) : -1;
            int ver = alive ? ShizukuBinderClient.getServerVersion(binder) : -1;
            boolean perm = alive && ShizukuBinderClient.checkSelfPermission(binder);
            System.out.println("package=" + pkg
                    + " alive=" + alive
                    + " sui=" + ShizukuBinderClient.isSui()
                    + " serverUid=" + uid
                    + " serverVersion=" + ver
                    + " permission=" + perm);
            System.exit(alive ? 0 : 1);
            return;
        }

        if (binder == null || !binder.pingBinder()) {
            System.err.println("rish: neither Sui nor any Shizuku service responded for " + pkg
                    + " (start Sui/Shizuku and grant permission to Antigravity).");
            System.err.flush();
            System.exit(1);
            return;
        }

        if (!ShizukuBinderClient.ensurePermission(binder, pkg, 15000L)) {
            System.err.println("rish: permission denied by Sui/Shizuku for " + pkg + ".");
            System.err.flush();
            System.exit(1);
            return;
        }

        boolean isCommandMode = false;
        boolean hasInteractiveFlag = false;
        for (String a : shArgs) {
            if ("-c".equals(a)) {
                isCommandMode = true;
                break;
            }
            if ("-i".equals(a)) {
                hasInteractiveFlag = true;
            }
            if ("--".equals(a)) {
                break;
            }
        }

        String[] argv = new String[shArgs.size() + 1];
        argv[0] = "/system/bin/sh";
        for (int j = 0; j < shArgs.size(); j++) {
            argv[j + 1] = shArgs.get(j);
        }

        // Prevent non-interactive `rish -c "..."` from hanging when launched on an open PTY
        // that never sends EOF (e.g. background run_command), while preserving piped stdin
        // such as `echo hi | rish -c cat`.
        InputStream stdinSrc;
        if (forceNoStdin) {
            stdinSrc = null;
        } else if (forceKeepStdin || hasInteractiveFlag || !isCommandMode) {
            stdinSrc = System.in;
        } else {
            boolean stdinIsTty = false;
            try {
                stdinIsTty = Os.isatty(FileDescriptor.in);
            } catch (Throwable ignored) {
            }
            stdinSrc = stdinIsTty ? null : System.in;
        }

        long timeoutSec = explicitTimeoutSec != null
                ? explicitTimeoutSec.longValue()
                : (isCommandMode ? DEFAULT_CMD_TIMEOUT_SEC : 0L);
        long timeoutMs = timeoutSec > 0L ? (timeoutSec * 1000L) : 0L;

        String[] env = ShizukuBinderClient.buildCleanRemoteEnv();
        String cwd = null;
        try {
            cwd = new File("").getAbsolutePath();
        } catch (Throwable ignored) {
        }

        try {
            int code = ShizukuBinderClient.runRemoteProcess(
                    binder, argv, env, cwd, stdinSrc, System.out, System.err, timeoutMs);
            System.out.flush();
            if (code == ShizukuBinderClient.EXIT_CODE_TIMEOUT && timeoutSec > 0L) {
                System.err.println("rish: command timed out after " + timeoutSec
                        + "s and was terminated (use RISH_TIMEOUT=0 / --timeout 0 to disable, or -n / </dev/null if waiting on stdin).");
            }
            System.err.flush();
            System.exit(code);
        } catch (Throwable t) {
            System.err.println("rish: remote execution failed: "
                    + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
            System.err.flush();
            System.exit(1);
        }
    }

    private static boolean isTruthyEnv(String name) {
        String v = System.getenv(name);
        if (v == null) return false;
        v = v.trim();
        return "1".equals(v) || "true".equalsIgnoreCase(v) || "yes".equalsIgnoreCase(v);
    }

    private static Long parseTimeoutEnv(String name) {
        String v = System.getenv(name);
        if (v == null || v.trim().isEmpty()) return null;
        return parseSeconds(v.trim());
    }

    private static Long parseSeconds(String raw) {
        try {
            long val = Long.parseLong(raw.trim());
            return val >= 0L ? Long.valueOf(val) : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
