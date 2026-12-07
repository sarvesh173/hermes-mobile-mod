package ai.nousresearch.hermes.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.ContentValues;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.media.AudioAttributes;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class HermesModHelper {

    public interface ServerTtsFetcher {
        byte[] fetchAudio(String cleanText, String[] outMime);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXEC = Executors.newCachedThreadPool();
    private static final int TTS_CACHE_MAX = 30;
    private static final int WAVEFORM_BARS = 72;

    private static volatile Application sApp;
    private static volatile WeakReference<Activity> sTopActivity = new WeakReference<>(null);
    private static volatile boolean sInitialized = false;

    private static final Object AUDIO_LOCK = new Object();
    private static MediaPlayer sMediaPlayer;
    private static TextToSpeech sLocalTts;
    private static volatile boolean sIsPlaying = false;
    private static volatile String sPlayingKey = null;
    private static volatile int sPlayEpoch = 0;
    private static volatile String sFailedKey = null;
    private static volatile long sFailedAt = 0L;

    private static volatile View sBarView = null;
    private static volatile TextView sBarText = null;
    private static volatile View sBarPlay = null;
    private static android.graphics.drawable.Drawable sIconPlay = null;
    private static android.graphics.drawable.Drawable sIconPause = null;
    private static volatile TextView sBarSpeed = null;
    private static volatile View sBarWaveform = null;
    private static volatile Handler sBarTimer = null;
    private static volatile float sPlaybackSpeed = 1.0f;

    // Waveform + word highlight
    private static volatile float[] sWaveformData = null;
    private static volatile SpannableString sSpannableText = null;
    private static volatile int[] sWordStartOffsets = null;
    private static volatile int[] sWordEndOffsets = null;
    private static volatile int sTotalChars = 0;
    private static volatile long sAudioDurationMs = 0;
    private static volatile Handler sHighlightTimer = null;
    private static volatile int sLastHighlightedWord = -1;

    public static void init(Application app) {
        if (app == null || sInitialized) return;
        sApp = app;
        sInitialized = true;
        HermesLog.init(app);
        migrateLegacyCache(app);
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t2, e) -> {
            HermesLog.w("crash", "Uncaught in " + t2.getName(), e);
            if (prev != null) prev.uncaughtException(t2, e);
        });
        HermesLog.i("app", "mod v14 init");
        toast("Alya mod v3 active");
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity a, Bundle b) { sTopActivity = new WeakReference<>(a); }
            @Override public void onActivityStarted(Activity a) { sTopActivity = new WeakReference<>(a); }
            @Override public void onActivityResumed(Activity a) {
                sTopActivity = new WeakReference<>(a);
            }
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivityStopped(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) {
                Activity top = sTopActivity.get();
                if (top == a) sTopActivity = new WeakReference<>(null);
            }
        });
    }

    public static Activity getTopActivity() {
        return sTopActivity != null ? sTopActivity.get() : null;
    }

    private static void toast(final String msg) {
        MAIN.post(() -> {
            Context ctx = sTopActivity.get();
            if (ctx == null) ctx = sApp;
            if (ctx != null) Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show();
        });
    }

    private static String cleanForSpeech(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("(?m)^MEDIA:.*$", "")
                      .replaceAll("\\[\\[audio_as_voice\\]\\]", "")
                      .replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "")
                      .replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1")
                      .replaceAll("```[\\s\\S]*?```", " code block ")
                      .replaceAll("[`*_~>#]", " ")
                      .replaceAll("\\s+", " ")
                      .trim();
        if (s.length() > 3500) s = s.substring(0, 3500);
        return s;
    }

    public static void stopAudio() {
        hidePlaybackBar();
        stopHighlightTimer();
        clearWaveformState();
        synchronized (AUDIO_LOCK) {
            sPlayEpoch++;
            sIsPlaying = false;
            sPlayingKey = null;
            if (sMediaPlayer != null) {
                try { sMediaPlayer.stop(); } catch (Throwable ignored) {}
                try { sMediaPlayer.release(); } catch (Throwable ignored) {}
                sMediaPlayer = null;
            }
            if (sLocalTts != null) {
                try { sLocalTts.stop(); } catch (Throwable ignored) {}
            }
        }
    }

    private static void stopHighlightTimer() {
        Handler t = sHighlightTimer;
        if (t != null) {
            t.removeCallbacksAndMessages(null);
            sHighlightTimer = null;
        }
    }

    private static void clearWaveformState() {
        sWaveformData = null;
        sSpannableText = null;
        sWordStartOffsets = null;
        sWordEndOffsets = null;
        sTotalChars = 0;
        sAudioDurationMs = 0;
        sLastHighlightedWord = -1;
    }

    private static final String SPINNER_TAG = "hermes_spin";
    private static final String BAR_TAG = "hermes_bar";

    // -1 = idle (no pill), -2 = waiting for the first response byte (no real % yet), -3 = downloaded (100% held as "Done"), 0..100 = body read.
    private static final int PROGRESS_WAITING = -2;
    private static final int PROGRESS_DONE = -3;
    private static volatile int sDownloadProgress = -1;
    private static volatile int sLastPostedPct = -1;
    private static volatile int sProgressGen = 0;
    private static volatile TextView sProgressText = null;
    private static volatile Handler sProgressPulse = null;
    private static volatile int sShownPct = -1; // last integer actually painted in the pill
    private static volatile android.animation.ValueAnimator sProgressTween = null;

    public static int getDownloadProgress() { return sDownloadProgress; }

    /** Report bytes/total from any thread (HermesBridge read loop); coalesced to % steps, drawn on main. */
    public static void setDownloadProgress(int pct) {
        if (pct < PROGRESS_DONE) pct = -1;
        if (pct > 100) pct = 100;
        sDownloadProgress = pct;
        // A new download (waiting or first byte) invalidates a pending finish-hide.
        if (pct == PROGRESS_WAITING || pct == 0) sProgressGen++;
        if (pct == sLastPostedPct) return;
        sLastPostedPct = pct;
        final int p = pct;
        MAIN.post(() -> updateProgressView(p));
    }

    /** Show 100%, then "Done" for the rest of the hold, then hide (unless a new download started meanwhile). */
    public static void finishDownloadProgress() {
        setDownloadProgress(100);
        final int gen = ++sProgressGen;
        MAIN.postDelayed(() -> { if (sProgressGen == gen) setDownloadProgress(PROGRESS_DONE); }, 120);
        MAIN.postDelayed(() -> { if (sProgressGen == gen) setDownloadProgress(-1); }, 450);
    }

    private static void updateProgressView(int p) {
        try {
            Activity act = sTopActivity == null ? null : sTopActivity.get();
            FrameLayout root = act == null ? null : act.findViewById(android.R.id.content);
            if (root == null) return;
            if (p == -1) {
                stopProgressPulse();
                if (sProgressTween != null) { sProgressTween.cancel(); sProgressTween = null; }
                sProgressText = null;
                sShownPct = -1;
                final android.view.View gone = root.findViewWithTag(SPINNER_TAG);
                if (gone != null) {
                    gone.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f)
                            .setDuration(140)
                            .setInterpolator(new android.view.animation.AccelerateInterpolator())
                            .withEndAction(() -> { android.view.ViewParent par = gone.getParent(); if (par instanceof ViewGroup) ((ViewGroup) par).removeView(gone); })
                            .start();
                }
                return;
            }
            TextView tv = sProgressText;
            // The pill must live in the *current* root: after an activity recreate the cached
            // TextView is still parented to the dead hierarchy, so it would never draw again.
            if (tv == null || tv.getParent() == null || root.findViewWithTag(SPINNER_TAG) == null) {
                android.view.View old = root.findViewWithTag(SPINNER_TAG);
                if (old != null) root.removeView(old);
                float d = act.getResources().getDisplayMetrics().density;
                LinearLayout box = new LinearLayout(act);
                box.setTag(SPINNER_TAG);
                box.setGravity(android.view.Gravity.CENTER);
                box.setPadding((int) (12 * d), (int) (6 * d), (int) (12 * d), (int) (6 * d));
                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                bg.setColor(0xFFFFFFFF);
                bg.setCornerRadius(16 * d);
                bg.setStroke((int) (1 * d), 0xFFE3E3DC);
                box.setBackground(bg);
                tv = new TextView(act);
                tv.setTextColor(0xFF0000E8);
                tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                tv.setTextSize(13);
                tv.setIncludeFontPadding(false);
                tv.setGravity(android.view.Gravity.CENTER);
                tv.setMinWidth((int) (44 * d));
                // Seed real text before layout: an empty TextView paints a blank pill.
                tv.setText(p == PROGRESS_WAITING ? "Loading..." : p == PROGRESS_DONE ? "Done" : "0%");
                box.addView(tv);
                FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(-2, -2);
                flp.gravity = android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL;
                // 8dp from the window top sits under the status bar on an edge-to-edge activity, which
                // hid the digits; offset by the top inset and keep the pill above the player bar.
                android.view.WindowInsets wi = root.getRootWindowInsets();
                int insetTop = wi == null ? 0 : wi.getSystemWindowInsetTop();
                flp.topMargin = (int) (8 * d) + insetTop;
                box.setElevation(6 * d);
                box.setAlpha(0f);
                box.setScaleX(0.90f);
                box.setScaleY(0.90f);
                box.setTranslationY(-6 * d);
                root.addView(box, flp);
                box.bringToFront();
                box.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                        .setDuration(180)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .start();
                sShownPct = p == PROGRESS_WAITING || p == PROGRESS_DONE ? -1 : 0; // seed text above is "0%"
                sProgressText = tv;
            }
            if (p == PROGRESS_WAITING || p == PROGRESS_DONE) {
                if (sProgressTween != null) { sProgressTween.cancel(); sProgressTween = null; }
                stopProgressPulse();
                sShownPct = -1;
                tv.setAlpha(1f);
                tv.setText(p == PROGRESS_DONE ? "Done" : "Loading...");
                if (p == PROGRESS_WAITING) startProgressPulse(tv);
            } else {
                stopProgressPulse();
                tv.setAlpha(1f);
                // p is percent complete: 0 at start, 100 at finish. Tween only the painted digits.
                if (sShownPct < 0) { sShownPct = p; tv.setText(p + "%"); }
                else if (sShownPct != p) {
                    final TextView label = tv;
                    if (sProgressTween != null) sProgressTween.cancel();
                    android.animation.ValueAnimator a = android.animation.ValueAnimator.ofInt(sShownPct, p);
                    a.setDuration(200);
                    a.addUpdateListener(an -> {
                        if (sProgressText != label) return;
                        sShownPct = (int) an.getAnimatedValue();
                        label.setText(sShownPct + "%");
                    });
                    sProgressTween = a;
                    a.start();
                }
            }
        } catch (Throwable t) { HermesLog.w("ui", "progress pill failed", t); }
    }

    /** Phase A: no response byte yet, so pulse the label instead of inventing a percentage. */
    private static void startProgressPulse(final TextView tv) {
        stopProgressPulse();
        final Handler h = new Handler(Looper.getMainLooper());
        sProgressPulse = h;
        final long start = android.os.SystemClock.uptimeMillis();
        h.post(new Runnable() {
            @Override public void run() {
                if (sProgressPulse != h || sProgressText != tv) return;
                if (tv.getWindowToken() == null) { stopProgressPulse(); return; } // activity gone
                long t = android.os.SystemClock.uptimeMillis() - start;
                tv.setAlpha(0.65f + 0.35f * (float) ((Math.sin(t / 260.0) + 1) / 2));
                h.postDelayed(this, 16);
            }
        });
    }

    private static void stopProgressPulse() {
        Handler h = sProgressPulse;
        sProgressPulse = null;
        if (h != null) h.removeCallbacksAndMessages(null);
    }

    /** Indeterminate pill until HermesBridge's read loop reports the first real byte. */
    public static void showSpinner() { setDownloadProgress(PROGRESS_WAITING); }

    public static void hideSpinner() { setDownloadProgress(-1); }

    public static void toggleSpeak(final String rawText, final ServerTtsFetcher fetcher) {
        final String clean = cleanForSpeech(rawText);
        if (clean.isEmpty()) {
            hideSpinner();
            toast("Nothing to speak");
            return;
        }
        final String key = String.valueOf(clean.hashCode());
        final int myEpoch;
        synchronized (AUDIO_LOCK) {
            if (sIsPlaying && key.equals(sPlayingKey)) {
                stopAudio();
                hideSpinner();
                toast("Audio stopped");
                return;
            }
            stopAudio();
            showSpinner(); // every caller gets the pill, not just HermesBridge.handleAction
            sIsPlaying = true;
            sPlayingKey = key;
            myEpoch = sPlayEpoch;
        }

        HermesLog.setTtsDiag("");
        HermesLog.i("tts", "tap textLen=" + clean.length());
        EXEC.execute(() -> {
            final Context appCtx = sApp != null ? sApp : sTopActivity.get();
            final String hash = ttsHash(clean);
            if (appCtx != null && hash != null) {
                final File cached = ttsCacheFind(appCtx, hash);
                if (hasPlayableAudio(cached)) {
                    // Fast path: play the file on disk directly. No read, no rewrite, no network.
                    HermesLog.i("tts", "cache hit file=" + cached.getName() + " bytes=" + cached.length());
                    synchronized (AUDIO_LOCK) {
                        if (myEpoch != sPlayEpoch) return;
                    }
                    hideSpinner();
                    sFailedKey = null;
                    playServerBytes(null, mimeForExt(cached.getName()), myEpoch, clean, false);
                    return;
                }
            }
            final String[] mimeOut = new String[1];
            final byte[][] box = new byte[1][];
            // cloud call has no timeout of its own; don't let the spinner hang on it
            final String[] err = new String[1];
            Thread ct = new Thread(() -> {
                try {
                    if (fetcher != null) box[0] = fetcher.fetchAudio(clean, mimeOut);
                } catch (Throwable e) {
                    err[0] = e.getClass().getSimpleName() + ": " + e.getMessage();
                    HermesLog.i("tts", "cloud threw " + err[0]);
                }
            }, "hermes-tts-fetch");
            ct.setDaemon(true);
            ct.start();
            try { ct.join(195000); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            byte[] audio = box[0];
            HermesLog.i("tts", "cloud bytes=" + (audio == null ? -1 : audio.length) + (ct.isAlive() ? " (timeout)" : "") + (err[0] == null ? "" : " | " + err[0]));

            synchronized (AUDIO_LOCK) {
                if (myEpoch != sPlayEpoch) return;
            }
            if (audio != null && audio.length > 64) {
                sFailedKey = null;
                if (appCtx != null && hash != null) ttsCacheSave(appCtx, hash, audio, mimeOut[0]);
                finishDownloadProgress();
                playServerBytes(audio, mimeOut[0], myEpoch, clean, true);
            } else {
                synchronized (AUDIO_LOCK) {
                    if (myEpoch == sPlayEpoch) {
                        sIsPlaying = false;
                        sPlayingKey = null;
                    }
                }
                sFailedKey = key;
                sFailedAt = System.currentTimeMillis();
                HermesLog.i("tts", "cloud failed");
                hideSpinner();
                showRetry(rawText, fetcher);
            }
        });
    }


    private static void showRetry(final String rawText, final ServerTtsFetcher fetcher) {
        final Activity act = sTopActivity == null ? null : sTopActivity.get();
        if (act == null) return;
        MAIN.post(() -> {
            try {
                final FrameLayout root = act.findViewById(android.R.id.content);
                if (root == null || root.findViewWithTag("hermes_retry") != null) return;
                float d = act.getResources().getDisplayMetrics().density;
                LinearLayout box = new LinearLayout(act);
                box.setTag("hermes_retry");
                box.setOrientation(LinearLayout.HORIZONTAL);
                box.setGravity(android.view.Gravity.CENTER_VERTICAL);
                int pad = (int) (12 * d);
                box.setPadding(pad, pad, pad, pad);
                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                bg.setColor(0xFFFFFFFF);
                bg.setCornerRadius(18 * d);
                bg.setStroke((int) (1 * d), 0xFFE3DFEA);
                box.setBackground(bg);
                TextView tv = new TextView(act);
                String diag = HermesLog.ttsDiag();
                tv.setText(diag != null && !diag.isEmpty() ? "Audio unavailable: " + diag : "Audio unavailable");
                tv.setTextColor(0xFF1C1B1F);
                tv.setTextSize(14);
                box.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));
                TextView retry = new TextView(act);
                retry.setText("Try again");
                retry.setTextColor(0xFF4C7DF0);
                retry.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                retry.setPadding(pad, 0, 0, 0);
                retry.setOnClickListener(v -> { root.removeView(box); toggleSpeak(rawText, fetcher); });
                box.addView(retry);
                FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(-2, -2);
                flp.gravity = android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL;
                flp.topMargin = (int) (72 * d);
                root.addView(box, flp);
                MAIN.postDelayed(() -> { try { root.removeView(box); } catch (Throwable ignored) {} }, 10000);
            } catch (Throwable t) { HermesLog.w("ui", "retry card failed", t); toast("Audio unavailable"); }
        });
    }

    private static void ensureDebugButton(final Activity act) {
        MAIN.post(() -> {
            try {
                FrameLayout root = act.findViewById(android.R.id.content);
                if (root == null || root.findViewWithTag("hermes_dbg") != null) return;
                float d = act.getResources().getDisplayMetrics().density;
                Button b = new Button(act);
                b.setTag("hermes_dbg");
                b.setText("\u22EE");
                b.setTextSize(12);
                b.setAlpha(0.55f);
                b.setOnClickListener(v -> showLogMenu(act));
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        (int) (36 * d), (int) (36 * d), Gravity.TOP | Gravity.END);
                lp.topMargin = (int) (28 * d);
                lp.rightMargin = (int) (2 * d);
                root.addView(b, lp);
            } catch (Throwable ignored) {}
        });
    }

    private static void copyText(Context ctx, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Hermes logs", text));
            toast("Logs copied");
        } catch (Throwable ignored) {}
    }

    private static void shareText(Context ctx, String text) {
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT, text);
            send.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(Intent.createChooser(send, "Share Hermes logs"));
        } catch (Throwable ignored) {}
    }

    public static void showLogDialog(Activity act) {
        TextView tv = new TextView(act);
        tv.setText(HermesLog.read());
        tv.setTextSize(10);
        tv.setTextColor(0xFF1C1B1F);
        tv.setTextIsSelectable(true);
        ScrollView sv = new ScrollView(act);
        sv.addView(tv);
        LinearLayout container = new LinearLayout(act);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackgroundColor(Color.parseColor("#14141A"));
        container.setPadding(24, 24, 24, 24);
        container.addView(sv);
        new AlertDialog.Builder(act)
                .setTitle("Developer logs")
                .setView(container)
                .setPositiveButton("Copy", (d, w) -> copyText(act, HermesLog.read()))
                .setNeutralButton("Share", (d, w) -> shareText(act, HermesLog.read()))
                .setNegativeButton("Close", null)
                .show();
    }

    private static void showLogMenu(Activity act) {
        new AlertDialog.Builder(act)
                .setTitle("Diagnostics")
                .setItems(new String[]{"Developer logs", "TTS diagnostics"}, (d, which) -> {
                    if (which == 0) {
                        showLogDialog(act);
                    } else {
                        new AlertDialog.Builder(act)
                                .setTitle("TTS diagnostics")
                                .setMessage(HermesLog.ttsDiag().isEmpty() ? "(no TTS attempt yet)" : HermesLog.ttsDiag())
                                .setPositiveButton("Close", null)
                                .show();
                    }
                })
                .show();
    }

    private static String fmtTime(int ms) {
        if (ms < 0) ms = 0;
        int total = ms / 1000;
        return String.format(Locale.US, "%d:%02d", total / 60, total % 60);
    }

    private static void showPlaybackBar(final Activity act, final int fallbackDuration) {
        MAIN.post(() -> {
            if (act == null || act.isFinishing()) return;
            try {
                FrameLayout root = act.findViewById(android.R.id.content);
                if (root == null) return;
                // De-dupe: an exiting (or doubly-shown) bar is still parented; drop it before the new one.
                View prev = sBarView;
                if (prev != null && prev.getParent() instanceof ViewGroup) ((ViewGroup) prev.getParent()).removeView(prev);
                View stale = root.findViewWithTag(BAR_TAG);
                if (stale != null) root.removeView(stale);
                float d = act.getResources().getDisplayMetrics().density;

                // Single compact horizontal row — ChatGPT-style voice player.
                LinearLayout bar = new LinearLayout(act);
                bar.setOrientation(LinearLayout.HORIZONTAL);
                bar.setGravity(Gravity.CENTER_VERTICAL);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xFFFFFFFF);
                bg.setCornerRadius(18 * d);
                bg.setStroke((int) d, 0xFFE3E3DC);
                bar.setBackground(bg);
                int pad = (int) (10 * d);
                bar.setPadding(pad, (int) (6 * d), pad, (int) (6 * d));

                // Play / Pause (Apple-style: transparent, no extra pill background)
                android.widget.ImageView play = new android.widget.ImageView(act);
                play.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
                play.setPadding((int)(4*d), (int)(4*d), (int)(5*d), (int)(4*d));
                play.setContentDescription("Play or pause");
                play.setBackground(new android.graphics.drawable.ColorDrawable(0x00000000));
                attachApplePress(play);
                play.setOnClickListener(v -> togglePlayPause());
                sBarPlay = play;
                bar.addView(play, new LinearLayout.LayoutParams((int)(48*d), (int)(48*d)));

                // Waveform (remaining width, weight 1)
                WaveformView waveformView = new WaveformView(act);
                waveformView.setTag("waveform_view");
                sBarWaveform = waveformView;
                bar.addView(waveformView, new LinearLayout.LayoutParams(0, (int) (36 * d), 1f));
                // A cached clip already has its waveform in memory (sidecar); attach it now or it never draws.
                if (sWaveformData != null && sWaveformData.length > 0) {
                    waveformView.setWaveformData(sWaveformData);
                }

                // Timestamp
                TextView tv = new TextView(act);
                tv.setTextColor(0xFF777872);
                tv.setTextSize(11);
                tv.setPadding((int)(6*d), 0, (int)(6*d), 0);
                sBarText = tv;
                bar.addView(tv);

                // Speed pill
                TextView speed = new TextView(act);
                speed.setText(fmtSpeed(sPlaybackSpeed));
                speed.setTextSize(11);
                speed.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                speed.setIncludeFontPadding(false);
                speed.setTextColor(0xFF0000E8);
                speed.setPadding((int)(8*d), (int)(4*d), (int)(8*d), (int)(4*d));
                GradientDrawable speedBg = new GradientDrawable();
                speedBg.setCornerRadius(10 * d);
                speedBg.setColor(0x14767680);
                speed.setBackground(speedBg);
                speed.setContentDescription("Playback speed");
                attachApplePress(speed);
                speed.setOnClickListener(v -> cycleSpeed());
                sBarSpeed = speed;
                bar.addView(speed);

                // Stop / Cancel (custom X glyph, sized like the speed pill, 44dp hitbox)
                android.widget.ImageView stop = new android.widget.ImageView(act);
                stop.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
                stop.setPadding((int)(8*d), (int)(8*d), (int)(8*d), (int)(8*d));
                attachApplePress(stop);
                stop.setImageDrawable(closeDrawable());
                stop.setContentDescription("Stop");
                stop.setOnClickListener(v -> stopAudio());
                bar.addView(stop, new LinearLayout.LayoutParams((int)(44*d), (int)(44*d)));

                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP | Gravity.CENTER_HORIZONTAL);
                lp.topMargin = (int) (64 * d);
                lp.leftMargin = (int) (12 * d);
                lp.rightMargin = (int) (12 * d);
                // Seed the enter state before the first layout pass so the bar never flashes at full size.
                bar.setTag(BAR_TAG);
                bar.setAlpha(0f);
                bar.setScaleX(0.92f);
                bar.setScaleY(0.92f);
                bar.setTranslationY(-8 * d);
                root.addView(bar, lp);
                sBarView = bar;
                bar.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                        .setDuration(320)
                        .setInterpolator(new PathInterpolator(0.2f, 0.9f, 0.25f, 1f))
                        .start();

                final int[] lastSec = {-1};
                final int[] lastDur = {-1};
                final boolean[] lastPlaying = {false};
                final Handler timer = new Handler(Looper.getMainLooper());
                sBarTimer = timer;
                timer.post(new Runnable() {
                    @Override public void run() {
                        // A stopped or replaced bar kills this loop; two 60fps timers over one bar
                        // was reachable when a second clip started before hidePlaybackBar() ran.
                        if (sBarTimer != timer) return;
                        if (sBarView == null) return;
                        // The owning activity is gone (chat closed/recreated): its views are dead but
                        // the statics still point at them, so stop touching them and drop the refs.
                        if (act.isDestroyed()) { hidePlaybackBar(); return; }
                        int pos = 0;
                        int dur = fallbackDuration;
                        boolean playing = false;
                        synchronized (AUDIO_LOCK) {
                            if (sMediaPlayer != null) {
                                try { pos = sMediaPlayer.getCurrentPosition(); } catch (Throwable ignored) {}
                                try { int dd = sMediaPlayer.getDuration(); if (dd > 0) dur = dd; } catch (Throwable ignored) {}
                                try { playing = sMediaPlayer.isPlaying(); } catch (Throwable ignored) {}
                            }
                        }
                        if (dur > 0) sAudioDurationMs = dur;
                        // TextView relayout every frame is expensive: update only when the second ticks.
                        int posSec = pos / 1000;
                        if (posSec != lastSec[0] || dur != lastDur[0] || sBarText == null) {
                            lastSec[0] = posSec; lastDur[0] = dur;
                            if (sBarText != null) sBarText.setText(fmtTime(pos) + " / " + fmtTime(dur));
                        }
                        if (playing != lastPlaying[0]) {
                            lastPlaying[0] = playing;
                            if (sBarPlay instanceof android.widget.ImageView) {
                                ((android.widget.ImageView) sBarPlay).setImageDrawable(playPauseDrawable(playing));
                            }
                        }
                        float[] wd = sWaveformData;
                        Object wf = sBarWaveform;
                        if (dur > 0 && wd != null && wf instanceof WaveformView) {
                            float idx = (float) pos * wd.length / (float) dur;
                            if (idx < 0f) idx = 0f;
                            if (idx > sWaveformData.length) idx = sWaveformData.length;
                            ((WaveformView) wf).setPlaybackPosition(idx);
                        }
                        timer.postDelayed(this, 16);
                    }
                });
            } catch (Throwable t) { HermesLog.w("ui", "playback bar failed", t); hidePlaybackBar(); }
        });
    }

    private static void togglePlayPause() {
        synchronized (AUDIO_LOCK) {
            if (sMediaPlayer == null) return;
            try {
                if (sMediaPlayer.isPlaying()) { sMediaPlayer.pause(); }
                else { sMediaPlayer.start(); }
            } catch (Throwable t) { HermesLog.w("tts", "toggle failed", t); }
        }
    }

    private static void cycleSpeed() {
        float[] speeds = {1.0f, 1.25f, 1.5f, 1.75f, 2.0f};
        float next = 1.0f;
        for (float s : speeds) { if (s > sPlaybackSpeed + 0.01f) { next = s; break; } }
        sPlaybackSpeed = next;
        synchronized (AUDIO_LOCK) {
            if (sMediaPlayer != null) {
                try {
                    android.media.PlaybackParams pp = new android.media.PlaybackParams();
                    pp.setSpeed(sPlaybackSpeed);
                    sMediaPlayer.setPlaybackParams(pp);
                } catch (Throwable t) { HermesLog.w("tts", "speed failed", t); }
            }
        }
        if (sBarSpeed != null) sBarSpeed.setText(fmtSpeed(sPlaybackSpeed));
    }


    // Apple-style press feedback: 70ms press-in, 200ms spring back on release.
    private static void attachApplePress(android.view.View v) {
        v.setOnTouchListener((view, ev) -> {
            if (ev.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                view.animate().cancel();
                view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(70)
                        .setInterpolator(new DecelerateInterpolator()).start();
            } else if (ev.getAction() == android.view.MotionEvent.ACTION_UP
                    || ev.getAction() == android.view.MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(200)
                        .setInterpolator(new OvershootInterpolator(2.2f)).start();
            }
            return false;
        });
    }

    private static String fmtSpeed(float s) {
        if (s == 1.0f) return "1x";
        if (s == Math.floor(s)) return Integer.toString((int) s) + "x";
        return String.format(Locale.US, "%.2f", s).replaceAll("0+$", "").replaceAll("\\.$", "") + "x";
    }

    private static android.graphics.drawable.Drawable playPauseDrawable(boolean playing) {
        // Cached: the timer runs at ~60fps, allocating a Path+ShapeDrawable each frame caused GC jank.
        if (playing && sIconPause != null) return sIconPause;
        if (!playing && sIconPlay != null) return sIconPlay;
        Path p = new Path();
        if (playing) {
            // Custom pause: two tall capsules, wide gap, soft ends.
            p.addRoundRect(0.26f, 0.18f, 0.42f, 0.82f, 0.08f, 0.08f, Path.Direction.CW);
            p.addRoundRect(0.58f, 0.18f, 0.74f, 0.82f, 0.08f, 0.08f, Path.Direction.CW);
        } else {
            // Custom play (larger/fuller): bold rounded triangle filling more of the box.
            p.moveTo(0.30f, 0.18f);
            p.lineTo(0.80f, 0.50f);
            p.quadTo(0.83f, 0.50f, 0.76f, 0.55f);
            p.lineTo(0.30f, 0.82f);
            p.quadTo(0.24f, 0.82f, 0.24f, 0.75f);
            p.lineTo(0.24f, 0.25f);
            p.quadTo(0.24f, 0.18f, 0.30f, 0.18f);
            p.close();
        }
        ShapeDrawable sd = new ShapeDrawable(new PathShape(p, 1f, 1f));
        sd.getPaint().setColor(0xFF1C1B1F);
        sd.getPaint().setStyle(Paint.Style.FILL);
        sd.setIntrinsicWidth(46);
        sd.setIntrinsicHeight(46);
        if (playing) sIconPause = sd; else sIconPlay = sd;
        return sd;
    }

    private static android.graphics.drawable.Drawable closeDrawable() {
        Path p = new Path();
        // Bold X matching the speed pill weight: two diagonal strokes with round caps via thick lines.
        p.moveTo(0.24f, 0.24f); p.lineTo(0.76f, 0.76f);
        p.moveTo(0.76f, 0.24f); p.lineTo(0.24f, 0.76f);
        ShapeDrawable sd = new ShapeDrawable(new PathShape(p, 1f, 1f));
        sd.getPaint().setColor(0xFF777872);
        sd.getPaint().setStyle(Paint.Style.STROKE);
        sd.getPaint().setStrokeWidth(0.11f);
        sd.getPaint().setStrokeCap(Paint.Cap.ROUND);
        sd.setIntrinsicWidth(28);
        sd.setIntrinsicHeight(28);
        return sd;
    }

    private static void hidePlaybackBar() {
        MAIN.post(() -> {
            Handler t = sBarTimer;
            if (t != null) { t.removeCallbacksAndMessages(null); sBarTimer = null; }
            final View v = sBarView;
            sBarView = null;
            sBarText = null;
            sBarPlay = null;
            sBarSpeed = null;
            sBarWaveform = null;
            if (v == null || !(v.getParent() instanceof ViewGroup)) return;
            Context ctx = v.getContext();
            Activity owner = ctx instanceof Activity ? (Activity) ctx : null;
            if (owner != null && (owner.isDestroyed() || owner.isFinishing())) {
                ((ViewGroup) v.getParent()).removeView(v);
                return;
            }
            // Soft stop: fade/scale/rise out so the bar doesn't pop off mid-sentence.
            final float d = ctx.getResources().getDisplayMetrics().density;
            v.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).translationY(-6 * d)
                    .setDuration(200)
                    .setInterpolator(new PathInterpolator(0.4f, 0f, 1f, 1f))
                    .withEndAction(() -> {
                        ViewGroup p = (ViewGroup) v.getParent();
                        if (p != null) p.removeView(v);
                    }).start();
        });
    }

    /** Exact public save location (shared storage, no permission needed on API 29+ via MediaStore):
     *  /storage/emulated/0/Music/Hermes/hermes_speak_<millis>.<ext>  (Audio collection, RELATIVE_PATH=Music/Hermes).
     *  App-private persistent cache (survives updates, readable by any future version of this app):
     *  <files>/tts_cache/<sha256>.<ext>  (+ <sha256>.wave waveform sidecar). */
    /** Publish audio into Music/Hermes via MediaStore (no storage permission needed on API 29+). */
    private static String publishToMusic(Context ctx, byte[] data, String mime, String ext) {
        try {
            // Save under the container the bytes actually are, so the file plays offline in any player.
            String realExt = audioExtFromMagic(data);
            if (realExt != null) ext = realExt;
            if (".ogg".equals(ext) || ".opus".equals(ext)) mime = "audio/ogg";
            else if (".mp3".equals(ext)) mime = "audio/mpeg";
            else if (".m4a".equals(ext) || ".aac".equals(ext)) mime = "audio/mp4";
            else if (".wav".equals(ext)) mime = "audio/wav";
            android.content.ContentValues cv = new android.content.ContentValues();
            String name = "hermes_speak_" + System.currentTimeMillis() + ext;
            cv.put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, name);
            cv.put(android.provider.MediaStore.Audio.Media.MIME_TYPE, mime != null ? mime : "audio/ogg");
            cv.put(android.provider.MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Hermes");
            cv.put(android.provider.MediaStore.Audio.Media.IS_PENDING, 1);
            android.net.Uri uri = ctx.getContentResolver().insert(
                    android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return "publish failed";
            try (java.io.OutputStream os = ctx.getContentResolver().openOutputStream(uri)) {
                os.write(data);
            } catch (Throwable e) {
                try { ctx.getContentResolver().delete(uri, null, null); } catch (Throwable ignored) {}
                throw e;
            }
            cv.clear();
            cv.put(android.provider.MediaStore.Audio.Media.IS_PENDING, 0);
            ctx.getContentResolver().update(uri, cv, null, null);
            HermesLog.i("tts", "saved=" + uri);
            return uri.toString();
        } catch (Throwable e) {
            HermesLog.i("tts", "save failed: " + e);
            return "save failed: " + e;
        }
    }

    private static String extForMime(String mime) {
        String ext = ".mp3";
        if (mime != null) {
            String m = mime.toLowerCase(Locale.US);
            if (m.contains("ogg") || m.contains("opus")) ext = ".ogg";
            else if (m.contains("wav")) ext = ".wav";
            else if (m.contains("aac") || m.contains("m4a") || m.contains("mp4")) ext = ".m4a";
        }
        return ext;
    }

    private static String mimeForExt(String name) {
        if (name.endsWith(".ogg")) return "audio/ogg";
        if (name.endsWith(".wav")) return "audio/wav";
        if (name.endsWith(".m4a")) return "audio/mp4";
        return "audio/mpeg";
    }

    /** Background auto-download: persist audio to cache + Music/Hermes so tap is instant. */
    public static void cacheDownloaded(String rawText, byte[] audio, String mime) {
        try {
            Application app = sApp;
            if (app == null || audio == null || audio.length <= 64) return;
            String hash = ttsHash(rawText);
            if (hash == null) return;
            if (ttsCacheFind(app, hash) != null) return; // already downloaded
            ttsCacheSave(app, hash, audio, mime);
            File savedFile = findInDir(ttsCacheDir(app), hash);
            String dest = publishToMusic(app, audio, mime, extForMime(mime));
            HermesLog.i("tts", "auto_downloaded " + audio.length
                    + " files=" + (savedFile != null ? savedFile.getAbsolutePath() : "<files>/tts_cache/" + hash)
                    + " music=" + dest);
        } catch (Throwable t) { HermesLog.w("tts", "auto download failed", t); }
    }

    /** SHA-256 of the same cleaned text handed to the fetcher; null (cache disabled) if unavailable. */
    private static String ttsHash(String text) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : d) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    public static String ttsHashForSpeech(String cleanText) {
        return cleanText == null ? null : ttsHash(cleanText);
    }

    public static boolean isCached(String cleanText) {
        Application app = sApp;
        if (app == null || cleanText == null) return false;
        String hash = ttsHash(cleanText);
        return hash != null && ttsCacheFind(app, hash) != null;
    }

    // Persistent app-private storage: files/ survives in-place updates (cacheDir may be cleared).
    // Legacy cacheDir clips are still found so pre-update downloads keep playing.
    private static File ttsCacheDir(Context ctx) {
        return new File(ctx.getFilesDir(), "tts_cache");
    }

    private static File legacyTtsCacheDir(Context ctx) {
        return new File(ctx.getCacheDir(), "tts_cache");
    }

    private static File ttsCacheFind(Context ctx, String hash) {
        File persistent = findInDir(ttsCacheDir(ctx), hash);
        if (persistent != null) return persistent;
        return findInDir(legacyTtsCacheDir(ctx), hash);
    }

    private static final String[] AUDIO_EXTS = {".ogg", ".opus", ".mp3", ".m4a", ".aac", ".wav"};

    private static File findInDir(File dir, String hash) {
        // Never return the .wave sidecar or an in-flight tmp_ file: they are not playable audio.
        File[] fs = dir.listFiles((d, n) -> n.startsWith(hash + ".") && !n.endsWith(".wave"));
        if (fs == null || fs.length == 0) return null;
        File best = null;
        for (File f : fs) {
            if (f.getName().startsWith("tmp_")) continue;
            if (best == null || f.lastModified() > best.lastModified()) best = f;
        }
        return best;
    }

    /** Detect the real container from magic bytes. Do not trust mime or a file suffix. */
    private static String audioExtFromMagic(byte[] d) {
        if (d == null || d.length < 4) return null;
        if (d[0] == 'O' && d[1] == 'g' && d[2] == 'g' && d[3] == 'S') return ".ogg";
        if (d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F') return ".wav";
        if (d.length >= 8 && d[4] == 'f' && d[5] == 't' && d[6] == 'y' && d[7] == 'p') return ".m4a";
        if (d[0] == 'I' && d[1] == 'D' && d[2] == '3') return ".mp3";
        if ((d[0] & 0xFF) == 0xFF && (d[1] & 0xE0) == 0xE0) return ".mp3";
        return null;
    }

    private static boolean looksLikeAudio(File f) {
        if (f == null || !f.isFile() || f.length() < 128) return false;
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] head = new byte[12];
            int n = in.read(head);
            if (n < 4) return false;
            return audioExtFromMagic(head) != null;
        } catch (Throwable t) { return false; }
    }

    private static boolean hasPlayableAudio(File f) {
        if (!looksLikeAudio(f)) return false;
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] head = new byte[12];
            in.read(head);
            String ext = audioExtFromMagic(head);
            String name = f.getName().toLowerCase(Locale.US);
            if (ext != null && !name.endsWith(ext)) {
                // Suffix must agree with the container or prepare() fails with status=0x1.
                String base = f.getName().substring(0, f.getName().lastIndexOf('.'));
                return f.renameTo(new File(f.getParentFile(), base + ext));
            }
            return true;
        } catch (Throwable t) { return false; }
    }

    /** One-time copy of cacheDir clips into persistent files/ so app updates keep old audio playable. */
    private static void migrateLegacyCache(final Context ctx) {
        EXEC.execute(() -> {
            try {
                File src = legacyTtsCacheDir(ctx);
                File dst = ttsCacheDir(ctx);
                File[] files = src.listFiles();
                if (files == null || files.length == 0) return;
                if (!dst.isDirectory() && !dst.mkdirs()) return;
                int moved = 0;
                for (File f : files) {
                    String n = f.getName();
                    if (n.startsWith("tmp_") || n.endsWith(".wave")) continue;
                    if (!looksLikeAudio(f)) continue;
                    File target = new File(dst, n);
                    if (target.isFile()) continue;
                    try (java.io.FileInputStream in = new java.io.FileInputStream(f);
                         java.io.FileOutputStream out = new java.io.FileOutputStream(target)) {
                        byte[] buf = new byte[8192];
                        int r;
                        while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
                    }
                    target.setLastModified(f.lastModified());
                    moved++;
                }
                if (moved > 0) HermesLog.i("tts", "migrated " + moved + " legacy clips to files/tts_cache");
            } catch (Throwable ignored) {}
        });
    }

    private static byte[] readCached(File f) {
        if (f == null || !f.isFile()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            return readAll(in);
        } catch (Throwable t) {
            return null;
        }
    }

    private static File waveSidecar(File audioFile) {
        String name = audioFile.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        return new File(audioFile.getParentFile(), base + ".wave");
    }

    // Sidecar format: int32 count + float32 RMS values (big-endian). Null on any mismatch.
    private static float[] loadWaveSidecar(File audioFile) {
        try {
            File side = waveSidecar(audioFile);
            if (!side.isFile()) return null;
            byte[] raw;
            try (FileInputStream in = new FileInputStream(side)) { raw = readAll(in); }
            if (raw == null || raw.length < 4) return null;
            java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(raw);
            int n = bb.getInt();
            if (n <= 0 || n > 4096 || raw.length < 4 + n * 4) return null;
            float[] w = new float[n];
            for (int i = 0; i < n; i++) w[i] = bb.getFloat();
            return w;
        } catch (Throwable ignored) { return null; }
    }

    private static void saveWaveSidecar(File audioFile, float[] wave) {
        if (audioFile == null || wave == null || wave.length == 0) return;
        try {
            File side = waveSidecar(audioFile);
            java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocate(4 + wave.length * 4);
            bb.putInt(wave.length);
            for (float v : wave) bb.putFloat(v);
            try (FileOutputStream fos = new FileOutputStream(side)) { fos.write(bb.array()); }
        } catch (Throwable ignored) {}
    }

    private static void ttsCacheSave(Context ctx, String hash, byte[] data, String mime) {
        try {
            // Validate payload magic before caching — never cache error bodies or truncated clips.
            if (data == null || data.length < 4) return;
            boolean ogg = (data[0] == 'O' && data[1] == 'g' && data[2] == 'g' && data[3] == 'S');
            boolean riff = (data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F');
            boolean ftyp = (data.length >= 8 && data[4] == 'f' && data[5] == 't' && data[6] == 'y' && data[7] == 'p');
            if (!ogg && !riff && !ftyp) return;
            File dir = ttsCacheDir(ctx);
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            String realExt = audioExtFromMagic(data);
            File out = new File(dir, hash + (realExt != null ? realExt : extForMime(mime)));
            // write-then-rename: a kill mid-write must not leave a truncated file that "hits" forever
            File tmp = new File(dir, "tmp_" + hash);
            try (FileOutputStream fos = new FileOutputStream(tmp)) { fos.write(data); }
            if (!tmp.renameTo(out)) return;
            out.setLastModified(System.currentTimeMillis());
            // Cap 30 files; evict oldest by lastModified first (this write is newest, so it survives).
            File[] all = dir.listFiles();
            if (all == null || all.length <= TTS_CACHE_MAX) return;
            java.util.Arrays.sort(all, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            for (int i = 0; i < all.length - TTS_CACHE_MAX; i++) all[i].delete();
        } catch (Throwable ignored) {}
    }

    private static void playServerBytes(byte[] data, String mime, final int myEpoch, final String cleanText,
                                        final boolean justDownloaded) {
        Context ctx = sApp != null ? sApp : sTopActivity.get();
        if (ctx == null) return;
        String ext = extForMime(mime);
        MediaPlayer mp = null;
        try {
            // Resolve persistent cache file first: repeat plays skip payload rewrite + decode entirely.
            File out = null;
            String hash = ttsHash(cleanText);
            if (hash != null) {
                File cand = ttsCacheFind(ctx, hash);
                if (hasPlayableAudio(cand)) out = cand;
            }
            if (out == null && (data == null || data.length < 4)) { toast("Audio unavailable"); return; }
            if (out == null) {
                String realExt = audioExtFromMagic(data);
                if (realExt != null) ext = realExt;
                out = new File(ctx.getFilesDir(), "hermes_speak_" + myEpoch + ext);
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    fos.write(data);
                }
            }
            if (!out.isFile() || out.length() < 4) { toast("Audio unavailable"); return; }
            // Only a fresh download is worth publishing; replays would duplicate Music/Hermes entries.
            if (justDownloaded && data != null) {
                // Persist under the text hash so the next launch (and replay) is a cache hit, waveform included.
                if (hash != null && !hasPlayableAudio(ttsCacheFind(ctx, hash))) {
                    ttsCacheSave(ctx, hash, data, mime);
                    File saved = ttsCacheFind(ctx, hash);
                    if (saved != null) {
                        out = saved;
                        String w = audioExtFromMagic(data);
                        if (w != null) ext = w;
                    }
                }
                String dest = publishToMusic(ctx, data, mime, ext);
                HermesLog.i("tts", "saved files=" + out.getAbsolutePath() + " music=" + dest);
            }

            // Waveform: instant from sidecar next to the cached clip; decode only when missing.
            float[] cachedWave = loadWaveSidecar(out);
            if (cachedWave != null && cachedWave.length > 0) {
                sWaveformData = cachedWave;
                prepareWordHighlighting(cleanText);
            } else {
                extractWaveform(ctx, out.getAbsolutePath(), cleanText);
            }

            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build());
            HermesLog.i("tts", "play " + out.getAbsolutePath());
            mp.setDataSource(out.getAbsolutePath());
            mp.setOnCompletionListener(p -> {
                synchronized (AUDIO_LOCK) {
                    if (myEpoch == sPlayEpoch) {
                        sIsPlaying = false;
                        sPlayingKey = null;
                    }
                    try { p.release(); } catch (Throwable ignored) {}
                    if (sMediaPlayer == p) sMediaPlayer = null;
                }
                stopHighlightTimer();
                hidePlaybackBar();
            });
            mp.setOnErrorListener((p, what, extra) -> {
                HermesLog.i("tts", "play error what=" + what + " extra=" + extra);
                synchronized (AUDIO_LOCK) {
                    try { p.release(); } catch (Throwable ignored) {}
                    if (sMediaPlayer == p) sMediaPlayer = null;
                    if (myEpoch == sPlayEpoch) { sIsPlaying = false; sPlayingKey = null; }
                }
                stopHighlightTimer();
                hidePlaybackBar();
                toast("Playback failed");
                return true;
            });
            try {
                mp.prepare();
            } catch (Throwable e1) {
                // status=0x1 (MEDIA_ERROR_UNKNOWN) on prepare: retry once from a fresh temp file.
                boolean retried = false;
                try {
                    if (data == null) throw new java.io.IOException("no payload to retry");
                    File retry = new File(ctx.getFilesDir(), "hermes_speak_retry_" + myEpoch + ext);
                    try (FileOutputStream fos = new FileOutputStream(retry)) { fos.write(data); }
                    mp.reset();
                    mp.setDataSource(retry.getAbsolutePath());
                    mp.prepare();
                    retried = true;
                } catch (Throwable e2) {
                    HermesLog.w("tts", "audio prepare failed after retry", e2);
                }
                if (!retried) {
                    try { mp.release(); } catch (Throwable ignored) {}
                    synchronized (AUDIO_LOCK) {
                        if (myEpoch == sPlayEpoch) { sIsPlaying = false; sPlayingKey = null; }
                    }
                    hidePlaybackBar();
                    toast("Audio unavailable: prepare failed");
                    return;
                }
            }
            synchronized (AUDIO_LOCK) {
                if (myEpoch != sPlayEpoch) {
                    mp.release();
                    return;
                }
                sMediaPlayer = mp;
                sAudioDurationMs = mp.getDuration();
                mp.start();
            }
            Activity top = sTopActivity.get();
            if (top != null) {
                showPlaybackBar(top, 0);
                if (justDownloaded) toast("Saved to Music/Hermes");
            }
            startHighlightTimer(top);
        } catch (Throwable t) {
            if (mp != null) { try { mp.release(); } catch (Throwable ignored) {} }
            boolean mine;
            synchronized (AUDIO_LOCK) {
                // mp is assigned to sMediaPlayer before start(): if that throws, the released
                // player must not stay reachable or every later timer/pause/seek hits a dead object.
                if (sMediaPlayer == mp) sMediaPlayer = null;
                mine = myEpoch == sPlayEpoch;
                if (mine) { sIsPlaying = false; sPlayingKey = null; }
            }
            if (mine) { hidePlaybackBar(); stopHighlightTimer(); }
            toast("Audio play error: " + t.getMessage());
        }
    }

    private static void extractWaveform(Context ctx, String filePath, String cleanText) {
        EXEC.execute(() -> {
            float[] waveform = null;
            MediaExtractor extractor = null;
            MediaCodec decoder = null;
            try {
                extractor = new MediaExtractor();
                extractor.setDataSource(filePath);
                int trackIndex = -1;
                for (int i = 0; i < extractor.getTrackCount(); i++) {
                    MediaFormat fmt = extractor.getTrackFormat(i);
                    String mime = fmt.getString(MediaFormat.KEY_MIME);
                    if (mime != null && mime.startsWith("audio/")) {
                        trackIndex = i;
                        break;
                    }
                }
                if (trackIndex < 0) return;

                extractor.selectTrack(trackIndex);
                MediaFormat trackFormat = extractor.getTrackFormat(trackIndex);
                String mime = trackFormat.getString(MediaFormat.KEY_MIME);
                decoder = MediaCodec.createDecoderByType(mime);
                decoder.configure(trackFormat, null, null, 0);
                decoder.start();

                ByteBuffer[] inputBuffers = decoder.getInputBuffers();
                ByteBuffer[] outputBuffers = decoder.getOutputBuffers();
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

                boolean inputDone = false;
                boolean outputDone = false;
                int sampleRate = trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                int channelCount = trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                long totalSamples = 0;

                // We'll collect RMS values in chunks (~50ms windows)
                final int chunkSamples = sampleRate / 20; // 50ms
                float[] rmsBuffer = new float[chunkSamples];
                int rmsIndex = 0;
                java.util.ArrayList<Float> rmsValues = new java.util.ArrayList<>();

                long lastPostedMs = 0;
                while (!outputDone) {
                    if (!inputDone) {
                        int inputIndex = decoder.dequeueInputBuffer(10000);
                        if (inputIndex >= 0) {
                            ByteBuffer buffer = inputBuffers[inputIndex];
                            int sampleSize = extractor.readSampleData(buffer, 0);
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                long presentationTimeUs = extractor.getSampleTime();
                                decoder.queueInputBuffer(inputIndex, 0, sampleSize, presentationTimeUs, 0);
                                extractor.advance();
                            }
                        }
                    }

                    int outputIndex = decoder.dequeueOutputBuffer(info, 10000);
                    if (outputIndex >= 0) {
                        ByteBuffer buffer = outputBuffers[outputIndex];
                        byte[] outData = new byte[info.size];
                        buffer.get(outData);
                        buffer.rewind();

                        // Convert to shorts and compute RMS
                        for (int i = 0; i < info.size; i += 2) {
                            if (i + 1 < info.size) {
                                short sample = (short) ((outData[i + 1] << 8) | (outData[i] & 0xFF));
                                float f = sample / 32768.0f;
                                rmsBuffer[rmsIndex++] = f * f;
                                totalSamples++;
                                if (rmsIndex >= chunkSamples) {
                                    float sum = 0f;
                                    for (float v : rmsBuffer) sum += v;
                                    float rms = (float) Math.sqrt(sum / chunkSamples);
                                    rmsValues.add(rms);
                                    rmsIndex = 0;
                                }
                            }
                        }
                        // Incremental: publish partial waveform so bars appear while decoding continues.
                        {
                            long nowMs = System.currentTimeMillis();
                            if ((nowMs - lastPostedMs >= 120) && rmsValues.size() >= 4) {
                                lastPostedMs = nowMs;
                                final int pBars = Math.min(WAVEFORM_BARS, rmsValues.size());
                                final float[] partial = new float[pBars];
                                for (int i = 0; i < pBars; i++) {
                                    int from = (int) ((long) i * rmsValues.size() / pBars);
                                    int to = (int) ((long) (i + 1) * rmsValues.size() / pBars);
                                    if (to <= from) to = from + 1;
                                    float peak = 0f;
                                    for (int j = from; j < to; j++) if (j < rmsValues.size()) peak = Math.max(peak, rmsValues.get(j));
                                    partial[i] = peak;
                                }
                                MAIN.post(() -> {
                                    sWaveformData = partial;
                                    prepareWordHighlighting(cleanText);
                                    Activity topNow = sTopActivity.get();
                                    if (topNow != null && sBarView != null) updatePlaybackBarUI(topNow);
                                });
                            }
                        }
                        decoder.releaseOutputBuffer(outputIndex, false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true;
                        }
                    } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        // Ignore format changes
                    }
                }

                if (!rmsValues.isEmpty()) {
                    // Downsample to a fixed bar count so draw and tap-to-seek share one geometry.
                    final int bars = Math.min(WAVEFORM_BARS, rmsValues.size());
                    waveform = new float[bars];
                    for (int i = 0; i < bars; i++) {
                        int from = (int) ((long) i * rmsValues.size() / bars);
                        int to = (int) ((long) (i + 1) * rmsValues.size() / bars);
                        if (to <= from) to = from + 1;
                        float peak = 0f;
                        for (int j = from; j < to; j++) {
                            float v = rmsValues.get(j);
                            if (v > peak) peak = v;
                        }
                        waveform[i] = peak;
                    }
                }

            } catch (Throwable t) { HermesLog.w("tts", "waveform decode failed", t); }
            finally {
                if (extractor != null) {
                    try { extractor.release(); } catch (Throwable ignored) {}
                }
                if (decoder != null) {
                    try { decoder.stop(); } catch (Throwable ignored) {}
                    try { decoder.release(); } catch (Throwable ignored) {}
                }
            }

            final float[] finalWaveform = waveform;
            // Persist sidecar next to the cached clip so next tap draws instantly (no decode).
            try {
                String hash = ttsHash(cleanText);
                if (hash != null && finalWaveform != null) {
                    File saved = findInDir(ttsCacheDir(ctx), hash);
                    if (saved == null) saved = findInDir(legacyTtsCacheDir(ctx), hash);
                    if (saved != null) saveWaveSidecar(saved, finalWaveform);
                }
            } catch (Throwable ignored) {}
            MAIN.post(() -> {
                if (finalWaveform != null && finalWaveform.length > 0) {
                    sWaveformData = finalWaveform;
                    prepareWordHighlighting(cleanText);
                    Activity top = sTopActivity.get();
                    if (top != null && sBarView != null) {
                        updatePlaybackBarUI(top);
                    }
                }
            });
        });
    }

    private static void prepareWordHighlighting(String text) {
        // Split into words, track character offsets
        java.util.ArrayList<Integer> starts = new java.util.ArrayList<>();
        java.util.ArrayList<Integer> ends = new java.util.ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int charIndex = 0;
        boolean inWord = false;
        int wordStart = 0;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean isWordChar = Character.isLetterOrDigit(c) || c == '\'' || c == '’';
            if (isWordChar && !inWord) {
                inWord = true;
                wordStart = charIndex;
            } else if (!isWordChar && inWord) {
                inWord = false;
                starts.add(wordStart);
                ends.add(charIndex);
            }
            sb.append(c);
            charIndex++;
        }
        if (inWord) {
            starts.add(wordStart);
            ends.add(charIndex);
        }

        sWordStartOffsets = new int[starts.size()];
        sWordEndOffsets = new int[ends.size()];
        for (int i = 0; i < starts.size(); i++) {
            sWordStartOffsets[i] = starts.get(i);
            sWordEndOffsets[i] = ends.get(i);
        }
        sTotalChars = text.length();
        sSpannableText = new SpannableString(text);
    }

    private static void startHighlightTimer(Activity act) {
        stopHighlightTimer();
        // Local handle: the runnable must never reschedule through a static that another
        // thread's stopHighlightTimer() may have nulled (NPE on the main looper).
        final Handler h = new Handler(Looper.getMainLooper());
        sHighlightTimer = h;
        h.post(new Runnable() {
            @Override public void run() {
                if (sHighlightTimer != h) return; // stopped or replaced
                int[] starts = sWordStartOffsets;
                int[] ends = sWordEndOffsets;
                if (sBarView == null || sMediaPlayer == null || sSpannableText == null
                        || starts == null || ends == null || starts.length == 0 || ends.length == 0) return;
                // Both arrays are guarded and read once: a half-published pair must not index past its end.
                int n = Math.min(starts.length, ends.length);
                int pos = 0;
                try { pos = sMediaPlayer.getCurrentPosition(); } catch (Throwable ignored) {}
                if (sAudioDurationMs <= 0) {
                    try { sAudioDurationMs = sMediaPlayer.getDuration(); } catch (Throwable ignored) {}
                }
                if (sAudioDurationMs <= 0) return;

                float progress = (float) pos / sAudioDurationMs;
                int wordIndex = (int) (progress * n);
                if (wordIndex >= n) wordIndex = n - 1;
                if (wordIndex < 0) wordIndex = 0;

                if (wordIndex != sLastHighlightedWord) {
                    sLastHighlightedWord = wordIndex;
                    updateWordHighlight(wordIndex);
                }
                h.postDelayed(this, 250);
            }
        });
    }

    private static void updateWordHighlight(int wordIndex) {
        // Offsets are two separate statics republished from a decoder thread; bound-check both
        // at the point of use or a half-published pair throws AIOOBE on the main looper.
        int[] starts = sWordStartOffsets;
        int[] ends = sWordEndOffsets;
        if (sSpannableText == null || starts == null || ends == null
                || wordIndex < 0 || wordIndex >= starts.length || wordIndex >= ends.length) return;
        Object[] oldSpans = sSpannableText.getSpans(0, sSpannableText.length(), ForegroundColorSpan.class);
        for (Object sp : oldSpans) sSpannableText.removeSpan(sp);
        int start = starts[wordIndex];
        int end = ends[wordIndex];
        if (start < end && end <= sSpannableText.length()) {
            sSpannableText.setSpan(new ForegroundColorSpan(0xFF4C7DF0), start, end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private static void updatePlaybackBarUI(Activity act) {
        // This will be called when waveform data is ready to add the waveform view
        // The bar is already showing, we just need to add the waveform view if not present
        if (sBarView != null && sWaveformData != null) {
            View wfView = sBarWaveform != null ? sBarWaveform : sBarView.findViewWithTag("waveform_view");
            if (wfView instanceof WaveformView) {
                ((WaveformView) wfView).setWaveformData(sWaveformData);
                sBarWaveform = wfView;
            }
            View textView = sBarView.findViewWithTag("playback_text");
            if (textView instanceof TextView && sSpannableText != null) {
                ((TextView) textView).setText(sSpannableText);
            }
        }
    }


    private static void speakWithAndroidTts(final String text, final int myEpoch) {
        final Context ctx = sApp != null ? sApp : sTopActivity.get();
        if (ctx == null) return;
        MAIN.post(() -> {
            synchronized (AUDIO_LOCK) {
                if (myEpoch != sPlayEpoch) return;
                if (sLocalTts != null) {
                    sLocalTts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "hermes_" + myEpoch);
                    return;
                }
            }
            final TextToSpeech[] holder = new TextToSpeech[1];
            holder[0] = new TextToSpeech(ctx.getApplicationContext(), status -> {
                if (status == TextToSpeech.SUCCESS) {
                    synchronized (AUDIO_LOCK) {
                        sLocalTts = holder[0];
                        sLocalTts.setLanguage(Locale.getDefault());
                        sLocalTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                            @Override public void onStart(String utteranceId) {}
                            @Override public void onDone(String utteranceId) {
                                synchronized (AUDIO_LOCK) {
                                    if (myEpoch == sPlayEpoch) {
                                        sIsPlaying = false;
                                        sPlayingKey = null;
                                    }
                                }
                            }
                            @Override public void onError(String utteranceId) {
                                synchronized (AUDIO_LOCK) {
                                    if (myEpoch == sPlayEpoch) {
                                        sIsPlaying = false;
                                        sPlayingKey = null;
                                    }
                                }
                            }
                        });
                        if (myEpoch == sPlayEpoch) {
                            sLocalTts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "hermes_" + myEpoch);
                        }
                    }
                } else {
                    HermesLog.i("tts", "local tts init failed");
                    showRetry(text, null);
                }
            });
        });
    }

    public static void openImageGenDialog() {
        MAIN.post(() -> {
            final Activity act = sTopActivity.get();
            if (act == null || act.isFinishing()) {
                toast("Open a chat first");
                return;
            }

            final float d = act.getResources().getDisplayMetrics().density;
            int pad = (int) (16 * d);

            LinearLayout root = new LinearLayout(act);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(pad, pad, pad, pad);
            root.setBackgroundColor(Color.parseColor("#14141A"));

            TextView title = new TextView(act);
            title.setText("Create AI Image");
            title.setTextColor(Color.WHITE);
            title.setTextSize(18);
            title.setPadding(0, 0, 0, (int) (10 * d));
            root.addView(title);

            final EditText promptInput = new EditText(act);
            promptInput.setHint("Describe the image (e.g. cyberpunk cat in rain)");
            promptInput.setHintTextColor(Color.parseColor("#888899"));
            promptInput.setTextColor(Color.WHITE);
            promptInput.setMinLines(2);
            promptInput.setMaxLines(4);
            GradientDrawable inputBg = new GradientDrawable();
            inputBg.setColor(Color.parseColor("#1F1F29"));
            inputBg.setCornerRadius(10 * d);
            inputBg.setStroke((int) d, Color.parseColor("#353548"));
            promptInput.setBackground(inputBg);
            promptInput.setPadding((int) (12 * d), (int) (10 * d), (int) (12 * d), (int) (10 * d));
            root.addView(promptInput);

            final Spinner modeSpinner = new Spinner(act);
            String[] modes = new String[] {
                "Flux Square (1024x1024)",
                "Flux Portrait (768x1024)",
                "Flux Landscape (1024x768)",
                "AI Horde SDXL (Free)"
            };
            ArrayAdapter<String> adapter = new ArrayAdapter<>(act, android.R.layout.simple_spinner_dropdown_item, modes);
            modeSpinner.setAdapter(adapter);
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            spLp.topMargin = (int) (10 * d);
            root.addView(modeSpinner, spLp);

            final ProgressBar progress = new ProgressBar(act);
            progress.setVisibility(View.GONE);
            LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            pbLp.gravity = Gravity.CENTER_HORIZONTAL;
            pbLp.topMargin = (int) (10 * d);
            root.addView(progress, pbLp);

            final TextView statusTv = new TextView(act);
            statusTv.setTextColor(Color.parseColor("#AAAACC"));
            statusTv.setTextSize(12);
            statusTv.setVisibility(View.GONE);
            statusTv.setPadding(0, (int) (6 * d), 0, (int) (6 * d));
            root.addView(statusTv);

            final ImageView previewIv = new ImageView(act);
            previewIv.setVisibility(View.GONE);
            previewIv.setAdjustViewBounds(true);
            previewIv.setMaxHeight((int) (280 * d));
            LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            ivLp.topMargin = (int) (10 * d);
            root.addView(previewIv, ivLp);

            LinearLayout actionRow = new LinearLayout(act);
            actionRow.setOrientation(LinearLayout.HORIZONTAL);
            actionRow.setGravity(Gravity.END);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = (int) (12 * d);

            final Button saveBtn = new Button(act);
            saveBtn.setText("Save");
            saveBtn.setVisibility(View.GONE);
            actionRow.addView(saveBtn);

            final Button shareBtn = new Button(act);
            shareBtn.setText("Share");
            shareBtn.setVisibility(View.GONE);
            actionRow.addView(shareBtn);

            final Button genBtn = new Button(act);
            genBtn.setText("Generate");
            actionRow.addView(genBtn);
            root.addView(actionRow, rowLp);

            ScrollView scroll = new ScrollView(act);
            scroll.addView(root);

            final Bitmap[] lastBitmap = new Bitmap[1];
            final byte[][] lastBytes = new byte[1][];

            final AlertDialog dlg = new AlertDialog.Builder(act)
                    .setView(scroll)
                    .setNegativeButton("Close", null)
                    .create();

            genBtn.setOnClickListener(v -> {
                final String prompt = promptInput.getText().toString().trim();
                if (prompt.isEmpty()) {
                    toast("Enter a prompt");
                    return;
                }
                final int idx = modeSpinner.getSelectedItemPosition();
                genBtn.setEnabled(false);
                saveBtn.setVisibility(View.GONE);
                shareBtn.setVisibility(View.GONE);
                progress.setVisibility(View.VISIBLE);
                statusTv.setVisibility(View.VISIBLE);
                statusTv.setText("Generating real image...");

                EXEC.execute(() -> {
                    byte[] imgBytes = null;
                    String errMsg = null;
                    try {
                        if (idx == 3) {
                            imgBytes = generateViaHorde(prompt, statusTv);
                        } else {
                            int w = (idx == 1) ? 768 : 1024;
                            int h = (idx == 2) ? 768 : 1024;
                            imgBytes = generateViaPollinations(prompt, w, h);
                            if (imgBytes == null) {
                                MAIN.post(() -> statusTv.setText("Pollinations busy, trying AI Horde..."));
                                imgBytes = generateViaHorde(prompt, statusTv);
                            }
                        }
                    } catch (Throwable t) {
                        errMsg = t.getMessage();
                    }

                    final byte[] finalBytes = imgBytes;
                    final String finalErr = errMsg;
                    final Bitmap bmp = (finalBytes != null && finalBytes.length > 256)
                            ? BitmapFactory.decodeByteArray(finalBytes, 0, finalBytes.length) : null;

                    MAIN.post(() -> {
                        progress.setVisibility(View.GONE);
                        genBtn.setEnabled(true);
                        if (bmp != null) {
                            lastBitmap[0] = bmp;
                            lastBytes[0] = finalBytes;
                            previewIv.setImageBitmap(bmp);
                            previewIv.setVisibility(View.VISIBLE);
                            saveBtn.setVisibility(View.VISIBLE);
                            shareBtn.setVisibility(View.VISIBLE);
                            statusTv.setText("Generated " + bmp.getWidth() + "x" + bmp.getHeight());
                        } else {
                            statusTv.setText("Failed: " + (finalErr != null ? finalErr : "No image returned"));
                        }
                    });
                });
            });

            saveBtn.setOnClickListener(v -> {
                if (lastBitmap[0] == null) return;
                saveImageToGallery(act, lastBitmap[0]);
            });

            shareBtn.setOnClickListener(v -> {
                if (lastBytes[0] == null) return;
                shareGeneratedImage(act, lastBytes[0]);
            });

            dlg.show();
        });
    }

    private static byte[] generateViaPollinations(String prompt, int w, int h) throws Exception {
        String urlStr = "https://image.pollinations.ai/prompt/"
                + URLEncoder.encode(prompt, "UTF-8")
                + "?width=" + w + "&height=" + h + "&nologo=true&model=flux&seed="
                + (System.currentTimeMillis() % 1000000L);
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        int code = conn.getResponseCode();
        if (code != 200) return null;
        return readAll(conn.getInputStream());
    }

    private static byte[] generateViaHorde(String prompt, final TextView statusTv) throws Exception {
        URL u = new URL("https://stablehorde.net/api/v2/generate/async");
        HttpURLConnection conn = (HttpURLConnection) u.openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("apikey", "0000000000");

        JSONObject params = new JSONObject();
        params.put("width", 512);
        params.put("height", 512);
        params.put("steps", 20);
        params.put("n", 1);

        JSONObject body = new JSONObject();
        body.put("prompt", prompt);
        body.put("params", params);
        body.put("nsfw", false);

        try (OutputStream os = conn.getOutputStream()) {
            os.write(body.toString().getBytes("UTF-8"));
        }
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) return null;
        JSONObject submitResp = new JSONObject(new String(readAll(conn.getInputStream()), "UTF-8"));
        String id = submitResp.optString("id", "");
        if (id.isEmpty()) return null;

        for (int i = 0; i < 45; i++) {
            Thread.sleep(2000);
            HttpURLConnection check = (HttpURLConnection) new URL(
                    "https://stablehorde.net/api/v2/generate/status/" + id).openConnection();
            check.setConnectTimeout(10000);
            check.setReadTimeout(15000);
            JSONObject st = new JSONObject(new String(readAll(check.getInputStream()), "UTF-8"));
            final int waitSec = st.optInt("wait_time", 0);
            MAIN.post(() -> statusTv.setText("AI Horde queue... (~" + waitSec + "s)"));
            if (st.optBoolean("done", false)) {
                JSONArray gens = st.optJSONArray("generations");
                if (gens != null && gens.length() > 0) {
                    String img = gens.getJSONObject(0).optString("img", "");
                    if (img.startsWith("http")) {
                        HttpURLConnection dl = (HttpURLConnection) new URL(img).openConnection();
                        dl.setConnectTimeout(15000);
                        dl.setReadTimeout(30000);
                        return readAll(dl.getInputStream());
                    } else if (!img.isEmpty()) {
                        return Base64.decode(img, Base64.DEFAULT);
                    }
                }
                break;
            }
        }
        return null;
    }

    private static byte[] readAll(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
        is.close();
        return bos.toByteArray();
    }

    private static void saveImageToGallery(Activity act, Bitmap bmp) {
        EXEC.execute(() -> {
            try {
                String name = "Hermes_" + System.currentTimeMillis() + ".png";
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                cv.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                if (Build.VERSION.SDK_INT >= 29) {
                    cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Hermes");
                }
                Uri uri = act.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (OutputStream os = act.getContentResolver().openOutputStream(uri)) {
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                    }
                    toast("Saved to Pictures/Hermes");
                }
            } catch (Throwable t) {
                toast("Save failed: " + t.getMessage());
            }
        });
    }

    private static void shareGeneratedImage(Activity act, byte[] pngBytes) {
        try {
            File dir = new File(act.getCacheDir(), "previews");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "hermes_gen_" + System.currentTimeMillis() + ".png");
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(pngBytes);
            }
            Uri uri = FileProvider.getUriForFile(act, "ai.nousresearch.hermes.mobile.files", f);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("image/png");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            act.startActivity(Intent.createChooser(intent, "Share generated image"));
        } catch (Throwable t) {
            toast("Share failed: " + t.getMessage());
        }
    }

    // WaveformView: draws RMS bars from decoded PCM
    private static class WaveformView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;
        private float[] waveformData;
        private float playbackPos = -1f; // played edge in bar units, 0..n; bar i fully played iff i < edge
        private float displayedPos = -1f; // smoothed edge actually drawn (lerped toward playbackPos)
        private final int barColorPlayed = 0xFF0000E8;
        private final int barColorFuture = 0xFFE3E3DC;

        public WaveformView(Context context) {
            super(context);
            d = context.getResources().getDisplayMetrics().density;
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        public void setWaveformData(float[] data) {
            this.waveformData = data;
            invalidate();
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent event) {
            if (waveformData == null || waveformData.length == 0 || sMediaPlayer == null || sAudioDurationMs <= 0) return false;
            if (event.getAction() == android.view.MotionEvent.ACTION_UP || event.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                int n = waveformData.length;
                float x = event.getX();
                int width = getWidth();
                // Same slot geometry as onDraw: bar i owns [i*slot, (i+1)*slot).
                float slot = width / (float) n;
                int i = (int) (x / slot);
                if (i < 0) i = 0;
                if (i >= n) i = n - 1;
                snapToPosition(i + 0.5f);
                int seekPos = (int) (sAudioDurationMs * ((i + 0.5f) / n));
                try { sMediaPlayer.seekTo(seekPos); } catch (Throwable ignored) {}
                return true;
            }
            return super.onTouchEvent(event);
        }

        public void setPlaybackPosition(float pos) {
            if (pos < 0f) pos = 0f;
            if (waveformData != null && pos > waveformData.length) pos = waveformData.length;
            // Only snap on (re)start / explicit seek; normal playback eases 0->100% continuously.
            if (displayedPos < 0f) displayedPos = pos;
            this.playbackPos = pos;
            invalidate();
        }

        public void snapToPosition(float pos) {
            if (pos < 0f) pos = 0f;
            if (waveformData != null && pos > waveformData.length) pos = waveformData.length;
            displayedPos = pos;
            this.playbackPos = pos;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (waveformData == null || waveformData.length == 0) return;

            int width = getWidth();
            int height = getHeight();
            if (width <= 0 || height <= 0) return;
            int n = waveformData.length;
            // Smooth edge: chase the real playhead so motion is continuous, not stepped frames.
            if (displayedPos >= 0f && playbackPos >= 0f) {
                float diff = playbackPos - displayedPos;
                if (Math.abs(diff) < 0.01f) displayedPos = playbackPos;
                else {
                    displayedPos += diff * 0.18f;
                    if (Math.abs(diff) > 0.02f) postInvalidateOnAnimation();
                }
            } else if (playbackPos >= 0f) {
                displayedPos = playbackPos;
            }
            float edge = displayedPos >= 0f ? displayedPos : playbackPos;
            float slot = width / (float) n;
            float gap = Math.max(1f, slot * 0.25f);
            float barW = Math.max(1f, slot - gap);
            float maxBarHeight = Math.max(barW, height * 0.9f);
            float centerY = height / 2f;
            // left-aligned (reference: bars start at left edge)
            float x = 0;
            // Find max RMS for normalization
            float maxRms = 0.001f;
            for (float v : waveformData) if (v > maxRms) maxRms = v;

            for (int i = 0; i < n; i++) {
                float rms = waveformData[i];
                float barHeight = Math.max(2f, (rms / maxRms) * maxBarHeight);
                float top = centerY - barHeight / 2f;
                float bottom = centerY + barHeight / 2f;
                if (edge >= 0f && i < edge) {
                    paint.setColor(barColorPlayed);
                } else {
                    paint.setColor(barColorFuture);
                }
                float radius = Math.min(barW, barHeight) / 2f;
                canvas.drawRoundRect(x, top, x + barW, bottom, radius, radius, paint);
                x += slot;
            }
            // Fractional progress edge: partially played bar up to the exact playhead.
            if (edge >= 0f && edge < n) {
                int i = (int) edge;
                float frac = edge - i;
                if (frac > 0.01f && i < n) {
                    float rms = waveformData[i];
                    float barHeight = Math.max(2f, (rms / maxRms) * maxBarHeight);
                    float top = centerY - barHeight / 2f;
                    float bottom = centerY + barHeight / 2f;
                    float bx = i * slot;
                    float bw = barW * frac;
                    paint.setColor(barColorPlayed);
                    float radius = Math.min(Math.max(bw, 1f), barHeight) / 2f;
                    canvas.drawRoundRect(bx, top, bx + Math.max(1f, bw), bottom, radius, radius, paint);
                }
            }
        }
    }
}
