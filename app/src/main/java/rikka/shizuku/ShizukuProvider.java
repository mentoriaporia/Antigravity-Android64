package rikka.shizuku;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;

import com.agy.shell.ShizukuBinderClient;

import moe.shizuku.api.BinderContainer;

/**
 * Standard Shizuku V3 {@link ContentProvider} endpoint ({@code <applicationId>.shizuku}).
 * Enables automatic app discovery and binder push across official Shizuku, all Shizuku forks,
 * and Rikka's root-backed Sui module, while sharing the live {@link IBinder} with child
 * {@code app_process} CLI {@code rish} invocations running under the same app UID.
 */
public class ShizukuProvider extends ContentProvider {

    private static final String TAG = "ShizukuProvider";

    public static final String METHOD_SEND_BINDER = "sendBinder";
    public static final String METHOD_GET_BINDER = "getBinder";
    public static final String EXTRA_BINDER = "moe.shizuku.privileged.api.intent.extra.BINDER";
    public static final String EXTRA_RAW_BINDER = "agy_raw_binder";

    @Override
    public void attachInfo(Context context, ProviderInfo info) {
        super.attachInfo(context, info);
        if (info != null && info.multiprocess) {
            throw new IllegalStateException("android:multiprocess must be false");
        }
    }

    @Override
    public boolean onCreate() {
        Context ctx = getContext();
        if (ctx != null) {
            ShizukuBinderClient.registerInternalBinderRelay(ctx);
            ShizukuBinderClient.initFromProviderAsync(ctx);
        }
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (method == null) {
            return null;
        }
        Context ctx = getContext();
        String pkg = ctx != null ? ctx.getPackageName() : "com.agy";
        if (METHOD_SEND_BINDER.equals(method)) {
            if (ctx != null) {
                ShizukuBinderClient.registerInternalBinderRelay(ctx);
            }
            if (extras == null) {
                return null;
            }
            try {
                extras.setClassLoader(BinderContainer.class.getClassLoader());
                IBinder received = null;
                BinderContainer container = extras.getParcelable(EXTRA_BINDER);
                if (container != null && container.binder != null) {
                    received = container.binder;
                } else {
                    received = extras.getBinder("binder");
                }
                if (received != null && received.pingBinder()) {
                    Log.i(TAG, "Received Shizuku-compatible binder via ShizukuProvider");
                    ShizukuBinderClient.onBinderReceived(received, pkg);
                }
            } catch (Throwable t) {
                Log.w(TAG, "handleSendBinder failed: " + t.getMessage());
            }
            return new Bundle();
        }
        if (METHOD_GET_BINDER.equals(method)) {
            IBinder binder = ShizukuBinderClient.getCachedOrSuiBinder(pkg);
            if (binder == null || !binder.pingBinder()) {
                return null;
            }
            Bundle reply = new Bundle();
            reply.putParcelable(EXTRA_BINDER, new BinderContainer(binder));
            reply.putBinder(EXTRA_RAW_BINDER, binder);
            return reply;
        }
        return null;
    }

    @Override
    public final Cursor query(Uri uri, String[] projection, String selection,
                              String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public final String getType(Uri uri) {
        return null;
    }

    @Override
    public final Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public final int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public final int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
