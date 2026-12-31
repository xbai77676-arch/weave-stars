package com.weavestars.app;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * The last uncaught exception, written to private storage.
 *
 * The user's phone is not on adb, so a crash used to leave nothing behind but
 * "it closed". Keeping the stack here (and a three-line summary on the version
 * page) makes the next report actionable instead of a guess.
 */
public final class Crash {

    private static final String FILE = "crash_last.txt";

    private Crash() {}

    /** Never throws: a recorder that crashes would hide the real failure. */
    public static void record(Context c, Throwable e) {
        if (c == null || e == null) return;
        try {
            StringWriter sw = new StringWriter();
            sw.write(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                    java.util.Locale.US).format(new java.util.Date()));
            sw.write("\n");
            e.printStackTrace(new PrintWriter(sw));
            byte[] bytes = sw.toString().getBytes("UTF-8");
            File f = new File(c.getFilesDir(), FILE);
            FileOutputStream fos = new FileOutputStream(f);
            try {
                fos.write(bytes);
                fos.flush();
            } finally {
                fos.close();
            }
        } catch (Throwable ignored) {
        }
    }

    /** Time + exception + first app frame, or "" when the last run was clean. */
    public static String summary(Context c) {
        if (c == null) return "";
        File f = new File(c.getFilesDir(), FILE);
        if (!f.isFile() || f.length() == 0) return "";
        try {
            byte[] buf = new byte[(int) Math.min(f.length(), 4096)];
            FileInputStream in = new FileInputStream(f);
            int n;
            try {
                n = in.read(buf);
            } finally {
                in.close();
            }
            if (n <= 0) return "";
            String[] lines = new String(buf, 0, n, "UTF-8").split("\n");
            StringBuilder sb = new StringBuilder();
            if (lines.length > 0) sb.append(lines[0].trim());
            int appFrames = 0;
            for (int i = 1; i < lines.length && sb.length() < 300; i++) {
                String s = lines[i].trim();
                if (s.length() == 0) continue;
                boolean head = s.contains("Exception") || s.contains("Error")
                        || s.startsWith("Caused by");
                boolean app = s.startsWith("at com.weavestars") && appFrames < 2;
                if (head || app) {
                    if (app) appFrames++;
                    sb.append("\n").append(s);
                }
            }
            return sb.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    /**
     * Why the last few processes ended, straight from the system.
     *
     * A Java handler only sees Java exceptions: an ANR, a native crash or a
     * low-memory kill leaves nothing in crash_last.txt. Android 11+ keeps a
     * short history per package, which tells those cases apart.
     */
    public static String exitHistory(Context c) {
        if (c == null || android.os.Build.VERSION.SDK_INT < 30) return "";
        try {
            android.app.ActivityManager am =
                    (android.app.ActivityManager) c.getSystemService(
                            Context.ACTIVITY_SERVICE);
            if (am == null) return "";
            java.util.List<android.app.ApplicationExitInfo> list =
                    am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 4);
            if (list == null || list.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            int shown = 0;
            for (int i = 0; i < list.size() && shown < 3; i++) {
                android.app.ApplicationExitInfo info = list.get(i);
                if (info == null) continue;
                // Skip a clean exit through the back button: it is not a fault.
                if (info.getReason()
                        == android.app.ApplicationExitInfo.REASON_USER_REQUESTED
                        && shown > 0) continue;
                if (shown > 0) sb.append("\n");
                sb.append(new java.text.SimpleDateFormat("MM-dd HH:mm",
                        java.util.Locale.US).format(
                                new java.util.Date(info.getTimestamp())));
                sb.append("  ").append(reasonText(info.getReason()));
                CharSequence d = info.getDescription();
                if (d != null) {
                    String t = d.toString().trim();
                    if (t.length() > 52) t = t.substring(0, 52);
                    if (t.length() > 0) sb.append("  ").append(t);
                }
                shown++;
            }
            return sb.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    private static String reasonText(int r) {
        switch (r) {
            case android.app.ApplicationExitInfo.REASON_CRASH:
                return "Java 崩溃";
            case android.app.ApplicationExitInfo.REASON_CRASH_NATIVE:
                return "Native 崩溃";
            case android.app.ApplicationExitInfo.REASON_ANR:
                return "无响应 ANR";
            case android.app.ApplicationExitInfo.REASON_LOW_MEMORY:
                return "内存不足被回收";
            case android.app.ApplicationExitInfo.REASON_SIGNALED:
                return "被信号杀死";
            case android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE:
                return "资源占用过高";
            case android.app.ApplicationExitInfo.REASON_USER_REQUESTED:
                return "手动结束";
            case android.app.ApplicationExitInfo.REASON_USER_STOPPED:
                return "被停止";
            case android.app.ApplicationExitInfo.REASON_PACKAGE_UPDATED:
                return "覆盖安装";
            case android.app.ApplicationExitInfo.REASON_FREEZER:
                return "被系统冻结回收";
            case android.app.ApplicationExitInfo.REASON_OTHER:
                return "系统回收(其它)";
            case android.app.ApplicationExitInfo.REASON_EXIT_SELF:
                return "自行退出";
            default:
                return "原因代码 " + r;
        }
    }

    public static void clear(Context c) {
        if (c == null) return;
        try {
            File f = new File(c.getFilesDir(), FILE);
            if (f.isFile()) f.delete();
        } catch (Throwable ignored) {
        }
    }
}
