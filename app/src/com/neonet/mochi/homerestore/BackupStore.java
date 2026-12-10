package com.neonet.mochi.homerestore;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.JsonReader;
import android.util.JsonToken;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * v1.7 เก็บ backup ได้หลายชุด: filesDir/backups/&lt;id&gt;.json (ชุดละไฟล์ · ชื่อ/วันที่/ที่มาอยู่ใน "meta")
 * ชุด "default" = ค่าที่ฝังในแอป (แก้ชื่อ/ลบไม่ได้ ทำสำเนาได้)
 * Export: ชุดเดียว = .json · หลายชุด = .zip (ข้างในเป็น .json แยกไฟล์ แตก/เพิ่มไฟล์แล้ว Import กลับได้)
 */
public final class BackupStore {
    public static final String DEFAULT_ID = "default";
    private static final String PREFS = "backups";

    private BackupStore() {}

    public static final class Entry {
        public final String id, name, created, source;
        public final int layout, splits, dock, cards;
        public final boolean builtin;
        public final int warnings;

        Entry(String id, JSONObject o, boolean builtin) {
            this.id = id;
            this.builtin = builtin;
            JSONObject m = o.optJSONObject("meta");
            if (m == null) m = new JSONObject();
            name = builtin ? "Default (ฝังในแอป)" : m.optString("name", id);
            created = m.optString("created", "");
            source = builtin ? "default" : m.optString("source", "");
            JSONArray w = m.optJSONArray("warnings");
            warnings = w == null ? 0 : w.length();
            layout = o.optInt("homeLayout", 0);
            splits = len(o, "splitShortcuts");
            dock = len(o, "bottomDock");
            cards = len(o, "homeCards") + len(o, "homeCardsLayout3");
        }

        static int len(JSONObject o, String k) {
            JSONArray a = o.optJSONArray(k);
            return a == null ? 0 : a.length();
        }

        public String sourceText() {
            switch (source) {
                case "default": return "ค่าในแอป";
                case "screen": return "Backup จากหน้าจอ";
                case "import": return "Import";
                case "copy": return "สำเนา";
                case "migrated": return "JSON เดิม (v1.6)";
                default: return source;
            }
        }
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "backups");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    static File file(Context c, String id) {
        return new File(dir(c), id + ".json");
    }

    static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
    }

    // ------------------------------------------------------------------ รายการ / เลือก

    /** ย้าย home_layout.json ของ v1.6 (ถ้ามี) มาเป็น backup ชุดหนึ่ง */
    public static synchronized void migrate(Context c) {
        File old = LayoutStore.file(c);
        if (!old.exists()) return;
        try (InputStream in = new FileInputStream(old)) {
            JSONObject o = new JSONObject(LayoutStore.readAll(in));
            String id = add(c, o, "JSON ที่ Import ไว้ (v1.6)", "migrated");
            setSelected(c, id);
            //noinspection ResultOfMethodCallIgnored
            old.renameTo(new File(c.getFilesDir(), LayoutStore.FILE + ".migrated"));
            RLog.i("ย้าย home_layout.json เดิมเป็น backup " + id);
        } catch (Exception e) {
            RLog.i("ย้าย home_layout.json ไม่ได้: " + e);
        }
    }

    public static synchronized List<Entry> list(Context c) {
        migrate(c);
        List<Entry> out = new ArrayList<>();
        try {
            out.add(new Entry(DEFAULT_ID, LayoutStore.loadDefault(c), true));
        } catch (Exception ignored) {
            // asset หายไม่ได้
        }
        List<Entry> user = new ArrayList<>();
        File[] fs = dir(c).listFiles((d, n) -> n.endsWith(".json"));
        if (fs != null) {
            for (File f : fs) {
                try (InputStream in = new FileInputStream(f)) {
                    user.add(new Entry(f.getName().replace(".json", ""), new JSONObject(LayoutStore.readAll(in)), false));
                } catch (Exception e) {
                    RLog.i("อ่าน backup " + f.getName() + " ไม่ได้: " + e);
                }
            }
        }
        user.sort((a, b) -> b.created.compareTo(a.created)); // ใหม่สุดก่อน
        out.addAll(user);
        return out;
    }

    public static JSONObject load(Context c, String id) throws IOException, JSONException {
        if (id == null || DEFAULT_ID.equals(id) || !file(c, id).exists()) return LayoutStore.loadDefault(c);
        try (InputStream in = new FileInputStream(file(c, id))) {
            return new JSONObject(LayoutStore.readAll(in));
        }
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String selectedId(Context c) {
        String id = prefs(c).getString("selected", DEFAULT_ID);
        if (!DEFAULT_ID.equals(id) && !file(c, id).exists()) return DEFAULT_ID;
        return id;
    }

    public static void setSelected(Context c, String id) {
        prefs(c).edit().putString("selected", id).apply();
    }

    public static JSONObject loadSelected(Context c) throws IOException, JSONException {
        migrate(c);
        return load(c, selectedId(c));
    }

    public static String nameOf(Context c, String id) {
        for (Entry e : list(c)) if (e.id.equals(id)) return e.name;
        return id;
    }

    // ------------------------------------------------------------------ เพิ่ม / แก้ / ลบ

    static String uniqueName(Context c, String want, String exceptId) {
        Set<String> names = new HashSet<>();
        for (Entry e : list(c)) if (!e.id.equals(exceptId)) names.add(e.name);
        String n = want.trim().isEmpty() ? "Backup" : want.trim();
        if (!names.contains(n)) return n;
        for (int i = 2; ; i++) if (!names.contains(n + " (" + i + ")")) return n + " (" + i + ")";
    }

    static String newId(Context c) {
        String base = "b" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        String id = base;
        for (int i = 2; file(c, id).exists(); i++) id = base + "_" + i;
        return id;
    }

    /** เพิ่ม backup (ตรวจโครงสร้างก่อน) · คืน id */
    public static synchronized String add(Context c, JSONObject o, String name, String source) throws IOException, JSONException {
        LayoutStore.validate(o);
        JSONObject m = o.optJSONObject("meta");
        if (m == null) m = new JSONObject();
        if (m.optString("created").isEmpty() || "screen".equals(source) || "copy".equals(source)) m.put("created", now());
        if ("import".equals(source)) {
            if (!m.optString("source").isEmpty() && !"import".equals(m.optString("source"))) m.put("originalSource", m.optString("source"));
            m.put("importedAt", now());
        }
        m.put("source", source);
        m.put("name", uniqueName(c, name, null));
        o.put("meta", m);
        String id = newId(c);
        write(c, id, o);
        return id;
    }

    static void write(Context c, String id, JSONObject o) throws IOException {
        writeText(c, id, toText(o));
    }

    static String readText(Context c, String id) throws IOException {
        try (InputStream in = DEFAULT_ID.equals(id)
                ? c.getAssets().open(LayoutStore.ASSET)
                : new FileInputStream(file(c, id))) {
            return LayoutStore.readAll(in);
        }
    }

    private static void writeText(Context c, String id, String json) throws IOException {
        File tmp = new File(dir(c), id + ".tmp");
        try (OutputStream os = new FileOutputStream(tmp)) {
            os.write(json.getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(file(c, id))) throw new IOException("rename failed");
    }

    static synchronized void replaceJson(Context c, String id, String original, String edited)
            throws IOException, JSONException {
        if (DEFAULT_ID.equals(id)) throw new IOException("ทำสำเนา Default ก่อนแก้ JSON");
        if (!readText(c, id).equals(original)) throw new IOException("ชุดนี้ถูกแก้ไขแล้ว ให้เปิดดูใหม่ก่อนบันทึก");
        validateJsonText(edited);
        LayoutStore.validate(new JSONObject(edited));
        writeText(c, id, edited);
    }

    private static void validateJsonText(String text) throws IOException {
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) throw new IOException("JSON ต้องขึ้นต้นด้วย object");
            reader.skipValue();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("มีข้อความต่อท้าย JSON");
        }
    }

    static String toText(JSONObject o) {
        try {
            return o.toString(2).replace("\\/", "/");
        } catch (JSONException e) {
            return o.toString();
        }
    }

    public static synchronized void rename(Context c, String id, String name) throws IOException, JSONException {
        if (DEFAULT_ID.equals(id)) throw new IOException("แก้ชื่อชุด Default ไม่ได้ (ทำสำเนาก่อน)");
        JSONObject o = load(c, id);
        JSONObject m = o.optJSONObject("meta");
        if (m == null) m = new JSONObject();
        m.put("name", uniqueName(c, name, id));
        o.put("meta", m);
        write(c, id, o);
    }

    public static synchronized String duplicate(Context c, String id) throws IOException, JSONException {
        JSONObject o = load(c, id);
        String name = DEFAULT_ID.equals(id) ? "สำเนา Default" : "สำเนา " + nameOf(c, id);
        return add(c, o, name, "copy");
    }

    public static synchronized void delete(Context c, String id) throws IOException {
        if (DEFAULT_ID.equals(id)) throw new IOException("ลบชุด Default ไม่ได้");
        boolean selected = id.equals(selectedId(c));
        if (!file(c, id).delete()) throw new IOException("ลบชุด Backup ไม่สำเร็จ");
        if (selected) setSelected(c, DEFAULT_ID);
    }

    // ------------------------------------------------------------------ Export / Import

    static String safeFileName(String name) {
        String s = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        return s.isEmpty() ? "backup" : s;
    }

    public static void exportJson(Context c, String id, OutputStream os) throws IOException, JSONException {
        os.write(toText(load(c, id)).getBytes(StandardCharsets.UTF_8));
    }

    /** หลายชุด → .zip (แต่ละชุดเป็น .json แยกไฟล์ ตั้งชื่อตามชื่อ backup) */
    public static void exportZip(Context c, List<String> ids, OutputStream os) throws IOException, JSONException {
        Set<String> used = new HashSet<>();
        try (ZipOutputStream zo = new ZipOutputStream(os, StandardCharsets.UTF_8)) {
            for (String id : ids) {
                String base = safeFileName(nameOf(c, id)), n = base + ".json";
                for (int i = 2; used.contains(n.toLowerCase(Locale.ROOT)); i++) n = base + " (" + i + ").json";
                used.add(n.toLowerCase(Locale.ROOT));
                zo.putNextEntry(new ZipEntry(n));
                zo.write(toText(load(c, id)).getBytes(StandardCharsets.UTF_8));
                zo.closeEntry();
            }
        }
    }

    /** Import .json (ชุดเดียว) หรือ .zip (หลายชุด) · คืนรายงานผล */
    public static String importData(Context c, byte[] data, String fileName) throws IOException {
        StringBuilder rep = new StringBuilder();
        int ok = 0, bad = 0;
        if (data.length > 1 && data[0] == 'P' && data[1] == 'K') {
            try (ZipInputStream zi = new ZipInputStream(new ByteArrayInputStream(data), StandardCharsets.UTF_8)) {
                ZipEntry ze;
                while ((ze = zi.getNextEntry()) != null) {
                    String n = ze.getName();
                    String base = n.substring(n.lastIndexOf('/') + 1);
                    if (ze.isDirectory() || n.startsWith("__MACOSX") || base.startsWith(".") || !base.toLowerCase(Locale.ROOT).endsWith(".json")) continue;
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int k;
                    while ((k = zi.read(buf)) > 0) bo.write(buf, 0, k);
                    try {
                        importOne(c, bo.toString(StandardCharsets.UTF_8.name()), base.substring(0, base.length() - 5));
                        ok++;
                    } catch (Exception e) {
                        bad++;
                        rep.append("\n✘ ").append(base).append(": ").append(e.getMessage());
                    }
                }
            }
        } else {
            String fallback = fileName == null ? "Import" : fileName.replaceAll("(?i)\\.json$", "");
            try {
                importOne(c, new String(data, StandardCharsets.UTF_8), fallback);
                ok++;
            } catch (Exception e) {
                bad++;
                rep.append("\n✘ ").append(fileName).append(": ").append(e.getMessage());
            }
        }
        return "นำเข้า " + ok + " ชุด" + (bad > 0 ? " · ผิด " + bad + " ไฟล์" : "") + rep;
    }

    static void importOne(Context c, String text, String fallbackName) throws IOException, JSONException {
        JSONObject o = new JSONObject(text);
        JSONObject m = o.optJSONObject("meta");
        String name = m != null && !m.optString("name").isEmpty() ? m.optString("name") : fallbackName;
        add(c, o, name, "import");
    }

    public static byte[] readBytes(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }
}
