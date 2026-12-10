package com.neonet.mochi.homerestore;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * ตัวจำลองการกดบน Launcher3 ของ ApplePie UFO (A16)
 * หลักการ: หา element จาก resource-id / ข้อความใน UI tree ก่อน · ถ้าไม่เจอค่อยใช้พิกัดจาก setup_home_shortcuts.ps1 (สเกลตามขนาดจอจริง)
 * การเลือกแอปในหน้าเลือก (popup) ใช้ชื่อเท่านั้น — ไม่ใช้พิกัดตายตัว (ตำแหน่งแอปเปลี่ยนตามแอปที่ติดตั้ง)
 */
public final class Engine {
    public static final String L = "com.android.launcher3";
    static final String ID_RATIO_CONTAINER = L + ":id/ratio_container";
    static final String ID_LEFT = L + ":id/left";
    static final String ID_RIGHT = L + ":id/right";
    static final String ID_LEFT_ADD = L + ":id/left_add";
    static final String ID_RIGHT_ADD = L + ":id/right_add";
    static final String ID_SAVE = L + ":id/save";
    static final String ID_RECYCLER = L + ":id/recycler";
    static final String ID_TEXT = L + ":id/text";
    static final String ID_DOCK = L + ":id/ll_container";
    static final String ID_CARD1 = L + ":id/recommend1";
    static final String ACTION_ADD_SPLIT = "android.intent.action.ADD_SPLIT_SCREEN_SHORTCUT";

    static final int BASE_W = 1920, BASE_H = 720;
    static final int MAX_SWIPES = 5;

    /** หยุดโดยผู้ใช้ */
    public static class StopException extends RuntimeException {
        StopException() { super("ผู้ใช้กด STOP"); }
    }

    /** ขั้นตอนหนึ่งล้มเหลว */
    public static class StepFail extends Exception {
        StepFail(String m) { super(m); }
    }

    /** ข้าม (ไม่นับเป็น error) */
    public static class Skip extends Exception {
        Skip(String m) { super(m); }
    }

    private final RestoreService svc;
    final int W, H;
    private final String self;

    public Engine(RestoreService svc) {
        this.svc = svc;
        Rect b = svc.getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
        W = b.width();
        H = b.height();
        self = svc.getPackageName();
        diag("start");
        RLog.i("ขนาดจอจริง " + W + "x" + H + " (พิกัดสำรองสเกลจาก " + BASE_W + "x" + BASE_H + ")");
    }

    // ------------------------------------------------------------------ พื้นฐาน

    void checkStop() {
        if (svc.isStopRequested()) throw new StopException();
    }

    void sleep(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            checkStop();
            try {
                Thread.sleep(Math.min(50, Math.max(1, end - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                throw new StopException();
            }
        }
        checkStop();
    }

    int bx(int x) { return Math.round(x * (float) W / BASE_W); }

    int by(int y) { return Math.round(y * (float) H / BASE_H); }

    void status(String s) {
        RLog.i(s);
        svc.setStatus(s);
    }

    public static String ratioId(double r) {
        int k = (int) Math.round(r * 10);
        if (k < 3 || k > 7) return null;
        return "ratio" + k + "_" + (10 - k);
    }

    static String norm(CharSequence s) {
        if (s == null) return "";
        return s.toString().trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------ อ่าน UI tree

    /** หน้าต่างบนจอหลัก (display 0) · ถ้า getWindows() ว่างลอง getWindowsOnAllDisplays() */
    List<AccessibilityWindowInfo> windows() {
        // ล้าง cache ของ node ทุกครั้ง — ไม่งั้นหลังปัดหน้า Home ตำแหน่ง/การมองเห็นของ node จะค้างค่าเก่า
        try {
            svc.clearCache();
        } catch (Throwable ignored) {
            // API ต่ำกว่า 33
        }
        List<AccessibilityWindowInfo> ws = svc.getWindows();
        if (ws != null && !ws.isEmpty()) return ws;
        List<AccessibilityWindowInfo> out = new ArrayList<>();
        android.util.SparseArray<List<AccessibilityWindowInfo>> all = svc.getWindowsOnAllDisplays();
        if (all != null) {
            List<AccessibilityWindowInfo> d0 = all.get(android.view.Display.DEFAULT_DISPLAY);
            if (d0 != null && !d0.isEmpty()) return d0;
            for (int i = 0; i < all.size(); i++) out.addAll(all.valueAt(i));
        }
        return out;
    }

    /** บันทึกสภาพการอ่านหน้าจอ (ใช้ตอนเริ่มงาน/ตอนพลาด) */
    void diag(String why) {
        List<AccessibilityWindowInfo> ws = svc.getWindows();
        android.util.SparseArray<List<AccessibilityWindowInfo>> all = svc.getWindowsOnAllDisplays();
        AccessibilityNodeInfo act = svc.getRootInActiveWindow();
        StringBuilder sb = new StringBuilder("diag(" + why + "): getWindows=" + (ws == null ? "null" : ws.size()));
        if (all != null) for (int i = 0; i < all.size(); i++) sb.append(" display").append(all.keyAt(i)).append('=').append(all.valueAt(i).size());
        sb.append(" activeRoot=").append(act == null ? "null" : act.getPackageName());
        sb.append(" svc=").append(Integer.toHexString(System.identityHashCode(svc)));
        RLog.i(sb.toString());
    }

    /** root ของทุกหน้าต่าง (ยกเว้นของแอปเราเอง) · หน้าต่าง popup อยู่ก่อน */
    List<AccessibilityNodeInfo> roots() {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        List<AccessibilityWindowInfo> ws = windows();
        if (ws != null) {
            for (AccessibilityWindowInfo w : ws) {
                AccessibilityNodeInfo r = w.getRoot();
                if (r == null) continue;
                if (self.contentEquals(r.getPackageName() == null ? "" : r.getPackageName())) continue;
                out.add(r);
            }
        }
        if (out.isEmpty()) {
            AccessibilityNodeInfo r = svc.getRootInActiveWindow();
            if (r != null) out.add(r);
        }
        return out;
    }

    /**
     * อยู่บนจอจริงไหม · v1.3: ไม่เชื่อ isVisibleToUser() อย่างเดียว เพราะ view ใน workspace ของ Launcher3 ตัวนี้
     * อาจรายงานผิด [อนุมาน] → ดูจากกรอบบนจอด้วย (หน้าที่อยู่นอกจอจะได้กรอบกลับด้าน เช่น [0,94][-3634,561])
     */
    boolean onScreen(AccessibilityNodeInfo n) {
        Rect r = bounds(n);
        boolean box = r.right > r.left && r.bottom > r.top && r.left < W && r.right > 0 && r.top < H && r.bottom > 0;
        return box && (n.isVisibleToUser() || (r.left >= 0 && r.right <= W));
    }

    /**
     * หา node ตาม id · v1.4: findAccessibilityNodeInfosByViewId() หา view ใน workspace ของ Launcher3 ไม่เจอ
     * (เช่น recommend1) ทั้งที่เดินด้วย getChild() เจอ → ถ้า API คืนว่าง ให้เดิน tree เทียบ getViewIdResourceName() เอง
     */
    List<AccessibilityNodeInfo> byId(AccessibilityNodeInfo root, String id) {
        List<AccessibilityNodeInfo> l = root.findAccessibilityNodeInfosByViewId(id);
        if (!l.isEmpty()) return l;
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        walkId(root, id, out, 0, new int[]{0});
        return out;
    }

    private static void walkId(AccessibilityNodeInfo n, String id, List<AccessibilityNodeInfo> out, int depth, int[] count) {
        if (n == null || depth > 40 || ++count[0] > 3000) return;
        if (id.equals(n.getViewIdResourceName())) out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) walkId(n.getChild(i), id, out, depth + 1, count);
    }

    AccessibilityNodeInfo findId(String id) {
        for (AccessibilityNodeInfo r : roots()) {
            for (AccessibilityNodeInfo n : byId(r, id)) if (onScreen(n)) return n;
        }
        return null;
    }

    /** หา node ตาม id โดยไม่สนว่าอยู่บนจอไหม (ใช้ดูว่าหน้านั้นอยู่ซ้ายหรือขวาของจอ) */
    AccessibilityNodeInfo findIdAny(String id) {
        for (AccessibilityNodeInfo r : roots()) {
            List<AccessibilityNodeInfo> l = byId(r, id);
            if (!l.isEmpty()) return l.get(0);
        }
        return null;
    }

    AccessibilityNodeInfo childId(AccessibilityNodeInfo parent, String id) {
        if (parent == null) return null;
        for (AccessibilityNodeInfo n : byId(parent, id)) {
            if (onScreen(n)) return n;
        }
        return null;
    }

    /** ทุก node ที่มีข้อความภายใต้ parent (หน้าเลือกแบบสั้น/ยาวอาจใช้ id ต่างกัน) */
    static void textNodes(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int depth) {
        if (n == null || depth > 12) return;
        CharSequence t = n.getText();
        if (t != null && t.toString().trim().length() > 0) out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) textNodes(n.getChild(i), out, depth + 1);
    }

    static List<AccessibilityNodeInfo> textNodes(AccessibilityNodeInfo parent) {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        textNodes(parent, out, 0);
        return out;
    }

    AccessibilityNodeInfo waitId(String id, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        do {
            AccessibilityNodeInfo n = findId(id);
            if (n != null) return n;
            sleep(200);
        } while (System.currentTimeMillis() < end);
        return null;
    }

    boolean waitGone(String id, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        do {
            if (findId(id) == null) return true;
            sleep(200);
        } while (System.currentTimeMillis() < end);
        return false;
    }

    /** GridView/RecyclerView ของหน้าเลือกแอป (PopupWindow) ที่มีชื่อแอปอยู่ */
    AccessibilityNodeInfo popupRecycler() {
        AccessibilityNodeInfo fallback = null;
        List<AccessibilityWindowInfo> ws = windows();
        if (ws == null) return null;
        for (AccessibilityWindowInfo w : ws) {
            AccessibilityNodeInfo r = w.getRoot();
            if (r == null || !L.contentEquals(r.getPackageName() == null ? "" : r.getPackageName())) continue;
            for (AccessibilityNodeInfo n : byId(r, ID_RECYCLER)) {
                if (!onScreen(n)) continue;
                if (textNodes(n).isEmpty()) continue;
                CharSequence t = w.getTitle();
                if (t != null && t.toString().toLowerCase(Locale.ROOT).contains("popup")) return n;
                if (fallback == null) fallback = n;
            }
        }
        return fallback;
    }

    AccessibilityNodeInfo waitPopup(long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        do {
            AccessibilityNodeInfo n = popupRecycler();
            if (n != null) return n;
            sleep(200);
        } while (System.currentTimeMillis() < end);
        return null;
    }

    /** แอปอื่น (ไม่ใช่ Launcher3/แอปเรา) ขึ้นมาอยู่หน้าจอไหม · คืนชื่อแพ็กเกจ */
    String foreignAppOnScreen() {
        List<AccessibilityWindowInfo> ws = windows();
        if (ws == null) return null;
        for (AccessibilityWindowInfo w : ws) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            AccessibilityNodeInfo r = w.getRoot();
            if (r == null || r.getPackageName() == null) continue;
            String p = r.getPackageName().toString();
            if (!p.equals(L) && !p.equals(self)) return p;
        }
        return null;
    }

    /** บันทึก UI tree ทุกหน้าต่างลง log (แทน uiautomator dump) */
    void dumpTree(String why) {
        RLog.i("----- UI dump (" + why + ") -----");
        diag(why);
        int[] count = {0};
        List<AccessibilityWindowInfo> ws = windows();
        if (ws != null) {
            for (AccessibilityWindowInfo w : ws) {
                RLog.i("WINDOW title=" + w.getTitle() + " type=" + w.getType() + " active=" + w.isActive());
                AccessibilityNodeInfo r = w.getRoot();
                if (r != null) dumpNode(r, 1, count);
            }
        }
        RLog.i("----- end dump (" + count[0] + " nodes) -----");
    }

    private void dumpNode(AccessibilityNodeInfo n, int depth, int[] count) {
        if (n == null || count[0] > 600 || depth > 30) return;
        count[0]++;
        String id = n.getViewIdResourceName();
        CharSequence t = n.getText(), d = n.getContentDescription();
        if (id != null || (t != null && t.length() > 0) || (d != null && d.length() > 0)) {
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            RLog.i("  ".repeat(Math.min(depth, 12)) + (id == null ? "" : id.replace(L + ":id/", "@"))
                    + (t != null && t.length() > 0 ? " t='" + t + "'" : "")
                    + (d != null && d.length() > 0 ? " d='" + d + "'" : "")
                    + (n.isClickable() ? " clk" : "") + (n.isSelected() ? " sel" : "") + " " + b.toShortString());
        }
        for (int i = 0; i < n.getChildCount(); i++) dumpNode(n.getChild(i), depth + 1, count);
    }

    // ------------------------------------------------------------------ gesture

    private boolean gesture(GestureDescription g) {
        checkStop();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean ok = new AtomicBoolean(false);
        boolean sent = svc.dispatchGesture(g, new AccessibilityService.GestureResultCallback() {
            @Override public void onCompleted(GestureDescription d) { ok.set(true); latch.countDown(); }
            @Override public void onCancelled(GestureDescription d) { latch.countDown(); }
        }, new Handler(Looper.getMainLooper()));
        if (!sent) return false;
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            throw new StopException();
        }
        return ok.get();
    }

    boolean tap(int x, int y) {
        Path p = new Path();
        p.moveTo(x, y);
        RLog.i("  tap (" + x + "," + y + ")");
        return gesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, 60)).build());
    }

    boolean longPress(int x, int y) {
        Path p = new Path();
        p.moveTo(x, y);
        RLog.i("  long-press (" + x + "," + y + ")");
        return gesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, 800)).build());
    }

    boolean swipe(int x1, int y1, int x2, int y2, long dur) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        RLog.i("  swipe (" + x1 + "," + y1 + ")→(" + x2 + "," + y2 + ")");
        return gesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, dur)).build());
    }

    static Rect bounds(AccessibilityNodeInfo n) {
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        return r;
    }

    boolean tapNode(AccessibilityNodeInfo n, String what) {
        Rect r = bounds(n);
        RLog.i("  แตะ " + what + " (จาก UI tree " + r.toShortString() + ")");
        return tap(r.centerX(), r.centerY());
    }

    /** แตะ element จาก id · ถ้าไม่เจอใช้พิกัดสำรอง (ฐาน 1920x720) */
    void tapIdOr(String id, int fx, int fy, String what) throws StepFail {
        AccessibilityNodeInfo n = findId(id);
        boolean ok;
        if (n != null) ok = tapNode(n, what);
        else {
            RLog.i("  ไม่เจอ " + id + " → ใช้พิกัดสำรองจาก .ps1 (" + fx + "," + fy + ")");
            ok = tap(bx(fx), by(fy));
        }
        if (!ok) throw new StepFail("แตะ " + what + " ไม่สำเร็จ (gesture ถูกยกเลิก)");
    }

    void home() {
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
        sleep(1200);
    }

    void back() {
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
        sleep(800);
    }

    /** ปิด popup เลือกแอป: BACK ก่อน · popup การ์ดไม่ปิดด้วย BACK → แตะช่องว่างเหนือ popup (ใต้แถบบน) */
    void closePopup() {
        if (popupRecycler() == null) return;
        back();
        if (popupRecycler() == null) return;
        RLog.i("  BACK ไม่ปิด popup → แตะนอก popup");
        tap(bx(960), by(78));
        sleep(800);
        if (popupRecycler() != null) {
            tap(bx(40), by(78));
            sleep(800);
        }
    }

    // ------------------------------------------------------------------ เลือกแอปใน popup

    /**
     * หาแอปตามชื่อใน popup แล้วแตะ · ไม่เจอให้ปัดไปหน้าถัดไปไม่เกิน 5 ครั้ง (ถ้าสุดรายการเร็วกว่านั้นจะปัดย้อนกลับตรวจต้นรายการด้วย)
     * @return true ถ้าแตะแล้ว
     */
    boolean pickInPopup(List<String> labels, String what) {
        AccessibilityNodeInfo rec = waitPopup(3000);
        if (rec == null) {
            RLog.i("  ไม่เจอหน้าเลือกแอป (popup) สำหรับ " + what);
            return false;
        }
        RLog.i("  หา " + labels + " ในหน้าเลือกแอป");
        int dir = 1; // 1 = ถัดไป, -1 = ย้อน
        int swipes = 0, backSwipes = 0;
        String lastSig = null;
        while (true) {
            rec = popupRecycler();
            if (rec == null) return false;
            Rect rb = bounds(rec);
            List<AccessibilityNodeInfo> texts = textNodes(rec);
            StringBuilder sig = new StringBuilder();
            for (AccessibilityNodeInfo t : texts) sig.append(t.getText()).append(';');
            AccessibilityNodeInfo hit = match(texts, labels);
            if (hit != null) {
                AccessibilityNodeInfo item = hit.getParent() != null ? hit.getParent() : hit;
                Rect ib = bounds(item);
                if (!ib.intersect(rb)) ib = bounds(hit);
                if (ib.width() < 30) {
                    // ชิดขอบจนแตะไม่ได้ → เลื่อนเข้ามาครึ่งจอ
                    int cx = rb.centerX(), cy = rb.centerY();
                    if (ib.centerX() < cx) swipe(rb.left + rb.width() / 4, cy, rb.left + rb.width() * 3 / 4, cy, 400);
                    else swipe(rb.left + rb.width() * 3 / 4, cy, rb.left + rb.width() / 4, cy, 400);
                    sleep(900);
                    continue;
                }
                RLog.i("  เจอ '" + hit.getText() + "' " + ib.toShortString() + " (ปัด " + swipes + "/" + backSwipes + ")");
                return tap(ib.centerX(), ib.centerY());
            }
            boolean atEnd = sig.toString().equals(lastSig);
            lastSig = sig.toString();
            if (dir == 1 && (atEnd || swipes >= MAX_SWIPES)) {
                if (atEnd && swipes <= MAX_SWIPES) {
                    dir = -1; // สุดรายการแล้ว ลองย้อนดูต้นรายการ
                    lastSig = null;
                } else break;
            } else if (dir == -1 && (atEnd || backSwipes >= MAX_SWIPES)) {
                break;
            }
            // v1.6: ลากช้า ๆ ทีละ ~55% ของความกว้าง (ไม่ให้ fling) — ลากเต็มจอเร็ว ๆ แล้วรายการพุ่งไปสุดขอบ ข้ามแอปช่วงกลาง
            int cy = rb.centerY();
            int half = rb.width() * 55 / 200;
            if (dir == 1) {
                swipes++;
                swipe(rb.centerX() + half, cy, rb.centerX() - half, cy, 900);
            } else {
                backSwipes++;
                swipe(rb.centerX() - half, cy, rb.centerX() + half, cy, 900);
            }
            sleep(1000);
        }
        RLog.i("  ไม่เจอ " + labels + " หลังปัด " + swipes + " ครั้ง (+ย้อน " + backSwipes + ")");
        return false;
    }

    AccessibilityNodeInfo match(List<AccessibilityNodeInfo> texts, List<String> labels) {
        for (String want : labels) {
            for (AccessibilityNodeInfo t : texts) {
                if (onScreen(t) && t.getText().toString().trim().equals(want.trim())) return t;
            }
        }
        for (String want : labels) {
            String w = norm(want);
            for (AccessibilityNodeInfo t : texts) {
                if (onScreen(t) && norm(t.getText()).equals(w)) return t;
            }
        }
        return null;
    }

    /** ชื่อที่ใช้ค้น: pickerLabel(s) ใน JSON ก่อน แล้วตามด้วยชื่อจาก PackageManager */
    List<String> labelsFor(String comp, JSONObject o, String key) throws Skip {
        Set<String> out = new LinkedHashSet<>();
        if (o != null) {
            JSONArray arr = o.optJSONArray(key + "s");
            if (arr != null) for (int i = 0; i < arr.length(); i++) out.add(arr.optString(i));
            String one = o.optString(key, "");
            if (!one.isEmpty()) out.add(one);
        }
        if (comp != null) {
            if (!BuildInfo.isInstalled(svc, comp)) throw new Skip("ไม่ได้ติดตั้ง " + comp);
            String l = BuildInfo.label(svc, comp);
            if (l != null) out.add(l);
        }
        out.remove("");
        return new ArrayList<>(out);
    }

    // ------------------------------------------------------------------ Split-Screen

    /** อ่านชื่อทางลัดที่มีอยู่บนหน้า Home (ไอคอนบน workspace มีข้อความ เช่น "Maps|LINE") */
    Set<String> scanExistingShortcuts() {
        status("ตรวจทางลัด Split ที่มีอยู่บนหน้า Home…");
        Set<String> found = new LinkedHashSet<>();
        home();
        home();
        String last = null;
        // v1.7: เดิมอ่านแค่ 5 หน้า (0–4) แต่ทางลัดอยู่หน้า 5 → ไม่เจอเลยแล้วสร้างซ้ำ · อ่านได้ถึง 10 หน้า หยุดเมื่อหน้าที่มีข้อความซ้ำหน้าเดิม
        for (int page = 0; page < 10; page++) {
            sleep(500);
            StringBuilder sig = new StringBuilder();
            for (AccessibilityNodeInfo r : roots()) {
                if (r.getPackageName() == null || !L.contentEquals(r.getPackageName())) continue;
                collectTexts(r, found, sig, 0);
            }
            if (sig.length() > 0 && sig.toString().equals(last)) break;
            if (sig.length() > 0) last = sig.toString();
            swipe(bx(1600), by(350), bx(300), by(350), 300);
            sleep(1000);
        }
        home();
        home();
        RLog.i("ทางลัดที่พบ: " + found);
        return found;
    }

    private void collectTexts(AccessibilityNodeInfo n, Set<String> found, StringBuilder sig, int depth) {
        if (n == null || depth > 30) return;
        CharSequence t = n.getText();
        Rect b = bounds(n);
        // v1.7: ไม่เชื่อ isVisibleToUser() (workspace รายงานผิด) · หน้านอกจอได้กรอบกลับด้าน → ใช้กรอบบนจอแทน
        if (t != null && b.right > b.left && b.left >= 0 && b.right <= W && b.bottom > b.top) {
            sig.append(t).append(';');
            if (t.toString().contains("|")) found.add(t.toString().trim());
        }
        for (int i = 0; i < n.getChildCount(); i++) collectTexts(n.getChild(i), found, sig, depth + 1);
    }

    public void createSplit(JSONObject p) throws StepFail, Skip, JSONException {
        String label = p.getString("label");
        double ratio = p.getDouble("ratio");
        String rid = ratioId(ratio);
        if (rid == null) throw new StepFail("ratio ผิด: " + ratio);
        List<String> leftLabels = labelsFor(p.getString("left"), p, "leftPickerLabel");
        List<String> rightLabels = labelsFor(p.getString("right"), p, "rightPickerLabel");
        status("สร้าง Split " + label + " (" + rid.replace("ratio", "").replace('_', ':') + ")");
        try {
            Intent i = new Intent(ACTION_ADD_SPLIT).setPackage(L)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            svc.startActivity(i);
        } catch (Exception e) {
            throw new StepFail("เปิดหน้าสร้าง Split ไม่ได้: " + e);
        }
        if (waitId(ID_RATIO_CONTAINER, 6000) == null) diag("รอหน้าสร้าง Split");
        if (findId(ID_RATIO_CONTAINER) == null) throw new StepFail("หน้าสร้าง Split ไม่ขึ้นภายใน 6 วินาที");
        sleep(600);

        // 1) ratio
        int k = (int) Math.round(ratio * 10);
        int[] ratioX = {0, 0, 0, 662, 810, 959, 1108, 1257};
        tapIdOr(L + ":id/" + rid, ratioX[k], 166, "ratio " + rid);
        sleep(700);
        AccessibilityNodeInfo rn = findId(L + ":id/" + rid);
        if (rn != null && !rn.isSelected()) RLog.i("  เตือน: ปุ่ม " + rid + " ยังไม่ selected");

        // 2) ซ้าย
        int leftFx = (int) Math.round(730 + (ratio - 0.3f) * 250);   // 3:7≈730 5:5≈780
        tapIdOr(ID_LEFT, leftFx, 337, "ช่อง + ซ้าย");
        sleep(800);
        if (!pickInPopup(leftLabels, "ซ้าย")) {
            closePopup();
            throw new StepFail("ไม่เจอแอปซ้าย " + leftLabels);
        }
        sleep(900);
        if (findId(ID_LEFT_ADD) != null) throw new StepFail("เลือกแอปซ้ายแล้วช่องยังว่าง");

        // 3) ขวา
        int rightFx = (int) Math.round(1091 + (ratio - 0.3f) * 245); // 3:7≈1091 5:5≈1140
        tapIdOr(ID_RIGHT, rightFx, 337, "ช่อง + ขวา");
        sleep(800);
        if (!pickInPopup(rightLabels, "ขวา")) {
            closePopup();
            throw new StepFail("ไม่เจอแอปขวา " + rightLabels);
        }
        sleep(900);
        if (findId(ID_RIGHT_ADD) != null) throw new StepFail("เลือกแอปขวาแล้วช่องยังว่าง");

        // 4) SAVE
        tapIdOr(ID_SAVE, 960, 538, "SAVE");
        sleep(1500);
        if (!waitGone(ID_RATIO_CONTAINER, 3000)) {
            if (!confirmPinDialog()) throw new StepFail("กด SAVE แล้วหน้าสร้าง Split ไม่ปิด");
            if (!waitGone(ID_RATIO_CONTAINER, 3000)) throw new StepFail("กด SAVE แล้วหน้าสร้าง Split ไม่ปิด");
        } else {
            confirmPinDialog();
        }
        RLog.i("  ✔ สร้าง " + label + " แล้ว");
    }

    /** เผื่อมีหน้าต่างยืนยัน "เพิ่มไปที่หน้าจอหลัก" (บน A16 ที่ทดสอบไม่มี) */
    boolean confirmPinDialog() {
        String[] words = {"add", "add automatically", "add to home screen", "เพิ่ม", "เพิ่มอัตโนมัติ", "เพิ่มไปที่หน้าจอหลัก"};
        for (AccessibilityNodeInfo r : roots()) {
            for (String w : words) {
                for (AccessibilityNodeInfo n : r.findAccessibilityNodeInfosByText(w)) {
                    if (n.isClickable() && n.isVisibleToUser() && norm(n.getText()).equals(w)) {
                        RLog.i("  พบหน้าต่างยืนยัน → แตะ '" + n.getText() + "'");
                        tapNode(n, "ปุ่มยืนยัน");
                        sleep(1200);
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** ยกเลิกหน้าสร้าง Split ที่ค้างอยู่ (ไม่บันทึก) */
    void cleanupSplitPage() {
        closePopup();
        if (findId(ID_RATIO_CONTAINER) != null) back();
        if (findId(ID_RATIO_CONTAINER) != null) back();
    }

    // ------------------------------------------------------------------ แถบล่าง

    int[] dockSlotCenter(int slot) {
        AccessibilityNodeInfo c = findId(ID_DOCK);
        if (c != null && c.getChildCount() >= slot) {
            AccessibilityNodeInfo ch = c.getChild(slot - 1);
            if (ch != null) {
                Rect r = bounds(ch);
                if (r.width() > 10) return new int[]{r.centerX(), r.centerY()};
            }
        }
        RLog.i("  ไม่เจอ ll_container ช่อง " + slot + " → ใช้พิกัด .ps1");
        return new int[]{bx(273 + 122 * (slot - 1)), by(651)};
    }

    /** @return true = เติมแล้ว · false = ช่องมีแอปอยู่ (แตะแล้วเปิดแอป) */
    /**
     * เติมช่องแถบล่าง · v1.5 (วิธีที่พี่เทพบอก): กดค้างช่อง = ลบแอปเดิมออกแล้วขึ้น "+" → แตะ "+" → หน้าเลือก → เลือกตามชื่อ
     * ช่องว่างอยู่แล้วก็ใช้ได้ (กดค้างแล้วยังเป็น "+") · ถ้าเลือกไม่สำเร็จช่องจะว่างค้าง (log บอก) กด Restore แถบล่างซ้ำได้
     * @return true = เติมแล้ว
     */
    public boolean fillDockSlot(int slot, List<String> labels) throws StepFail {
        status("แถบล่าง ช่อง " + slot + " → " + labels);
        home();
        int[] xy = dockSlotCenter(slot);
        if (!longPress(xy[0], xy[1])) throw new StepFail("กดค้างช่อง " + slot + " ไม่สำเร็จ");
        sleep(1200);
        AccessibilityNodeInfo pop = popupRecycler(); // เผื่อกดค้างที่ "+" แล้วหน้าเลือกขึ้นเลย
        if (pop == null) {
            String fg = foreignAppOnScreen();
            if (fg != null) {
                home();
                throw new StepFail("กดค้างช่อง " + slot + " แล้วเปิด " + fg + " แทน");
            }
            xy = dockSlotCenter(slot);
            if (!tap(xy[0], xy[1])) throw new StepFail("แตะ + ช่อง " + slot + " ไม่สำเร็จ");
            sleep(1000);
            pop = waitPopup(2500);
        }
        if (pop == null) {
            String fg = foreignAppOnScreen();
            if (fg != null) {
                home();
                throw new StepFail("แตะช่อง " + slot + " แล้วเปิด " + fg + " (กดค้างไม่ได้ลบแอปเดิม?)");
            }
            throw new StepFail("แตะ + ช่อง " + slot + " แล้วไม่มีหน้าเลือกแอป");
        }
        if (!pickInPopup(labels, "ช่อง " + slot)) {
            closePopup();
            throw new StepFail("ไม่เจอ " + labels + " ในหน้าเลือกของแถบล่าง (ช่อง " + slot + " ว่างค้างไว้)");
        }
        sleep(1000);
        if (popupRecycler() != null) {
            closePopup();
            throw new StepFail("เลือกแล้ว popup ไม่ปิด (ช่อง " + slot + ")");
        }
        RLog.i("  ✔ ช่อง " + slot + " เรียบร้อย");
        return true;
    }

    // ------------------------------------------------------------------ การ์ดหน้า Home

    /** id ที่ใช้หาหน้าการ์ดของแต่ละ layout · v1.7: container layoutN มีเฉพาะ layout ที่เลือกอยู่ */
    static String[] cardAnchors(int layout) {
        if (layout == 3) return new String[]{L + ":id/layout3", L + ":id/recommend5"};
        if (layout == 1) return new String[]{L + ":id/layout1"};
        return new String[]{L + ":id/layout2", ID_CARD1};
    }

    AccessibilityNodeInfo anchorAny(String[] ids) {
        for (String id : ids) {
            AccessibilityNodeInfo n = findIdAny(id);
            if (n != null) return n;
        }
        return null;
    }

    /**
     * ไปหน้าการ์ด · v1.3: ดูกรอบของ anchor ว่าหน้าการ์ดอยู่ซ้ายหรือขวาของจอ แล้วปัดไปทางนั้น (ไม่ปัดเลยหน้า)
     * v1.7: รองรับ Layout 2/3 (anchor ต่างกัน)
     */
    void gotoCardPage(int layout) throws StepFail {
        String[] ids = cardAnchors(layout);
        AccessibilityNodeInfo now = anchorAny(ids);
        if (now != null && bounds(now).right > bounds(now).left && bounds(now).left >= 0 && bounds(now).right <= W) return; // อยู่หน้าการ์ดแล้ว
        home();
        home();
        for (int i = 0; i < 6; i++) {
            AccessibilityNodeInfo n = anchorAny(ids);
            if (n == null) {
                RLog.i("  [หน้าการ์ด " + i + "] ไม่มี " + ids[0].replace(L + ":id/", "") + " ใน UI tree → ปัดไปหน้าถัดไป");
                swipe(bx(1600), by(350), bx(300), by(350), 300);
                sleep(1500);
                continue;
            }
            Rect r = bounds(n);
            RLog.i("  [หน้าการ์ด " + i + "] " + n.getViewIdResourceName().replace(L + ":id/", "") + " " + r.toShortString() + " visible=" + n.isVisibleToUser());
            if (r.right > r.left && r.left >= 0 && r.right <= W) return; // อยู่บนจอเต็มใบ
            if (r.right > r.left) {
                sleep(800); // กำลังเลื่อนอยู่ รออีกนิด
                continue;
            }
            if (r.left <= 0) {
                RLog.i("  หน้าการ์ดอยู่ซ้ายของจอ → ปัดขวา");
                swipe(bx(300), by(350), bx(1600), by(350), 300);
            } else {
                RLog.i("  หน้าการ์ดอยู่ขวาของจอ → ปัดซ้าย");
                swipe(bx(1600), by(350), bx(300), by(350), 300);
            }
            sleep(1500);
        }
        throw new StepFail("หาหน้าการ์ดของ Layout " + layout + " ไม่เจอ");
    }

    // ------------------------------------------------------------------ Home Page Layout (v1.7)

    static final String SYSUI = "com.android.systemui";

    static String sysprop(String k) {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            Object v = c.getMethod("get", String.class).invoke(null, k);
            return v == null ? null : v.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Layout ที่เลือกอยู่ (1/2/3) · ลองอ่าน persist.x.launcher.layout.index ก่อน ไม่ได้ค่อยหาจากหน้าจอ · -1 = ไม่ทราบ */
    public int detectLayout() {
        String v = sysprop("persist.x.launcher.layout.index");
        try {
            int i = Integer.parseInt(v.trim());
            if (i >= 0 && i <= 2) {
                RLog.i("Layout ปัจจุบัน = " + (i + 1) + " (จาก persist.x.launcher.layout.index)");
                return i + 1;
            }
        } catch (Exception ignored) {
            // อ่าน prop ไม่ได้ → ดูจากหน้าจอ
        }
        home();
        home();
        for (int i = 0; i < 6; i++) {
            for (int n = 1; n <= 3; n++) {
                if (findIdAny(L + ":id/layout" + n) != null) {
                    RLog.i("Layout ปัจจุบัน = " + n + " (จาก UI tree หน้า " + i + ", prop='" + v + "')");
                    return n;
                }
            }
            swipe(bx(1600), by(350), bx(300), by(350), 300);
            sleep(1300);
        }
        RLog.i("หา Layout ปัจจุบันไม่ได้ (prop='" + v + "')");
        return -1;
    }

    /** สลับ Home Page Layout ผ่าน Control Center */
    public void switchLayout(int n) throws StepFail {
        status("สลับหน้า Home เป็น Layout " + n);
        home();
        AccessibilityNodeInfo cc = findId(L + ":id/layout_control_center");
        if (cc != null) tapNode(cc, "Control Center");
        else tap(bx(960), by(32));
        AccessibilityNodeInfo sel = waitId(SYSUI + ":id/layout_select" + n, 3500);
        if (sel == null) {
            back();
            throw new StepFail("เปิด Control Center แล้วไม่เจอปุ่ม Layout " + n);
        }
        tapNode(sel, "Layout " + n);
        sleep(3500);
        home();
        int now = detectLayout();
        if (now > 0 && now != n) throw new StepFail("สลับเป็น Layout " + n + " ไม่สำเร็จ (ยังเป็น " + now + ")");
        RLog.i("  ✔ ตอนนี้เป็น Layout " + n);
    }

    /** ปิดหน้าเลือกของการ์ดโดยไม่เลือกอะไร (BACK ปิดไม่ได้ → แตะช่องว่างเหนือ popup) */
    void closeCardPopup() {
        for (int[] xy : new int[][]{{960, 78}, {40, 78}}) {
            if (popupRecycler() == null) return;
            tap(bx(xy[0]), by(xy[1]));
            sleep(900);
        }
    }

    // ------------------------------------------------------------------ ภาพหน้าจอ (v1.7)

    /** cap จอหลักด้วย AccessibilityService.takeScreenshot() · คืน Bitmap แบบ software (อ่าน pixel ได้) */
    public android.graphics.Bitmap shot() throws StepFail {
        for (int attempt = 0; attempt < 6; attempt++) {
            checkStop();
            CountDownLatch latch = new CountDownLatch(1);
            android.graphics.Bitmap[] out = {null};
            int[] err = {0};
            svc.takeScreenshot(android.view.Display.DEFAULT_DISPLAY, svc.getMainExecutor(), new AccessibilityService.TakeScreenshotCallback() {
                @Override public void onSuccess(AccessibilityService.ScreenshotResult r) {
                    try {
                        android.hardware.HardwareBuffer hb = r.getHardwareBuffer();
                        android.graphics.Bitmap b = android.graphics.Bitmap.wrapHardwareBuffer(hb, r.getColorSpace());
                        if (b != null) out[0] = b.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
                        hb.close();
                    } catch (Throwable t) {
                        RLog.i("  แปลงภาพหน้าจอไม่ได้: " + t);
                    }
                    latch.countDown();
                }

                @Override public void onFailure(int code) {
                    err[0] = code;
                    latch.countDown();
                }
            });
            try {
                latch.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new StopException();
            }
            if (out[0] != null) return out[0];
            RLog.i("  cap ภาพไม่สำเร็จ (code " + err[0] + ") ลองใหม่");
            sleep(600);
        }
        throw new StepFail("cap ภาพหน้าจอไม่ได้");
    }

    AccessibilityNodeInfo findTarget(String target) {
        String[] parts = target.split("/");
        AccessibilityNodeInfo n = findId(L + ":id/" + parts[0]);
        for (int i = 1; i < parts.length && n != null; i++) n = childId(n, L + ":id/" + parts[i]);
        return n;
    }

    /** @return true = ตั้งแล้ว · false = ข้าม (ช่องมีแอปอยู่แล้ว) */
    public boolean setCard(JSONObject c, int layout) throws StepFail, Skip, JSONException {
        String id = c.getString("id");
        String target = c.getString("target");
        List<String> labels;
        try {
            labels = labelsFor(c.has("app") ? c.getString("app") : null, c, "pickerLabel");
        } catch (Skip sk) {
            // v1.7: โปสเตอร์การ์ดมีได้แม้ไม่ได้ลงแอป (เช่น Hulu) → ถ้ามี pickerLabels ก็ใช้ชื่อนั้นเลย
            labels = labelsFor(null, c, "pickerLabel");
            if (labels.isEmpty()) throw sk;
        }
        if (labels.isEmpty()) throw new Skip("ไม่มีชื่อที่จะเลือก");
        status("การ์ด " + id + " (Layout " + layout + ") → " + labels);
        gotoCardPage(layout);
        AccessibilityNodeInfo n = findTarget(target);
        int x, y;
        if (n != null) {
            Rect r = bounds(n);
            x = r.centerX();
            y = r.centerY();
            RLog.i("  เป้าหมาย " + target + " " + r.toShortString());
        } else {
            JSONArray f = c.getJSONArray("fallbackXY");
            x = bx(f.getInt(0));
            y = by(f.getInt(1));
            RLog.i("  ไม่เจอ " + target + " → ใช้พิกัด .ps1 (" + f.getInt(0) + "," + f.getInt(1) + ")");
        }
        boolean lp = "longpress".equals(c.optString("gesture", "longpress"));
        if (!(lp ? longPress(x, y) : tap(x, y))) throw new StepFail("gesture ที่ " + id + " ไม่สำเร็จ");
        sleep(1000);
        AccessibilityNodeInfo pop = waitPopup(2500);
        if (pop == null) {
            String fg = foreignAppOnScreen();
            if (fg != null) {
                RLog.i("  " + id + " มีแอปอยู่แล้ว (เปิด " + fg + ") → ข้าม");
                home();
                return false;
            }
            throw new StepFail(id + ": ไม่มีหน้าเลือกแอปขึ้นมา");
        }
        if (!pickInPopup(labels, id)) {
            closeCardPopup();
            closePopup();
            throw new StepFail(id + ": ไม่เจอ " + labels);
        }
        sleep(1200);
        if (popupRecycler() != null) {
            closeCardPopup();
            throw new StepFail(id + ": เลือกแล้ว popup ไม่ปิด");
        }
        RLog.i("  ✔ " + id + " เรียบร้อย");
        return true;
    }

    // ------------------------------------------------------------------ helper ใช้ร่วม

    static Map<String, JSONObject> splitsByLabel(JSONObject layout) throws JSONException {
        Map<String, JSONObject> m = new HashMap<>();
        JSONArray s = layout.getJSONArray("splitShortcuts");
        for (int i = 0; i < s.length(); i++) m.put(s.getJSONObject(i).getString("label"), s.getJSONObject(i));
        return m;
    }
}
