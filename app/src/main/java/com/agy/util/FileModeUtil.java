package com.agy.util;

import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;

import com.agy.install.ChmodRunner;

import java.io.File;

/** Applies unix modes/exec bits to extracted runtime files. */
public final class FileModeUtil {

    private static final String TAG = "FileModeUtil";

    private FileModeUtil() {
    }

    /** Enforce read-only (0444) permissions (required by Android 14+ ART for .dex/.jar files). */
    public static void setReadOnly(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        try {
            Os.chmod(file.getAbsolutePath(), 0444);
        } catch (ErrnoException ignored) {
            ChmodRunner.rawChmod(file, "444");
        }
        file.setWritable(false, false);
        file.setExecutable(false, false);
        file.setReadable(true, false);
    }

    /** RuntimeManager semantics: readable + executable (read-only 0444 for .dex/.jar/.apk). */
    public static void recursiveSetReadableExecutable(File dir) {
        File[] files = dir.listFiles();
        if (files == null) {
            Log.w(TAG, "makeBinExecutable: cannot list " + dir);
            return;
        }
        for (File file : files) {
            if (file.isDirectory()) {
                recursiveSetReadableExecutable(file);
                continue;
            }
            String lower = file.getName().toLowerCase(java.util.Locale.ROOT);
            if (lower.endsWith(".dex") || lower.endsWith(".jar") || lower.endsWith(".apk")) {
                setReadOnly(file);
                continue;
            }
            file.setReadable(true, false);
            if (!file.setExecutable(true, false)) {
                Log.w(TAG, "setExecutable failed: " + file);
            }
        }
    }

    /** EnvInstaller semantics: chmod 755 before the Java fallback bits. */
    public static void setExec(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        ChmodRunner.rawChmod(file, "755");
        file.setReadable(true, false);
        if (!file.setExecutable(true, false)) {
            Log.w(TAG, "setExecutable failed: " + file);
        }
    }

    public static void recursiveSetExec(File dir) {
        File[] files = dir.listFiles();
        if (files == null) {
            Log.w(TAG, "cannot list " + dir);
            return;
        }
        for (File file : files) {
            if (file.isDirectory()) {
                recursiveSetExec(file);
            } else {
                setExec(file);
            }
        }
    }

    public static void applyMode(File file, long mode) {
        boolean readable = (mode & 0400L) != 0;
        boolean writable = (mode & 0200L) != 0;
        boolean executable = (mode & 0100L) != 0 || file.isDirectory();
        file.setReadable(readable, false);
        file.setWritable(writable, false);
        file.setExecutable(executable, false);
    }

    public static void copyPermissions(File src, File dst) {
        try {
            int mode = Os.stat(src.getAbsolutePath()).st_mode & 0777;
            ChmodRunner.rawChmod(dst, Integer.toOctalString(mode));
        } catch (ErrnoException e) {
            Log.w(TAG, "cannot stat mode of " + src + ": " + e);
        }
    }
}
