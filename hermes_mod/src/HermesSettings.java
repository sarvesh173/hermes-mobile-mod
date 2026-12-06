/** Composer-side callbacks for the mod's per-chat settings rows. */
public final class HermesSettings {

    /** Row toggle: persists the auto-download preference. */
    public static boolean isAutoDownload() {
        return hermesmod.ModState.autoDownload;
    }

    public static void setAutoDownload(boolean on) {
        hermesmod.ModState.setAutoDownload(on);
    }

    private HermesSettings() {}
}
