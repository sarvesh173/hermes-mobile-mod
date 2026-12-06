/** Compose onCheckedChange for the mod's auto-download row: Boolean -> Unit. */
public final class HermesAutoDownloadToggle implements w16 {
    @Override
    public Object invoke(Object value) {
        boolean on = value instanceof Boolean && (Boolean) value;
        HermesSettings.setAutoDownload(on);
        return null;
    }
}
