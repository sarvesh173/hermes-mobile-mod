/** Composer-side callbacks for the mod's per-chat settings rows. */
public final class HermesSettings {

    /** Row toggle: persists the auto-download preference. */
    public static boolean isAutoDownload() {
        return hermesmod.ModState.isAutoDownload();
    }

    public static void setAutoDownload(boolean on) {
        hermesmod.ModState.setAutoDownload(on);
    }

    /** Compose has no state handle for a mod-owned flag, so confirm the tap directly. */
    public static void toast(final String msg) {
        if (msg == null) return;
        try {
            // Resolve the context on main at show time (application context is the safe one
            // for Toast); an uncaught throw inside this runnable would crash the main thread.
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                try {
                    android.content.Context ctx = hermesmod.ModState.app();
                    if (ctx != null) {
                        ctx = ctx.getApplicationContext();
                        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show();
                    }
                } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }

    private HermesSettings() {}
}
