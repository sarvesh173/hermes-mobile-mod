package hermesmod;

import android.app.Application;
import android.content.SharedPreferences;

/** Mod-owned state. Ships only in classes4.dex, never as a stub (no app class shadowing). */
public final class ModState {
    private static final String FILE = "hermes_mod_state";
    private static final String KEY_AUTO = "auto_download";
    public static volatile boolean autoDownload = true;
    private static volatile SharedPreferences sPrefs;
    private static volatile Application sApp;
    // App Compose snapshot state backing the toggle so the thumb animates on the first tap.
    private static volatile Object sAutoState;

    public static void init(Application app) {
        if (app == null) return;
        sApp = app;
        try {
            sPrefs = app.getSharedPreferences(FILE, 0);
            autoDownload = sPrefs.getBoolean(KEY_AUTO, true);
        } catch (Throwable ignored) {}
        // Create the snapshot state on the main thread (Compose snapshot writes are main-safe there).
        try {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                try {
                    sAutoState = Class.forName("f68").getMethod("B", Object.class)
                            .invoke(null, Boolean.valueOf(autoDownload));
                } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }

    public static boolean isAutoDownload() {
        try {
            Object st = sAutoState;
            if (st != null) {
                Object v = st.getClass().getMethod("getValue").invoke(st);
                if (v instanceof Boolean) return (Boolean) v;
            }
        } catch (Throwable ignored) {}
        return autoDownload;
    }

    public static void setAutoDownload(final boolean on) {
        autoDownload = on;
        try { if (sPrefs != null) sPrefs.edit().putBoolean(KEY_AUTO, on).apply(); } catch (Throwable ignored) {}
        try {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                try {
                    Object st = sAutoState;
                    if (st != null) st.getClass().getMethod("setValue", Object.class)
                            .invoke(st, Boolean.valueOf(on));
                } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }

    public static Application app() { return sApp; }

    private ModState() {}
}
