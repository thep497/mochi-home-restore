package com.neonet.mochi.homerestore;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends Activity implements RestoreService.Listener {
    private static final int REQ_EXPORT_JSON = 11, REQ_IMPORT_JSON = 12, REQ_EXPORT_LOG = 13, REQ_EXPORT_ZIP = 14;
    private static final int GREEN = 0xFF2E7D32, BLUE = 0xFF1565C0, GREY = 0xFF455A64, RED = 0xFFC62828, ORANGE = 0xFFEF6C00;

    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView a11yStatus, info, result, logView;
    private Button a11yButton;
    private CheckBox skipExisting, restoreLayout;
    private LinearLayout backupList;
    private TextView backupHeader;
    /** ชุดที่ติ๊กไว้สำหรับ Export */
    private final Set<String> checked = new HashSet<>();
    private List<String> exportIds = new ArrayList<>();
    private String listSig = "";
    private boolean narrowNow;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refresh();
            main.postDelayed(this, 1500);
        }
    };

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        // v1.7 responsive: จอแคบ (แนวตั้ง / ถูกเปิดใน split / หน้าต่างเล็ก) → เรียง 3 ส่วนจากบนลงล่างแล้วเลื่อนทั้งหน้า
        // จอกว้าง (จอรถ 1920x720 เต็มจอ) → 3 คอลัมน์ · Activity ถูกสร้างใหม่ทุกครั้งที่ขนาดเปลี่ยน จึงคำนวณใหม่เอง
        boolean narrow = getResources().getConfiguration().screenWidthDp < 1000;
        narrowNow = narrow;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(0xFF101418);
        root.setPadding(dp(12), dp(8), dp(12), dp(8));

        // ---------- ซ้าย: สถานะ + log
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        root.addView(left, column(narrow, 34));

        TextView title = text("Mochi Home Restore", 26, Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        left.addView(title);

        LinearLayout a11yRow = new LinearLayout(this);
        a11yRow.setGravity(Gravity.CENTER_VERTICAL);
        a11yStatus = text("", 18, Color.WHITE);
        a11yRow.addView(a11yStatus, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        a11yButton = button("เปิดหน้าตั้งค่า\nAccessibility", BLUE, v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        a11yButton.setTextSize(15);
        a11yRow.addView(a11yButton, new LinearLayout.LayoutParams(dp(170), dp(62)));
        left.addView(a11yRow);

        info = text("", 15, 0xFFB0BEC5);
        left.addView(info);
        result = text("", 16, 0xFFFFF59D);
        left.addView(result);

        ScrollView logScroll = new ScrollView(this);
        logView = text("", 12, 0xFF90A4AE);
        logView.setTypeface(Typeface.MONOSPACE);
        logScroll.addView(logView);
        LinearLayout.LayoutParams lsp = narrow
                ? new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(180))
                : new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
        logScroll.setNestedScrollingEnabled(true);
        lsp.topMargin = dp(6);
        left.addView(logScroll, lsp);

        // ---------- กลาง: รายการ backup (v1.7)
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(12), 0, dp(4), 0);
        if (narrow) mid.setPadding(0, dp(10), 0, 0);
        root.addView(mid, column(narrow, 36));
        backupHeader = text("ชุด Backup", 19, Color.WHITE);
        backupHeader.setTypeface(Typeface.DEFAULT_BOLD);
        mid.addView(backupHeader);
        ScrollView listScroll = new ScrollView(this);
        backupList = new LinearLayout(this);
        backupList.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(backupList);
        listScroll.setNestedScrollingEnabled(true);
        mid.addView(listScroll, narrow
                ? new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(260))
                : new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        GridLayout bg = new GridLayout(this);
        bg.setColumnCount(3);
        mid.addView(bg);
        addGrid(bg, button("📷 Backup จากหน้าจอตอนนี้", GREEN, v -> confirmRun(RestoreService.Mode.BACKUP)), 3, 64);
        addGrid(bg, button("แก้ชื่อ", GREY, v -> renameSelected()), 1, 56);
        addGrid(bg, button("ทำสำเนา", GREY, v -> duplicateSelected()), 1, 56);
        addGrid(bg, button("ลบ", RED, v -> deleteSelected()), 1, 56);
        addGrid(bg, button("Export ที่ติ๊ก", GREY, v -> exportChecked()), 1, 56);
        addGrid(bg, button("ติ๊ก/เลิกติ๊กทั้งหมด", GREY, v -> toggleAll()), 1, 56);
        addGrid(bg, button("Import\n.json / .zip", GREY, v -> openDoc()), 1, 56);

        // ---------- ขวา: ปุ่ม Restore (ใช้ชุดที่เลือก)
        ScrollView rightScroll = new ScrollView(this);
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(dp(12), 0, 0, 0);
        if (narrow) {
            right.setPadding(0, dp(10), 0, 0);
            root.addView(right, column(true, 30));
        } else {
            rightScroll.addView(right);
            root.addView(rightScroll, column(false, 30));
        }

        TextView rt = text("Restore จากชุดที่เลือก", 19, Color.WHITE);
        rt.setTypeface(Typeface.DEFAULT_BOLD);
        right.addView(rt);
        GridLayout g = new GridLayout(this);
        g.setColumnCount(2);
        right.addView(g);
        addGrid(g, button("▶ Restore ทั้งหมด\nSplit + แถบล่าง + การ์ด", GREEN, v -> confirmRun(RestoreService.Mode.ALL)), 2, 76);
        addGrid(g, button("เฉพาะ Split", BLUE, v -> confirmRun(RestoreService.Mode.SPLIT)), 1, 64);
        addGrid(g, button("เฉพาะแถบล่าง", BLUE, v -> confirmRun(RestoreService.Mode.DOCK)), 1, 64);
        addGrid(g, button("เฉพาะการ์ด\n(+ Layout)", BLUE, v -> confirmRun(RestoreService.Mode.CARDS)), 1, 64);
        addGrid(g, button("ทดสอบ 1 คู่\n(Split คู่แรก)", ORANGE, v -> confirmRun(RestoreService.Mode.TEST_ONE)), 1, 64);
        addGrid(g, button("Export log", GREY, v -> createDoc(REQ_EXPORT_LOG, "text/plain",
                "mochi_restore_log_" + stamp() + ".txt")), 2, 52);

        skipExisting = new CheckBox(this);
        skipExisting.setText("ข้าม Split ที่มีอยู่แล้วบนหน้า Home");
        skipExisting.setTextSize(15);
        skipExisting.setTextColor(Color.WHITE);
        skipExisting.setChecked(true);
        right.addView(skipExisting);
        restoreLayout = new CheckBox(this);
        restoreLayout.setText("คืนค่า Layout หน้า Home ตาม backup");
        restoreLayout.setTextSize(15);
        restoreLayout.setTextColor(Color.WHITE);
        restoreLayout.setChecked(true);
        right.addView(restoreLayout);

        TextView hint = text("• ใช้เฉพาะตอนจอดรถ · ต่อ CarPlay อยู่ได้ แต่ให้กลับมาหน้ากล่องก่อนเริ่ม และอย่าแตะจอระหว่างทำ · แตะ ■ STOP มุมซ้ายบนเพื่อหยุดทันที\n"
                + "• Backup: เปิดทางลัด Split ทีละคู่ (อ่าน ratio) · cap ภาพแถบล่าง/การ์ด · สลับ Layout 2↔3 แล้วกลับที่เดิม\n"
                + "• แตะชื่อเพื่อเลือกชุด · กด ดู เพื่อเปิดภาพจำลอง · ติ๊กเพื่อ Export", 13, 0xFF90A4AE);
        right.addView(hint);

        if (narrow) {
            root.setOrientation(LinearLayout.VERTICAL);
            ScrollView page = new ScrollView(this);
            page.setFillViewport(true);
            page.setBackgroundColor(0xFF101418);
            page.addView(root);
            setContentView(page);
        } else {
            setContentView(root);
        }
    }

    private LinearLayout.LayoutParams column(boolean narrow, float weight) {
        return narrow ? new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                : new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight);
    }

    private void addGrid(GridLayout g, View v, int span, int heightDp) {
        // v1.7: แถวจัดแบบ FILL ไม่ใช่ baseline (ปุ่ม 2 บรรทัดเคยเลื่อนลงไม่ตรงเพื่อน เช่น Import .json / .zip)
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, GridLayout.FILL),
                GridLayout.spec(GridLayout.UNDEFINED, span, 1f));
        lp.width = 0;
        lp.height = dp(heightDp);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        if (v instanceof Button) {
            ((Button) v).setTextSize(heightDp >= 64 ? 16 : 15);
            v.setPadding(dp(4), 0, dp(4), 0); // ปุ่ม 2 บรรทัดไม่ให้ตัวหนังสือโดนตัด
            ((Button) v).setMinHeight(0);
        }
        g.addView(v, lp);
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setPadding(0, dp(3), 0, dp(3));
        return t;
    }

    private Button button(String s, int color, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(21);
        b.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(12));
        b.setBackground(bg);
        b.setOnClickListener(l);
        return b;
    }

    private static String stamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
    }

    /** manifest จับ configChanges ไว้ (ไม่ให้ Activity ถูกสร้างใหม่บ่อย) → สร้างหน้าใหม่เองเมื่อสลับจอกว้าง/แคบ */
    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if ((c.screenWidthDp < 1000) != narrowNow) recreate();
    }

    @Override protected void onResume() {
        super.onResume();
        RestoreService.setListener(this);
        main.post(ticker);
    }

    @Override protected void onPause() {
        super.onPause();
        RestoreService.setListener(null);
        main.removeCallbacks(ticker);
    }

    @Override public void onJobChanged() {
        refresh();
    }

    private boolean a11yEnabledInSettings() {
        String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String me = new ComponentName(this, RestoreService.class).flattenToString();
        return s != null && (s.contains(me) || s.contains(getPackageName() + "/.RestoreService"));
    }

    private void refresh() {
        RestoreService svc = RestoreService.get();
        boolean on = svc != null;
        if (on) {
            a11yStatus.setText("✅ สิทธิ์ Accessibility: เปิดอยู่" + (svc.isRunning() ? " · กำลังทำงาน" : ""));
            a11yStatus.setTextColor(0xFFA5D6A7);
        } else {
            a11yStatus.setText(a11yEnabledInSettings() ? "⏳ สิทธิ์เปิดแล้ว รอเชื่อมต่อ…" : "❌ ยังไม่ได้เปิดสิทธิ์ Accessibility");
            a11yStatus.setTextColor(0xFFEF9A9A);
        }
        String newId = RestoreService.takeLastBackupId();
        if (newId != null) listSig = ""; // มี backup ใหม่ → วาดรายการใหม่
        try {
            JSONObject o = LayoutStore.load(this);
            String rom = o.optString("romBuild"), devRom = BuildInfo.romBuild();
            long lv = o.optLong("launcherVersionCode", -1), devLv = BuildInfo.launcherVersionCode(this, Engine.L);
            JSONObject meta = o.optJSONObject("meta");
            StringBuilder sb = new StringBuilder();
            sb.append("ชุดที่เลือก: ").append(BackupStore.nameOf(this, BackupStore.selectedId(this)))
                    .append("\nSplit ").append(o.getJSONArray("splitShortcuts").length()).append(" คู่ · แถบล่าง ")
                    .append(o.getJSONArray("bottomDock").length()).append(" ช่อง · การ์ด L2 ")
                    .append(o.getJSONArray("homeCards").length())
                    .append(" · L3 ").append(o.optJSONArray("homeCardsLayout3") == null ? 0 : o.getJSONArray("homeCardsLayout3").length())
                    .append(" · Layout ").append(o.optInt("homeLayout", 0) > 0 ? String.valueOf(o.optInt("homeLayout")) : "-");
            if (meta != null && meta.optJSONArray("warnings") != null && meta.getJSONArray("warnings").length() > 0)
                sb.append("\n⚠ คำเตือนตอน Backup ").append(meta.getJSONArray("warnings").length()).append(" ข้อ: ")
                        .append(meta.getJSONArray("warnings").optString(0));
            sb.append("\nROM: ").append(devRom.contains(rom) ? "ตรงกับ JSON ✔" : "⚠ ไม่ตรง JSON (" + rom + ")");
            sb.append("\nLauncher3 v").append(devLv).append(" (").append(BuildInfo.launcherVersionName(this, Engine.L)).append(") ")
                    .append(devLv == lv ? "✔" : "⚠ JSON=" + lv);
            sb.append("\nแอป ").append(BuildInfo.version(this));
            info.setText(sb.toString());
        } catch (Exception e) {
            info.setText("อ่าน JSON ไม่ได้: " + e.getMessage());
        }
        refreshList();
        String r = RestoreService.lastResult();
        result.setText(r.isEmpty() ? "" : "ผลล่าสุด: " + r);
        logView.setText(RLog.recentText(40));
    }

    // ------------------------------------------------------------------ Restore

    private void confirmRun(RestoreService.Mode mode) {
        RestoreService svc = RestoreService.get();
        if (svc == null) {
            Toast.makeText(this, "ต้องเปิดสิทธิ์ Accessibility ก่อน", Toast.LENGTH_LONG).show();
            return;
        }
        if (svc.isRunning()) {
            Toast.makeText(this, "กำลังทำงานอยู่", Toast.LENGTH_SHORT).show();
            return;
        }
        String warn = "";
        try {
            JSONObject o = LayoutStore.load(this);
            if (!BuildInfo.romBuild().contains(o.optString("romBuild"))
                    || BuildInfo.launcherVersionCode(this, Engine.L) != o.optLong("launcherVersionCode", -1)) {
                warn = "\n\n⚠ ROM หรือ Launcher3 ไม่ตรงกับ JSON — หน้าตาอาจเปลี่ยน ดูหน้าจอตลอด พร้อมกด STOP";
            }
        } catch (Exception e) {
            Toast.makeText(this, "JSON ผิด: " + e.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        String what;
        String setName = BackupStore.nameOf(this, BackupStore.selectedId(this));
        switch (mode) {
            case TEST_ONE: what = "ทดสอบสร้าง Split คู่แรก 1 คู่ (สร้างเสมอ ถ้ามีอยู่แล้วจะได้ไอคอนซ้ำ — กดค้างลบเองทีหลัง)"; break;
            case SPLIT: what = "สร้าง Split ทุกคู่"; break;
            case DOCK: what = "เติมแถบล่าง"; break;
            case CARDS: what = "ตั้งการ์ดหน้า Home (Layout 2 และ 3)" + (restoreLayout.isChecked() ? " แล้วคืนค่า Layout ตาม backup" : ""); break;
            case BACKUP: what = "Backup หน้า Home จากหน้าจอตอนนี้\n- เปิดทางลัด Split ทีละคู่ (แอปจะเด้งขึ้นมาแล้วกลับ Home)\n"
                    + "- cap ภาพแถบล่างและการ์ด · เปิดหน้าเลือกการ์ดเพื่อเก็บภาพ (ไม่เลือกอะไร)\n- สลับ Layout 2 ↔ 3 แล้วกลับ Layout เดิม\nใช้เวลาราว 3–4 นาที"; warn = ""; break;
            default: what = "Restore ทั้งหมด (ใช้เวลาหลายนาที)";
        }
        new AlertDialog.Builder(this)
                .setTitle("ยืนยันว่าจอดรถแล้ว")
                .setMessage((mode == RestoreService.Mode.BACKUP ? "" : "ชุด: " + setName + "\n") + what + "\n\nแอปจะควบคุมหน้าจอเอง ห้ามใช้ตอนขับรถ · ถ้าต่อ CarPlay อยู่ ให้อยู่หน้ากล่อง (ไม่ใช่หน้า CarPlay) และอย่าแตะจอระหว่างทำ\n"
                        + "แตะ ■ STOP มุมซ้ายบนได้ทุกเมื่อ" + warn)
                .setPositiveButton("จอดรถแล้ว — เริ่ม", (d, w) -> {
                    // v1.7: ใช้ service ตัวปัจจุบันตอนกดเริ่ม (หลังติดตั้งทับ ระบบ bind ใหม่ ตัวที่จับไว้ตอนเปิด dialog อาจตายแล้ว)
                    RestoreService cur = RestoreService.get();
                    if (cur == null) {
                        Toast.makeText(this, "Accessibility ยังไม่เชื่อมต่อ ลองใหม่อีกครั้ง", Toast.LENGTH_LONG).show();
                    } else if (!cur.start(mode, skipExisting.isChecked(), restoreLayout.isChecked())) {
                        Toast.makeText(this, "กำลังทำงานอยู่", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("ยกเลิก", null)
                .show();
    }

    // ------------------------------------------------------------------ รายการ backup (v1.7)

    private void refreshList() {
        List<BackupStore.Entry> es = BackupStore.list(this);
        String sel = BackupStore.selectedId(this);
        StringBuilder sig = new StringBuilder(sel).append('|');
        for (BackupStore.Entry e : es) {
            sig.append(e.id).append('|').append(e.name).append('|').append(e.created).append('|').append(e.source)
                    .append('|').append(e.layout).append('|').append(e.splits).append('|').append(e.dock)
                    .append('|').append(e.cards).append('|').append(e.warnings).append('|').append(checked.contains(e.id)).append(';');
        }
        if (sig.toString().equals(listSig)) return;
        listSig = sig.toString();
        Set<String> ids = new HashSet<>();
        for (BackupStore.Entry e : es) ids.add(e.id);
        checked.retainAll(ids);
        backupHeader.setText("ชุด Backup (" + es.size() + ")" + (checked.isEmpty() ? "" : " · ติ๊ก " + checked.size()));
        backupList.removeAllViews();
        for (BackupStore.Entry e : es) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable bgd = new GradientDrawable();
            bgd.setCornerRadius(dp(8));
            boolean isSel = e.id.equals(sel);
            bgd.setColor(isSel ? 0xFF1E3A5F : 0xFF1C2329);
            if (isSel) bgd.setStroke(dp(2), 0xFF64B5F6);
            row.setBackground(bgd);
            row.setPadding(dp(4), dp(4), dp(8), dp(4));
            CheckBox cb = new CheckBox(this);
            cb.setChecked(checked.contains(e.id));
            cb.setOnCheckedChangeListener((v, on) -> {
                if (on) checked.add(e.id);
                else checked.remove(e.id);
                refreshList();
            });
            row.addView(cb, new LinearLayout.LayoutParams(dp(48), dp(48)));
            TextView t = text((isSel ? "● " : "") + e.name, 16, Color.WHITE);
            String sub = (e.created.isEmpty() ? "" : e.created.substring(0, Math.min(16, e.created.length())) + " · ")
                    + e.sourceText() + " · Layout " + (e.layout > 0 ? e.layout : "-")
                    + " · Split " + e.splits + " · แถบล่าง " + e.dock + " · การ์ด " + e.cards
                    + (e.warnings > 0 ? " · ⚠" + e.warnings : "");
            t.setText(t.getText() + "\n" + sub);
            t.setTextSize(15);
            row.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            Button details = button("ดู", GREY, v -> startActivity(
                    new Intent(this, BackupDetailActivity.class).putExtra(BackupDetailActivity.EXTRA_ID, e.id)));
            details.setContentDescription("ดูรายละเอียด " + e.name);
            details.setTextSize(15);
            details.setPadding(0, 0, 0, 0);
            row.addView(details, new LinearLayout.LayoutParams(dp(52), dp(48)));
            row.setOnClickListener(v -> {
                BackupStore.setSelected(this, e.id);
                refresh();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(4);
            backupList.addView(row, lp);
        }
    }

    private void forceList() {
        listSig = "";
        refresh();
    }

    private void renameSelected() {
        String id = BackupStore.selectedId(this);
        if (BackupStore.DEFAULT_ID.equals(id)) {
            toast("ชุด Default แก้ชื่อไม่ได้ — กด \"ทำสำเนา\" ก่อน");
            return;
        }
        EditText ed = new EditText(this);
        ed.setText(BackupStore.nameOf(this, id));
        ed.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this).setTitle("แก้ชื่อ backup").setView(ed)
                .setPositiveButton("บันทึก", (d, w) -> {
                    try {
                        BackupStore.rename(this, id, ed.getText().toString());
                    } catch (Exception e) {
                        error(e);
                    }
                    forceList();
                })
                .setNegativeButton("ยกเลิก", null).show();
    }

    private void duplicateSelected() {
        try {
            String id = BackupStore.duplicate(this, BackupStore.selectedId(this));
            BackupStore.setSelected(this, id);
            toast("ทำสำเนาแล้ว");
        } catch (Exception e) {
            error(e);
        }
        forceList();
    }

    private void deleteSelected() {
        String id = BackupStore.selectedId(this);
        if (BackupStore.DEFAULT_ID.equals(id)) {
            toast("ลบชุด Default ไม่ได้");
            return;
        }
        new AlertDialog.Builder(this).setTitle("ลบ backup?")
                .setMessage("\"" + BackupStore.nameOf(this, id) + "\"\nลบแล้วกู้คืนไม่ได้ (ควร Export ไว้ก่อน)")
                .setPositiveButton("ลบ", (d, w) -> {
                    try {
                        BackupStore.delete(this, id);
                        checked.remove(id);
                    } catch (Exception e) {
                        error(e);
                    }
                    forceList();
                })
                .setNegativeButton("ยกเลิก", null).show();
    }

    private void toggleAll() {
        List<BackupStore.Entry> es = BackupStore.list(this);
        if (checked.size() >= es.size()) checked.clear();
        else for (BackupStore.Entry e : es) checked.add(e.id);
        forceList();
    }

    /** ติ๊ก 0 = ชุดที่เลือก · ติ๊ก 1 = .json · ติ๊กหลายชุด = .zip */
    private void exportChecked() {
        exportIds = new ArrayList<>();
        for (BackupStore.Entry e : BackupStore.list(this)) if (checked.contains(e.id)) exportIds.add(e.id); // เรียงตามรายการ
        if (exportIds.isEmpty()) exportIds.add(BackupStore.selectedId(this));
        if (exportIds.size() == 1) {
            createDoc(REQ_EXPORT_JSON, "application/json", BackupStore.safeFileName(BackupStore.nameOf(this, exportIds.get(0))) + ".json");
        } else {
            createDoc(REQ_EXPORT_ZIP, "application/zip", "mochi_backups_" + exportIds.size() + "_" + stamp() + ".zip");
        }
    }

    private void error(Exception e) {
        new AlertDialog.Builder(this).setTitle("ผิดพลาด").setMessage(String.valueOf(e.getMessage()))
                .setPositiveButton("ตกลง", null).show();
    }

    // ------------------------------------------------------------------ SAF

    private void createDoc(int req, String mime, String name) {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime).putExtra(Intent.EXTRA_TITLE, name);
        try {
            startActivityForResult(i, req);
        } catch (Exception e) {
            Toast.makeText(this, "เปิดหน้าเลือกไฟล์ไม่ได้: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void openDoc() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "application/zip", "application/x-zip-compressed", "text/plain", "application/octet-stream"});
        try {
            startActivityForResult(i, REQ_IMPORT_JSON);
        } catch (Exception e) {
            Toast.makeText(this, "เปิดหน้าเลือกไฟล์ไม่ได้: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            if (req == REQ_EXPORT_JSON) {
                try (OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
                    BackupStore.exportJson(this, exportIds.isEmpty() ? BackupStore.selectedId(this) : exportIds.get(0), os);
                }
                toast("Export .json แล้ว");
            } else if (req == REQ_EXPORT_ZIP) {
                try (OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
                    BackupStore.exportZip(this, exportIds, os);
                }
                toast("Export .zip แล้ว (" + exportIds.size() + " ชุด)");
            } else if (req == REQ_IMPORT_JSON) {
                byte[] bytes;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    bytes = BackupStore.readBytes(in);
                }
                String rep = BackupStore.importData(this, bytes, displayName(uri));
                RLog.i("Import " + uri + ": " + rep);
                listSig = "";
                new AlertDialog.Builder(this).setTitle("Import").setMessage(rep).setPositiveButton("ตกลง", null).show();
            } else if (req == REQ_EXPORT_LOG) {
                try (OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
                    for (File f : RLog.allLogs(this)) {
                        os.write(("##### " + f.getName() + "\n").getBytes(StandardCharsets.UTF_8));
                        try (InputStream in = new FileInputStream(f)) {
                            os.write(LayoutStore.readAll(in).getBytes(StandardCharsets.UTF_8));
                        }
                    }
                }
                toast("Export log แล้ว");
            }
        } catch (Exception e) {
            error(e);
        }
        refresh();
    }

    private String displayName(Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {
            // ไม่มีชื่อไฟล์ก็ได้
        }
        return "Import";
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
