/** Composer-side callbacks for the mod's per-chat settings rows. */
public final class HermesSettings {

    /** Row toggle: persists the auto-download preference. */
    public static boolean isAutoDownload() {
        return hermesmod.ModState.autoDownload;
    }

    public static void setAutoDownload(boolean on) {
        hermesmod.ModState.setAutoDownload(on);
        toast(on ? "Auto-download on" : "Auto-download off");
    }

    /** Compose has no state handle for a mod-owned flag, so confirm the tap directly. */
    public static void toast(final String msg) {
        final android.content.Context ctx = hermesmod.ModState.app();
        if (ctx == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show());
    }

    private HermesSettings() {}
}
