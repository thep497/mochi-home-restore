package com.neonet.mochi.homerestore;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * v1.7 Backup จากหน้าจอจริง
 * 1) เดินทุกหน้า Home: cap ภาพ + อ่านชื่อไอคอน → คลังไอคอนอ้างอิง (สร้างใหม่ทุกครั้ง) + รายชื่อทางลัด Split
 * 2) แถบล่าง: cap แล้วเทียบไอคอนแต่ละช่องกับคลัง
 * 3) Split: แตะเปิดทีละคู่ → อ่านแอปซ้าย/ขวาและ ratio จากกรอบหน้าต่าง → กลับ Home
 * 4) การ์ด Layout 2 และ 3: cap การ์ด + เปิดหน้าเลือก (ไม่เลือก) เก็บโปสเตอร์พร้อมชื่อ → เทียบ · จบแล้วกลับ layout เดิม
 * ส่วนที่อ่านไม่ได้ใช้ค่าจากชุดฐาน (ชุดที่เลือกอยู่) และบันทึกคำเตือนไว้ใน meta.warnings
 */
public final class Backup {
    private final Engine e;
    private final RestoreService svc;
    private final JSONObject base;
    final List<String> warnings = new ArrayList<>();
    private final Map<String, String> labelToComp = new HashMap<>();
    private final List<ImageMatch.Ref> iconRefs = new ArrayList<>();
    private final Map<String, Integer> splitPage = new LinkedHashMap<>();

    /** การ์ดของแต่ละ layout: id, target, gesture, ชนิด (long/short/icon), fallbackXY (ฐาน 1920x720) */
    static final Object[][] CARDS_L2 = {
            {"card1", "recommend1", "longpress", "long", 200, 300},
            {"card2Top", "recommend2/v_first_image", "longpress", "short", 580, 210},
            {"card2Bottom", "recommend2/v_second_image", "longpress", "short", 580, 443},
            {"card3Top", "recommend3/v_first_image", "longpress", "short", 960, 210},
            {"card3Left", "recommend3/app3", "tap", "icon", 888, 390},
            {"card3Right", "recommend3/app4", "tap", "icon", 1032, 390},
            {"card4", "recommend4", "longpress", "long", 1340, 300},
    };
    static final Object[][] CARDS_L3 = {
            {"card5Top", "recommend5/v_first_image", "longpress", "short", 954, 212},
            {"card5Bottom", "recommend5/v_second_image", "longpress", "short", 954, 443},
            {"card6", "recommend6", "longpress", "long", 1335, 327},
    };

    public Backup(Engine e, RestoreService svc, JSONObject base) {
        this.e = e;
        this.svc = svc;
        this.base = base;
        PackageManager pm = svc.getPackageManager();
        for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            String comp = ri.activityInfo.packageName + "/" + ri.activityInfo.name;
            CharSequence l = ri.loadLabel(pm);
            if (l != null) labelToComp.putIfAbsent(Engine.norm(l), shortComp(comp));
        }
    }

    static String shortComp(String comp) {
        android.content.ComponentName cn = BuildInfo.parse(comp);
        return cn == null ? comp : cn.flattenToShortString();
    }

    void warn(String s) {
        warnings.add(s);
        RLog.i("  ⚠ " + s);
    }

    public JSONObject run(boolean doSplits, boolean doDock, boolean doCards) throws Exception {
        JSONObject out = new JSONObject();
        out.put("version", 2);
        out.put("deviceProfile", base.optString("deviceProfile", "IM6_1920x720_A16"));
        out.put("romBuild", BuildInfo.romBuild());
        out.put("launcherPackage", Engine.L);
        out.put("launcherVersionCode", BuildInfo.launcherVersionCode(svc, Engine.L));
        out.put("launcherVersionName", BuildInfo.launcherVersionName(svc, Engine.L));
        out.put("baseScreen", new JSONObject().put("width", 1920).put("height", 720));

        int origLayout = e.detectLayout();
        out.put("homeLayout", origLayout > 0 ? origLayout : base.optInt("homeLayout", 2));
        if (origLayout <= 0) warn("อ่าน Layout ปัจจุบันไม่ได้ → ใช้ค่าจากชุดฐาน");

        scanPages();

        JSONArray dock = doDock ? captureDock() : base.optJSONArray("bottomDock");
        out.put("bottomDock", dock == null ? new JSONArray() : dock);
        out.put("splitShortcuts", doSplits ? captureSplits(out.getJSONArray("bottomDock")) : base.getJSONArray("splitShortcuts"));

        if (doCards) {
            int cur = origLayout;
            try {
                for (int lay = 2; lay <= 3; lay++) {
                    if (cur != lay) {
                        e.switchLayout(lay);
                        cur = lay;
                    }
                    out.put(lay == 2 ? "homeCards" : "homeCardsLayout3", captureCards(lay));
                }
            } finally {
                int back = origLayout > 0 ? origLayout : 2;
                if (cur != back) {
                    try {
                        e.switchLayout(back);
                    } catch (Engine.StepFail f) {
                        warn("สลับกลับ Layout " + back + " ไม่สำเร็จ: " + f.getMessage());
                    }
                }
            }
        } else {
            out.put("homeCards", base.optJSONArray("homeCards"));
            if (base.has("homeCardsLayout3")) out.put("homeCardsLayout3", base.getJSONArray("homeCardsLayout3"));
        }
        e.home();
        return out;
    }

    // ------------------------------------------------------------------ 1) หน้า Home → คลังไอคอน

    void scanPages() throws Engine.StepFail {
        e.status("Backup: อ่านไอคอนทุกหน้า Home…");
        e.home();
        e.home();
        String last = null;
        int size = Math.round(120f * e.W / Engine.BASE_W);
        for (int page = 0; page < 8; page++) {
            e.sleep(700);
            Bitmap bm = e.shot();
            StringBuilder sig = new StringBuilder();
            List<AccessibilityNodeInfo> items = new ArrayList<>();
            for (AccessibilityNodeInfo r : e.roots()) {
                if (r.getPackageName() == null || !Engine.L.contentEquals(r.getPackageName())) continue;
                collectItems(r, items, 0);
            }
            for (AccessibilityNodeInfo n : items) {
                String label = n.getText().toString().trim();
                sig.append(label).append(';');
                Rect b = Engine.bounds(n);
                ImageMatch.Ref ref = ImageMatch.icon(label, bm, b.centerX(), b.top + Math.round(b.height() * 0.42f), size);
                ref.page = page;
                boolean dup = false;
                for (ImageMatch.Ref x : iconRefs) if (x.label.equals(label)) dup = true;
                if (!dup) iconRefs.add(ref);
                if (label.contains("|") && !splitPage.containsKey(label)) splitPage.put(label, page);
            }
            bm.recycle();
            if (sig.length() > 0 && sig.toString().equals(last)) break;
            if (sig.length() > 0) last = sig.toString();
            e.swipe(e.bx(1600), e.by(350), e.bx(300), e.by(350), 300);
            e.sleep(800);
        }
        RLog.i("คลังไอคอน " + iconRefs.size() + " ตัว · ทางลัด Split " + splitPage.keySet());
        if (iconRefs.isEmpty()) throw new Engine.StepFail("อ่านไอคอนบนหน้า Home ไม่ได้เลย");
    }

    /** ไอคอนบน workspace = TextView ที่แตะได้ มีชื่อ ขนาดราว 269×243 อยู่บนจอเต็มตัว (ไม่รวมแถบล่าง) */
    private void collectItems(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int depth) {
        if (n == null || depth > 30) return;
        CharSequence t = n.getText();
        if (t != null && t.toString().trim().length() > 0 && n.isClickable()) {
            Rect b = Engine.bounds(n);
            // หน้าที่อยู่นอกจอได้กรอบกลับด้าน (left > right) → ต้องเช็ก right > left ก่อน ไม่งั้นนับไอคอนหน้าถัดไปเป็นหน้านี้
            if (b.right > b.left && b.bottom > b.top
                    && b.height() > e.by(180) && b.width() > e.bx(150) && b.width() < e.bx(400)
                    && b.left >= 0 && b.right <= e.W && b.top > e.by(60) && b.bottom < e.by(600)) out.add(n);
        }
        for (int i = 0; i < n.getChildCount(); i++) collectItems(n.getChild(i), out, depth + 1);
    }

    String compForLabel(String label) {
        return labelToComp.get(Engine.norm(label));
    }

    // ------------------------------------------------------------------ 2) แถบล่าง

    JSONArray captureDock() throws Exception {
        e.status("Backup: อ่านแถบล่าง…");
        e.home();
        e.sleep(600);
        Bitmap bm = e.shot();
        int n = 12;
        AccessibilityNodeInfo c = e.findId(Engine.ID_DOCK);
        if (c != null && c.getChildCount() > 0) n = c.getChildCount();
        int size = Math.round(76f * e.W / Engine.BASE_W);
        JSONArray out = new JSONArray();
        for (int slot = 1; slot <= n; slot++) {
            int[] xy = e.dockSlotCenter(slot);
            ImageMatch.Hit h = ImageMatch.matchIcon(ImageMatch.icon("slot" + slot, bm, xy[0], xy[1], size), iconRefs);
            RLog.i("  ช่อง " + slot + ": " + h);
            if (h.best == null || h.score > 60) {
                warn("แถบล่างช่อง " + slot + " ไม่ตรงกับไอคอนไหนเลย (ว่าง \"+\" หรือแอปไม่อยู่บนหน้า Home) → ไม่บันทึกช่องนี้");
                continue;
            }
            if (h.marginPct() < 10) warn("แถบล่างช่อง " + slot + " ไม่แน่ใจ: " + h);
            String label = h.best.label;
            JSONObject x = new JSONObject().put("slot", slot);
            if (label.contains("|")) x.put("split", label);
            else {
                String comp = compForLabel(label);
                if (comp != null) {
                    x.put("app", comp);
                    String pmLabel = BuildInfo.label(svc, comp);
                    if (pmLabel == null || !pmLabel.equals(label)) x.put("pickerLabel", label);
                } else x.put("pickerLabel", label);
            }
            x.put("matchInfo", String.format(java.util.Locale.US, "%.1f margin %d%%", h.score, h.marginPct()));
            out.put(x);
        }
        bm.recycle();
        return out;
    }

    // ------------------------------------------------------------------ 3) Split

    JSONArray captureSplits(JSONArray dock) throws Exception {
        Map<String, JSONObject> baseSplits = Engine.splitsByLabel(base);
        List<String> order = new ArrayList<>();
        Map<String, Integer> placement = new HashMap<>();
        for (int i = 0; i < dock.length(); i++) {
            JSONObject d = dock.getJSONObject(i);
            String s = d.optString("split", "");
            if (!s.isEmpty() && !order.contains(s)) {
                order.add(s);
                placement.put(s, d.getInt("slot"));
            }
        }
        for (String s : splitPage.keySet()) if (!order.contains(s)) order.add(s);

        JSONArray out = new JSONArray();
        for (String label : order) {
            JSONObject p = null;
            if (splitPage.containsKey(label)) {
                try {
                    p = readSplit(label, splitPage.get(label), baseSplits.get(label));
                } catch (Engine.StepFail f) {
                    warn("อ่าน Split " + label + " ไม่ได้: " + f.getMessage());
                    e.home();
                    e.home();
                }
            }
            if (p == null) {
                JSONObject b = baseSplits.get(label);
                if (b == null) {
                    warn("Split " + label + " ไม่มีข้อมูลทั้งจากหน้าจอและชุดฐาน → ไม่บันทึก");
                    continue;
                }
                p = new JSONObject(b.toString());
                p.put("note", "ค่าจากชุดฐาน (อ่านจากหน้าจอไม่ได้)");
            }
            if (placement.containsKey(label)) p.put("placement", "dock" + placement.get(label));
            else p.remove("placement");
            out.put(p);
        }
        // คู่ที่อยู่ในการ์ด (createShortcut=false) อ่านจากหน้าจอไม่ได้ → คงจากชุดฐาน
        for (JSONObject b : baseSplits.values()) {
            if (!b.optBoolean("createShortcut", true) && !order.contains(b.getString("label"))) out.put(new JSONObject(b.toString()));
        }
        return out;
    }

    private static class Win {
        Rect r;
        String pkg, title;
    }

    JSONObject readSplit(String label, int page, JSONObject fallback) throws Exception {
        e.status("Backup: เปิด " + label + " เพื่ออ่านซ้าย/ขวา/ratio");
        e.home();
        e.home();
        // v1.7: ไม่เชื่อเลขหน้าจากตอน scan (จังหวะปัดต่างกัน) → ปัดไปเรื่อย ๆ จนเห็นไอคอนบนจอเต็มตัว
        AccessibilityNodeInfo icon = null;
        for (int i = 0; i < 9 && icon == null; i++) {
            e.sleep(700);
            for (AccessibilityNodeInfo r : e.roots()) {
                if (r.getPackageName() == null || !Engine.L.contentEquals(r.getPackageName())) continue;
                List<AccessibilityNodeInfo> items = new ArrayList<>();
                collectItems(r, items, 0);
                for (AccessibilityNodeInfo n : items) if (n.getText().toString().trim().equals(label)) icon = n;
            }
            if (icon == null) {
                e.swipe(e.bx(1600), e.by(350), e.bx(300), e.by(350), 300);
                e.sleep(900);
            } else RLog.i("  เจอ " + label + " หลังปัด " + i + " ครั้ง (ตอน scan = หน้า " + page + ")");
        }
        if (icon == null) throw new Engine.StepFail("ไม่เจอไอคอน " + label + " บนหน้า " + page);
        e.tapNode(icon, label);

        Rect divider = null;
        List<Win> apps = new ArrayList<>();
        long end = System.currentTimeMillis() + 9000;
        boolean settled = false;
        while (System.currentTimeMillis() < end) {
            e.sleep(700);
            divider = null;
            apps.clear();
            for (AccessibilityWindowInfo w : e.windows()) {
                if (w.getDisplayId() != android.view.Display.DEFAULT_DISPLAY) continue;
                Rect r = new Rect();
                w.getBoundsInScreen(r);
                if (w.getType() == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER) divider = r;
                else if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    AccessibilityNodeInfo root = w.getRoot();
                    String pkg = root == null || root.getPackageName() == null ? null : root.getPackageName().toString();
                    if (Engine.L.equals(pkg) || svc.getPackageName().equals(pkg)) continue;
                    if (r.width() < e.W / 5) continue;
                    Win x = new Win();
                    x.r = r;
                    x.pkg = pkg;
                    x.title = w.getTitle() == null ? null : w.getTitle().toString();
                    apps.add(x);
                }
            }
            if (apps.size() >= 2 && (divider != null || apps.size() >= 2)) {
                if (settled) break;
                settled = true; // อ่านซ้ำอีกรอบให้กรอบนิ่ง
                e.sleep(1200);
            }
        }
        e.home();
        e.home();
        if (apps.size() < 2) throw new Engine.StepFail("แตะแล้วไม่เห็นหน้าต่างแบ่งจอ 2 ฝั่ง (เห็น " + apps.size() + ")");
        apps.sort((a, b) -> Integer.compare(a.r.left, b.r.left));
        Win left = apps.get(0), right = apps.get(apps.size() - 1);
        double cut = divider != null ? divider.centerX() : (left.r.right + right.r.left) / 2.0;
        double ratio = Math.max(0.3, Math.min(0.7, Math.round(cut / e.W * 10) / 10.0));
        String[] names = label.split("\\|", 2);
        String lc = compFor(left, names[0], fallback == null ? null : fallback.optString("left"));
        String rc = compFor(right, names.length > 1 ? names[1] : null, fallback == null ? null : fallback.optString("right"));
        if (lc == null || rc == null) throw new Engine.StepFail("หา component ไม่ได้ (ซ้าย=" + left.pkg + " ขวา=" + right.pkg + ")");
        // กันแตะผิดไอคอน: package ที่เปิดขึ้นมาต้องตรงกับชื่อในป้าย (ถ้ารู้จักชื่อนั้น)
        for (int k = 0; k < 2 && k < names.length; k++) {
            String want = compForLabel(names[k]);
            String got = k == 0 ? left.pkg : right.pkg;
            if (want != null && got != null && !BuildInfo.parse(want).getPackageName().equals(got))
                throw new Engine.StepFail("เปิดแล้วได้ " + got + " ไม่ตรงชื่อ " + names[k] + " (แตะผิดไอคอน?)");
        }
        JSONObject p = new JSONObject().put("label", label).put("left", lc).put("right", rc).put("ratio", ratio);
        RLog.i("  ✔ " + label + ": ซ้าย " + lc + " · ขวา " + rc + " · ratio " + ratio + " (cut x=" + Math.round(cut) + ")");
        return p;
    }

    /** package จากหน้าต่าง → activity ที่ใช้ · ใช้ของชุดฐานถ้า package ตรง (activity เดิม) ไม่งั้นใช้ launcher activity */
    String compFor(Win w, String nameFromLabel, String baseComp) {
        String pkg = w.pkg;
        if (pkg == null && w.title != null) {
            String c = compForLabel(w.title);
            if (c != null) pkg = BuildInfo.parse(c).getPackageName();
        }
        if (pkg == null && nameFromLabel != null) {
            String c = compForLabel(nameFromLabel);
            if (c != null) pkg = BuildInfo.parse(c).getPackageName();
        }
        if (pkg == null) return baseComp == null || baseComp.isEmpty() ? null : baseComp;
        if (baseComp != null && BuildInfo.parse(baseComp) != null && pkg.equals(BuildInfo.parse(baseComp).getPackageName())) return baseComp;
        Intent li = svc.getPackageManager().getLaunchIntentForPackage(pkg);
        if (li != null && li.getComponent() != null) return li.getComponent().flattenToShortString();
        return null;
    }

    // ------------------------------------------------------------------ 4) การ์ด

    private final Map<String, List<ImageMatch.Ref>> posterCache = new HashMap<>();

    JSONArray captureCards(int layout) throws Exception {
        e.status("Backup: อ่านการ์ด Layout " + layout);
        e.gotoCardPage(layout);
        e.sleep(800);
        Object[][] specs = layout == 3 ? CARDS_L3 : CARDS_L2;
        Map<String, Rect> rects = new LinkedHashMap<>();
        for (Object[] s : specs) {
            AccessibilityNodeInfo n = e.findTarget((String) s[1]);
            if (n != null) rects.put((String) s[0], Engine.bounds(n));
            else RLog.i("  ไม่เจอ " + s[1] + " (การ์ดแบบนี้อาจไม่ได้ใช้อยู่)");
        }
        Bitmap bm = e.shot();
        Map<String, ImageMatch.Ref> qs = new HashMap<>();
        for (Object[] s : specs) {
            Rect r = rects.get((String) s[0]);
            if (r == null) continue;
            if ("icon".equals(s[3])) {
                int size = Math.round(Math.min(r.width(), r.height()) * 0.9f);
                qs.put((String) s[0], ImageMatch.icon((String) s[0], bm, r.centerX(), r.centerY(), size));
            } else {
                int ix = r.width() * 8 / 100, iy = r.height() * 8 / 100;
                qs.put((String) s[0], ImageMatch.card((String) s[0], bm, new Rect(r.left + ix, r.top + iy, r.right - ix, r.bottom - iy)));
            }
        }
        bm.recycle();

        JSONArray out = new JSONArray();
        for (Object[] s : specs) {
            String id = (String) s[0], kind = (String) s[3];
            Rect r = rects.get(id);
            ImageMatch.Ref q = qs.get(id);
            if (r == null || q == null) continue;
            JSONObject c = new JSONObject().put("id", id).put("target", s[1]).put("gesture", s[2])
                    .put("fallbackXY", new JSONArray().put(s[4]).put(s[5]));
            ImageMatch.Hit h;
            if ("icon".equals(kind)) {
                h = ImageMatch.matchIcon(q, iconRefs);
                RLog.i("  " + id + ": " + h);
                if (h.best == null || h.score > 60) {
                    warn("การ์ด " + id + " ไม่ตรงกับไอคอนไหน → ไม่บันทึก");
                    continue;
                }
                String comp = compForLabel(h.best.label);
                if (comp != null) c.put("app", comp);
                c.put("pickerLabel", h.best.label);
            } else {
                List<ImageMatch.Ref> refs = posterCache.get(kind);
                if (refs == null) {
                    refs = collectPosters(r, kind);
                    posterCache.put(kind, refs);
                    e.gotoCardPage(layout);
                }
                if (refs.isEmpty()) {
                    warn("การ์ด " + id + ": เก็บภาพในหน้าเลือกไม่ได้ → ไม่บันทึก");
                    continue;
                }
                h = ImageMatch.matchCard(q, refs);
                RLog.i("  " + id + ": " + h);
                c.put("pickerLabels", new JSONArray().put(h.best.label));
                String comp = compForLabel(h.best.label);
                if (comp != null) c.put("app", comp);
            }
            if (h.marginPct() < 10) warn("การ์ด " + id + " ไม่แน่ใจ: " + h);
            c.put("matchInfo", String.format(java.util.Locale.US, "%.2f margin %d%%", h.score, h.marginPct()));
            out.put(c);
        }
        return out;
    }

    /** กดค้างการ์ด → หน้าเลือก → เก็บภาพโปสเตอร์ทุกตัวพร้อมชื่อ (ปัดช้า ๆ) → ปิดโดยไม่เลือก */
    List<ImageMatch.Ref> collectPosters(Rect card, String kind) throws Exception {
        e.status("Backup: เก็บภาพในหน้าเลือกการ์ด (" + kind + ") — ไม่เลือกอะไร");
        List<ImageMatch.Ref> refs = new ArrayList<>();
        if (!e.longPress(card.centerX(), card.centerY())) throw new Engine.StepFail("กดค้างการ์ดไม่สำเร็จ");
        e.sleep(1000);
        if (e.waitPopup(3000) == null) {
            if (e.foreignAppOnScreen() != null) e.home();
            throw new Engine.StepFail("กดค้างการ์ดแล้วไม่มีหน้าเลือก");
        }
        try {
            String last = null;
            int dir = 1;
            for (int i = 0; i < 14; i++) {
                e.sleep(500);
                AccessibilityNodeInfo rec = e.popupRecycler();
                if (rec == null) break;
                Rect rb = Engine.bounds(rec);
                Bitmap bm = e.shot();
                StringBuilder sig = new StringBuilder();
                for (AccessibilityNodeInfo item : e.byId(rec, Engine.L + ":id/layout_image")) {
                    Rect ib = Engine.bounds(item);
                    List<AccessibilityNodeInfo> ts = Engine.textNodes(item);
                    if (ts.isEmpty()) continue;
                    String name = ts.get(0).getText().toString().trim();
                    sig.append(name).append(';');
                    if (ib.width() < e.bx(150) || ib.left < rb.left - 2 || ib.right > rb.right + 2) continue; // โผล่ไม่เต็ม
                    boolean have = false;
                    for (ImageMatch.Ref x : refs) if (x.label.equals(name)) have = true;
                    if (have) continue;
                    Rect crop;
                    if (ib.height() > ib.width() * 1.3f) crop = new Rect(ib.left, ib.top, ib.right, ib.bottom - ib.height() * 15 / 100); // ยาว (ตัดชื่อด้านล่าง)
                    else crop = new Rect(ib.left, ib.top + ib.height() * 22 / 100, ib.right, ib.top + ib.height() * 78 / 100); // สั้น
                    refs.add(ImageMatch.card(name, bm, crop));
                }
                bm.recycle();
                if (sig.toString().equals(last)) {
                    if (dir == -1) break;
                    dir = -1; // สุดท้ายรายการแล้ว → ย้อนเก็บต้นรายการ (เผื่อหน้าเลือกเปิดค้างกลางรายการ)
                }
                last = sig.toString();
                int cy = rb.centerY(), half = rb.width() * 55 / 200 * dir;
                e.swipe(rb.centerX() + half, cy, rb.centerX() - half, cy, 900);
                e.sleep(1000);
            }
        } finally {
            e.closeCardPopup();
        }
        if (e.popupRecycler() != null) throw new Engine.StepFail("ปิดหน้าเลือกการ์ดไม่ได้ — หยุดก่อนกันเลือกผิด");
        StringBuilder names = new StringBuilder();
        for (ImageMatch.Ref r : refs) names.append(r.label).append(", ");
        RLog.i("  โปสเตอร์ (" + kind + ") " + refs.size() + " ตัว: " + names);
        return refs;
    }
}
