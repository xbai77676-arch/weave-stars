package com.weavestars.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The in-app gallery. Instead of handing the user to the system's picker, the
 * phone's photo library is queried through MediaStore (after asking for the
 * storage permission) and drawn as our own grid of thumbnails, so the flow
 * stays inside the app's look and never leaves it.
 */
public final class GalleryDialog {

    /** The photo the user tapped, as a MediaStore content Uri. */
    public interface Pick { void onPick(Uri uri); }

    /** The same sheet, but it can also hand back a video. */
    public interface VideoPick { void onPick(Uri uri, boolean video); }

    /** Several photos at once — the user ticks tiles then confirms. */
    public interface MultiPick { void onPick(java.util.List<Uri> uris); }

    /** One tile: a photo or a video, plus its sort date. */
    private static final class Media {
        final long id;
        final boolean video;
        final long date;
        Media(long id, boolean video, long date) {
            this.id = id;
            this.video = video;
            this.date = date;
        }
    }

    /**
     * Two decoders: enough to keep a fast fling ahead of the finger, few
     * enough that the bitmap pool cannot blow up.
     */
    private static final java.util.concurrent.ExecutorService EXEC =
            java.util.concurrent.Executors.newFixedThreadPool(2);
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());

    /** Result code used when the album has to ask for photo access first. */
    public static final int REQ_PERM = 0x6A11;

    private static final java.util.Map<Activity, Object[]> PENDING =
            new java.util.WeakHashMap<Activity, Object[]>();

    private static String[] perms() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            return new String[] { "android.permission.READ_MEDIA_IMAGES",
                    android.Manifest.permission.READ_EXTERNAL_STORAGE };
        }
        return new String[] { android.Manifest.permission.READ_EXTERNAL_STORAGE };
    }

    private static boolean hasPermission(Activity a) {
        for (String p : perms()) {
            if (a.checkSelfPermission(p)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return true;
            }
        }
        return false;
    }

    /**
     * Open the album from anywhere, asking for photo access first if needed.
     * <p>Every photo slot in the app goes through here so the sheet behaves
     * identically — avatar, drawer cover, stage, wallpaper, a post.
     */
    public static void offer(final Activity a, final Theme t, final Pick cb,
                             final Runnable onDone) {
        if (android.os.Build.VERSION.SDK_INT < 23 || hasPermission(a)) {
            show(a, t, cb, onDone);
            return;
        }
        PENDING.put(a, new Object[] { t, cb, onDone });
        try {
            a.requestPermissions(perms(), REQ_PERM);
        } catch (Exception e) {
            PENDING.remove(a);
            show(a, t, cb, onDone);
        }
    }

    /** Same as {@link #offer} but the grid also lists videos. */
    public static void offerVideo(final Activity a, final Theme t,
                                  final VideoPick cb, final Runnable onDone) {
        if (android.os.Build.VERSION.SDK_INT < 23 || hasPermission(a)) {
            show(a, t, null, cb, onDone);
            return;
        }
        PENDING.put(a, new Object[] { t, null, cb, onDone });
        try {
            a.requestPermissions(perms(), REQ_PERM);
        } catch (Exception e) {
            PENDING.remove(a);
            show(a, t, null, cb, onDone);
        }
    }

    /** Multi-select variant, asking for photo access first if needed. */
    public static void offerMulti(final Activity a, final Theme t, final int max,
                                  final MultiPick cb, final Runnable onDone) {
        if (android.os.Build.VERSION.SDK_INT < 23 || hasPermission(a)) {
            show(a, t, null, cb, max, onDone);
            return;
        }
        PENDING.put(a, new Object[] { t, cb, Integer.valueOf(max), onDone });
        try {
            a.requestPermissions(perms(), REQ_PERM);
        } catch (Exception e) {
            PENDING.remove(a);
            show(a, t, null, cb, max, onDone);
        }
    }

    /** Multi-select that also lists videos: tapping a video calls vcb once. */
    public static void offerMultiWithVideo(final Activity a, final Theme t,
                                           final int max, final MultiPick cb,
                                           final VideoPick vcb,
                                           final Runnable onDone) {
        if (android.os.Build.VERSION.SDK_INT < 23 || hasPermission(a)) {
            show(a, t, null, vcb, cb, max, onDone);
            return;
        }
        PENDING.put(a, new Object[] { t, cb, vcb, Integer.valueOf(max), onDone });
        try {
            a.requestPermissions(perms(), REQ_PERM);
        } catch (Exception e) {
            PENDING.remove(a);
            show(a, t, null, vcb, cb, max, onDone);
        }
    }

    /** Forward from onRequestPermissionsResult; true when it was ours. */
    public static boolean onPermissionResult(Activity a, int req, int[] results) {
        if (req != REQ_PERM) return false;
        Object[] p = PENDING.remove(a);
        if (p != null && !a.isFinishing()) {
            // Shown either way: with no access the sheet explains why and
            // offers the way to the system settings.
            if (p.length == 5) {
                show(a, (Theme) p[0], null, (VideoPick) p[2],
                        (MultiPick) p[1], ((Integer) p[3]).intValue(),
                        (Runnable) p[4]);
            } else if (p.length == 4) {
                // Could be a video pick (t, pick, videopick, done) or a multi
                // pick (t, multipick, max, done) — tell them apart by slot 2.
                if (p[2] instanceof Integer) {
                    show(a, (Theme) p[0], null, (MultiPick) p[1],
                            ((Integer) p[2]).intValue(), (Runnable) p[3]);
                } else {
                    show(a, (Theme) p[0], (Pick) p[1], (VideoPick) p[2],
                            (Runnable) p[3]);
                }
            } else {
                show(a, (Theme) p[0], (Pick) p[1], (Runnable) p[2]);
            }
        }
        return true;
    }

    public static void show(final Activity a, final Theme t, final Pick cb,
                            final Runnable onDone) {
        show(a, t, cb, null, onDone);
    }

    /** Multi-select entry point. Photos only, up to {@code max} tiles. */
    public static void show(final Activity a, final Theme t, final Pick cbUnused,
                            final MultiPick cb, final int max,
                            final Runnable onDone) {
        show(a, t, null, null, cb, max, onDone);
    }

    /**
     * With {@code vcb} the grid also lists videos, and a tap on one comes back
     * as (uri, true). Without it the sheet stays photos-only, so a 头像 picker
     * never offers a clip it cannot use.
     */
    public static void show(final Activity a, final Theme t, final Pick cb,
                            final VideoPick vcb, final Runnable onDone) {
        show(a, t, cb, vcb, null, 0, onDone);
    }

    /** Core sheet builder. Exactly one of cb / vcb / mcb is non-null. */
    private static void show(final Activity a, final Theme t, final Pick cb,
                             final VideoPick vcb, final MultiPick mcb,
                             final int max, final Runnable onDone) {
        final Dialog d = new Dialog(a,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        // Multi-select wiring: filled in by the query callback once the grid
        // (and with it the adapter) exists. Holders let the title bar update
        // the count before the adapter is built.
        final TextView[] countRef = new TextView[1];
        final TextView[] okRef = new TextView[1];
        final PhotoAdapter[] picker = new PhotoAdapter[1];

        final LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        // Rounded like a bubble, and floating a few dp clear of every screen
        // edge so the corners are actually visible while the sheet travels.
        root.setBackground(Glass.card(a, t, t.solidPage, Ui.dockR(a)));

        final android.widget.FrameLayout shell = new android.widget.FrameLayout(a);
        int edge = Ui.dp(a, 8);
        shell.setPadding(edge, Ui.statusBarHeight(a) + edge, edge, edge);
        shell.addView(root, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));

        // Title bar: the sheet already clears the status bar, so only a small
        // breather is needed above the heading.
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 10));
        root.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        final boolean multi = mcb != null;
        final TextView title = Ui.text(a,
                multi ? "选择照片（最多 " + max + " 张）" : "相册",
                17, t.text, true);
        bar.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (multi) {
            final TextView count = Ui.text(a, "已选 0/" + max, 12,
                    t.subText, false);
            count.setPadding(0, 0, Ui.dp(a, 8), 0);
            bar.addView(count);
            final TextView ok = Ui.pill(a, "完成", t.inputBg, t.primary, 12, 7, 14);
            ok.setEnabled(false);
            ok.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (picker[0] == null) return;
                    java.util.List<Uri> picked = picker[0].selectedUris();
                    if (picked.isEmpty()) return;
                    mcb.onPick(picked);
                    slideOut(d);
                }
            });
            bar.addView(ok);
            countRef[0] = count;
            okRef[0] = ok;
        }

        TextView cancel = Ui.pill(a, "取消", t.inputBg, t.subText, 12, 7, 14);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { slideOut(d); }
        });
        bar.addView(cancel);

        final LinearLayout stage = new LinearLayout(a);
        stage.setOrientation(LinearLayout.VERTICAL);
        stage.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(stage, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        final TextView hint = Ui.text(a, "正在读取相册…", 13, t.subText, false);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hp.topMargin = Ui.dp(a, 80);
        stage.addView(hint, hp);

        // The MediaStore query is a disk round-trip; keep it off the UI thread
        // so the dialog appears instantly with its frame.
        new Thread(new Runnable() {
            @Override public void run() {
                List<Media> ids = new ArrayList<Media>();
                boolean denied = false;
                try {
                    ids = query(a, vcb != null);
                } catch (SecurityException e) {
                    denied = true;
                } catch (Throwable ignored) {
                }
                final List<Media> found = ids;
                final boolean noPermission = denied;
                HANDLER.post(new Runnable() {
                    @Override public void run() {
                        if (a.isFinishing()) return;
                        stage.removeView(hint);
                        if (found.isEmpty()) {
                            stage.addView(emptyView(a, t, noPermission),
                                    new LinearLayout.LayoutParams(
                                            LinearLayout.LayoutParams.MATCH_PARENT,
                                            LinearLayout.LayoutParams.WRAP_CONTENT));
                            return;
                        }
                        GridView grid = new GridView(a);
                        grid.setNumColumns(3);
                        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
                        grid.setHorizontalSpacing(Ui.dp(a, 3));
                        grid.setVerticalSpacing(Ui.dp(a, 3));
                        // Inset from the sheet's rounded corners: the grid
                        // must not paint into the arc at the top corners.
                        grid.setPadding(Ui.dp(a, 10), Ui.dp(a, 6),
                                Ui.dp(a, 10), Ui.dp(a, 14));
                        grid.setClipToPadding(false);
                        stage.addView(grid, new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
                        PhotoAdapter ad = new PhotoAdapter(a, t, found, cb, vcb,
                                mcb, max, countRef, okRef, d);
                        grid.setAdapter(ad);
                        ad.bindClick(grid);
                        picker[0] = ad;
                    }
                });
            }
        }).start();

        d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface di) {
                if (onDone != null) onDone.run();
            }
        });
        // Back closes it the same way the button does — falling, not blinking.
        d.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
            @Override public boolean onKey(android.content.DialogInterface di,
                                           int code, android.view.KeyEvent ev) {
                if (code == android.view.KeyEvent.KEYCODE_BACK
                        && ev.getAction() == android.view.KeyEvent.ACTION_UP) {
                    slideOut(d);
                    return true;
                }
                return false;
            }
        });

        d.setContentView(shell);
        closeOnOutsideTap(shell, root, d);
        if (d.getWindow() != null) {
            // A transparent window is what lets the sheet visibly travel: the
            // chat stays behind it while it rises and while it drops away.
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

    /**
     * Let the sheet fall away instead of blinking out.
     * <p>Dialog windows do not reliably play an exit animation on dismiss(),
     * so the decor view is dropped under its own weight first and the dialog
     * is closed when it has landed.
     */
    /**
     * Tap the dimmed area outside the sheet to close it — the same falling
     * exit as the cancel button and BACK. Both pickers are full-screen
     * transparent dialogs, so there is no real "outside" for the framework to
     * dismiss on; we hit-test against the sheet rectangle ourselves. Returning
     * false lets the grid / buttons inside the sheet keep their own clicks.
     */
    public static void closeOnOutsideTap(final android.view.View shell,
                                          final android.view.View sheet,
                                          final Dialog d) {
        // Decide on ACTION_DOWN, not ACTION_UP. The shell is a plain full-screen
        // container (not clickable), so a DOWN that nobody claims is consumed
        // by the decor view and the matching UP never reaches this listener —
        // which is why an UP-based outside check never fired. Returning true on
        // an outside DOWN both closes the sheet and keeps the tap from falling
        // through to the chat behind it.
        shell.setOnTouchListener(new android.view.View.OnTouchListener() {
            @Override public boolean onTouch(android.view.View v,
                                             android.view.MotionEvent e) {
                if (e.getAction() != android.view.MotionEvent.ACTION_DOWN) {
                    return false;
                }
                int[] loc = new int[2];
                sheet.getLocationOnScreen(loc);
                float x = e.getRawX();
                float y = e.getRawY();
                boolean inside = x >= loc[0] && x <= loc[0] + sheet.getWidth()
                        && y >= loc[1] && y <= loc[1] + sheet.getHeight();
                if (!inside) {
                    slideOut(d);
                    return true;
                }
                return false;
            }
        });
    }

    /** Shared with the file picker so both sheets leave the same way. */
    public static void slideOut(final Dialog d) {
        if (d == null || !d.isShowing()) return;
        View v = d.getWindow() == null ? null : d.getWindow().getDecorView();
        if (v == null || v.getHeight() == 0) {
            try { d.dismiss(); } catch (Exception ignored) {}
            return;
        }
        v.animate().translationY(v.getHeight())
                .setDuration(230)
                .setInterpolator(new android.view.animation.AccelerateInterpolator(1.5f))
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        try { d.dismiss(); } catch (Exception ignored) {}
                    }
                }).start();
    }

    /**
     * Photo ids, newest first. Two passes: the normal images table, then the
     * files table filtered to images — on a few ROMs the first one comes back
     * empty even though the permission is granted.
     */
    private static List<Media> query(Activity a, boolean withVideo) {
        List<Media> out = new ArrayList<Media>();
        out.addAll(queryType(a, false));
        if (withVideo) out.addAll(queryType(a, true));
        // One timeline: newest first, photos and clips interleaved.
        java.util.Collections.sort(out, new java.util.Comparator<Media>() {
            @Override public int compare(Media x, Media y) {
                return Long.compare(y.date, x.date);
            }
        });
        return out;
    }

    /** One media table, newest first. Videos live in their own id space. */
    private static List<Media> queryType(Activity a, boolean video) {
        List<Media> out = new ArrayList<Media>();
        Uri base = video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        Cursor c = null;
        try {
            c = a.getContentResolver().query(base,
                    new String[] { "_id", "date_added" }, null, null,
                    "date_added DESC");
            if (c != null) {
                while (c.moveToNext() && out.size() < 400) {
                    out.add(new Media(c.getLong(0), video, c.getLong(1)));
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) {
                try { c.close(); } catch (Exception ignored) { }
            }
        }
        return out;
    }

    private static View emptyView(final Activity a, Theme t, boolean denied) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(Ui.dp(a, 30), Ui.dp(a, 70), Ui.dp(a, 30), 0);

        TextView msg = Ui.text(a, denied
                        ? "没有读取相册的权限" : "相册里还没有图片",
                13, t.subText, false);
        msg.setGravity(Gravity.CENTER);
        box.addView(msg);

        if (denied) {
            TextView open = Ui.pill(a, "去设置里开启", t.inputBg, t.primary, 12, 8);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(a, 14);
            open.setLayoutParams(lp);
            open.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    try {
                        Intent i = new Intent(
                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", a.getPackageName(), null));
                        a.startActivity(i);
                    } catch (Exception ignored) {
                    }
                }
            });
            box.addView(open);
        }
        return box;
    }

    /** Square thumbnails, decoded once, cached in memory. */
    private static final class PhotoAdapter extends BaseAdapter {
        /** Budget in KB, not in bitmaps: 110 × 300px RGB_565 is the ceiling. */
        private static final int CACHE_KB = 22 * 1024;

        final Activity a;
        final Theme t;
        final List<Media> items;
        final Pick cb;
        final VideoPick vcb;
        final MultiPick mcb;
        final int max;
        final TextView[] countRef;
        final TextView[] okRef;
        final Dialog d;
        /** Chosen photo ids in tap order; only used in multi mode. */
        final java.util.LinkedHashMap<Long, Uri> chosen =
                new java.util.LinkedHashMap<Long, Uri>();
        final android.util.LruCache<Long, Bitmap> cache =
                new android.util.LruCache<Long, Bitmap>(CACHE_KB) {
                    @Override protected int sizeOf(Long key, Bitmap b) {
                        return Math.max(1, b.getByteCount() / 1024);
                    }
                };
        /** Ids a decode is already queued for — no duplicate work. */
        final java.util.Set<Long> inFlight =
                java.util.Collections.newSetFromMap(
                        new java.util.concurrent.ConcurrentHashMap<Long, Boolean>());
        /** Square cell in px. Fixed, so a tile keeps its height before the
         *  bitmap arrives — a wrap_content ImageView measures to 0 without a
         *  drawable, which is what made a scroll back up look blank. */
        private final int cell;

        PhotoAdapter(Activity a, Theme t, List<Media> items, Pick cb,
                     VideoPick vcb, MultiPick mcb, int max,
                     TextView[] countRef, TextView[] okRef, Dialog d) {
            this.a = a; this.t = t; this.items = items;
            this.cb = cb; this.vcb = vcb; this.mcb = mcb; this.max = max;
            this.countRef = countRef; this.okRef = okRef; this.d = d;
            int w = a.getResources().getDisplayMetrics().widthPixels;
            this.cell = Math.max(Ui.dp(a, 48), (w - Ui.dp(a, 6)) / 3);
        }

        /** Photos the user ticked, in the order they were ticked. */
        java.util.List<Uri> selectedUris() {
            return new java.util.ArrayList<Uri>(chosen.values());
        }

        private void refreshCount() {
            if (countRef[0] != null) {
                countRef[0].setText("已选 " + chosen.size() + "/" + max);
            }
            if (okRef[0] != null) okRef[0].setEnabled(!chosen.isEmpty());
        }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int pos) { return items.get(pos); }
        @Override public long getItemId(int pos) { return key(items.get(pos)); }

        /** Photo and video ids come from different tables and can collide. */
        private static long key(Media m) {
            return m.video ? (m.id | 0x4000000000000000L) : m.id;
        }

        @Override public View getView(int pos, View convert, ViewGroup parent) {
            FrameLayout tile;
            ImageView iv;
            TextView badge;
            if (convert instanceof FrameLayout
                    && ((FrameLayout) convert).getChildCount() == 2) {
                tile = (FrameLayout) convert;
                iv = (ImageView) tile.getChildAt(0);
                badge = (TextView) tile.getChildAt(1);
            } else {
                tile = new FrameLayout(a);
                iv = new ImageView(a);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                tile.addView(iv, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));
                badge = Ui.text(a, "\u25B6", 10, 0xFFFFFFFF, true);
                badge.setGravity(Gravity.CENTER);
                badge.setBackground(Ui.round(0x70000000, Ui.dp(a, 5)));
                badge.setPadding(Ui.dp(a, 5), Ui.dp(a, 1),
                        Ui.dp(a, 5), Ui.dp(a, 1));
                FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.END | Gravity.BOTTOM);
                blp.rightMargin = Ui.dp(a, 4);
                blp.bottomMargin = Ui.dp(a, 4);
                tile.addView(badge, blp);
            }
            ViewGroup.LayoutParams lp = tile.getLayoutParams();
            if (!(lp instanceof android.widget.AbsListView.LayoutParams)
                    || lp.height != cell) {
                tile.setLayoutParams(new android.widget.AbsListView.LayoutParams(
                        android.widget.AbsListView.LayoutParams.MATCH_PARENT,
                        cell));
            }
            final Media m = items.get(pos);
            Long tag = Long.valueOf(m.id);
            tile.setTag(tag);
            iv.setTag(m.video ? Long.valueOf(-m.id) : tag);
            if (mcb != null) {
                // In multi mode the corner badge is a tick, not a video mark.
                boolean picked = chosen.containsKey(Long.valueOf(key(m)));
                badge.setVisibility(picked ? View.VISIBLE : View.GONE);
                badge.setText("\u2713");
                badge.setBackground(Ui.round(t.primary, Ui.dp(a, 9)));
                badge.setGravity(Gravity.CENTER);
                badge.setPadding(Ui.dp(a, 2), 0, Ui.dp(a, 2), 0);
            } else {
                badge.setVisibility(m.video ? View.VISIBLE : View.GONE);
            }
            iv.setBackgroundColor(t.inputBg);
            Bitmap b = cache.get(Long.valueOf(key(m)));
            if (b != null && !b.isRecycled()) {
                iv.setImageBitmap(b);
                return tile;
            }
            // Keep the tile's own colour while it decodes; never reuse the
            // previous photo that this recycled view happened to hold.
            iv.setImageDrawable(null);
            load(m, iv);
            return tile;
        }

        private void load(final Media m, final ImageView iv) {
            final Long cacheKey = Long.valueOf(key(m));
            if (!inFlight.add(cacheKey)) return;
            final Long want = m.video ? Long.valueOf(-m.id) : Long.valueOf(m.id);
            EXEC.execute(new Runnable() {
                @Override public void run() {
                    // A fast fling can recycle this view before we get here.
                    Object tag = iv.getTag();
                    if (!(tag instanceof Long) || !((Long) tag).equals(want)) {
                        inFlight.remove(cacheKey);
                        return;
                    }
                    Bitmap b = m.video ? videoThumb(a, m.id) : thumb(a, m.id);
                    inFlight.remove(cacheKey);
                    if (b == null) return;
                    cache.put(cacheKey, b);
                    HANDLER.post(new Runnable() {
                        @Override public void run() {
                            Object now = iv.getTag();
                            if (!(now instanceof Long)
                                    || !((Long) now).equals(want)) return;
                            iv.setImageBitmap(b);
                        }
                    });
                }
            });
        }

        /** Attached by the grid: single tap picks, multi tap toggles a tick. */
        void bindClick(final GridView grid) {
            grid.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
                @Override public void onItemClick(
                        android.widget.AdapterView<?> parent, View view,
                        int pos, long rowId) {
                    Media m = items.get(pos);
                    Uri base = m.video
                            ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                            : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                    Uri uri = ContentUris.withAppendedId(base, m.id);
                    if (mcb != null) {
                        if (m.video && vcb != null) {
                            vcb.onPick(uri, true);
                            slideOut(d);
                            return;
                        }
                        Long k = Long.valueOf(key(m));
                        if (chosen.containsKey(k)) {
                            chosen.remove(k);
                        } else {
                            if (chosen.size() >= max) {
                                android.widget.Toast.makeText(a,
                                        "最多选 " + max + " 张",
                                        android.widget.Toast.LENGTH_SHORT).show();
                                return;
                            }
                            chosen.put(k, uri);
                        }
                        notifyDataSetChanged();
                        refreshCount();
                        return;   // stay open until 完成 is pressed
                    }
                    if (vcb != null) {
                        vcb.onPick(uri, m.video);
                    } else if (cb != null) {
                        cb.onPick(uri);
                    }
                    slideOut(d);
                }
            });
        }
    }

    /**
     * Three fallbacks, because thumbnail tables are not reliable across the
     * ROMs this app runs on: the modern loader, the legacy helper, then a
     * plain sampled decode of the file itself.
     */
    private static Bitmap thumb(Activity a, long id) {
        Uri uri = ContentUris.withAppendedId(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                Bitmap b = a.getContentResolver()
                        .loadThumbnail(uri, new Size(300, 300), null);
                if (b != null) return b;
            }
        } catch (Throwable ignored) {
        }
        try {
            Bitmap b = MediaStore.Images.Thumbnails.getThumbnail(
                    a.getContentResolver(), id,
                    MediaStore.Images.Thumbnails.MINI_KIND, null);
            if (b != null) return b;
        } catch (Throwable ignored) {
        }
        return decode(a, uri, 300);
    }

    /** Video posters: modern loader first, the legacy table second. */
    private static Bitmap videoThumb(Activity a, long id) {
        Uri uri = ContentUris.withAppendedId(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                Bitmap b = a.getContentResolver()
                        .loadThumbnail(uri, new Size(300, 300), null);
                if (b != null) return b;
            }
        } catch (Throwable ignored) {
        }
        try {
            Bitmap b = MediaStore.Video.Thumbnails.getThumbnail(
                    a.getContentResolver(), id,
                    MediaStore.Video.Thumbnails.MINI_KIND, null);
            if (b != null) return b;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Bitmap decode(Activity a, Uri uri, int target) {
        InputStream in = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            in = a.getContentResolver().openInputStream(uri);
            if (in == null) return null;
            BitmapFactory.decodeStream(in, null, bounds);
            in.close();
            int side = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (side / sample > target * 2) sample *= 2;

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            // A thumbnail is scenery, not a photo to edit: half the bytes for
            // no visible loss, which is what keeps a long scroll out of OOM.
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            in = a.getContentResolver().openInputStream(uri);
            if (in == null) return null;
            Bitmap b = BitmapFactory.decodeStream(in, null, opts);
            in.close();
            return b;
        } catch (Throwable e) {
            return null;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Exception ignored) { }
            }
        }
    }
}
