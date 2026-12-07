import android.app.Activity;
import android.app.Application;
import android.util.Log;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import ai.nousresearch.hermes.mobile.HermesModHelper;
import ai.nousresearch.hermes.mobile.HermesLog;

public final class HermesBridge {
    private static final java.util.concurrent.ExecutorService EXEC = java.util.concurrent.Executors.newCachedThreadPool();
    private static volatile Application sApp;
    private static volatile psc sProfile;

    public static void init(Application app) {
        if (app == null) return;
        try {
            sApp = app;
            hermesmod.ModState.init(app);
            HermesModHelper.init(app);
        } catch (Throwable t) {
            try { HermesLog.w("ui", "init failed", t); } catch (Throwable ignored) {}
        }
    }

    /** Chat screen hands us its real (instanceId, profileId) pair at controller creation. */
    private static String cleanForSpeech(String s) {
        return s == null ? "" : s.replaceAll("<[^>]+>", "").trim();
    }

    public static void captureProfile(psc profile) {
        try { if (profile != null) sProfile = profile; } catch (Throwable ignored) {}
    }

    private static final java.util.Set<String> QUEUED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static void renderSpeakButton(vi2 msg, je3 composer) {
        // Boundary: this is called from the app's Compose bubble renderer. Never throw into it.
        try {
            if (msg == null || msg.c == null || msg.c.isEmpty()) return;
            jda.a(bfi.b(), "Speak", 16.0f, new HermesModAction(0, msg.c), composer, 0x30);
        } catch (Throwable t) {
            try { HermesLog.w("ui", "speak button failed", t); } catch (Throwable ignored) {}
        }
    }

    /** Called once per completed stream (jji ov3 branch), never per token delta. */
    public static void onReplyComplete(List<?> messages) {
        try {
            if (!hermesmod.ModState.autoDownload || messages == null || messages.isEmpty()) return;
            final List<?> snapshot = new java.util.ArrayList<>(messages);
            EXEC.execute(() -> {
                String hash = null;
                boolean queued = false;
                try {
                    String text = null;
                    for (int i = snapshot.size() - 1; i >= 0; i--) {
                        Object o = snapshot.get(i);
                        if (!(o instanceof vi2)) continue;
                        vi2 m = (vi2) o;
                        if (m.b == null || !"assistant".equals(m.b)) continue;
                        if (m.c == null || m.c.isEmpty()) continue;
                        if (m.a == null || !m.a.startsWith("stream:")) continue;
                        text = m.c;
                        break;
                    }
                    if (text == null) return;
                    final String clean = cleanForSpeech(text);
                    if (clean.isEmpty()) return;
                    hash = HermesModHelper.ttsHashForSpeech(clean);
                    if (hash == null || !QUEUED.add(hash)) return;
                    queued = true;
                    if (HermesModHelper.isCached(clean)) return;
                    HermesModHelper.showSpinner();
                    final String[] mime = new String[1];
                    byte[] audio = requestServerTts(clean, mime);
                    if (audio != null && audio.length > 64) {
                        HermesModHelper.cacheDownloaded(clean, audio, mime[0]);
                        HermesModHelper.finishDownloadProgress();
                    } else {
                        HermesModHelper.hideSpinner();
                    }
                } catch (Throwable t) {
                    HermesLog.w("tts", "auto download failed", t);
                    HermesModHelper.hideSpinner();
                } finally {
                    if (queued) QUEUED.remove(hash);
                }
            });
        } catch (Throwable t) {
            try { HermesLog.w("tts", "auto download failed", t); } catch (Throwable ignored) {}
        }
    }

    public static void renderImageGenButton(je3 composer) {
      try {
        g3h.e(
            dki.h(),
            "Create image",
            new HermesModAction(1, null),
            null,
            true,
            null,
            0.0f,
            0.0f,
            0L,
            0L,
            false,
            false,
            composer,
            48,
            0,
            0xfe8
        );
      } catch (Throwable t) {
        try { HermesLog.w("ui", "image button failed", t); } catch (Throwable ignored) {}
      }
    }

    public static void handleAction(int kind, String text) {
      try {
        if (kind == 0) {
            if (text == null || text.trim().isEmpty()) return;
            HermesModHelper.showSpinner();
            final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
            HermesModHelper.toggleSpeak(text, new HermesModHelper.ServerTtsFetcher() {
                @Override
                public byte[] fetchAudio(String cleanText, String[] outMime) {
                    // The retry card reuses this fetcher (HermesModHelper.toggleSpeak), so cap the tap chain at one network attempt.
                    if (attempts.incrementAndGet() > 1) return null;
                    try {
                        return requestServerTts(cleanText, outMime);
                    } catch (Throwable t) {
                        HermesLog.setTtsDiag("bridge threw: " + t);
                        return null;
                    }
                }
            });
        } else if (kind == 1) {
            HermesModHelper.openImageGenDialog();
        }
      } catch (Throwable t) {
        try { HermesLog.w("ui", "action failed", t); } catch (Throwable ignored) {}
      }
    }

    public static void showLogs() {
        try {
            Activity act = HermesModHelper.getTopActivity();
            if (act != null && !act.isFinishing()) {
                HermesModHelper.showLogDialog(act);
            }
        } catch (Throwable t) {
            try { HermesLog.w("ui", "logs failed", t); } catch (Throwable ignored) {}
        }
    }

    // Cloud voice comes from the app's own dashboard: base URL + credential are read from the
    // app's encrypted instance store, so nothing host-specific is compiled in.
    private static final String FALLBACK_BASE = "";
    private static volatile boolean sResolved;
    private static volatile String sBase;
    private static volatile String sToken;

    // Synchronized: Speak and auto-download resolve concurrently on EXEC threads; a failed
    // pass must not latch sResolved, and one bad SavedInstance must not abort the rest.
    private static synchronized void resolveEndpoint() {
        if (sResolved) return;
        Object picked = null;
        int cookies = -1;
        try {
            Application app = sApp;
            if (app == null) return;
            Object svc = app.getClass().getMethod("a").invoke(app);
            if (svc == null) return;
            Object store = svc.getClass().getField("b").get(svc);          // c80.b = instance store
            if (store == null) return;
            java.util.List<?> saved = (java.util.List<?>) store.getClass().getMethod("a").invoke(store);
            if (saved == null) return;
            String firstBase = null;
            for (Object s : saved) {
                try {
                    if (s == null) continue;
                    Object inst = s.getClass().getField("a").get(s);       // SavedInstance.installation
                    if (inst == null) continue;
                    Object addr = inst.getClass().getField("c").get(inst); // Installation.address
                    if (addr == null) continue;
                    Object enabled = inst.getClass().getField("e").get(inst);
                    if (Boolean.FALSE.equals(enabled)) continue;
                    String base = addr.toString().trim().replaceAll("/+$", "");
                    if (base.isEmpty()) continue;
                    Object cred = s.getClass().getField("b").get(s);       // SavedInstance.credential
                    String tok = cred instanceof String ? ((String) cred).trim() : null;
                    if (tok != null && !tok.isEmpty()) {
                        sBase = base;
                        sToken = tok;
                        picked = s;
                        break;
                    }
                    if (firstBase == null) { firstBase = base; picked = s; }
                } catch (Throwable ignored) {}
            }
            if (sBase == null) sBase = firstBase;
            if (sBase == null || sBase.isEmpty()) return;
            try {
                Object raw = picked.getClass().getField("c").get(picked);
                if (raw instanceof java.util.List) cookies = ((java.util.List<?>) raw).size();
            } catch (Throwable ignored) {}
            sResolved = true;
            HermesLog.i("tts", "endpoint " + sBase + " tokenLen=" + (sToken == null ? -1 : sToken.length())
                    + " cookies=" + cookies);
        } catch (Throwable t) {
            HermesLog.i("tts", "endpoint lookup failed: " + t);
        }
    }

    private static byte[] requestServerTts(String cleanText, String[] outMime) {
        if (cleanText == null || cleanText.isEmpty() || outMime == null || outMime.length == 0) return null;
        java.net.HttpURLConnection c = null;
        try {
            resolveEndpoint();
            String base = sBase != null ? sBase.trim().replaceAll("/+$", "") : FALLBACK_BASE;
            if (base.isEmpty() || !(base.startsWith("http://") || base.startsWith("https://"))) {
                HermesLog.setTtsDiag("no paired server for TTS");
                return null;
            }
            final String token = sToken != null ? sToken.trim() : null;
            if (token == null || token.isEmpty()) {
                HermesLog.setTtsDiag("no session token for TTS");
                return null;
            }
            String prof = sProfile != null && sProfile.b != null ? sProfile.b : "default";
            String endpoint = base + "/api/audio/speak?profile=" + java.net.URLEncoder.encode(prof, "UTF-8");
            byte[] body = ("{\"text\":" + org.json.JSONObject.quote(cleanText) + "}").getBytes("UTF-8");
            c = (java.net.HttpURLConnection) new java.net.URL(endpoint).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(8000);
            c.setReadTimeout(180000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            // Universal auth: use the credential the app already stores for this instance.
            c.setRequestProperty("Accept-Encoding", "identity");
            // Universal auth: use the credential the app already stores for this instance.
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("X-Hermes-Session-Token", token);
            c.getOutputStream().write(body);
            int code = c.getResponseCode();
            if (code != 200) {
                String errBody = "";
                try {
                    java.io.InputStream es = c.getErrorStream();
                    if (es != null) {
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[4096]; int n;
                        while ((n = es.read(buf)) > 0) bo.write(buf, 0, n);
                        es.close();
                        errBody = bo.toString("UTF-8");
                        if (errBody.length() > 200) errBody = errBody.substring(0, 200);
                    }
                } catch (Throwable ignored) {}
                HermesLog.setTtsDiag("bridge http " + code + (errBody.isEmpty() ? "" : " " + errBody));
                HermesLog.i("tts", "bridge http " + code + " " + errBody);
                return null;
            }
            java.io.InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            // Real % from Content-Length (the JSON body carrying data_url). shortcut: chunked
            // responses (total<=0) sit at 0% until done; upgrade only if the server ever drops it.
            long total = c.getContentLengthLong();
            long read = 0;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                read += n;
                if (total > 0) HermesModHelper.setDownloadProgress((int) (read * 100 / total));
            }
            HermesLog.i("tts", "bridge body total=" + total + " enc=" + c.getContentEncoding());
            in.close();
            org.json.JSONObject o = new org.json.JSONObject(bo.toString("UTF-8"));
            String url = o.optString("data_url");
            outMime[0] = o.optString("mime_type", o.optString("mime"));
            int comma = url.indexOf(',');
            if (comma < 0) { HermesLog.setTtsDiag("bridge: bad data_url"); return null; }
            HermesLog.i("tts", "bridge ok " + outMime[0] + " " + (url.length() - comma));
            return android.util.Base64.decode(url.substring(comma + 1), android.util.Base64.DEFAULT);
        } catch (Throwable t) {
            HermesLog.setTtsDiag("bridge threw: " + t);
            HermesLog.i("tts", "bridge threw " + t);
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
