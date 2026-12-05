package ai.nousresearch.hermes.mobile;

import android.content.Context;
import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Tiny file log so failures are visible without adb. */
public final class HermesLog {
    private static final Object LOCK = new Object();
    private static final long MAX_BYTES = 200_000L;
    private static File sFile;
    private static volatile String sTtsDiag = "";

    public static void init(Context ctx) {
        if (ctx != null) sFile = new File(ctx.getFilesDir(), "hermes_mod.log");
    }

    public static void i(String tag, String msg) { write("I", tag, msg, null); }
    public static void w(String tag, String msg, Throwable t) { write("W", tag, msg, t); }
    public static void setTtsDiag(String diag) { sTtsDiag = diag == null ? "" : diag; }
    public static String ttsDiag() { return sTtsDiag; }

    public static String read() {
        synchronized (LOCK) {
            if (sFile == null || !sFile.isFile()) return "(no logs yet)";
            try {
                byte[] data = java.nio.file.Files.readAllBytes(sFile.toPath());
                int start = Math.max(0, data.length - 60_000);
                return new String(data, start, data.length - start, "UTF-8");
            } catch (Throwable t) {
                return "(log read failed: " + t + ")";
            }
        }
    }

    private static void write(String level, String tag, String msg, Throwable t) {
        synchronized (LOCK) {
            if (sFile == null) return;
            try {
                if (sFile.length() > MAX_BYTES) sFile.delete();
                String ts = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
                FileWriter fw = new FileWriter(sFile, true);
                fw.write(ts + " " + level + "/" + tag + ": " + (msg == null ? "" : msg) + "\n");
                if (t != null) {
                    StringWriter sw = new StringWriter();
                    t.printStackTrace(new PrintWriter(sw));
                    fw.write(sw.toString());
                }
                fw.close();
            } catch (Throwable ignored) {}
        }
    }

    private HermesLog() {}
}
