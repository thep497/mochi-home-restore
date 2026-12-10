package com.neonet.mochi.homerestore;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * home_layout.json ใน filesDir · ถ้ายังไม่มีใช้ default_home_layout.json จาก assets
 * v1.7: ใช้ backup ที่เลือกใน BackupStore แทน (home_layout.json เดิมถูกย้ายเป็น backup ชุดหนึ่ง)
 */
public final class LayoutStore {
    public static final String FILE = "home_layout.json";
    public static final String ASSET = "default_home_layout.json";

    private LayoutStore() {}

    public static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    public static JSONObject load(Context c) throws IOException, JSONException {
        return BackupStore.loadSelected(c);
    }

    public static JSONObject loadDefault(Context c) throws IOException, JSONException {
        try (InputStream in = c.getAssets().open(ASSET)) {
            return new JSONObject(readAll(in));
        }
    }

    public static boolean usingDefault(Context c) {
        return BackupStore.DEFAULT_ID.equals(BackupStore.selectedId(c));
    }

    /** ตรวจโครงสร้างก่อนบันทึก (โยน JSONException ถ้าผิด) */
    public static void validate(JSONObject o) throws JSONException {
        JSONArray s = o.getJSONArray("splitShortcuts");
        for (int i = 0; i < s.length(); i++) {
            JSONObject p = s.getJSONObject(i);
            p.getString("label");
            if (BuildInfo.parse(p.getString("left")) == null) throw new JSONException("left ผิดรูปแบบ: " + p);
            if (BuildInfo.parse(p.getString("right")) == null) throw new JSONException("right ผิดรูปแบบ: " + p);
            if (Engine.ratioId(p.getDouble("ratio")) == null) throw new JSONException("ratio ต้องเป็น 0.3-0.7: " + p);
        }
        JSONArray d = o.getJSONArray("bottomDock");
        for (int i = 0; i < d.length(); i++) {
            JSONObject x = d.getJSONObject(i);
            x.getInt("slot");
            if (!x.has("split") && !x.has("app") && !x.has("pickerLabel"))
                throw new JSONException("bottomDock ต้องมี split, app หรือ pickerLabel: " + x);
        }
        validateCards(o.getJSONArray("homeCards"));
        // v1.7: การ์ด Layout 3 (ไม่มีก็ได้)
        if (o.has("homeCardsLayout3")) validateCards(o.getJSONArray("homeCardsLayout3"));
        int lay = o.optInt("homeLayout", 0);
        if (lay < 0 || lay > 3) throw new JSONException("homeLayout ต้องเป็น 1-3");
    }

    static void validateCards(JSONArray h) throws JSONException {
        for (int i = 0; i < h.length(); i++) {
            JSONObject x = h.getJSONObject(i);
            x.getString("id");
            x.getString("target");
            if (!x.has("app") && !x.has("pickerLabel") && !x.has("pickerLabels"))
                throw new JSONException("การ์ดต้องมี app หรือ pickerLabel(s): " + x);
        }
    }

    public static void save(Context c, JSONObject o) throws IOException, JSONException {
        validate(o);
        File tmp = new File(c.getFilesDir(), FILE + ".tmp");
        try (OutputStream os = new FileOutputStream(tmp)) {
            os.write(o.toString(2).getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(file(c))) throw new IOException("rename failed");
    }

    public static void resetToDefault(Context c) {
        //noinspection ResultOfMethodCallIgnored
        file(c).delete();
    }

    public static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toString(StandardCharsets.UTF_8.name());
    }
}
