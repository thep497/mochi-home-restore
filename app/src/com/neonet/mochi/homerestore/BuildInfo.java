package com.neonet.mochi.homerestore;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

/** ข้อมูลเครื่อง/ROM/Launcher และการแปลง component → ชื่อที่แสดง */
public final class BuildInfo {
    private BuildInfo() {}

    public static String version(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName + " (" + pi.getLongVersionCode() + ")";
        } catch (PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    public static String romBuild() {
        return Build.DISPLAY;
    }

    public static long launcherVersionCode(Context c, String pkg) {
        try {
            return c.getPackageManager().getPackageInfo(pkg, 0).getLongVersionCode();
        } catch (PackageManager.NameNotFoundException e) {
            return -1;
        }
    }

    public static String launcherVersionName(Context c, String pkg) {
        try {
            return c.getPackageManager().getPackageInfo(pkg, 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    /** "pkg/.Cls" หรือ "pkg/full.Cls" → ComponentName */
    public static ComponentName parse(String comp) {
        if (comp == null) return null;
        return ComponentName.unflattenFromString(comp.trim());
    }

    public static boolean isInstalled(Context c, String comp) {
        ComponentName cn = parse(comp);
        if (cn == null) return false;
        try {
            c.getPackageManager().getPackageInfo(cn.getPackageName(), 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** ชื่อที่ Launcher แสดง = label ของ activity (ถ้าไม่มีใช้ label ของแอป) · คืน null ถ้าไม่ได้ติดตั้ง */
    public static String label(Context c, String comp) {
        ComponentName cn = parse(comp);
        if (cn == null) return null;
        PackageManager pm = c.getPackageManager();
        try {
            ActivityInfo ai = pm.getActivityInfo(cn, 0);
            CharSequence l = ai.loadLabel(pm);
            if (l != null && l.length() > 0) return l.toString().trim();
        } catch (PackageManager.NameNotFoundException ignored) {
            // ลองระดับแอป
        }
        try {
            CharSequence l = pm.getApplicationLabel(pm.getApplicationInfo(cn.getPackageName(), 0));
            return l.toString().trim();
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }
}
