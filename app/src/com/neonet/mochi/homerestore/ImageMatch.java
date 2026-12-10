package com.neonet.mochi.homerestore;

import android.graphics.Bitmap;
import android.graphics.Rect;

import java.util.List;

/**
 * เทียบภาพแบบง่าย (พิสูจน์แล้วบน NB: แถบล่าง 12/12 · การ์ด 5/5)
 * - ไอคอน: ย่อเป็น 24×24 เทียบเฉพาะกลาง 70% (ตัดพื้นหลัง wallpaper ที่มุม)
 * - การ์ด/โปสเตอร์: ตารางสี 12×12 + histogram สี 4×4×4 (ทนเรื่องครอป/สัดส่วนต่างกัน)
 * คลังอ้างอิงสร้างใหม่จากหน้าจอจริงทุกครั้งที่ Backup (แอป/ทางลัดเพิ่มลดได้)
 */
public final class ImageMatch {
    private ImageMatch() {}

    static final int N = 24;

    public static final class Ref {
        public final String label;
        public final double[] sig;
        public final double[] hist;
        public int page;
        public Rect rect;

        Ref(String label, double[] sig, double[] hist) {
            this.label = label;
            this.sig = sig;
            this.hist = hist;
        }
    }

    public static final class Hit {
        public Ref best;
        public double score, second = Double.MAX_VALUE;
        public String secondLabel = "-";

        /** ห่างจากอันดับ 2 กี่ % (ยิ่งมากยิ่งมั่นใจ) */
        public int marginPct() {
            if (second == Double.MAX_VALUE || second <= 0) return 100;
            return (int) Math.round(100 * (second - score) / second);
        }

        @Override public String toString() {
            return (best == null ? "?" : best.label) + String.format(java.util.Locale.US, " %.1f", score)
                    + " | รอง=" + secondLabel + " margin=" + marginPct() + "%";
        }
    }

    static Rect clamp(Bitmap b, Rect r) {
        Rect c = new Rect(Math.max(0, r.left), Math.max(0, r.top), Math.min(b.getWidth(), r.right), Math.min(b.getHeight(), r.bottom));
        if (c.width() < 4 || c.height() < 4) return null;
        return c;
    }

    /** ตาราง gw×gh ของสีเฉลี่ย (R,G,B) */
    static double[] grid(Bitmap b, Rect r0, int gw, int gh) {
        Rect r = clamp(b, r0);
        double[] v = new double[gw * gh * 3];
        if (r == null) return v;
        int w = r.width(), h = r.height();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, r.left, r.top, w, h);
        double[] cnt = new double[gw * gh];
        for (int y = 0; y < h; y++) {
            int gy = Math.min(gh - 1, y * gh / h);
            for (int x = 0; x < w; x++) {
                int gx = Math.min(gw - 1, x * gw / w);
                int p = px[y * w + x];
                int i = gy * gw + gx;
                v[i * 3] += (p >> 16) & 255;
                v[i * 3 + 1] += (p >> 8) & 255;
                v[i * 3 + 2] += p & 255;
                cnt[i]++;
            }
        }
        for (int i = 0; i < cnt.length; i++) {
            if (cnt[i] == 0) continue;
            v[i * 3] /= cnt[i];
            v[i * 3 + 1] /= cnt[i];
            v[i * 3 + 2] /= cnt[i];
        }
        return v;
    }

    /** histogram สี 4×4×4 (normalize แล้ว) */
    static double[] hist(Bitmap b, Rect r0) {
        double[] h = new double[64];
        Rect r = clamp(b, r0);
        if (r == null) return h;
        int w = r.width(), hh = r.height();
        int[] px = new int[w * hh];
        b.getPixels(px, 0, w, r.left, r.top, w, hh);
        int c = 0;
        for (int y = 0; y < hh; y += 2) {
            for (int x = 0; x < w; x += 2) {
                int p = px[y * w + x];
                h[(((p >> 16) & 255) / 64) * 16 + (((p >> 8) & 255) / 64) * 4 + ((p & 255) / 64)]++;
                c++;
            }
        }
        if (c > 0) for (int i = 0; i < 64; i++) h[i] /= c;
        return h;
    }

    // ------------------------------------------------------------------ ไอคอน

    /** ไอคอนสี่เหลี่ยมจัตุรัสรอบจุด (cx,cy) ขนาด size */
    public static Ref icon(String label, Bitmap b, int cx, int cy, int size) {
        Rect r = new Rect(cx - size / 2, cy - size / 2, cx - size / 2 + size, cy - size / 2 + size);
        Ref ref = new Ref(label, grid(b, r, N, N), null);
        ref.rect = r;
        return ref;
    }

    static double iconDist(double[] a, double[] b) {
        double s = 0;
        int c = 0, m = (int) (N * 0.15);
        for (int y = m; y < N - m; y++) {
            for (int x = m; x < N - m; x++) {
                for (int k = 0; k < 3; k++) {
                    int i = (y * N + x) * 3 + k;
                    s += Math.abs(a[i] - b[i]);
                    c++;
                }
            }
        }
        return s / c;
    }

    public static Hit matchIcon(Ref q, List<Ref> refs) {
        Hit h = new Hit();
        h.score = Double.MAX_VALUE;
        for (Ref r : refs) {
            double d = iconDist(q.sig, r.sig);
            if (d < h.score) {
                if (h.best != null && !h.best.label.equals(r.label)) {
                    h.second = h.score;
                    h.secondLabel = h.best.label;
                }
                h.score = d;
                h.best = r;
            } else if (d < h.second && (h.best == null || !h.best.label.equals(r.label))) {
                h.second = d;
                h.secondLabel = r.label;
            }
        }
        return h;
    }

    // ------------------------------------------------------------------ การ์ด/โปสเตอร์

    public static Ref card(String label, Bitmap b, Rect r) {
        Ref ref = new Ref(label, grid(b, r, 12, 12), hist(b, r));
        ref.rect = r;
        return ref;
    }

    static double l1(double[] a, double[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++) s += Math.abs(a[i] - b[i]);
        return s / a.length;
    }

    static double cardScore(Ref q, Ref r) {
        return l1(q.sig, r.sig) / 255 + l1(q.hist, r.hist) * 64;
    }

    public static Hit matchCard(Ref q, List<Ref> refs) {
        Hit h = new Hit();
        h.score = Double.MAX_VALUE;
        for (Ref r : refs) {
            double d = cardScore(q, r);
            if (d < h.score) {
                if (h.best != null) {
                    h.second = h.score;
                    h.secondLabel = h.best.label;
                }
                h.score = d;
                h.best = r;
            } else if (d < h.second) {
                h.second = d;
                h.secondLabel = r.label;
            }
        }
        return h;
    }
}
