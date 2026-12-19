package com.agy.i18n;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.Locale;

/**
 * Persists and resolves the user's UI language preference
 * ("auto", "en", "es", "ru", "ar", "zh-cn", "zh-tw")
 * across both the Web UI and native Android overlays/notifications.
 */
public final class AppLanguageManager {

    private static final String PREFS_NAME = "agy_i18n_prefs";
    private static final String KEY_LANG_MODE = "app_language";

    private AppLanguageManager() {
    }

    public static String normalizeMode(String mode) {
        if (mode == null) {
            return "auto";
        }
        String m = mode.trim().toLowerCase(Locale.US).replace('_', '-');
        if ("en".equals(m) || "es".equals(m) || "ru".equals(m) || "ar".equals(m)
                || "zh-cn".equals(m) || "zh-tw".equals(m) || "auto".equals(m)) {
            return m;
        }
        if (m.startsWith("ru")) {
            return "ru";
        }
        if ("zh-hk".equals(m) || "zh-mo".equals(m) || m.contains("hant")) {
            return "zh-tw";
        }
        if (m.startsWith("zh")) {
            return "zh-cn";
        }
        return "auto";
    }

    public static String getMode(Context context) {
        if (context == null) {
            return "auto";
        }
        try {
            SharedPreferences sp = context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            return normalizeMode(sp.getString(KEY_LANG_MODE, "auto"));
        } catch (Throwable ignored) {
            return "auto";
        }
    }

    public static boolean setMode(Context context, String mode) {
        if (context == null) {
            return false;
        }
        String clean = normalizeMode(mode);
        try {
            context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_LANG_MODE, clean)
                    .apply();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String resolveLanguage(Context context) {
        String mode = getMode(context);
        if (!"auto".equals(mode)) {
            return mode;
        }
        try {
            Locale loc = Locale.getDefault();
            String sys = loc.getLanguage();
            if (sys != null) {
                String lower = sys.trim().toLowerCase(Locale.US);
                if (lower.startsWith("ar")) {
                    return "ar";
                }
                if (lower.startsWith("es")) {
                    return "es";
                }
                if (lower.startsWith("ru")) {
                    return "ru";
                }
                if (lower.startsWith("zh")) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        String script = loc.getScript();
                        if (script != null && "hant".equalsIgnoreCase(script.trim())) {
                            return "zh-tw";
                        }
                        if (script != null && "hans".equalsIgnoreCase(script.trim())) {
                            return "zh-cn";
                        }
                    }
                    String country = loc.getCountry();
                    if ("TW".equalsIgnoreCase(country)
                            || "HK".equalsIgnoreCase(country)
                            || "MO".equalsIgnoreCase(country)) {
                        return "zh-tw";
                    }
                    return "zh-cn";
                }
            }
        } catch (Throwable ignored) {
        }
        return "en";
    }

    public static boolean isRtl(Context context) {
        return "ar".equals(resolveLanguage(context));
    }

    public static String tr(Context context, String en, String es, String ar) {
        return tr(context, en, es, ar, en, en, en);
    }

    public static String tr(Context context, String en, String es, String ar, String zhCn, String zhTw) {
        return tr(context, en, es, ar, zhCn, zhTw, en);
    }

    public static String tr(Context context, String en, String es, String ar,
                            String zhCn, String zhTw, String ru) {
        String lang = resolveLanguage(context);
        if ("ar".equals(lang)) {
            return ar;
        }
        if ("es".equals(lang)) {
            return es;
        }
        if ("ru".equals(lang)) {
            return ru != null ? ru : en;
        }
        if ("zh-tw".equals(lang)) {
            return zhTw != null ? zhTw : en;
        }
        if ("zh-cn".equals(lang)) {
            return zhCn != null ? zhCn : en;
        }
        return en;
    }
}
