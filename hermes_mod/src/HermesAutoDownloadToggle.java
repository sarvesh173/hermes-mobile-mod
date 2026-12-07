/** Compose onCheckedChange for the mod's auto-download row: Boolean -> Unit. */
public final class HermesAutoDownloadToggle implements w16 {

    @Override
    public Object invoke(Object value) {
        // No dialog: showing one from a captured Activity races finish/destroy between
        // the check and the posted show(), and the Compose tap handler has no guard
        // around this call. Flip the flag directly; nothing here can throw out.
        try {
            boolean on = value instanceof Boolean
                    ? (Boolean) value
                    : !hermesmod.ModState.isAutoDownload();
            hermesmod.ModState.setAutoDownload(on);
            return c6h.a; // kotlin.Unit singleton, like HermesModAction; null NPEs Unit callers
        } catch (Throwable ignored) {
            return null;
        }
    }
}
