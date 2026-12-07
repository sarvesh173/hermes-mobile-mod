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

    public static void init(Application app) {
        if (app == null) return;
        sApp = app;
        try {
            sPrefs = app.getSharedPreferences(FILE, 0);
            autoDownload = sPrefs.getBoolean(KEY_AUTO, true);
        } catch (Throwable ignored) {}
    }

    public static void setAutoDownload(boolean on) {
        autoDownload = on;
        try { if (sPrefs != null) sPrefs.edit().putBoolean(KEY_AUTO, on).apply(); } catch (Throwable ignored) {}
    }

    public static Application app() { return sApp; }

    private ModState() {}
}
