package com.neonet.mochi.homerestore;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** บันทึก log ทุกขั้นลงไฟล์ filesDir/logs/ (เก็บไฟล์ล่าสุด 20 ไฟล์) */
public final class RLog {
    private static final String TAG = "MochiRestore";
    private static final int KEEP_FILES = 20;
    private static File current;
    private static final ArrayDeque<String> recent = new ArrayDeque<>();

    private RLog() {}

    public static File logDir(Context c) {
        File d = new File(c.getFilesDir(), "logs");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** เริ่มไฟล์ log ใหม่สำหรับงานหนึ่งรอบ */
    public static synchronized void startSession(Context c, String name) {
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        current = new File(logDir(c), "restore_" + ts + "_" + name + ".log");
        prune(c);
        i("=== เริ่ม " + name + " · Mochi Home Restore " + BuildInfo.version(c) + " ===");
    }

    public static synchronized void i(String msg) {
        String line = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date()) + "  " + msg;
        Log.i(TAG, msg);
        recent.addLast(line);
        while (recent.size() > 200) recent.removeFirst();
        if (current == null) return;
        try (OutputStream os = new FileOutputStream(current, true)) {
            os.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "write log failed", e);
        }
    }

    public static synchronized String recentText(int lines) {
        List<String> all = new ArrayList<>(recent);
        int from = Math.max(0, all.size() - lines);
        StringBuilder sb = new StringBuilder();
        for (int k = from; k < all.size(); k++) sb.append(all.get(k)).append('\n');
        return sb.toString();
    }

    public static File[] allLogs(Context c) {
        File[] fs = logDir(c).listFiles();
        if (fs == null) return new File[0];
        Arrays.sort(fs, (a, b) -> a.getName().compareTo(b.getName()));
        return fs;
    }

    private static void prune(Context c) {
        File[] fs = allLogs(c);
        for (int k = 0; k < fs.length - KEEP_FILES; k++) {
            //noinspection ResultOfMethodCallIgnored
            fs[k].delete();
        }
    }
}
