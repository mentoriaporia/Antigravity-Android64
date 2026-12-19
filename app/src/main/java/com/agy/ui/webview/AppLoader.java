package com.agy.ui.webview;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.util.Log;
import android.webkit.WebView;

import com.agy.bridge.AndroidBridge;
import com.agy.theme.ThemeManager;
import com.agy.util.AssetReader;

/**
 * Loads our asset UI (assets/web/index.html) with the app config injected ahead
 * of every app script, based at the core's https origin so relative assets and
 * ConnectRPC are same-origin.
 */
public final class AppLoader {

    private static final String TAG = "WebViewHost";
    private static final String APP_ASSET = "web/index.html";
    private static final String CACHE_PREFS = "agy_webview_cache";
    private static final String KEY_LAST_CLEAR_STAMP = "last_clear_stamp";

    private AppLoader() {
    }

    public static void load(Context context, WebView webView, ThemeManager theme,
                            AndroidBridge bridge) {
        String html = AssetReader.readString(context, APP_ASSET);
        if (html == null) {
            Log.e(TAG, "cannot read " + APP_ASSET + "; UI not loaded");
            return;
        }
        int port = bridge.getEnginePort();
        // Paint the WebView in the persisted theme BEFORE loading so any frame
        // shown under the fading splash matches the in-app background (no
        // white/dark mismatch flash).
        if (theme != null) {
            theme.applyToWebView(webView);
        }
        String hostTheme;
        if (theme != null && theme.mode() == com.agy.theme.ThemeColors.MODE_DARK) {
            hostTheme = "dark";
        } else if (theme != null && theme.mode() == com.agy.theme.ThemeColors.MODE_LIGHT) {
            hostTheme = "light";
        } else {
            hostTheme = "system";
        }
        String origin = "https://127.0.0.1:" + port + "/";
        String historyUrl = origin + "?hostTheme=" + hostTheme + "&wsTransport=3";
        clearCacheOncePerInstall(context, webView);
        webView.loadDataWithBaseURL(origin, AppHtmlInjector.inject(html, bridge, theme),
                "text/html", "UTF-8", historyUrl);
    }

    /**
     * Clears WebView disk HTTP cache once per APK install/update rather than on
     * every cold start so long-lived remote static assets (Google Fonts, CDN
     * icons) remain cached across launches. Local web/ assets already send
     * Cache-Control: no-cache in LocalAssetServer.
     */
    @SuppressWarnings("deprecation")
    private static void clearCacheOncePerInstall(Context context, WebView webView) {
        try {
            PackageInfo pi = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            String stamp = pi.versionCode + ":" + pi.lastUpdateTime;
            SharedPreferences prefs = context.getSharedPreferences(
                    CACHE_PREFS, Context.MODE_PRIVATE);
            if (!stamp.equals(prefs.getString(KEY_LAST_CLEAR_STAMP, ""))) {
                webView.clearCache(true);
                prefs.edit().putString(KEY_LAST_CLEAR_STAMP, stamp).apply();
                Log.i(TAG, "cleared WebView disk cache for install stamp " + stamp);
            }
        } catch (Exception e) {
            Log.w(TAG, "could not verify WebView cache stamp; skipping disk clear", e);
        }
    }
}
