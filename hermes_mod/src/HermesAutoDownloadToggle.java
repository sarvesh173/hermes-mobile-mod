/** Compose onCheckedChange for the mod's auto-download row: Boolean -> Unit. */
public final class HermesAutoDownloadToggle implements w16 {

    @Override
    public Object invoke(Object value) {
        // The app's Compose sheet cannot observe a mod-owned flag (we own no Compose state),
        // so a bare switch would look stuck and need several taps. A single tap opens an
        // explicit, app-styled confirmation card: immediate result, no stray toast.
        showDialog();
        return null;
    }

    private static void showDialog() {
        android.app.Activity act = ai.nousresearch.hermes.mobile.HermesModHelper.getTopActivity();
        if (act == null || act.isFinishing()) return;
        final android.content.Context ctx = act;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                boolean on = hermesmod.ModState.autoDownload;
                float d = ctx.getResources().getDisplayMetrics().density;

                android.widget.LinearLayout card = new android.widget.LinearLayout(ctx);
                card.setOrientation(android.widget.LinearLayout.VERTICAL);
                card.setPadding((int) (22 * d), (int) (20 * d), (int) (22 * d), (int) (16 * d));
                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                bg.setColor(0xFFFFFFFF);
                bg.setCornerRadius(18 * d);
                bg.setStroke((int) d, 0xFFE3E3DC);
                card.setBackground(bg);

                android.widget.TextView title = new android.widget.TextView(ctx);
                title.setText("Auto-download audio");
                title.setTextColor(0xFF242523);
                title.setTextSize(16);
                title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                card.addView(title);

                android.widget.TextView body = new android.widget.TextView(ctx);
                body.setText(on
                        ? "Each reply's voice is saved in the background, so playback starts instantly. Turn it off to download only when you tap Speak."
                        : "Voice is downloaded only when you tap Speak. Turn it on to save each reply's audio in the background.");
                body.setTextColor(0xFF777872);
                body.setTextSize(13);
                body.setLineSpacing(0, 1.15f);
                android.widget.LinearLayout.LayoutParams blp =
                        new android.widget.LinearLayout.LayoutParams(-1, -2);
                blp.topMargin = (int) (10 * d);
                card.addView(body, blp);

                android.widget.LinearLayout actions = new android.widget.LinearLayout(ctx);
                actions.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                actions.setGravity(android.view.Gravity.END);
                android.widget.LinearLayout.LayoutParams alp =
                        new android.widget.LinearLayout.LayoutParams(-1, -2);
                alp.topMargin = (int) (22 * d);
                card.addView(actions, alp);

                android.widget.TextView close = pill(ctx, "Close", 0xFFF2F2F7, 0xFF777872, d);
                android.widget.LinearLayout.LayoutParams clp =
                        new android.widget.LinearLayout.LayoutParams(-2, (int) (44 * d));
                actions.addView(close, clp);

                android.widget.TextView action = pill(ctx, on ? "Turn off" : "Turn on",
                        0xFF0000E8, 0xFFFFFFFF, d);
                android.widget.LinearLayout.LayoutParams nlp =
                        new android.widget.LinearLayout.LayoutParams(-2, (int) (44 * d));
                nlp.leftMargin = (int) (8 * d);
                actions.addView(action, nlp);

                android.app.Dialog dialog = new android.app.Dialog(ctx,
                        android.R.style.Theme_Translucent_NoTitleBar);
                dialog.setContentView(card);
                dialog.setCanceledOnTouchOutside(true);
                close.setOnClickListener(v -> dialog.dismiss());
                action.setOnClickListener(v -> {
                    hermesmod.ModState.setAutoDownload(!on);
                    dialog.dismiss();
                });
                dialog.show();
            } catch (Throwable ignored) {}
        });
    }

    private static android.widget.TextView pill(android.content.Context ctx, String text,
                                                int bgColor, int textColor, float d) {
        android.widget.TextView tv = new android.widget.TextView(ctx);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(13);
        tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        tv.setGravity(android.view.Gravity.CENTER);
        tv.setIncludeFontPadding(false);
        tv.setPadding((int) (16 * d), 0, (int) (16 * d), 0);
        tv.setMinHeight((int) (44 * d));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(20 * d);
        tv.setBackground(bg);
        return tv;
    }
}
