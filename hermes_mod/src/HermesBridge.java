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
        sApp = app;
        hermesmod.ModState.init(app);
        HermesModHelper.init(app);
    }

    /** Chat screen hands us its real (instanceId, profileId) pair at controller creation. */
    private static String cleanForSpeech(String s) {
        return s == null ? "" : s.replaceAll("<[^>]+>", "").trim();
    }

    public static void captureProfile(psc profile) {
        if (profile != null) sProfile = profile;
    }

    private static final java.util.Set<String> QUEUED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static void renderSpeakButton(vi2 msg, je3 composer) {
        if (msg == null || msg.c == null || msg.c.isEmpty()) return;
        // Use the app's own message-action chip builder: Plain (no background), 44dp box, 16dp icon.
        jda.a(bfi.b(), "Speak", 16.0f, new HermesModAction(0, msg.c), composer, 0x30);
    }

    /** Called once per completed stream (jji ov3 branch), never per token delta. */
    public static void onReplyComplete(List<?> messages) {
        if (!hermesmod.ModState.autoDownload || messages == null) return;
        String text = null;
        for (int i = messages.size() - 1; i >= 0; i--) {
            Object o = messages.get(i);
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
        final String hash = HermesModHelper.ttsHashForSpeech(clean);
        if (hash == null || !QUEUED.add(hash)) return;
        EXEC.execute(() -> {
            try {
                if (HermesModHelper.isCached(clean)) return;
                final String[] mime = new String[1];
                byte[] audio = requestServerTts(clean, mime);
                if (audio != null && audio.length > 64) {
                    HermesModHelper.cacheDownloaded(clean, audio, mime[0]);
                }
            } finally {
                QUEUED.remove(hash);
            }
        });
    }

    public static void renderImageGenButton(je3 composer) {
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
    }

    public static void handleAction(int kind, String text) {
        if (kind == 0) {
            HermesModHelper.showSpinner();
            HermesModHelper.toggleSpeak(text, new HermesModHelper.ServerTtsFetcher() {
                @Override
                public byte[] fetchAudio(String cleanText, String[] outMime) {
                    return requestServerTts(cleanText, outMime);
                }
            });
        } else if (kind == 1) {
            HermesModHelper.openImageGenDialog();
        }
    }

    public static void showLogs() {
        Activity act = HermesModHelper.getTopActivity();
        if (act != null && !act.isFinishing()) {
            HermesModHelper.showLogDialog(act);
        }
    }

    // Cloud voice comes from the app's own dashboard: base URL + credential are read from the
    // app's encrypted instance store, so nothing host-specific is compiled in.
    private static final String FALLBACK_BASE = "";
    private static volatile boolean sResolved;
    private static volatile String sBase;
    private static volatile String sToken;

    private static void resolveEndpoint() {
        if (sResolved) return;
        try {
            Application app = sApp;
            if (app == null) return;
            Object svc = app.getClass().getMethod("a").invoke(app);
            Object store = svc.getClass().getField("b").get(svc);          // c80.b = instance store
            java.util.List<?> saved = (java.util.List<?>) store.getClass().getMethod("a").invoke(store);
            Object picked = null;
            for (Object s : saved) {
                Object inst = s.getClass().getField("a").get(s);           // SavedInstance.installation
                Object addr = inst.getClass().getField("c").get(inst);     // Installation.address
                if (addr == null) continue;
                Object enabled = inst.getClass().getField("e").get(inst);
                if (enabled instanceof Boolean && !((Boolean) enabled)) continue;
                sBase = addr.toString().replaceAll("/+$", "");
                Object cred = s.getClass().getField("b").get(s);           // SavedInstance.credential
                if (cred instanceof String) sToken = (String) cred;
                picked = s;
                break;
            }
            int cookies = -1;
            try {
                Object raw = picked == null ? null : picked.getClass().getField("c").get(picked);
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
        java.net.HttpURLConnection c = null;
        try {
            resolveEndpoint();
            String base = sBase != null ? sBase : FALLBACK_BASE;
            if (base == null || base.isEmpty()) {
                HermesLog.setTtsDiag("no paired server for TTS");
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
            c.setRequestProperty("Authorization", "Bearer " + (sToken != null ? sToken : ""));
            if (sToken != null && !sToken.isEmpty()) {
                c.setRequestProperty("X-Hermes-Session-Token", sToken);
            }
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
            HermesModHelper.setDownloadProgress(0);
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                read += n;
                if (total > 0) HermesModHelper.setDownloadProgress((int) (read * 100 / total));
            }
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
