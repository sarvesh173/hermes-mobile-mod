/** Compose onCheckedChange for the mod's auto-download row: Boolean -> Unit. */
public final class HermesAutoDownloadToggle implements w16 {

    @Override
    public Object invoke(Object value) {
        // The app's Compose sheet cannot observe a mod-owned flag (we own no Compose state),
        // so a bare switch looks stuck and needs several taps. Show an explicit dialog instead:
        // one tap, immediate result, no stray toast.
        showDialog();
        return null;
    }

    private static void showDialog() {
        final android.content.Context ctx = hermesmod.ModState.app();
        if (ctx == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                boolean on = hermesmod.ModState.autoDownload;
                android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(ctx);
                b.setTitle("Auto-download audio");
                b.setMessage(on
                        ? "Each reply's voice is downloaded and saved in the background, so playback starts instantly. Turn it off to download only when you tap Speak."
                        : "Only download voice when you tap Speak. Turn it on to save each reply's audio in the background.");
                b.setPositiveButton(on ? "Turn off" : "Turn on", (d, w) -> {
                    hermesmod.ModState.setAutoDownload(!on);
                    d.dismiss();
                });
                b.setNegativeButton("Close", (d, w) -> d.dismiss());
                b.create().show();
            } catch (Throwable ignored) {}
        });
    }
}
