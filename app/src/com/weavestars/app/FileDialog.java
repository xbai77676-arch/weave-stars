package com.weavestars.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.ContentUris;
import android.graphics.Color;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.database.Cursor;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * The in-app file picker. Like {@link GalleryDialog} it never hands the user
 * to the system's document UI: the phone's own files are listed in our glass
 * sheet and the choice comes back as a content Uri, so the rest of the send
 * flow is identical to picking a photo.
 */
public final class FileDialog {

    public interface Pick { void onPick(Uri uri, String name); }

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static final int REQ_PERM = 0x6A12;
    private static final Map<Activity, Object[]> PENDING =
            new WeakHashMap<Activity, Object[]>();

    private static final int CAT_ALL = 0;
    private static final int CAT_DOWNLOAD = 1;
    private static final int CAT_DOC = 2;
    private static final String[] CATS = { "全部", "下载", "文档" };

    private static final class Row {
        Uri uri;
        String name;
        long size;
        long time;
        String folder;
        int cat;
    }

    private FileDialog() {}

    private static String[] perms() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            return new String[] { "android.permission.READ_MEDIA_IMAGES",
                    "android.permission.READ_MEDIA_VIDEO",
                    "android.permission.READ_MEDIA_AUDIO",
                    android.Manifest.permission.READ_EXTERNAL_STORAGE };
        }
        return new String[] { android.Manifest.permission.READ_EXTERNAL_STORAGE };
    }

    private static boolean hasPermission(Activity a) {
        for (String p : perms()) {
            if (a.checkSelfPermission(p)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED)
                return true;
        }
        return false;
    }

    public static void offer(final Activity a, final Theme t, final Pick cb) {
        if (android.os.Build.VERSION.SDK_INT < 23 || hasPermission(a)) {
            show(a, t, cb);
            return;
        }
        PENDING.put(a, new Object[] { t, cb });
        try {
            a.requestPermissions(perms(), REQ_PERM);
        } catch (Exception e) {
            PENDING.remove(a);
            show(a, t, cb);
        }
    }

    /** Forward from onRequestPermissionsResult; true when it was ours. */
    public static boolean onPermissionResult(Activity a, int req, int[] results) {
        if (req != REQ_PERM) return false;
        Object[] p = PENDING.remove(a);
        if (p != null && !a.isFinishing()) show(a, (Theme) p[0], (Pick) p[1]);
        return true;
    }

    public static void show(final Activity a, final Theme t, final Pick cb) {
        final Dialog d = new Dialog(a,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Glass.card(a, t, t.solidPage, Ui.dockR(a)));

        LinearLayout shell = new LinearLayout(a);
        int edge = Ui.dp(a, 8);
        shell.setPadding(edge, Ui.statusBarHeight(a) + edge, edge, edge);
        d.setContentView(shell, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        shell.addView(root, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        // Tap the dimmed strip outside the sheet to close, same as the album.
        GalleryDialog.closeOnOutsideTap(shell, root, d);

        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(a, 16), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 8));
        root.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        bar.addView(Ui.text(a, "发一个文件", 17, t.text, true),
                new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView cancel = Ui.pill(a, "取消", t.inputBg, t.subText, 12, 7, 14);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { GalleryDialog.slideOut(d); }
        });
        bar.addView(cancel);

        LinearLayout sub = new LinearLayout(a);
        sub.setOrientation(LinearLayout.HORIZONTAL);
        sub.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), Ui.dp(a, 8));
        root.addView(sub, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        final TextView[] tabs = new TextView[CATS.length];
        for (int i = 0; i < CATS.length; i++) {
            final int cat = i;
            TextView tv = Ui.text(a, CATS[i], 12,
                    i == CAT_ALL ? t.primary : t.subText, true);
            tv.setBackground(Ui.round(
                    i == CAT_ALL ? Ui.withAlpha(t.primary, 0x24)
                            : Color.TRANSPARENT, Ui.dp(a, 12)));
            tv.setPadding(Ui.dp(a, 13), Ui.dp(a, 6), Ui.dp(a, 13), Ui.dp(a, 6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Ui.dp(a, 6);
            sub.addView(tv, lp);
            tabs[i] = tv;
        }

        final TextView hint = Ui.text(a, "正在找手机里的文件…", 12,
                t.subText, false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, Ui.dp(a, 70), 0, Ui.dp(a, 20));
        root.addView(hint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        final ListView list = new ListView(a);
        list.setDivider(null);
        list.setVerticalScrollBarEnabled(false);
        list.setPadding(Ui.dp(a, 8), Ui.dp(a, 4), Ui.dp(a, 8), Ui.dp(a, 10));
        list.setClipToPadding(false);
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final List<Row> all = new ArrayList<Row>();
        final List<Row> shown = new ArrayList<Row>();
        final FileAdapter adapter = new FileAdapter(a, t, shown, cb, d);
        list.setAdapter(adapter);

        for (int i = 0; i < CATS.length; i++) {
            final int cat = i;
            tabs[i].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    filter(all, shown, cat);
                    adapter.notifyDataSetChanged();
                    for (int j = 0; j < CATS.length; j++) {
                        boolean on = j == cat;
                        tabs[j].setTextColor(on ? t.primary : t.subText);
                        tabs[j].setBackground(Ui.round(
                                on ? Ui.withAlpha(t.primary, 0x24)
                                        : Color.TRANSPARENT, Ui.dp(a, 12)));
                    }
                }
            });
        }

        new Thread(new Runnable() {
            @Override public void run() {
                final List<Row> found = query(a);
                HANDLER.post(new Runnable() {
                    @Override public void run() {
                        if (a.isFinishing()) return;
                        root.removeView(hint);
                        all.addAll(found);
                        if (all.isEmpty()) {
                            TextView empty = Ui.text(a,
                                    "没读到可发送的文件\n把文件放进「下载」或「文档」再试试",
                                    12, t.subText, false);
                            empty.setGravity(Gravity.CENTER);
                            empty.setPadding(0, Ui.dp(a, 70), 0, 0);
                            root.addView(empty);
                            return;
                        }
                        filter(all, shown, CAT_ALL);
                        adapter.notifyDataSetChanged();
                    }
                });
            }
        }).start();

        // Identical window treatment to the photo sheet: rise from the bottom
        // edge, dim the chat behind it, and fall away on every exit path.
        // A transparent window background is what makes the travel visible.
        d.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
            @Override public boolean onKey(android.content.DialogInterface di,
                                           int code, android.view.KeyEvent ev) {
                if (code == android.view.KeyEvent.KEYCODE_BACK
                        && ev.getAction() == android.view.KeyEvent.ACTION_UP) {
                    GalleryDialog.slideOut(d);
                    return true;
                }
                return false;
            }
        });
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(0x00000000));
            d.getWindow().setWindowAnimations(R.style.GallerySheetAnim);
            android.view.WindowManager.LayoutParams lp =
                    d.getWindow().getAttributes();
            lp.dimAmount = 0.32f;
            d.getWindow().setAttributes(lp);
            d.getWindow().addFlags(
                    android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            Ui.immersiveDialog(d.getWindow(), a);
            Glass.blurWindow(d.getWindow(), a);
        }
        d.show();
    }

    private static void filter(List<Row> all, List<Row> out, int cat) {
        out.clear();
        for (Row r : all) {
            if (cat == CAT_ALL || r.cat == cat) out.add(r);
        }
    }

    /** MediaStore first (fast, indexed); public folders as a fallback. */
    private static List<Row> query(Activity a) {
        List<Row> rows = new ArrayList<Row>();
        Set<String> seen = new HashSet<String>();
        try {
            Uri base = MediaStore.Files.getContentUri("external");
            String[] proj = {
                    MediaStore.Files.FileColumns._ID,
                    MediaStore.Files.FileColumns.DISPLAY_NAME,
                    MediaStore.Files.FileColumns.SIZE,
                    MediaStore.Files.FileColumns.DATE_MODIFIED,
                    MediaStore.Files.FileColumns.DATA
            };
            Cursor c = a.getContentResolver().query(base, proj,
                    MediaStore.Files.FileColumns.SIZE + " > 0",
                    null, MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC");
            if (c != null) {
                while (c.moveToNext() && rows.size() < 320) {
                    String name = c.getString(1);
                    String path = c.getString(4);
                    if (name == null || name.startsWith(".")) continue;
                    if (path != null && (path.contains("/Android/data/")
                            || path.contains("/cache/")
                            || path.contains("/com."))) continue;
                    String key = name + "|" + c.getLong(2);
                    if (!seen.add(key)) continue;
                    Row r = new Row();
                    r.uri = ContentUris.withAppendedId(base, c.getLong(0));
                    r.name = name;
                    r.size = c.getLong(2);
                    r.time = c.getLong(3) * 1000L;
                    r.folder = folderOf(path);
                    r.cat = category(name, path);
                    rows.add(r);
                }
                c.close();
            }
        } catch (Throwable ignored) {
        }
        if (rows.size() < 5) {
            String[] dirs = {
                    Environment.DIRECTORY_DOWNLOADS,
                    Environment.DIRECTORY_DOCUMENTS,
                    Environment.DIRECTORY_DCIM,
                    Environment.DIRECTORY_MUSIC,
                    Environment.DIRECTORY_MOVIES
            };
            for (String dir : dirs) {
                File root;
                try {
                    root = Environment.getExternalStoragePublicDirectory(dir);
                } catch (Exception e) { continue; }
                File[] fs = root == null ? null : root.listFiles();
                if (fs == null) continue;
                for (File f : fs) {
                    if (!f.isFile() || f.length() == 0
                            || f.getName().startsWith(".")) continue;
                    String key = f.getName() + "|" + f.length();
                    if (!seen.add(key)) continue;
                    Row r = new Row();
                    r.uri = Uri.fromFile(f);
                    r.name = f.getName();
                    r.size = f.length();
                    r.time = f.lastModified();
                    r.folder = dir;
                    r.cat = category(f.getName(), f.getAbsolutePath());
                    rows.add(r);
                    if (rows.size() >= 320) break;
                }
                if (rows.size() >= 320) break;
            }
        }
        java.util.Collections.sort(rows,
                new java.util.Comparator<Row>() {
                    @Override public int compare(Row x, Row y) {
                        return Long.compare(y.time, x.time);
                    }
                });
        return rows;
    }

    private static int category(String name, String path) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        String p = path == null ? "" : path.toLowerCase(Locale.US);
        if (p.contains("/download")) return CAT_DOWNLOAD;
        if (ChatMedia.isTextual(n) || n.endsWith(".pdf")
                || n.endsWith(".doc") || n.endsWith(".docx")
                || n.endsWith(".xls") || n.endsWith(".xlsx")
                || n.endsWith(".ppt") || n.endsWith(".pptx")
                || n.endsWith(".epub")) return CAT_DOC;
        return 3;    // 3 = 其它, shown only under 全部
    }

    private static String folderOf(String path) {
        if (path == null) return "手机";
        int i = path.lastIndexOf('/');
        if (i <= 0) return "手机";
        String parent = path.substring(0, i);
        int j = parent.lastIndexOf('/');
        return j >= 0 ? parent.substring(j + 1) : parent;
    }

    private static final class FileAdapter extends BaseAdapter {
        private final Activity a;
        private final Theme t;
        private final List<Row> rows;
        private final Pick cb;
        private final Dialog d;
        private final SimpleDateFormat fmt =
                new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());

        FileAdapter(Activity a, Theme t, List<Row> rows, Pick cb, Dialog d) {
            this.a = a; this.t = t; this.rows = rows; this.cb = cb; this.d = d;
        }

        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View reuse, ViewGroup parent) {
            final Row r = rows.get(i);
            LinearLayout box = new LinearLayout(a);
            box.setOrientation(LinearLayout.HORIZONTAL);
            box.setGravity(Gravity.CENTER_VERTICAL);
            box.setBackground(Ui.round(Ui.withAlpha(t.border, 0x3A),
                    Ui.dp(a, 12)));
            box.setPadding(Ui.dp(a, 10), Ui.dp(a, 9), Ui.dp(a, 10), Ui.dp(a, 9));
            LinearLayout.LayoutParams outer = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            outer.bottomMargin = Ui.dp(a, 6);
            box.setLayoutParams(outer);

            ImageView iv = new ImageView(a);
            int s = Ui.dp(a, 22);
            iv.setImageDrawable(Icons.of(a, Icons.FILE, t.primary));
            box.addView(iv, new LinearLayout.LayoutParams(s, s));

            LinearLayout texts = new LinearLayout(a);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(Ui.dp(a, 11), 0, Ui.dp(a, 6), 0);
            TextView n = Ui.text(a, r.name, 13, t.text, true);
            n.setSingleLine(true);
            n.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            texts.addView(n);
            TextView sub = Ui.text(a, r.folder + " · "
                            + ChatMedia.humanSize(r.size) + " · "
                            + fmt.format(new Date(r.time)),
                    10, t.subText, false);
            sub.setSingleLine(true);
            texts.addView(sub);
            box.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView go = Ui.pill(a, "发送", t.inputBg, t.primary, 10, 7);
            box.addView(go);

            View.OnClickListener pick = new View.OnClickListener() {
                @Override public void onClick(View v) {
                    // Same order as the album: hand the pick over, then let
                    // the sheet fall away under its own weight.
                    if (cb != null) cb.onPick(r.uri, r.name);
                    GalleryDialog.slideOut(d);
                }
            };
            box.setOnClickListener(pick);
            return box;
        }
    }
}
