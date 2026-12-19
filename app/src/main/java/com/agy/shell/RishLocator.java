package com.agy.shell;

import android.content.Context;

import java.io.File;

/** Locates the active {@code rish} CLI wrapper (preferring {@code usr/bin/rish} when installed). */
public final class RishLocator {

    private final Context appContext;

    public RishLocator(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public File rishBinary() {
        File files = appContext.getFilesDir();
        File[] candidates = new File[]{
                new File(files, "usr/bin/rish"),
                new File(files, "runtime/bin/rish"),
                new File(files, "bin/rish")
        };
        for (File candidate : candidates) {
            if (candidate.isFile() && candidate.canExecute()) {
                return candidate;
            }
        }
        for (File candidate : candidates) {
            if (candidate.exists()) {
                return candidate;
            }
        }
        return candidates[1];
    }
}
