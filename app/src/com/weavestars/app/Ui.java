package com.weavestars.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.AlphaAnimation;
import android.view.animation.AnimationSet;
import android.view.animation.OvershootInterpolator;
import android.view.animation.TranslateAnimation;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.util.HashMap;

/** Small drawable / view factories so the chat UI stays declarative. */
public final class Ui {

    private static boolean glass = false;
    /** Decoded PNGs from assets/, shared so a long list never re-decodes. */
    private static final HashMap<String, Bitmap> ART = new HashMap<String, Bitmap>();

    private Ui() {}

    /**
     * Transparent PNG artwork shipped in assets/ui. Returns a fresh drawable
     * over a cached bitmap: every view owns its own bounds, but the pixels are
     * decoded once for the whole process.
     */
    public static Bitmap bitmap(Context c, String path) {
        Bitmap b = ART.get(path);
        if (b == null) {
            try {
                InputStream in = c.getAssets().open(path);
                b = BitmapFactory.decodeStream(in);
                in.close();
            } catch (Exception e) {
                b = null;
            }
            if (b != null) ART.put(path, b);
        }
        return b;
    }

    public static Drawable asset(Context c, String path) {
        Bitmap b = bitmap(c, path);
        return b == null ? null : new BitmapDrawable(c.getResources(), b);
    }

    /** Enabled when a local photo wallpaper is active. */
    public static void setGlass(boolean on) { glass = on; }

    public static boolean isGlass() { return glass; }

    /** The floating dock's own corner radius: the app-wide r angle. */
    public static final int DOCK_R_DP = 22;

    public static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Same corner radius as the dock, in px. */
    public static float dockR(Context c) {
        return dp(c, DOCK_R_DP);
    }

    public static int dockPx(Context c) {
        return dp(c, DOCK_R_DP);
    }

    /**
     * Every card, bubble, pill and tab that used a rounded plate now shares
     * the dock's r angle. Tiny radii (1-7dp) belong to checkboxes, progress
     * bars and dividers, so they are left alone.
     */
    public static float unifyRadius(float radius) {
        float d = android.content.res.Resources.getSystem()
                .getDisplayMetrics().density;
        return radius >= 8f * d ? DOCK_R_DP * d : radius;
    }

    public static float unifyRadius(Context c, float radius) {
        return radius >= dp(c, 8) ? dockR(c) : radius;
    }

    /** Replace a colour's alpha channel, keeping its RGB. */
    public static int withAlpha(int color, int alpha) {
        return ((alpha & 0xFF) << 24) | (color & 0x00FFFFFF);
    }

    /**
     * Draw behind both system bars: the frosted header reads as one piece of
     * glass with the status bar, and the page runs under the gesture handle
     * (the little bar at the bottom on MIUI / HyperOS). Returns the top inset
     * every top bar must add; the bottom one is handled by {@link #trackNav}.
     */
    public static int immersive(Activity a) {
        Window w = a.getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        if (Build.VERSION.SDK_INT >= 21) {
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
        }
        if (Build.VERSION.SDK_INT >= 28) {
            w.setNavigationBarDividerColor(Color.TRANSPARENT);
        }
        if (Build.VERSION.SDK_INT >= 29) {
            // No grey scrim behind the gesture handle: the page itself shows.
            w.setNavigationBarContrastEnforced(false);
        }
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        // On a pale theme the handle must go dark, otherwise it disappears.
        boolean dark = Theme.get(a).isDark;
        if (Build.VERSION.SDK_INT >= 26 && !dark) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        // The frosted header is a pale theme wash, so status icons must be
        // dark on any light theme — not just the hand-drawn preset.
        if (Build.VERSION.SDK_INT >= 23 && !dark) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        }
        w.getDecorView().setSystemUiVisibility(flags);
        requestHighRefresh(a);
        return statusBarHeight(a);
    }

    /**
     * Same edge-to-edge gesture-bar treatment for popup windows. A Dialog has
     * its own window and does not inherit the Activity's system UI flags, so
     * without this a full-screen sheet showed a solid system bar at the bottom.
     */
    public static void immersiveDialog(android.view.Window w, Context c) {
        if (w == null || c == null) return;
        w.addFlags(android.view.WindowManager.LayoutParams
                .FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        if (Build.VERSION.SDK_INT >= 21) {
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
        }
        if (Build.VERSION.SDK_INT >= 28) {
            w.setNavigationBarDividerColor(Color.TRANSPARENT);
        }
        if (Build.VERSION.SDK_INT >= 29) {
            w.setNavigationBarContrastEnforced(false);
        }
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        boolean dark = Theme.get(c).isDark;
        if (Build.VERSION.SDK_INT >= 26 && !dark) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        if (Build.VERSION.SDK_INT >= 23 && !dark) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        }
        try {
            w.getDecorView().setSystemUiVisibility(flags);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Keep in-app animations at the display's full refresh rate.
     * Activity transition animations are composited by the system at 120 Hz,
     * while an app window that never declares a preferred refresh rate can be
     * left at 60 Hz by the OEM — so ask for the panel's highest rate explicitly
     * (same resolution, to avoid a resolution switch) and clear any fixed
     * frame-rate cap on Android 14+.
     */
    public static void requestHighRefresh(Activity a) {
        try {
            Window w = a.getWindow();
            WindowManager.LayoutParams lp = w.getAttributes();
            float best = 0f;
            int bestMode = -1;
            if (Build.VERSION.SDK_INT >= 23) {
                android.view.Display d = a.getDisplay();
                if (d != null) {
                    android.view.Display.Mode cur = d.getMode();
                    android.view.Display.Mode[] modes = d.getSupportedModes();
                    if (modes != null) {
                        for (android.view.Display.Mode m : modes) {
                            if (m == null) continue;
                            if (cur != null
                                    && (m.getPhysicalWidth() != cur.getPhysicalWidth()
                                        || m.getPhysicalHeight() != cur.getPhysicalHeight())) {
                                continue;
                            }
                            if (m.getRefreshRate() > best) {
                                best = m.getRefreshRate();
                                bestMode = m.getModeId();
                            }
                        }
                    }
                    if (best <= 0f) best = d.getRefreshRate();
                }
            }
            if (best > 60f) {
                lp.preferredRefreshRate = best;
                if (bestMode >= 0) lp.preferredDisplayModeId = bestMode;
            }
            if (Build.VERSION.SDK_INT >= 35) {
                // Never let power-saving frame-rate balancing drop this window
                // to 60 Hz, and boost to the full panel rate while touching.
                lp.setFrameRatePowerSavingsBalanced(false);
                lp.setFrameRateBoostOnTouchEnabled(true);
            }
            w.setAttributes(lp);
        } catch (Throwable ignored) {
        }
    }

    /** Last real navigation-bar height seen in insets, in px. */
    private static int navPx = -1;

    /** Gesture-handle / navigation-bar height, for screens built later. */
    public static int navInset(Context c) {
        if (navPx > 0) return navPx;
        int id = c.getResources().getIdentifier(
                "navigation_bar_height", "dimen", "android");
        if (id > 0) {
            int h = c.getResources().getDimensionPixelSize(id);
            if (h > 0) return h;
        }
        return dp(c, 24);
    }

    /**
     * Adopt the real bottom inset reported by WindowInsets. A ROM's
     * {@code navigation_bar_height} dimen is only a guess: gesture navigation
     * and three-key navigation differ, and so do OEM gesture bars. Returns
     * true when the value changed so pages can re-apply their bottom padding.
     */
    public static boolean setNavInset(int px) {
        if (px <= 0 || px == navPx) return false;
        navPx = px;
        return true;
    }

    /**
     * Keep a bottom-docked view clear of the transparent navigation bar.
     * <p>The window now draws behind the bar, so its height has to be paid for
     * with padding — or a bottom margin, for the floating dock. The keyboard
     * case deliberately adds nothing: the IME covers the bar, and padding there
     * would leave a gap above the keys.
     */
    public static void trackNav(final Activity a, final View target,
                                final int extraDp, final boolean asMargin) {
        if (target == null) return;
        final View decor = a.getWindow().getDecorView();
        decor.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                int bottom = in.getSystemWindowInsetBottom();
                // Under ADJUST_NOTHING (IME tracked as an inset on Android 11+)
                // many ROMs do NOT fold the keyboard into the legacy bottom
                // inset, so 'bottom' is just the nav bar there. Reading the
                // IME type explicitly is the reliable signal. Without it the
                // keyboard's first open leaves the nav-bar padding in place
                // and a big empty band shows under the tool strip — one that
                // only disappears after an emoji/keyboard toggle re-fires the
                // inset by chance.
                int imeBottom = 0;
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    try {
                        imeBottom = in.getInsets(WindowInsets.Type.ime()).bottom;
                    } catch (Throwable ignored) {
                    }
                }
                boolean ime = bottom > dp(a, 90) || imeBottom > dp(a, 90);
                // Monotonic: the bar never gets shorter. A window that comes
                // back to the front can report 0 for a frame, and using that
                // directly made bottom-docked views hop up and down.
                // Adopt the live inset rather than latching a max: switching
                // gesture / three-key navigation, docking or folding a device
                // can legitimately make the bar smaller.
                if (!ime && bottom > 0 && bottom <= dp(a, 120))
                    setNavInset(bottom);
                int use = ime ? 0 : navInset(a);
                int want = dp(a, extraDp) + use;
                if (asMargin) {
                    ViewGroup.LayoutParams lp = target.getLayoutParams();
                    if (lp instanceof ViewGroup.MarginLayoutParams) {
                        ViewGroup.MarginLayoutParams m =
                                (ViewGroup.MarginLayoutParams) lp;
                        if (m.bottomMargin != want) {
                            m.bottomMargin = want;
                            target.setLayoutParams(m);
                        }
                    }
                } else if (target.getPaddingBottom() != want) {
                    target.setPadding(target.getPaddingLeft(),
                            target.getPaddingTop(), target.getPaddingRight(), want);
                }
                return in;
            }
        });
        decor.requestApplyInsets();
    }

    /**
     * Width / height of the drawer's cover band, measured the way it is
     * actually laid out now: the panel is 82% of the screen wide, and the
     * header is 40% of the screen tall (ProfileDrawer.buildPanel). The old
     * 160dp + status-bar figure was from the pre-reflow layout and left the
     * crop box far wider than the band — a photo cut to it got squashed on
     * the way in. The crop screen and the preview in 编辑资料 both use this.
     */
    public static float drawerCoverAspect(Context c) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        float w = 0.82f * Math.max(1, dm.widthPixels);
        float h = 0.40f * Math.max(1, dm.heightPixels);
        return w / Math.max(1f, h);
    }

    /**
     * Width / height of her stage in the drawer: the panel is 82% of the
     * screen wide, and its two nested 14dp paddings plus the 1dp outline are
     * what the photo has to fill. The height is the stage's resting height —
     * it grows with the leftover room, but a crop cut to this ratio is what
     * CENTER_CROP shows without losing the edges on a normal phone.
     */
    public static float stageAspect(Context c) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        float w = 0.82f * Math.max(1, dm.widthPixels) - dp(c, 58);
        float h = dp(c, 232);
        return w / Math.max(1f, h);
    }

    /** Height of the system status bar, with a sane fallback. */
    public static int statusBarHeight(Context c) {
        int id = c.getResources().getIdentifier(
                "status_bar_height", "dimen", "android");
        if (id > 0) {
            int h = c.getResources().getDimensionPixelSize(id);
            if (h > 0) return h;
        }
        return dp(c, 24);
    }

    public static GradientDrawable round(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(unifyRadius(radius));
        return d;
    }

    public static GradientDrawable outlineChip(int fill, int stroke, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(unifyRadius(radius));
        d.setStroke(1, stroke);
        return d;
    }

    public static GradientDrawable gradient(GradientDrawable.Orientation o,
                                            int[] colors, float radius) {
        GradientDrawable d = new GradientDrawable(o, colors);
        d.setCornerRadius(unifyRadius(radius));
        return d;
    }

    public static GradientDrawable oval(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    public static GradientDrawable ovalGradient(int[] colors) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, colors);
        d.setShape(GradientDrawable.OVAL);
        return d;
    }

    /** Bubble with a flattened corner on the side facing the avatar. */
    public static GradientDrawable bubble(boolean mine, float r, float small) {
        GradientDrawable d;
        if (mine) {
            d = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[] { 0xFF3A91F0, 0xFF1A63C8 });
        } else {
            d = new GradientDrawable();
            d.setColor(0xFFFFFFFF);
            d.setStroke(1, 0xFFE7EDF5);
        }
        if (mine) {
            d.setCornerRadii(new float[] { r, r, r, r, small, small, r, r });
        } else {
            d.setCornerRadii(new float[] { small, small, r, r, r, r, r, r });
        }
        return d;
    }

    /** Bubble whose colours follow the active theme. */
    public static GradientDrawable themedBubble(boolean mine, int[] mineColors,
                                                int cardBg, int border,
                                                float r, float small) {
        GradientDrawable d = mine
                ? new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                                       mineColors)
                : new GradientDrawable();
        if (!mine) {
            d.setColor(cardBg);
            d.setStroke(1, border);
        }
        if (mine) {
            d.setCornerRadii(new float[] { r, r, r, r, small, small, r, r });
        } else {
            d.setCornerRadii(new float[] { small, small, r, r, r, r, r, r });
        }
        return d;
    }

    public static TextView avatar(Context c, String text, int bg,
                                  int sizeDp, int textSp) {
        TextView tv = new TextView(c);
        int s = dp(c, sizeDp);
        tv.setLayoutParams(new LinearLayout.LayoutParams(s, s));
        tv.setBackground(oval(bg));
        tv.setGravity(Gravity.CENTER);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        tv.setIncludeFontPadding(false);
        return tv;
    }

    public static void animIn(View v, Context c) {
        AnimationSet set = new AnimationSet(true);
        AlphaAnimation a = new AlphaAnimation(0f, 1f);
        TranslateAnimation t = new TranslateAnimation(0, 0, dp(c, 10), 0);
        a.setDuration(200);
        t.setDuration(200);
        set.addAnimation(a);
        set.addAnimation(t);
        v.startAnimation(set);
    }

    /**
     * Press feedback for anything that behaves like a card: a small dip on
     * touch-down and a spring back on release. Returning false keeps clicks,
     * long-presses and scrolling working exactly as before.
     */
    public static void press(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, MotionEvent e) {
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    view.animate().cancel();
                    view.animate().scaleX(0.978f).scaleY(0.978f)
                            .setDuration(90).start();
                } else if (action == MotionEvent.ACTION_UP
                        || action == MotionEvent.ACTION_CANCEL) {
                    view.animate().cancel();
                    view.animate().scaleX(1f).scaleY(1f).setDuration(170)
                            .setInterpolator(new OvershootInterpolator(1.2f))
                            .start();
                }
                return false;
            }
        });
    }

    public static void fadeIn(View v) {
        AlphaAnimation a = new AlphaAnimation(0f, 1f);
        a.setDuration(180);
        v.startAnimation(a);
    }

    /** Card factory that switches to the hand-drawn paper material on 动漫手绘. */
    public static Drawable card(Context c, int fill, int stroke, float radius) {
        if (c != null && Theme.index(c) == Theme.ANIME) {
            return Glass.sketchForUi(c, fill, radius);
        }
        return card(fill, stroke, radius);
    }

    public static GradientDrawable card(int fill, int stroke, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(unifyRadius(radius));
        if (glass) d.setStroke(1, 0x7AFFFFFF); // frosted highlight
        else if (stroke != 0) d.setStroke(1, stroke);
        return d;
    }

    /** Page-level background: transparent over a photo, gradient otherwise. */
    public static Drawable pageGradient(Theme t) {
        if (glass) return new ColorDrawable(Color.TRANSPARENT);
        return softGradient(t.isDark
                        ? new int[] { t.pageBg, t.cardBg }
                        : new int[] { 0xFFF8FBFF, 0xFFEAF2FC }, 0);
    }

    public static GradientDrawable softGradient(int[] colors, float radius) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, colors);
        d.setCornerRadius(unifyRadius(radius));
        return d;
    }

    public static TextView text(Context c, String s, int sizeSp,
                                int color, boolean bold) {
        TextView tv = new TextView(c);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return tv;
    }

    public static View divider(Context c, int color, int heightDp) {
        View v = new View(c);
        // 动漫手绘：卡片内分割线用柔和浅紫，不再是一条干瘪的黑细线。
        int line = c != null && Theme.index(c) == Theme.ANIME
                ? 0x33C9B6F2 : color;
        v.setBackgroundColor(line);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(c, heightDp)));
        return v;
    }

    /** Corner radius of a bubble inside a card of radius cardRadiusDp. */
    public static int bubbleRadius(Context c, int cardRadiusDp) {
        return dp(c, Math.max(6, cardRadiusDp - 6));
    }

    /** Default pill uses the dock's r angle; pass radiusDp for a smaller chip. */
    public static TextView pill(Context c, String s, int fill, int fg,
                                int padXDp, int padYDp) {
        return pill(c, s, fill, fg, padXDp, padYDp, DOCK_R_DP);
    }

    public static TextView pill(Context c, String s, int fill, int fg,
                                int padXDp, int padYDp, int radiusDp) {
        TextView tv = new TextView(c);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTextColor(fg);
        tv.setGravity(android.view.Gravity.CENTER);
        tv.setIncludeFontPadding(false);
        tv.setBackground(round(fill, unifyRadius(dp(c, Math.max(6, radiusDp)))));
        tv.setPadding(dp(c, padXDp), dp(c, padYDp),
                      dp(c, padXDp), dp(c, padYDp));
        return tv;
    }
}
