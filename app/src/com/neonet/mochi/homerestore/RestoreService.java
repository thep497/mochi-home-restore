package com.neonet.mochi.homerestore;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * AccessibilityService ตัวเดียวของแอป · ทำงานเฉพาะเมื่อผู้ใช้กดปุ่มในแอป (ไม่มีการเริ่มเองหลังบูต)
 */
public class RestoreService extends AccessibilityService {

    public enum Mode { ALL, SPLIT, DOCK, CARDS, TEST_ONE, BACKUP }

    public interface Listener {
        void onJobChanged();
    }

    private static volatile RestoreService instance;
    private static volatile Listener listener;
    private static volatile String lastResult = "";
    /** id ของ backup ที่เพิ่งสร้าง (ให้หน้าแอปเลือกให้) */
    private static volatile String lastBackupId;
    private volatile boolean restoreLayout = true;

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stopRequested;
    private volatile Thread worker;
    private View overlay;
    private WindowManager overlayWm;
    private TextView overlayText;

    public static RestoreService get() { return instance; }

    public static void setListener(Listener l) { listener = l; }

    public static String lastResult() { return lastResult; }

    public static String takeLastBackupId() {
        String id = lastBackupId;
        lastBackupId = null;
        return id;
    }

    public boolean isRunning() { return worker != null; }

    public boolean isStopRequested() { return stopRequested; }

    public void requestStop() {
        stopRequested = true;
        RLog.i("■ ผู้ใช้กด STOP");
        setStatus("กำลังหยุด…");
    }

    @Override
    protected void onServiceConnected() {
        instance = this;
        android.accessibilityservice.AccessibilityServiceInfo si = getServiceInfo();
        if (si != null) {
            si.eventTypes = android.view.accessibility.AccessibilityEvent.TYPES_ALL_MASK;
            si.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                    | android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                    | android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
            setServiceInfo(si);
        }
        RLog.i("Accessibility service เชื่อมต่อแล้ว svc=" + Integer.toHexString(System.identityHashCode(this))
                + " flags=0x" + Integer.toHexString(si == null ? -1 : si.flags));
        notifyListener();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // ไม่ใช้ event — อ่าน UI tree เฉพาะตอนมีงาน
    }

    @Override
    public void onInterrupt() {}

    @Override
    public boolean onUnbind(Intent intent) {
        RLog.i("Accessibility service ถูก unbind svc=" + Integer.toHexString(System.identityHashCode(this)));
        if (instance == this) instance = null;
        stopRequested = true;
        notifyListener();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        stopRequested = true;
        removeOverlay();
        if (instance == this) instance = null;
        notifyListener();
        super.onDestroy();
    }

    private void notifyListener() {
        Listener l = listener;
        if (l != null) main.post(l::onJobChanged);
    }

    // ------------------------------------------------------------------ overlay STOP

    private void showOverlay() {
        main.post(() -> {
            if (overlay != null) return;
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.HORIZONTAL);
            box.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xE0202020);
            bg.setCornerRadius(16);
            box.setBackground(bg);
            box.setPadding(10, 4, 16, 4);

            Button stop = new Button(this);
            stop.setText("■ STOP");
            stop.setTextSize(20);
            stop.setTextColor(Color.WHITE);
            stop.setAllCaps(false);
            GradientDrawable sb = new GradientDrawable();
            sb.setColor(0xFFD32F2F);
            sb.setCornerRadius(12);
            stop.setBackground(sb);
            stop.setPadding(24, 0, 24, 0);
            stop.setOnClickListener(v -> requestStop());
            box.addView(stop, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 64));

            overlayText = new TextView(this);
            overlayText.setTextColor(Color.WHITE);
            overlayText.setTextSize(15);
            overlayText.setMaxLines(1);
            overlayText.setMaxWidth(470);
            overlayText.setEllipsize(android.text.TextUtils.TruncateAt.END);
            overlayText.setPadding(14, 0, 0, 0);
            overlayText.setText("เริ่มทำงาน…");
            box.addView(overlayText);

            // มุมซ้ายบน (บังแค่นาฬิกาบนแถบบน ไม่ทับปุ่มที่ต้องแตะ)
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = 0;
            lp.y = 0;
            try {
                getSystemService(WindowManager.class).addView(box, lp);
                overlay = box;
                overlayWm = getSystemService(WindowManager.class);
            } catch (Exception e) {
                RLog.i("แสดงปุ่ม STOP แบบปกติไม่ได้: " + e + " → ลอง window context ของจอหลัก");
                try {
                    android.hardware.display.DisplayManager dm = getSystemService(android.hardware.display.DisplayManager.class);
                    android.content.Context wc = createDisplayContext(dm.getDisplay(android.view.Display.DEFAULT_DISPLAY))
                            .createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null);
                    WindowManager wm = wc.getSystemService(WindowManager.class);
                    wm.addView(box, lp);
                    overlay = box;
                    overlayWm = wm;
                } catch (Exception e2) {
                    RLog.i("แสดงปุ่ม STOP ไม่ได้: " + e2 + " (หยุดได้โดยกด Home ค้าง/ปิดสิทธิ์ Accessibility)");
                }
            }
        });
    }

    private void removeOverlay() {
        main.post(() -> {
            if (overlay != null) {
                try {
                    overlayWm.removeView(overlay);
                } catch (Exception ignored) {
                    // already gone
                }
                overlay = null;
                overlayText = null;
            }
        });
    }

    public void setStatus(String s) {
        main.post(() -> {
            if (overlayText != null) overlayText.setText(s);
        });
    }

    // ------------------------------------------------------------------ งาน

    /** เริ่มงาน · คืน false ถ้ามีงานค้างอยู่ */
    public synchronized boolean start(Mode mode, boolean skipExisting, boolean restoreLayout) {
        if (worker != null) return false;
        if (instance != this) {
            RLog.i("ไม่เริ่มงาน: service ตัวนี้ถูก unbind แล้ว svc=" + Integer.toHexString(System.identityHashCode(this)));
            return false;
        }
        stopRequested = false;
        this.restoreLayout = restoreLayout;
        lastResult = "กำลังทำงาน…";
        Thread t = new Thread(() -> runJob(mode, skipExisting), "mochi-restore");
        worker = t;
        showOverlay();
        notifyListener();
        t.start();
        return true;
    }

    private void runJob(Mode mode, boolean skipExisting) {
        RLog.startSession(this, mode.name());
        Stats st = new Stats();
        String result;
        try {
            JSONObject layout = LayoutStore.load(this);
            RLog.i("JSON: " + BackupStore.nameOf(this, BackupStore.selectedId(this)) + " [" + BackupStore.selectedId(this) + "]"
                    + " · ROM เครื่อง=" + BuildInfo.romBuild() + " · ROM ใน JSON=" + layout.optString("romBuild")
                    + " · Launcher3 versionCode เครื่อง=" + BuildInfo.launcherVersionCode(this, Engine.L)
                    + " ใน JSON=" + layout.optLong("launcherVersionCode"));
            Engine e = new Engine(this);
            if (mode == Mode.BACKUP) {
                result = doBackup(e, layout);
                finish(result);
                return;
            }
            if (mode == Mode.ALL || mode == Mode.SPLIT || mode == Mode.TEST_ONE) doSplits(e, layout, mode == Mode.TEST_ONE, skipExisting, st);
            if (mode == Mode.ALL || mode == Mode.DOCK) doDock(e, layout, st);
            if (mode == Mode.ALL || mode == Mode.CARDS) doCards(e, layout, st);
            e.home();
            result = (st.aborted ? "หยุดเพราะ error ซ้ำ 2 ครั้ง · " : "เสร็จ · ") + st;
        } catch (Engine.StopException se) {
            result = "หยุดโดยผู้ใช้ · " + st;
        } catch (Throwable t) {
            RLog.i("ผิดพลาดร้ายแรง: " + android.util.Log.getStackTraceString(t));
            result = "ผิดพลาด: " + t.getMessage() + " · " + st;
        }
        finish(result);
    }

    private void finish(String result) {
        RLog.i("=== " + result + " ===");
        lastResult = result;
        removeOverlay();
        worker = null;
        stopRequested = false;
        notifyListener();
        // กลับมาที่หน้าแอปเพื่อแสดงผล
        try {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } catch (Exception ignored) {
            // ไม่เป็นไร
        }
    }

    static class Stats {
        int ok, skipped, failed, consecutiveFail;
        boolean aborted;
        final List<String> failures = new ArrayList<>();

        @Override public String toString() {
            return "สำเร็จ " + ok + " · ข้าม " + skipped + " · ล้มเหลว " + failed
                    + (failures.isEmpty() ? "" : " (" + String.join(", ", failures) + ")");
        }
    }

    /** บันทึกผลล้มเหลว · ล้มเหลวติดกัน 2 ครั้ง = หยุดทั้งงาน */
    private void fail(Engine e, Stats st, String what, Exception ex) {
        st.failed++;
        st.consecutiveFail++;
        st.failures.add(what);
        RLog.i("  ✘ " + what + ": " + ex.getMessage());
        e.dumpTree(what);
        if (st.consecutiveFail >= 2) {
            st.aborted = true;
            RLog.i("error ซ้ำ 2 ครั้งติดกัน → หยุดงาน (ตามกติกา) ส่ง log + dump ให้พี่เทพ");
        }
    }

    private void doSplits(Engine e, JSONObject layout, boolean onlyFirst, boolean skipExisting, Stats st) throws Exception {
        if (st.aborted) return;
        JSONArray s = layout.getJSONArray("splitShortcuts");
        Set<String> existing = skipExisting && !onlyFirst ? e.scanExistingShortcuts() : java.util.Collections.emptySet();
        int n = onlyFirst ? Math.min(1, s.length()) : s.length();
        for (int i = 0; i < n && !st.aborted; i++) {
            JSONObject p = s.getJSONObject(i);
            String label = p.getString("label");
            if (!onlyFirst && !p.optBoolean("createShortcut", true)) {
                RLog.i("ข้าม " + label + " (createShortcut=false — อยู่ในการ์ด)");
                st.skipped++;
                continue;
            }
            if (!onlyFirst && existing.contains(label)) {
                RLog.i("ข้าม " + label + " (มีอยู่แล้วบนหน้า Home)");
                st.skipped++;
                continue;
            }
            try {
                e.createSplit(p);
                st.ok++;
                st.consecutiveFail = 0;
            } catch (Engine.Skip sk) {
                RLog.i("ข้าม " + label + ": " + sk.getMessage());
                st.skipped++;
            } catch (Engine.StepFail f) {
                fail(e, st, "Split " + label, f);
                e.cleanupSplitPage();
            }
        }
        e.home();
    }

    private void doDock(Engine e, JSONObject layout, Stats st) throws Exception {
        if (st.aborted) return;
        JSONArray d = layout.getJSONArray("bottomDock");
        Map<String, JSONObject> splits = Engine.splitsByLabel(layout);
        for (int i = 0; i < d.length() && !st.aborted; i++) {
            JSONObject x = d.getJSONObject(i);
            int slot = x.getInt("slot");
            List<String> labels = new ArrayList<>();
            try {
                if (x.has("split")) {
                    String sl = x.getString("split");
                    if (!x.optString("pickerLabel").isEmpty()) labels.add(x.getString("pickerLabel"));
                    labels.add(sl);
                    if (!splits.containsKey(sl)) RLog.i("  เตือน: ไม่มี " + sl + " ใน splitShortcuts");
                } else {
                    labels.addAll(e.labelsFor(x.getString("app"), x, "pickerLabel"));
                }
                e.fillDockSlot(slot, labels);
                st.ok++;
                st.consecutiveFail = 0;
            } catch (Engine.Skip sk) {
                RLog.i("ข้ามช่อง " + slot + ": " + sk.getMessage());
                st.skipped++;
            } catch (Engine.StepFail f) {
                fail(e, st, "ช่อง " + slot, f);
                e.closePopup();
            }
        }
        e.home();
    }

    /**
     * v1.7: การ์ดแยกตาม Layout · homeCards = Layout 2 · homeCardsLayout3 = Layout 3
     * สลับไป layout ที่ต้องตั้งทีละแบบ แล้วจบที่ layout ตาม backup (ถ้าติ๊ก "คืนค่า Layout") หรือ layout เดิม
     */
    private void doCards(Engine e, JSONObject layout, Stats st) throws Exception {
        if (st.aborted) return;
        int orig = e.detectLayout();
        int cur = orig;
        int target = restoreLayout && layout.optInt("homeLayout", 0) > 0 ? layout.optInt("homeLayout") : (orig > 0 ? orig : 2);
        RLog.i("การ์ด: Layout ตอนนี้ " + orig + " · จบที่ Layout " + target + (restoreLayout ? " (คืนค่าตาม backup)" : " (คงเดิม)"));
        try {
            for (int lay = 2; lay <= 3 && !st.aborted; lay++) {
                JSONArray h = layout.optJSONArray(lay == 2 ? "homeCards" : "homeCardsLayout3");
                if (h == null || h.length() == 0) continue;
                if (cur != lay) {
                    try {
                        e.switchLayout(lay);
                        cur = lay;
                    } catch (Engine.StepFail f) {
                        fail(e, st, "สลับ Layout " + lay, f);
                        continue;
                    }
                }
                for (int i = 0; i < h.length() && !st.aborted; i++) {
                    JSONObject c = h.getJSONObject(i);
                    String id = c.getString("id");
                    try {
                        if (e.setCard(c, lay)) st.ok++;
                        else st.skipped++;
                        st.consecutiveFail = 0;
                    } catch (Engine.Skip sk) {
                        RLog.i("ข้าม " + id + ": " + sk.getMessage());
                        st.skipped++;
                    } catch (Engine.StepFail f) {
                        fail(e, st, "การ์ด " + id, f);
                        e.closeCardPopup();
                        e.closePopup();
                    }
                }
            }
        } finally {
            if (cur != target && cur > 0) {
                try {
                    e.switchLayout(target);
                } catch (Engine.StepFail f) {
                    RLog.i("สลับกลับ Layout " + target + " ไม่สำเร็จ: " + f.getMessage());
                }
            }
        }
        e.home();
    }

    /** v1.7 Backup จากหน้าจอ → เพิ่มเป็นชุดใหม่ (ฐาน = ชุดที่เลือกอยู่ ใช้เติมส่วนที่อ่านไม่ได้) */
    private String doBackup(Engine e, JSONObject base) throws Exception {
        Backup b = new Backup(e, this, base);
        JSONObject out = b.run(true, true, true);
        JSONObject meta = new JSONObject();
        meta.put("baseBackup", BackupStore.nameOf(this, BackupStore.selectedId(this)));
        meta.put("appVersion", BuildInfo.version(this));
        meta.put("warnings", new JSONArray(b.warnings));
        out.put("meta", meta);
        String name = "Backup " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(new java.util.Date());
        String id = BackupStore.add(this, out, name, "screen");
        BackupStore.setSelected(this, id);
        lastBackupId = id;
        RLog.i("บันทึก backup " + id + " · คำเตือน " + b.warnings.size());
        for (String w : b.warnings) RLog.i("  ⚠ " + w);
        e.home();
        return "Backup เสร็จ → \"" + BackupStore.nameOf(this, id) + "\" · Split " + out.getJSONArray("splitShortcuts").length()
                + " · แถบล่าง " + out.getJSONArray("bottomDock").length() + " ช่อง · การ์ด L2 " + out.optJSONArray("homeCards").length()
                + " · L3 " + (out.optJSONArray("homeCardsLayout3") == null ? 0 : out.getJSONArray("homeCardsLayout3").length())
                + (b.warnings.isEmpty() ? "" : " · ⚠ " + b.warnings.size() + " คำเตือน (ดู log)");
    }
}
