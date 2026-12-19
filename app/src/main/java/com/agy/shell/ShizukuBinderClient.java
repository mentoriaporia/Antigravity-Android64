package com.agy.shell;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.system.Os;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Universal zero-dependency Shizuku / Sui / Shizuku-fork Binder client.
 *
 * <p>Supports:
 * <ol>
 *   <li><b>Sui</b> (Magisk / KernelSU / APatch root module) via the official {@code _SUI}
 *       Binder bridge transaction on {@code activity} ({@code IActivityManager}).</li>
 *   <li><b>Official Shizuku</b> ({@code moe.shizuku.privileged.api}) via {@code ShizukuProvider}
 *       push or {@code rikka.shizuku.intent.action.REQUEST_BINDER}.</li>
 *   <li><b>All Shizuku forks</b> (regardless of custom {@code applicationId}) via
 *       {@code ShizukuProvider} push and dynamic {@code PackageManager} / {@code IPackageManager}
 *       receiver resolution for {@code rikka.shizuku.intent.action.REQUEST_BINDER}.</li>
 * </ol>
 *
 * <p>Safe to run both inside the main Android application process and inside standalone
 * {@code /system/bin/app_process} CLI invocations ({@link AgyRishMain}).
 */
public final class ShizukuBinderClient {

    public static final String SHIZUKU_DESCRIPTOR = "moe.shizuku.server.IShizukuService";
    public static final String APP_DESCRIPTOR = "moe.shizuku.server.IShizukuApplication";
    public static final String REMOTE_PROCESS_DESCRIPTOR = "moe.shizuku.server.IRemoteProcess";

    public static final String ACTION_REQUEST_BINDER = "rikka.shizuku.intent.action.REQUEST_BINDER";
    public static final String DEFAULT_SHIZUKU_PKG = "moe.shizuku.privileged.api";
    public static final String EXTRA_RAW_BINDER = "agy_raw_binder";
    private static final String INTERNAL_RELAY_ACTION_SUFFIX = ".intent.action.AGY_GET_SHIZUKU_BINDER";
    private static final String RELAY_TOKEN_FILENAME = ".agy_rish_relay_token";
    private static final int FLAG_RECEIVER_NOT_EXPORTED = 0x4;

    // Sui bridge protocol (RikkaApps/Shizuku-API rikka.sui.Sui)
    private static final int SUI_BRIDGE_TRANSACTION_CODE =
            ('_' << 24) | ('S' << 16) | ('U' << 8) | 'I';
    private static final String SUI_BRIDGE_DESCRIPTOR = "android.app.IActivityManager";
    private static final int SUI_ACTION_GET_BINDER = 2;

    // Compiler-verified IShizukuService$Stub transaction codes (dev.rikka.shizuku:aidl:13.1.5)
    private static final int TRANSACTION_getVersion = 3;
    private static final int TRANSACTION_getUid = 4;
    private static final int TRANSACTION_newProcess = 8;
    private static final int TRANSACTION_attachApplicationV11 = 14;
    private static final int TRANSACTION_requestPermission = 15;
    private static final int TRANSACTION_checkSelfPermission = 16;
    private static final int TRANSACTION_shouldShowRationale = 17;
    private static final int TRANSACTION_attachApplicationV13 = 18;

    // Compiler-verified IShizukuApplication$Stub transaction codes
    private static final int APP_TRANSACTION_bindApplication = 2;
    private static final int APP_TRANSACTION_dispatchPermissionResult = 3;
    private static final int APP_TRANSACTION_showPermissionConfirmation = 10001;

    // Compiler-verified IRemoteProcess$Stub transaction codes
    private static final int PROC_TRANSACTION_getOutputStream = 1;
    private static final int PROC_TRANSACTION_getInputStream = 2;
    private static final int PROC_TRANSACTION_getErrorStream = 3;
    private static final int PROC_TRANSACTION_waitFor = 4;
    private static final int PROC_TRANSACTION_destroy = 6;

    // ShizukuApiConstants bundle keys
    private static final int SERVER_API_VERSION = 13;
    private static final String KEY_ATTACH_PACKAGE_NAME = "shizuku:attach-package-name";
    private static final String KEY_ATTACH_API_VERSION = "shizuku:attach-api-version";
    private static final String KEY_BIND_PERMISSION_GRANTED = "shizuku:attach-reply-permission-granted";
    private static final String KEY_BIND_SHOULD_SHOW_RATIONALE =
            "shizuku:attach-reply-should-show-request-permission-rationale";
    private static final String KEY_PERM_REPLY_ALLOWED = "shizuku:request-permission-reply-allowed";

    private static final Object LOCK = new Object();
    private static volatile IBinder sBinder;
    private static volatile boolean sAttached;
    private static volatile boolean sBindPermGranted;
    private static volatile boolean sBindShouldShowRationale;
    private static volatile boolean sIsSui;
    private static volatile CountDownLatch sPermLatch;
    private static volatile Boolean sPermResult;
    private static volatile boolean sRelayRegistered;
    private static volatile String sRelayToken;

    private static final Binder APPLICATION_CALLBACK = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code == APP_TRANSACTION_bindApplication) {
                data.enforceInterface(APP_DESCRIPTOR);
                Bundle bundle = data.readInt() != 0 ? Bundle.CREATOR.createFromParcel(data) : null;
                if (bundle != null) {
                    sBindPermGranted = bundle.getBoolean(KEY_BIND_PERMISSION_GRANTED, false);
                    sBindShouldShowRationale =
                            bundle.getBoolean(KEY_BIND_SHOULD_SHOW_RATIONALE, false);
                }
                return true;
            }
            if (code == APP_TRANSACTION_dispatchPermissionResult) {
                data.enforceInterface(APP_DESCRIPTOR);
                int reqCode = data.readInt();
                Bundle bundle = data.readInt() != 0 ? Bundle.CREATOR.createFromParcel(data) : null;
                boolean allowed = bundle != null && bundle.getBoolean(KEY_PERM_REPLY_ALLOWED, false);
                if (allowed) {
                    sBindPermGranted = true;
                }
                sPermResult = Boolean.valueOf(allowed);
                CountDownLatch latch = sPermLatch;
                if (latch != null) {
                    latch.countDown();
                }
                return true;
            }
            if (code == APP_TRANSACTION_showPermissionConfirmation) {
                data.enforceInterface(APP_DESCRIPTOR);
                if (reply != null) {
                    reply.writeNoException();
                }
                return true;
            }
            return super.onTransact(code, data, reply, flags);
        }
    };

    private ShizukuBinderClient() {
    }

    public static final class ExecResult {
        public final int exitCode;
        public final String output;
        public final String error;

        public ExecResult(int exitCode, String output, String error) {
            this.exitCode = exitCode;
            this.output = output != null ? output : "";
            this.error = error;
        }

        public boolean isTransportUnavailable() {
            return error != null;
        }
    }

    /**
     * Registers an in-process {@code RECEIVER_NOT_EXPORTED} + capability-token protected relay
     * so standalone {@code app_process} CLI {@code rish} processes running under the same app UID
     * can retrieve any Shizuku / Shizuku-fork / Sui binder held by {@code ShizukuProvider}
     * without requiring {@code ACCESS_CONTENT_PROVIDERS_EXTERNALLY}.
     */
    public static void registerInternalBinderRelay(Context context) {
        if (context == null || sRelayRegistered) {
            return;
        }
        final Context appCtx = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        synchronized (LOCK) {
            if (sRelayRegistered) {
                return;
            }
            try {
                final String pkg = appCtx.getPackageName();
                final String token = UUID.randomUUID().toString() + UUID.randomUUID().toString();
                File filesDir = appCtx.getFilesDir();
                if (filesDir != null) {
                    if (!filesDir.exists()) {
                        filesDir.mkdirs();
                    }
                    File tokenFile = new File(filesDir, RELAY_TOKEN_FILENAME);
                    try (FileOutputStream fos = new FileOutputStream(tokenFile)) {
                        fos.write(token.getBytes(StandardCharsets.UTF_8));
                    }
                    tokenFile.setReadable(false, false);
                    tokenFile.setReadable(true, true);
                    tokenFile.setWritable(false, false);
                    tokenFile.setWritable(true, true);
                }
                sRelayToken = token;

                BroadcastReceiver relayReceiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context c, Intent intent) {
                        if (intent == null) {
                            return;
                        }
                        try {
                            Bundle data = intent.getBundleExtra("data");
                            if (data == null) {
                                return;
                            }
                            String expected = sRelayToken;
                            String provided = data.getString("token");
                            if (expected == null || !expected.equals(provided)) {
                                return;
                            }
                            IBinder replyBinder = data.getBinder("reply_binder");
                            if (replyBinder == null || !replyBinder.pingBinder()) {
                                return;
                            }
                            IBinder active = getCachedOrSuiBinder(pkg);
                            Parcel p = Parcel.obtain();
                            try {
                                if (active != null && active.pingBinder()) {
                                    p.writeStrongBinder(active);
                                    replyBinder.transact(1, p, null, IBinder.FLAG_ONEWAY);
                                } else {
                                    replyBinder.transact(2, p, null, IBinder.FLAG_ONEWAY);
                                }
                            } finally {
                                p.recycle();
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                };

                IntentFilter filter = new IntentFilter(pkg + INTERNAL_RELAY_ACTION_SUFFIX);
                if (Build.VERSION.SDK_INT >= 33) {
                    Method reg3 = Context.class.getMethod(
                            "registerReceiver", BroadcastReceiver.class, IntentFilter.class, int.class);
                    reg3.invoke(appCtx, relayReceiver, filter, Integer.valueOf(FLAG_RECEIVER_NOT_EXPORTED));
                } else {
                    appCtx.registerReceiver(relayReceiver, filter);
                }
                sRelayRegistered = true;
            } catch (Throwable ignored) {
            }
        }
    }

    /** Background initialization from {@code ShizukuProvider.onCreate()}. */
    public static void initFromProviderAsync(final Context context) {
        if (context == null) return;
        registerInternalBinderRelay(context);
        final Context appCtx = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    cacheDiscoveredManagerPackages(appCtx);
                    String pkg = appCtx.getPackageName();
                    IBinder sui = requestSuiBinder();
                    if (sui != null && sui.pingBinder()) {
                        sIsSui = true;
                        onBinderReceived(sui, pkg);
                    }
                } catch (Throwable ignored) {
                }
            }
        }, "AgySuiInitThread");
        t.setDaemon(true);
        t.start();
    }

    public static void onBinderReceived(IBinder binder, String packageName) {
        if (binder == null || !binder.pingBinder()) {
            return;
        }
        synchronized (LOCK) {
            if (sBinder == binder && sAttached) {
                return;
            }
            sBinder = binder;
            sAttached = false;
            try {
                binder.linkToDeath(new IBinder.DeathRecipient() {
                    @Override
                    public void binderDied() {
                        synchronized (LOCK) {
                            if (sBinder == binder) {
                                sBinder = null;
                                sAttached = false;
                                sBindPermGranted = false;
                            }
                        }
                    }
                }, 0);
            } catch (Throwable ignored) {
            }
            if (packageName != null && !packageName.isEmpty()) {
                attachApplicationLocked(binder, packageName);
            }
        }
    }

    public static IBinder getCachedOrSuiBinder(String packageName) {
        IBinder cur = sBinder;
        if (cur != null && cur.pingBinder()) {
            return cur;
        }
        IBinder sui = requestSuiBinder();
        if (sui != null && sui.pingBinder()) {
            sIsSui = true;
            onBinderReceived(sui, packageName);
            return sui;
        }
        return null;
    }

    public static boolean isSui() {
        return sIsSui;
    }

    /** Fast non-blocking check + Sui probe used by {@code ShizukuBridge.isAvailable()}. */
    public static boolean hasActiveBinderOrSui(Context context) {
        String pkg = context != null ? context.getPackageName() : resolveCallingPackage(null);
        IBinder b = getCachedOrSuiBinder(pkg);
        return b != null && b.pingBinder();
    }

    /**
     * Acquires a live {@code IShizukuService} binder from:
     * (1) in-memory cache, (2) Sui {@code _SUI} bridge, (3) {@code content://<pkg>.shizuku},
     * or (4) dynamic {@code REQUEST_BINDER} broadcast across official Shizuku and all forks.
     */
    public static IBinder acquireBinder(Context context, String packageName, long timeoutMs) {
        String pkg = (packageName != null && !packageName.isEmpty())
                ? packageName : resolveCallingPackage(context);

        IBinder cached = sBinder;
        if (cached != null && cached.pingBinder()) {
            synchronized (LOCK) {
                if (!sAttached) {
                    attachApplicationLocked(cached, pkg);
                }
            }
            return cached;
        }

        // 1. Sui direct Binder transaction (<0.5 ms when Sui is active, no APK required)
        IBinder sui = requestSuiBinder();
        if (sui != null && sui.pingBinder()) {
            sIsSui = true;
            onBinderReceived(sui, pkg);
            return sui;
        }

        // 2. Query in-app ShizukuProvider (works across processes for any fork pushing via sendBinder)
        IBinder fromProvider = requestProviderBinder(context, pkg);
        if (fromProvider != null && fromProvider.pingBinder()) {
            onBinderReceived(fromProvider, pkg);
            return fromProvider;
        }

        // 3. Dynamic REQUEST_BINDER broadcast to official Shizuku + any installed Shizuku fork
        IBinder fromBroadcast = requestBroadcastBinder(context, pkg, timeoutMs);
        if (fromBroadcast != null && fromBroadcast.pingBinder()) {
            onBinderReceived(fromBroadcast, pkg);
            return fromBroadcast;
        }

        return null;
    }

    /** Ensures {@code attachApplication} succeeded and permission is granted (requesting it if needed). */
    public static boolean ensurePermission(IBinder binder, String packageName, long waitMs) {
        if (binder == null || !binder.pingBinder()) {
            return false;
        }
        String pkg = (packageName != null && !packageName.isEmpty())
                ? packageName : resolveCallingPackage(null);
        synchronized (LOCK) {
            if (!sAttached) {
                attachApplicationLocked(binder, pkg);
            }
        }
        if (checkSelfPermission(binder)) {
            return true;
        }
        if (shouldShowRationale(binder)) {
            return false;
        }
        if (waitMs <= 0L) {
            return false;
        }
        CountDownLatch latch = new CountDownLatch(1);
        sPermResult = null;
        sPermLatch = latch;
        if (!requestPermission(binder, 0)) {
            return checkSelfPermission(binder);
        }
        try {
            latch.await(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
        Boolean res = sPermResult;
        if (res != null && res.booleanValue()) {
            return true;
        }
        return checkSelfPermission(binder);
    }

    /** Standard exit code returned when a remote command exceeds its configured timeout (matches POSIX {@code timeout}). */
    public static final int EXIT_CODE_TIMEOUT = 124;

    /** Default wall-clock timeout for in-process {@link #execInProcess} calls (60 seconds). */
    public static final long DEFAULT_IN_PROCESS_TIMEOUT_MS = 60_000L;

    /**
     * Executes a shell command in-process via Sui / Shizuku / Shizuku-fork Binder.
     * Returns {@code ExecResult} with {@code error != null} ONLY when no Sui/Shizuku transport
     * is reachable or authorized, allowing callers to fall back cleanly to CLI {@code rish}.
     */
    public static ExecResult execInProcess(Context context, String cmd, long permWaitMs) {
        return execInProcess(context, cmd, permWaitMs, DEFAULT_IN_PROCESS_TIMEOUT_MS);
    }

    /** Executes a shell command in-process with an explicit wall-clock timeout ({@code <= 0} disables). */
    public static ExecResult execInProcess(Context context, String cmd, long permWaitMs, long timeoutMs) {
        String pkg = context != null ? context.getPackageName() : resolveCallingPackage(null);
        IBinder binder = acquireBinder(context, pkg, 850L);
        if (binder == null || !binder.pingBinder()) {
            return new ExecResult(-1, "", "binder_unavailable");
        }
        if (!ensurePermission(binder, pkg, permWaitMs)) {
            return new ExecResult(-1, "", "permission_denied");
        }
        ByteArrayOutputStream combined = new ByteArrayOutputStream();
        String dir = null;
        if (context != null && context.getFilesDir() != null && getServerUid(binder) == 0) {
            dir = context.getFilesDir().getAbsolutePath();
        }
        String[] argv = new String[]{"/system/bin/sh", "-c", cmd};
        String[] env = buildCleanRemoteEnv();
        try {
            int code = runRemoteProcess(binder, argv, env, dir, null, combined, combined, timeoutMs);
            String text = new String(combined.toByteArray(), StandardCharsets.UTF_8).trim();
            if (code == EXIT_CODE_TIMEOUT && text.isEmpty()) {
                text = "error: rish timed out after " + (timeoutMs / 1000L) + "s";
            }
            return new ExecResult(code, text, null);
        } catch (Throwable t) {
            return new ExecResult(-1, "", "remote_exec_failed: " + t.getMessage());
        }
    }

    /** Runs an arbitrary remote command via {@code IShizukuService.newProcess} without a timeout. */
    public static int runRemoteProcess(IBinder serviceBinder,
                                       String[] argv,
                                       String[] env,
                                       String workingDir,
                                       final InputStream stdinSrc,
                                       final OutputStream stdoutDst,
                                       final OutputStream stderrDst) throws Exception {
        return runRemoteProcess(serviceBinder, argv, env, workingDir, stdinSrc, stdoutDst, stderrDst, 0L);
    }

    /**
     * Runs an arbitrary remote command via {@code IShizukuService.newProcess} (transaction 8).
     *
     * @param timeoutMs wall-clock timeout in milliseconds; {@code <= 0} waits without a limit.
     *                  When exceeded, the remote process is destroyed and {@link #EXIT_CODE_TIMEOUT}
     *                  (124) is returned. A temporary JVM shutdown hook also destroys the remote
     *                  process if the caller receives {@code SIGTERM}/{@code SIGINT}.
     */
    public static int runRemoteProcess(IBinder serviceBinder,
                                       String[] argv,
                                       String[] env,
                                       String workingDir,
                                       final InputStream stdinSrc,
                                       final OutputStream stdoutDst,
                                       final OutputStream stderrDst,
                                       long timeoutMs) throws Exception {
        String safeDir = normalizeRemoteWorkingDir(serviceBinder, workingDir);
        final IBinder remoteProc;
        try {
            remoteProc = createRemoteProcess(serviceBinder, argv, env, safeDir);
        } catch (Throwable firstErr) {
            if (safeDir != null) {
                return runRemoteProcessWithFallbackDir(serviceBinder, argv, env, stdinSrc, stdoutDst, stderrDst, timeoutMs);
            } else {
                throw firstErr;
            }
        }
        return driveRemoteProcess(remoteProc, stdinSrc, stdoutDst, stderrDst, timeoutMs);
    }

    private static int runRemoteProcessWithFallbackDir(IBinder serviceBinder,
                                                       String[] argv,
                                                       String[] env,
                                                       InputStream stdinSrc,
                                                       OutputStream stdoutDst,
                                                       OutputStream stderrDst,
                                                       long timeoutMs) throws Exception {
        IBinder remoteProc = createRemoteProcess(serviceBinder, argv, env, null);
        return driveRemoteProcess(remoteProc, stdinSrc, stdoutDst, stderrDst, timeoutMs);
    }

    private static int driveRemoteProcess(final IBinder remoteProc,
                                          final InputStream stdinSrc,
                                          final OutputStream stdoutDst,
                                          final OutputStream stderrDst,
                                          long timeoutMs) throws Exception {
        if (remoteProc == null) {
            throw new IOException("IShizukuService.newProcess returned null");
        }

        final ParcelFileDescriptor stdinPfd = getRemoteStreamPfd(remoteProc, PROC_TRANSACTION_getOutputStream);
        final ParcelFileDescriptor stdoutPfd = getRemoteStreamPfd(remoteProc, PROC_TRANSACTION_getInputStream);
        final ParcelFileDescriptor stderrPfd = getRemoteStreamPfd(remoteProc, PROC_TRANSACTION_getErrorStream);

        final AtomicBoolean finished = new AtomicBoolean(false);
        Thread shutdownHook = new Thread(new Runnable() {
            @Override
            public void run() {
                if (finished.compareAndSet(false, true)) {
                    closeQuietly(stdinPfd);
                    destroyRemoteProcessBounded(remoteProc, 1500L);
                }
            }
        }, "AgyRishShutdown");
        boolean hookRegistered = false;
        try {
            Runtime.getRuntime().addShutdownHook(shutdownHook);
            hookRegistered = true;
        } catch (Throwable ignored) {
        }

        if (stdinSrc != null && stdinPfd != null) {
            Thread stdinThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(stdinPfd)) {
                        byte[] buf = new byte[16384];
                        int n;
                        while (!finished.get() && (n = stdinSrc.read(buf)) != -1) {
                            out.write(buf, 0, n);
                            out.flush();
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        closeQuietly(stdinPfd);
                    }
                }
            }, "AgyRishStdin");
            stdinThread.setDaemon(true);
            stdinThread.start();
        } else {
            closeQuietly(stdinPfd);
        }

        Thread outThread = startPumpThread(stdoutPfd, stdoutDst, "AgyRishStdout");
        Thread errThread = startPumpThread(stderrPfd, stderrDst, "AgyRishStderr");

        int exitCode = EXIT_CODE_TIMEOUT;
        boolean timedOut = false;
        try {
            final AtomicInteger codeBox = new AtomicInteger(-1);
            final AtomicReference<Throwable> errBox = new AtomicReference<>();
            final AtomicBoolean doneBox = new AtomicBoolean(false);
            Thread waitThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        codeBox.set(waitForRemoteProcess(remoteProc));
                    } catch (Throwable t) {
                        errBox.set(t);
                    } finally {
                        doneBox.set(true);
                    }
                }
            }, "AgyRishWait");
            waitThread.setDaemon(true);
            waitThread.start();

            try {
                if (timeoutMs > 0L) {
                    waitThread.join(timeoutMs);
                } else {
                    waitThread.join();
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                finished.set(true);
                destroyRemoteProcessBounded(remoteProc, 1500L);
                throw ie;
            }

            if (!doneBox.get()) {
                timedOut = true;
                finished.set(true);
                closeQuietly(stdinPfd);
                destroyRemoteProcessBounded(remoteProc, 1500L);
                closeQuietly(stdoutPfd);
                closeQuietly(stderrPfd);
                exitCode = EXIT_CODE_TIMEOUT;
            } else {
                Throwable err = errBox.get();
                if (err instanceof Exception) {
                    throw (Exception) err;
                } else if (err != null) {
                    throw new IOException("remote wait failed", err);
                }
                exitCode = codeBox.get();
            }
        } finally {
            finished.set(true);
            closeQuietly(stdinPfd);
            if (hookRegistered) {
                try {
                    Runtime.getRuntime().removeShutdownHook(shutdownHook);
                } catch (Throwable ignored) {
                }
            }
        }

        long drainMs = timedOut ? 250L : 3000L;
        if (outThread != null) {
            outThread.join(drainMs);
        }
        if (errThread != null) {
            errThread.join(drainMs);
        }
        if (!timedOut) {
            destroyRemoteProcessQuietly(remoteProc);
        }
        return exitCode;
    }

    public static String[] buildCleanRemoteEnv() {
        List<String> list = new ArrayList<>();
        boolean hasPath = false;
        for (Map.Entry<String, String> e : System.getenv().entrySet()) {
            String k = e.getKey();
            String v = e.getValue();
            if (k == null || v == null) continue;
            // Never leak app Bionic/glibc preload or library paths into uid=0 / uid=2000 processes
            if ("LD_PRELOAD".equals(k) || "LD_LIBRARY_PATH".equals(k) || "CLASSPATH".equals(k)) {
                continue;
            }
            if ("PATH".equals(k)) {
                hasPath = true;
                list.add("PATH=/system/bin:/system/xbin:/sbin:/vendor/bin:" + v);
            } else {
                list.add(k + "=" + v);
            }
        }
        if (!hasPath) {
            list.add("PATH=/system/bin:/system/xbin:/sbin:/vendor/bin");
        }
        return list.toArray(new String[0]);
    }

    public static String resolveCallingPackage(Context context) {
        if (context != null && context.getPackageName() != null) {
            return context.getPackageName();
        }
        String envPkg = System.getenv("RISH_APPLICATION_ID");
        if (envPkg != null && !envPkg.trim().isEmpty() && !"PKG".equals(envPkg.trim())) {
            return envPkg.trim();
        }
        try {
            IBinder pmBinder = getSystemServiceBinder("package");
            if (pmBinder != null) {
                Object ipm = Class.forName("android.content.pm.IPackageManager$Stub")
                        .getDeclaredMethod("asInterface", IBinder.class)
                        .invoke(null, pmBinder);
                Method getPkgs = ipm.getClass().getMethod("getPackagesForUid", int.class);
                String[] pkgs = (String[]) getPkgs.invoke(ipm, Os.getuid());
                if (pkgs != null && pkgs.length > 0 && pkgs[0] != null && !pkgs[0].isEmpty()) {
                    return pkgs[0];
                }
            }
        } catch (Throwable ignored) {
        }
        return "com.agy";
    }

    // ---- Binder acquisition helpers -----------------------------------------

    private static IBinder getSystemServiceBinder(String name) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method gs = sm.getDeclaredMethod("getService", String.class);
            gs.setAccessible(true);
            return (IBinder) gs.invoke(null, name);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Official Sui root bridge transaction on {@code activity} ({@code _SUI}, action 2). */
    public static IBinder requestSuiBinder() {
        IBinder am = getSystemServiceBinder("activity");
        if (am == null) {
            return null;
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SUI_BRIDGE_DESCRIPTOR);
            data.writeInt(SUI_ACTION_GET_BINDER);
            boolean ok = am.transact(SUI_BRIDGE_TRANSACTION_CODE, data, reply, 0);
            if (!ok) {
                return null;
            }
            reply.readException();
            IBinder received = reply.readStrongBinder();
            return (received != null && received.pingBinder()) ? received : null;
        } catch (Throwable ignored) {
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static IBinder requestProviderBinder(Context context, String packageName) {
        String authority = packageName + ".shizuku";
        if (context != null) {
            try {
                Bundle reply = context.getContentResolver().call(
                        Uri.parse("content://" + authority),
                        "getBinder", null, new Bundle());
                if (reply != null) {
                    IBinder raw = reply.getBinder(EXTRA_RAW_BINDER);
                    if (raw != null && raw.pingBinder()) {
                        return raw;
                    }
                }
            } catch (Throwable ignored) {
            }
            return null;
        }

        // 1. Same-UID internal relay to our live app process (<5 ms, works without ACCESS_CONTENT_PROVIDERS_EXTERNALLY)
        IBinder relayed = requestInternalRelayBinder(packageName, 250L);
        if (relayed != null && relayed.pingBinder()) {
            return relayed;
        }

        // 2. Fallback for external adb shell (uid=2000 / uid=0) invoking rish directly: query ShizukuProvider via IActivityManager
        int uid = Os.getuid();
        if (uid != 0 && uid != 2000) {
            return null;
        }
        IBinder am = getSystemServiceBinder("activity");
        if (am == null) {
            return null;
        }
        Object iam = null;
        IBinder token = new Binder();
        boolean acquired = false;
        try {
            iam = Class.forName("android.app.IActivityManager$Stub")
                    .getDeclaredMethod("asInterface", IBinder.class)
                    .invoke(null, am);
            int userId = Os.getuid() / 100000;
            Object holder = null;
            for (Method m : iam.getClass().getMethods()) {
                if ("getContentProviderExternal".equals(m.getName())) {
                    Class<?>[] pts = m.getParameterTypes();
                    if (pts.length == 4) {
                        holder = m.invoke(iam, authority, userId, token, "agy-rish");
                        break;
                    } else if (pts.length == 3) {
                        holder = m.invoke(iam, authority, userId, token);
                        break;
                    }
                }
            }
            if (holder == null) {
                return null;
            }
            acquired = true;
            Field provField = holder.getClass().getField("provider");
            Object provider = provField.get(holder);
            if (provider == null) {
                return null;
            }
            Bundle reply = invokeContentProviderCall(provider, packageName, authority, "getBinder");
            if (reply != null) {
                IBinder raw = reply.getBinder(EXTRA_RAW_BINDER);
                if (raw != null && raw.pingBinder()) {
                    return raw;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (acquired && iam != null) {
                try {
                    for (Method m : iam.getClass().getMethods()) {
                        if ("removeContentProviderExternal".equals(m.getName())
                                && m.getParameterTypes().length == 2) {
                            m.invoke(iam, authority, token);
                            break;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static IBinder requestInternalRelayBinder(String packageName, long timeoutMs) {
        String token = readRelayToken(packageName);
        if (token == null || token.isEmpty()) {
            return null;
        }
        final IBinder[] holder = new IBinder[1];
        final CountDownLatch latch = new CountDownLatch(1);

        Binder replyBinder = new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                    throws RemoteException {
                if (code == 1) {
                    IBinder b = data.readStrongBinder();
                    if (b != null && b.pingBinder()) {
                        holder[0] = b;
                    }
                    latch.countDown();
                    return true;
                }
                if (code == 2) {
                    // Live app responded immediately that no cached binder is present yet
                    latch.countDown();
                    return true;
                }
                return super.onTransact(code, data, reply, flags);
            }
        };

        Bundle bundle = new Bundle();
        bundle.putString("token", token);
        bundle.putBinder("reply_binder", replyBinder);

        Intent intent = new Intent(packageName + INTERNAL_RELAY_ACTION_SUFFIX)
                .setPackage(packageName)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND | Intent.FLAG_RECEIVER_REGISTERED_ONLY)
                .putExtra("data", bundle);

        if (!dispatchBroadcast(null, intent)) {
            return null;
        }
        try {
            latch.await(Math.max(80L, timeoutMs), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
        return holder[0];
    }

    private static String readRelayToken(String packageName) {
        List<File> candidates = new ArrayList<>();
        if (packageName != null && !packageName.isEmpty()) {
            int userId = Os.getuid() / 100000;
            candidates.add(new File("/data/user/" + userId + "/" + packageName + "/files", RELAY_TOKEN_FILENAME));
            candidates.add(new File("/data/data/" + packageName + "/files", RELAY_TOKEN_FILENAME));
        }
        String home = System.getenv("HOME");
        if (home != null && !home.isEmpty()) {
            candidates.add(new File(home, RELAY_TOKEN_FILENAME));
        }
        for (File f : candidates) {
            if (f.isFile() && f.canRead()) {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                    String line = br.readLine();
                    if (line != null && !line.trim().isEmpty()) {
                        return line.trim();
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static Bundle invokeContentProviderCall(Object provider, String callingPkg,
                                                    String authority, String method) {
        Bundle extras = new Bundle();
        for (Method m : provider.getClass().getMethods()) {
            if (!"call".equals(m.getName())) continue;
            Class<?>[] pts = m.getParameterTypes();
            try {
                if (pts.length == 4 && pts[0] == String.class) {
                    // Android 10 (API 29): call(callingPkg, method, arg, extras)
                    return (Bundle) m.invoke(provider, callingPkg, method, null, extras);
                }
                if (pts.length == 5 && pts[0] == String.class && pts[1] == String.class) {
                    // Android 11 (API 30): call(callingPkg, attributionTag, authority, method, arg, extras) or 5-arg
                    return (Bundle) m.invoke(provider, callingPkg, authority, method, null, extras);
                }
                if (pts.length == 6 && pts[0] == String.class) {
                    // Android 11 (API 30): call(callingPkg, featureId, authority, method, arg, extras)
                    return (Bundle) m.invoke(provider, callingPkg, null, authority, method, null, extras);
                }
                if (pts.length == 5 && pts[0].getName().equals("android.content.AttributionSource")) {
                    // Android 12+ (API 31+): call(AttributionSource, authority, method, arg, extras)
                    Class<?> asBuilderCls = Class.forName("android.content.AttributionSource$Builder");
                    Object builder = asBuilderCls.getConstructor(int.class).newInstance(Os.getuid());
                    asBuilderCls.getMethod("setPackageName", String.class).invoke(builder, callingPkg);
                    Object attrSrc = asBuilderCls.getMethod("build").invoke(builder);
                    return (Bundle) m.invoke(provider, attrSrc, authority, method, null, extras);
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static IBinder requestBroadcastBinder(Context context, String callingPkg, long timeoutMs) {
        final IBinder[] holder = new IBinder[1];
        final CountDownLatch latch = new CountDownLatch(1);

        Binder receiverBinder = new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                    throws RemoteException {
                if (code == 1) {
                    IBinder b = data.readStrongBinder();
                    if (b != null && b.pingBinder()) {
                        holder[0] = b;
                        latch.countDown();
                    }
                    return true;
                }
                return super.onTransact(code, data, reply, flags);
            }
        };

        Bundle bundle = new Bundle();
        bundle.putBinder("binder", receiverBinder);

        Set<String> targets = discoverShizukuManagerPackages(context, callingPkg);
        if (targets.isEmpty()) {
            return null;
        }
        boolean sentAny = false;

        for (String targetPkg : targets) {
            Intent intent = new Intent(ACTION_REQUEST_BINDER)
                    .setPackage(targetPkg)
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    .putExtra("data", bundle);
            if (dispatchBroadcast(context, intent)) {
                sentAny = true;
            }
        }

        // Also send an un-packaged broadcast for dynamically-registered Shizuku fork receivers
        Intent implicit = new Intent(ACTION_REQUEST_BINDER)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                .putExtra("data", bundle);
        if (dispatchBroadcast(context, implicit)) {
            sentAny = true;
        }

        if (!sentAny) {
            return null;
        }

        try {
            latch.await(Math.max(250L, timeoutMs), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
        return holder[0];
    }

    private static boolean dispatchBroadcast(Context context, Intent intent) {
        if (context != null) {
            try {
                context.sendBroadcast(intent);
                return true;
            } catch (Throwable ignored) {
            }
        }
        IBinder am = getSystemServiceBinder("activity");
        if (am == null) {
            return false;
        }
        try {
            Object iam = Class.forName("android.app.IActivityManager$Stub")
                    .getDeclaredMethod("asInterface", IBinder.class)
                    .invoke(null, am);
            int userId = Os.getuid() / 100000;
            for (Method m : iam.getClass().getMethods()) {
                if ("broadcastIntentWithFeature".equals(m.getName())
                        && m.getParameterTypes().length == 16) {
                    m.invoke(iam, null, null, intent, null, null, 0, null, null,
                            null, null, null, -1, null, false, false, userId);
                    return true;
                }
            }
            for (Method m : iam.getClass().getMethods()) {
                if ("broadcastIntent".equals(m.getName())
                        && m.getParameterTypes().length == 13) {
                    m.invoke(iam, null, intent, null, null, 0, null, null,
                            null, -1, null, false, false, userId);
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static Set<String> discoverShizukuManagerPackages(Context context, String callingPkg) {
        Set<String> pkgs = new LinkedHashSet<>();

        Intent probe = new Intent(ACTION_REQUEST_BINDER);
        if (context != null) {
            try {
                PackageManager pm = context.getPackageManager();
                try {
                    if (pm.getPackageInfo(DEFAULT_SHIZUKU_PKG, 0) != null) {
                        pkgs.add(DEFAULT_SHIZUKU_PKG);
                    }
                } catch (Throwable ignored) {
                }
                List<ResolveInfo> receivers = pm.queryBroadcastReceivers(probe, 0);
                if (receivers != null) {
                    for (ResolveInfo ri : receivers) {
                        if (ri != null && ri.activityInfo != null
                                && ri.activityInfo.packageName != null) {
                            pkgs.add(ri.activityInfo.packageName);
                        }
                    }
                }
                List<ResolveInfo> acts = pm.queryIntentActivities(probe, 0);
                if (acts != null) {
                    for (ResolveInfo ri : acts) {
                        if (ri != null && ri.activityInfo != null
                                && ri.activityInfo.packageName != null) {
                            pkgs.add(ri.activityInfo.packageName);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        } else {
            // Standalone app_process discovery via IPackageManager
            try {
                IBinder pmBinder = getSystemServiceBinder("package");
                if (pmBinder != null) {
                    Object ipm = Class.forName("android.content.pm.IPackageManager$Stub")
                            .getDeclaredMethod("asInterface", IBinder.class)
                            .invoke(null, pmBinder);
                    int userId = Os.getuid() / 100000;
                    for (Method m : ipm.getClass().getMethods()) {
                        if ("getPackageInfo".equals(m.getName())
                                && m.getParameterTypes().length == 3
                                && m.getParameterTypes()[0] == String.class) {
                            try {
                                Object pi = (m.getParameterTypes()[1] == long.class)
                                        ? m.invoke(ipm, DEFAULT_SHIZUKU_PKG, Long.valueOf(0L), userId)
                                        : m.invoke(ipm, DEFAULT_SHIZUKU_PKG, Integer.valueOf(0), userId);
                                if (pi != null) {
                                    pkgs.add(DEFAULT_SHIZUKU_PKG);
                                }
                            } catch (Throwable ignored) {
                            }
                            break;
                        }
                    }
                    for (Method m : ipm.getClass().getMethods()) {
                        if ("queryIntentReceivers".equals(m.getName())
                                && m.getParameterTypes().length == 4) {
                            Object slice = (m.getParameterTypes()[2] == long.class)
                                    ? m.invoke(ipm, probe, null, Long.valueOf(0L), userId)
                                    : m.invoke(ipm, probe, null, Integer.valueOf(0), userId);
                            if (slice != null) {
                                List<?> list = (List<?>) slice.getClass().getMethod("getList").invoke(slice);
                                if (list != null) {
                                    for (Object item : list) {
                                        if (item instanceof ResolveInfo) {
                                            ResolveInfo ri = (ResolveInfo) item;
                                            if (ri.activityInfo != null && ri.activityInfo.packageName != null) {
                                                pkgs.add(ri.activityInfo.packageName);
                                            }
                                        }
                                    }
                                }
                            }
                            break;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        // Also load any cached Shizuku/fork packages saved by the app process
        File cacheFile = getPackageCacheFile(context, callingPkg);
        if (cacheFile != null && cacheFile.isFile()) {
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(new FileInputStream(cacheFile), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String trimmed = line.trim();
                    if (!trimmed.isEmpty()) {
                        pkgs.add(trimmed);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        pkgs.remove(callingPkg);
        return pkgs;
    }

    private static void cacheDiscoveredManagerPackages(Context context) {
        try {
            String ownPkg = context.getPackageName();
            Set<String> found = discoverShizukuManagerPackages(context, ownPkg);
            File cacheFile = getPackageCacheFile(context, ownPkg);
            if (cacheFile == null) return;
            StringBuilder sb = new StringBuilder();
            for (String p : found) {
                sb.append(p).append('\n');
            }
            try (FileOutputStream fos = new FileOutputStream(cacheFile)) {
                fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
        }
    }

    private static File getPackageCacheFile(Context context, String callingPkg) {
        if (context != null && context.getFilesDir() != null) {
            return new File(context.getFilesDir(), ".agy_shizuku_pkgs");
        }
        String home = System.getenv("HOME");
        if (home != null && !home.isEmpty()) {
            return new File(home, ".agy_shizuku_pkgs");
        }
        if (callingPkg != null && !callingPkg.isEmpty()) {
            File d = new File("/data/user/0/" + callingPkg + "/files");
            if (d.isDirectory()) {
                return new File(d, ".agy_shizuku_pkgs");
            }
        }
        return null;
    }

    // ---- IShizukuService / IRemoteProcess AIDL transactions -----------------

    private static void attachApplicationLocked(IBinder binder, String packageName) {
        Bundle args = new Bundle();
        args.putInt(KEY_ATTACH_API_VERSION, SERVER_API_VERSION);
        args.putString(KEY_ATTACH_PACKAGE_NAME, packageName);

        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SHIZUKU_DESCRIPTOR);
            data.writeStrongBinder(APPLICATION_CALLBACK);
            data.writeInt(1);
            args.writeToParcel(data, 0);
            if (binder.transact(TRANSACTION_attachApplicationV13, data, reply, 0)) {
                reply.readException();
                sAttached = true;
                return;
            }
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }

        // Legacy Shizuku v11-v12 attachApplication fallback
        Parcel d2 = Parcel.obtain();
        Parcel r2 = Parcel.obtain();
        try {
            d2.writeInterfaceToken(SHIZUKU_DESCRIPTOR);
            d2.writeStrongBinder(APPLICATION_CALLBACK);
            d2.writeString(packageName);
            if (binder.transact(TRANSACTION_attachApplicationV11, d2, r2, 0)) {
                r2.readException();
                sAttached = true;
            }
        } catch (Throwable ignored) {
        } finally {
            d2.recycle();
            r2.recycle();
        }
    }

    public static boolean checkSelfPermission(IBinder binder) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SHIZUKU_DESCRIPTOR);
            if (binder.transact(TRANSACTION_checkSelfPermission, data, reply, 0)) {
                reply.readException();
                boolean allowed = reply.readInt() != 0;
                if (allowed) {
                    sBindPermGranted = true;
                }
                return allowed;
            }
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
        return sBindPermGranted;
    }

    private static boolean shouldShowRationale(IBinder binder) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SHIZUKU_DESCRIPTOR);
            if (binder.transact(TRANSACTION_shouldShowRationale, data, reply, 0)) {
                reply.readException();
                return reply.readInt() != 0;
            }
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
        return sBindShouldShowRationale;
    }

    private static boolean requestPermission(IBinder binder, int requestCode) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SHIZUKU_DESCRIPTOR);
            data.writeInt(requestCode);
            if (binder.transact(TRANSACTION_requestPermission, data, reply, 0)) {
                reply.readException();
                return true;
            }
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
        return false;
    }

    public static int getServerUid(IBinder binder) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SHIZUKU_DESCRIPTOR);
            if (binder.transact(TRANSACTION_getUid, data, reply, 0)) {
                reply.readException();
                return reply.readInt();
            }
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
        return -1;
    }

    public static int getServerVersion(IBinder binder) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SHIZUKU_DESCRIPTOR);
            if (binder.transact(TRANSACTION_getVersion, data, reply, 0)) {
                reply.readException();
                return reply.readInt();
            }
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
        return -1;
    }

    private static String normalizeRemoteWorkingDir(IBinder serviceBinder, String dir) {
        if (dir == null || dir.isEmpty()) {
            return null;
        }
        // App-private /data/user/0/<pkg> is 0700 (inaccessible to uid=2000 ADB Shizuku);
        // only preserve app-private cwd when the server runs as root (uid=0, e.g. Sui).
        if ((dir.startsWith("/data/user/") || dir.startsWith("/data/data/"))
                && getServerUid(serviceBinder) != 0) {
            return null;
        }
        return dir;
    }

    private static IBinder createRemoteProcess(IBinder binder, String[] cmd, String[] env, String dir)
            throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SHIZUKU_DESCRIPTOR);
            data.writeStringArray(cmd);
            data.writeStringArray(env);
            data.writeString(dir);
            binder.transact(TRANSACTION_newProcess, data, reply, 0);
            reply.readException();
            return reply.readStrongBinder();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static ParcelFileDescriptor getRemoteStreamPfd(IBinder remoteProc, int transactionCode)
            throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(REMOTE_PROCESS_DESCRIPTOR);
            remoteProc.transact(transactionCode, data, reply, 0);
            reply.readException();
            if (reply.readInt() != 0) {
                return ParcelFileDescriptor.CREATOR.createFromParcel(reply);
            }
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static int waitForRemoteProcess(IBinder remoteProc) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(REMOTE_PROCESS_DESCRIPTOR);
            remoteProc.transact(PROC_TRANSACTION_waitFor, data, reply, 0);
            reply.readException();
            return reply.readInt();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static void destroyRemoteProcessBounded(final IBinder remoteProc, long maxWaitMs) {
        if (remoteProc == null) return;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                destroyRemoteProcessQuietly(remoteProc);
            }
        }, "AgyRishDestroy");
        t.setDaemon(true);
        t.start();
        try {
            t.join(maxWaitMs);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static void destroyRemoteProcessQuietly(IBinder remoteProc) {
        if (remoteProc == null || !remoteProc.pingBinder()) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(REMOTE_PROCESS_DESCRIPTOR);
            remoteProc.transact(PROC_TRANSACTION_destroy, data, reply, 0);
            reply.readException();
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static Thread startPumpThread(final ParcelFileDescriptor pfd,
                                          final OutputStream target,
                                          String threadName) {
        if (pfd == null) {
            return null;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (target != null) {
                            synchronized (target) {
                                target.write(buf, 0, n);
                                target.flush();
                            }
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    closeQuietly(pfd);
                }
            }
        }, threadName);
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static void closeQuietly(ParcelFileDescriptor pfd) {
        if (pfd != null) {
            try {
                pfd.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
