package com.weavestars.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.net.Uri;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.text.TextUtils;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * QQ-style half-screen profile card, slid in from the left.
 *
 * Once opened it stays behind the settings screen, so coming back from
 * 设置 lands on the drawer again instead of the bare message list. A left
 * swipe anywhere on the panel drags it out with the finger and drops it off
 * the edge; a short drag springs back.
 */
public class ProfileDrawer {

    private final Activity a;
    private final Theme t;
    private final FrameLayout root;
    private final Page.Host host;
    private View scrim;
    private View panel;
    /** Scrim + panel live in one elevated holder: the panel slides inside it. */
    private FrameLayout layer;
    private LinearLayout body;
    /** Payload the body was built from; a sync that changes nothing is a no-op. */
    private String drawnProfile = "";
    /** Silent cover loop; released as soon as the panel slides away. */
    private MediaPlayer coverVideo;
    private TextureView coverVideoView;
    private ImageView muteBtn;
    private boolean videoReady;
    private boolean videoPlaying;
    private TextView videoBadge;
    /** First frame shown until the player has something to draw. */
    private ImageView coverPoster;
    private boolean showing = false;
    private int panelWidth;
    /** Pre-decoded cover + blurred layers so the first slide-in never stalls. */
    private Bitmap warmCover;
    private Drawable warmBackdrop;
    private Bitmap warmBand;
    private String warmCoverPath = "";
    private boolean warming;

    public ProfileDrawer(Activity a, Theme t, FrameLayout root,
                         Page.Host host) {
        this.a = a;
        this.t = t;
        this.root = root;
        this.host = host;
    }

    public boolean isShowing() { return showing; }

    /** Decode and blur the cover ahead of the first slide-in. */
    public void warmUp() {
        if (warming || warmCover != null) return;
        final String path = Store.drawerCoverPath(a);
        if (path == null || path.length() == 0 || isVideoPath(path)) return;
        warming = true;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Bitmap bmp = Avatar.photo(path, 1600);
                    if (bmp == null) return;
                    int H = a.getResources().getDisplayMetrics().heightPixels;
                    int w = (int) (a.getResources().getDisplayMetrics()
                            .widthPixels * 0.82f);
                    int hh = Math.round(H * 0.40f);
                    Drawable bg = blurredBackdrop(bmp);
                    Bitmap band = headerBlurLayer(bmp, w, hh, 0.45f, 9);
                    synchronized (ProfileDrawer.this) {
                        warmCover = bmp;
                        warmBackdrop = bg;
                        warmBand = band;
                        warmCoverPath = path;
                    }
                } catch (Exception ignored) {
                } finally {
                    warming = false;
                }
            }
        }, "xlx-drawer-warm").start();
    }

    /** The overlay layer, while it exists; {@code null} once it is detached. */
    public View layer() { return layer; }

    /**
     * Called once the drawer layer is really gone from the view tree. The
     * shell's blur layers sample the whole screen, so while this layer is up
     * they hold a blurred copy of the drawer; without this notification they
     * kept showing it after the drawer closed.
     */
    public void setOnLayerChanged(Runnable r) {
        onLayerChanged = r;
    }

    private Runnable onLayerChanged;

    public void show() {
        if (!attachLayer()) return;
        scrim.animate().alpha(1f).setDuration(190).start();
        panel.animate().translationX(0f).setDuration(250)
                .setInterpolator(new DecelerateInterpolator()).start();
        pullProfile();
    }

    /** Restore an already-open drawer after a theme recreate, without a slide. */
    public void showInstant() {
        if (!attachLayer()) return;
        scrim.setAlpha(1f);
        panel.setTranslationX(0f);
        pullProfile();
    }

    /**
     * Build the sliding layer and park it fully off-screen.
     * Shared by the tap/open-animation path and the finger-driven one.
     */
    private boolean attachLayer() {
        if (showing) return false;
        showing = true;

        panelWidth = (int) (a.getResources().getDisplayMetrics().widthPixels
                * 0.82f);

        final SkipFrame holder = new SkipFrame(a);
        layer = holder;
        // The floating dock carries an elevation of its own; the menu has to
        // sit above it or the dock covers the 设置 button at the bottom.
        holder.setElevation(dp(26));

        scrim = new View(a);
        scrim.setBackgroundColor(0x880B1622);
        scrim.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hide(); }
        });
        scrim.setAlpha(0f);
        holder.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        panel = buildPanel();
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                panelWidth, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START);
        holder.addView(panel, lp);
        panel.setTranslationX(-panelWidth);

        root.addView(holder, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        if (onLayerChanged != null) onLayerChanged.run();
        return true;
    }

    private void pullProfile() {
        redraw();
    }

    /**
     * Finger-driven open: attach the layer (if needed) and report whether the
     * caller may now feed it positions. False when it is already open.
     */
    public boolean beginDrag() {
        return attachLayer();
    }

    /** dx = how far the finger has travelled to the right, in px. */
    public void dragOpen(float dx) {
        if (panel == null) return;
        int w = Math.max(1, panelWidth);
        float tx = Math.max(-w, Math.min(0f, -w + dx));
        panel.setTranslationX(tx);
        if (scrim != null) {
            scrim.setAlpha(Math.max(0f, Math.min(1f, 1f + tx / w)));
        }
    }

    /** Release: settle open, or slide back out and detach. */
    public void endDrag(boolean open) {
        if (panel == null) {
            showing = false;
            return;
        }
        if (!open) {
            hide();
            return;
        }
        panel.animate().translationX(0f).setDuration(180)
                .setInterpolator(new DecelerateInterpolator()).start();
        if (scrim != null) scrim.animate().alpha(1f).setDuration(180).start();
        pullProfile();
    }

    /** Slide the card out to the left, then detach it. */
    public void hide() {
        if (!showing) return;
        showing = false;
        // A cover clip must stop before the panel starts sliding out: a
        // MediaPlayer keeps decoding whether or not the view is visible.
        releaseVideo();
        final FrameLayout holder = layer;
        final View s = scrim;
        final View p = panel;
        // Keep these references until the layer is really detached. The bars'
        // blur skip list is rebuilt from layer(): clearing it here made the
        // dock sample the dark scrim during the 200ms slide-out.
        // Do NOT notify the bars here — that would make them re-capture while
        // the scrim is still fully opaque. The detach below unfreezes them.

        final Runnable detach = new Runnable() {
            @Override public void run() {
                if (holder != null && holder.getParent() == root) {
                    root.removeView(holder);
                    if (layer == holder) {
                        layer = null;
                        scrim = null;
                        panel = null;
                        body = null;
                    }
                    // Only the detach that actually removed the layer reports:
                    // the timed safety net calls this again after it is gone.
                    if (onLayerChanged != null) onLayerChanged.run();
                }
            }
        };
        if (p != null) {
            p.animate().cancel();
            int w = p.getWidth() > 0 ? p.getWidth() : panelWidth;
            // No alpha fade on the card: a half-transparent moving plate over
            // the page reads as flicker. It simply leaves the edge.
            p.animate().translationX(-Math.max(1, w))
                    .setDuration(200)
                    .setInterpolator(new AccelerateInterpolator())
                    .withEndAction(detach).start();
            // Safety net in case the animator is cancelled mid-flight.
            root.postDelayed(new Runnable() {
                @Override public void run() { detach.run(); }
            }, 280);
        } else {
            detach.run();
        }
        if (s != null) {
            s.animate().cancel();
            s.animate().alpha(0f).setDuration(200).start();
        }
    }

    /**
     * Repaint the body after a profile sync.
     * <p>Rebuilding tears the whole card down and re-inflates it, which costs
     * a frame or two while avatars decode; that gap used to read as a flicker
     * with the stage's text showing through. Nothing is touched now unless the
     * payload actually changed, and the replacement is built off-tree and
     * swapped in one go, so the sheet never sits empty for a frame.
     */
    private void redraw() {
        if (!showing || body == null) return;
        a.runOnUiThread(new Runnable() {
            @Override public void run() {
                if (!showing || body == null || a.isFinishing()) return;
                String stamp = String.valueOf(Store.profile(a));
                if (stamp.equals(drawnProfile)) return;
                drawnProfile = stamp;
                LinearLayout fresh = new LinearLayout(a);
                fresh.setOrientation(LinearLayout.VERTICAL);
                fresh.setPadding(body.getPaddingLeft(), body.getPaddingTop(),
                        body.getPaddingRight(), body.getPaddingBottom());
                fillBody(fresh);
                body.removeAllViews();
                body.addView(fresh, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }
        });
    }

    private View buildPanel() {
        final SlidePanel panel = new SlidePanel(a);
        final int H = a.getResources().getDisplayMetrics().heightPixels;

        // The drawer's own surface. It is tinted from her cover rather than
        // from a wallpaper: every photo then brings its own backdrop, and
        // nothing has to be shipped or picked in 设置.
        String coverPath = Store.drawerCoverPath(a);
        int headerH = Math.round(H * 0.40f);
        final Bitmap coverBmp;
        final Drawable backdrop;
        final Bitmap headerLayer;
        synchronized (this) {
            if (warmCover != null && coverPath.equals(warmCoverPath)) {
                coverBmp = warmCover;
                backdrop = warmBackdrop;
                headerLayer = warmBand;
            } else {
                coverBmp = !isVideoPath(coverPath) && coverPath.length() > 0
                        ? Avatar.photo(coverPath, 1600) : null;
                backdrop = coverBmp != null
                        ? blurredBackdrop(coverBmp) : Glass.drawerBackdrop(a, t);
                headerLayer = coverBmp != null
                        ? headerBlurLayer(coverBmp, panelWidth, headerH, 0.45f, 9)
                        : null;
            }
        }
        panel.setBackground(backdrop);

        // 顶栏: 0%–40%, her cover with a scrim under the name line.
        FrameLayout header = new FrameLayout(a);
        if (coverBmp != null) {
            android.graphics.drawable.BitmapDrawable bd =
                    new android.graphics.drawable.BitmapDrawable(
                            a.getResources(), coverBmp);
            bd.setGravity(Gravity.FILL);
            // Lighter veil than before: the progressive blur + scrim below do
            // the contrast work now, and a heavy veil over them reads as dirt.
            android.graphics.drawable.GradientDrawable veil =
                    new android.graphics.drawable.GradientDrawable(
                            android.graphics.drawable.GradientDrawable
                                    .Orientation.TOP_BOTTOM,
                            new int[] { 0x330B1622, 0x660B1622 });
            header.setBackground(new android.graphics.drawable.LayerDrawable(
                    new android.graphics.drawable.Drawable[] { bd, veil }));

            // Blurred copy with the ramp baked in, sized to the header.
            Bitmap layer = headerLayer;
            if (layer != null) {
                ImageView bandView = new ImageView(a);
                bandView.setScaleType(ImageView.ScaleType.FIT_XY);
                bandView.setImageBitmap(layer);
                header.addView(bandView, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));
            }
            View scrim = new View(a);
            scrim.setBackground(Ui.gradient(
                    android.graphics.drawable.GradientDrawable
                            .Orientation.TOP_BOTTOM,
                    new int[] { 0x000B1622, 0x000B1622, 0x8A0B1622 }, 0.5f));
            header.addView(scrim, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Math.round(headerH * 0.55f), Gravity.BOTTOM));
        } else {
            header.setBackground(Glass.header(a, t));
        }
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, headerH, Gravity.TOP);
        panel.addView(header, hlp);


        // A hairline where the cover ends. The palette below is pulled from the
        // same photo, so without this the two surfaces read as one smear.
        View seam = new View(a);
        seam.setBackgroundColor(0x1AC5D5F2);
        FrameLayout.LayoutParams seamLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)),
                Gravity.TOP);
        seamLp.topMargin = headerH;
        panel.addView(seam, seamLp);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        col.setPadding(dp(16), Math.round(H * 0.209f), dp(16), 0);

        final JSONObject p = Store.profile(a);
        col.addView(buildIdentity(p, Math.round(H * 0.113f)));

        body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        drawnProfile = String.valueOf(Store.profile(a));
        fillBody(body);
        ScrollView scroller = new ScrollView(a);
        scroller.setFillViewport(true);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setClipToPadding(false);
        scroller.addView(body, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        // Room for the two corner buttons so nothing hides behind them.
        body.setPadding(0, 0, 0, dp(84) + Ui.navInset(a));
        col.addView(scroller, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        panel.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.RIGHT);
        barLp.rightMargin = dp(18);
        barLp.bottomMargin = Ui.navInset(a) + dp(14);
        panel.addView(buildFooter(), barLp);
        return panel;
    }

    /**
     * A night-toned gradient built from her cover.
     *
     * <p>Three samples (top / lower-left / lower-right) rather than the single
     * dominant colour: the dominant one is usually her face or a highlight,
     * and washing that across the drawer reads as a bright smear. Every sample
     * is forced into the same value and saturation band, so a noon photo and a
     * night photo both land in the same quiet family.
     */
    /**
     * Her cover, thrown far out of focus and darkened toward the bottom, as
     * the drawer's own surface.
     *
     * <p>A flat tint taken from the photo kept reading as "an odd colour";
     * a blurred copy keeps the picture's light and shapes while dropping all
     * detail, which is what makes a backdrop feel atmospheric instead of
     * painted.
     */
    private Drawable blurredBackdrop(Bitmap src) {
        try {
            int w = Math.max(1, panelWidth);
            int h = Math.max(1, a.getResources()
                    .getDisplayMetrics().heightPixels);
            int sw = Math.max(1, w / 8);
            int sh = Math.max(1, h / 8);
            Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
            Bitmap soft = Glass.boxBlur(small, 5);
            if (soft == null) return Glass.drawerBackdrop(a, t);

            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            // Same FILL crop the header uses, so the blur sits under the same
            // part of the picture instead of sliding sideways.
            float scale = Math.max(w / (float) soft.getWidth(),
                    h / (float) soft.getHeight());
            float dw = soft.getWidth() * scale;
            float dh = soft.getHeight() * scale;
            c.drawBitmap(soft, null, new RectF((w - dw) / 2f, (h - dh) / 2f,
                    (w + dw) / 2f, (h + dh) / 2f),
                    new Paint(Paint.FILTER_BITMAP_FLAG));

            // Darken downward: the top stays close to the header's tone, the
            // bottom is quiet enough for white type.
            Paint veil = new Paint(Paint.ANTI_ALIAS_FLAG);
            veil.setShader(new LinearGradient(0, h * 0.30f, 0, h,
                    new int[] { 0x000B1119, 0x8C0B1119, 0xE60B1119 },
                    new float[] { 0f, 0.45f, 1f }, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, veil);
            return new android.graphics.drawable.BitmapDrawable(
                    a.getResources(), out);
        } catch (Throwable e) {
            return Glass.drawerBackdrop(a, t);
        }
    }

    private Drawable coverBackdrop(Bitmap src) {
        try {
            Bitmap tiny = Bitmap.createScaledBitmap(src, 16, 16, true);
            int[] px = new int[256];
            tiny.getPixels(px, 0, 16, 0, 0, 16, 16);

            // Only the band that actually meets the drawer, and only ONE hue.
            // Averaging three regions mixed sky-purple with skin and costume
            // gold into a muddy violet that matched nothing on the cover.
            float[] bottom = averageHsv(px, 0, 16, 10, 16);
            float hue = bottom[0];
            float sat = Math.min(0.34f, Math.max(0.16f, bottom[1]));

            int base = 0xFF17213A;            // the app's deep blue
            int tint = Color.HSVToColor(new float[] { hue, sat, 0.34f });
            int top = Glass.mix(base, tint, 0.34f);
            int low = Glass.mix(base, tint, 0.16f);
            return new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[] { top, low });
        } catch (Throwable e) {
            return Glass.drawerBackdrop(a, t);
        }
    }

    /**
     * Average colour of a region, in HSV, weighted by saturation so a grey
     * wall does not outvote the blue sky behind her.
     */
    private static float[] averageHsv(int[] px, int x0, int x1, int y0, int y1) {
        double sx = 0, sy = 0, wsum = 0, sat = 0;
        float[] hsv = new float[3];
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int c = px[y * 16 + x];
                if (((c >>> 24) & 0xFF) == 0) continue;
                Color.colorToHSV(c, hsv);
                double w = 0.15 + hsv[1];
                double ang = Math.toRadians(hsv[0]);
                sx += Math.cos(ang) * w;
                sy += Math.sin(ang) * w;
                wsum += w;
                sat += hsv[1] * w;
            }
        }
        if (wsum == 0) return new float[] { 220f, 0.2f, 0.2f };
        float hue = (float) Math.toDegrees(Math.atan2(sy, sx));
        if (hue < 0) hue += 360f;
        return new float[] { hue, (float) (sat / wsum), 0.2f };
    }

    private static int average(int[] px, int x0, int x1, int y0, int y1) {
        long r = 0, g = 0, b = 0;
        int n = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int c = px[y * 16 + x];
                if (((c >>> 24) & 0xFF) == 0) continue;
                r += (c >> 16) & 0xFF;
                g += (c >> 8) & 0xFF;
                b += c & 0xFF;
                n++;
            }
        }
        if (n == 0) return 0xFF17213A;
        return 0xFF000000 | ((int) (r / n) << 16)
                | ((int) (g / n) << 8) | (int) (b / n);
    }

    private static int brightest(int[] px) {
        int best = 0xFF17213A;
        int bestV = -1;
        for (int c : px) {
            if (((c >>> 24) & 0xFF) == 0) continue;
            int v = Math.max((c >> 16) & 0xFF,
                    Math.max((c >> 8) & 0xFF, c & 0xFF));
            if (v > bestV) {
                bestV = v;
                best = c;
            }
        }
        return best;
    }

    /** Pull any colour into a quiet night band. */
    private static int nightTone(int color, float value) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[1] = Math.max(0.35f, Math.min(0.72f, hsv[1]));
        hsv[2] = value;
        return Color.HSVToColor(hsv);
    }


    /**
     * The cover, blurred once into a view-sized layer whose alpha ramps in
     * from {@code startFrac} to the bottom.
     *
     * <p>Cropping a band off the source does not line up: the header draws the
     * photo with FILL (centre crop), so the pixels at the bottom of the view
     * are not the bottom of the file. Baking at the view's own size with the
     * same crop keeps the blur exactly behind the text, and the ramp costs
     * nothing per frame.
     */
    private Bitmap headerBlurLayer(Bitmap src, int w, int h,
                                   float startFrac, int radius) {
        try {
            if (w <= 0 || h <= 0) return null;
            int sw = Math.max(1, src.getWidth() / 4);
            int sh = Math.max(1, src.getHeight() / 4);
            Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
            Bitmap soft = Glass.boxBlur(small, radius);
            if (soft == null) return null;

            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            float scale = Math.max(w / (float) soft.getWidth(),
                    h / (float) soft.getHeight());
            float dw = soft.getWidth() * scale;
            float dh = soft.getHeight() * scale;
            c.drawBitmap(soft, null, new RectF((w - dw) / 2f, (h - dh) / 2f,
                    (w + dw) / 2f, (h + dh) / 2f),
                    new Paint(Paint.FILTER_BITMAP_FLAG));

            int y0 = Math.round(h * startFrac);
            Paint mask = new Paint(Paint.ANTI_ALIAS_FLAG);
            mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            mask.setShader(new LinearGradient(0, y0, 0, h,
                    0x00FFFFFF, 0xFFFFFFFF, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, mask);
            return out;
        } catch (Throwable e) {
            return null;
        }
    }

    /** 21%–32% of the screen: her face, name, signature, 在线, 编辑资料. */
    private View buildIdentity(JSONObject p, int avPx) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, avPx));

        int avDp = Math.max(44, Math.round(avPx
                / a.getResources().getDisplayMetrics().density));
        // 3.9.0: 这个头像是机主自己，不再默认画成角色。
        View avatar = Avatar.makeUser(a, t, avDp);
        avatar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.pickUserAvatar(); }
        });
        row.addView(avatar);

        LinearLayout names = new LinearLayout(a);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(dp(12), 0, dp(8), 0);
        String meName = Store.userNicknameRaw(a);
        if (meName.length() == 0) meName = "主人";
        TextView name = Ui.text(a, meName, 21, Color.WHITE, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        names.addView(name);
        TextView sign = Ui.text(a, empty(Store.meField(a, "signature"),
                "将故事写成我们"), 12, 0xFFD8E6F5, false);
        sign.setPadding(0, dp(4), 0, 0);
        names.addView(sign);
        name.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                host.openSettingsTarget(0, 0);
            }
        });
        row.addView(names, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    /** Tap on the cover: swap it for a photo, a clip, or nothing. */
    /**
     * One sheet, both kinds: the album lists photos and clips together, so
     * there is no "choose image or video" dialog in front of it.
     */
    private void chooseCover() {
        GalleryDialog.offerVideo(a, t, new GalleryDialog.VideoPick() {
            @Override public void onPick(Uri uri, boolean video) {
                applyCover(uri, video);
            }
        }, null);
    }

    private void applyCover(Uri uri, boolean video) {
        try {
            java.io.File f = ChatMedia.save(a, uri,
                    video ? "cover.mp4" : "cover.jpg");
            if (f == null || !f.isFile() || f.length() == 0) {
                host.toast("这个文件读不出来");
                return;
            }
            if (video && f.length() > 20L * 1024 * 1024) {
                f.delete();
                host.toast("视频太大了，换 20 MB 以内的");
                return;
            }
            Store.setDrawerCoverPath(a, f.getAbsolutePath());
            host.toast(video ? "封面视频已换好" : "封面图片已换好");
            host.reloadTheme();
        } catch (Exception e) {
            host.toast("没存下来，再试一次");
        }
    }

    private static boolean isVideoPath(String path) {
        if (path == null) return false;
        String p = path.toLowerCase(java.util.Locale.US);
        return p.endsWith(".mp4") || p.endsWith(".webm")
                || p.endsWith(".mkv") || p.endsWith(".3gp");
    }

    /** A muted, looping clip behind her details. */
    private void attachVideo(FrameLayout parent, final String path) {
        coverPoster = null;
        // 底层：首帧模糊铺满，横屏视频的上下留白靠它填。
        final ImageView bg = new ImageView(a);
        bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bg.setBackground(Glass.header(a, t));
        parent.addView(bg, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // 中层：清晰首帧。铺满整块直到视频尺寸算出来，再收到视频那个矩形上。
        final ImageView poster = new ImageView(a);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setVisibility(View.INVISIBLE);
        parent.addView(poster, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        coverPoster = poster;

        final Bitmap cached = firstFrameCached(path);
        if (cached != null) {
            bg.setImageBitmap(cached);
            poster.setImageBitmap(cached);
            poster.setVisibility(View.VISIBLE);
        }
        new Thread(new Runnable() {
            @Override public void run() {
                final Bitmap f = cached != null ? cached
                        : firstFrameCached(path);
                if (f == null) return;
                final Bitmap blur = Glass.blurOf(f, 4);
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (bg.getParent() != null && blur != null) {
                            bg.setImageBitmap(blur);
                        }
                        if (poster.getParent() != null) {
                            poster.setImageBitmap(f);
                            poster.setVisibility(View.VISIBLE);
                        }
                    }
                });
            }
        }).start();

        final TextureView tv = new TextureView(a);
        tv.setAlpha(0f);
        coverVideoView = tv;
        parent.addView(tv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(
                    SurfaceTexture st, int w, int h) {
                playCoverVideo(tv, st, path);
            }
            @Override public void onSurfaceTextureSizeChanged(
                    SurfaceTexture st, int w, int h) {
                fitCoverVideo(tv);
            }
            @Override public boolean onSurfaceTextureDestroyed(
                    SurfaceTexture st) {
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {
            }
        });
    }

    private void playCoverVideo(final TextureView tv, SurfaceTexture st,
                                String path) {
        releaseVideo();
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(path);
            mp.setSurface(new Surface(st));
            mp.setLooping(true);
            // Muted by default (the drawer opens mid-thought); the little
            // speaker button in the footer turns sound on.
            // Sound is on: the button that used to mute it is gone, and a
            // silent video nobody can unmute would be a dead control.
            mp.setVolume(1f, 1f);
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer m) {
                    fitCoverVideo(tv);
                    videoReady = true;
                    paintBadge();
                }
            });
            mp.prepareAsync();
            coverVideo = mp;
        } catch (Exception ignored) {
        }
    }

    /**
     * The TextureView is sized to the clip instead of filling the band.
     *
     * A full-bleed TextureView draws opaque black outside the video frames —
     * or, on some devices, leaves a surface that hides everything behind it —
     * so the blurred poster underneath never showed and a 4:3 clip looked
     * like it was floating on a flat plate. Resizing the view to the clip's
     * own aspect leaves the letterbox to the poster, exactly as intended.
     */
    private void fitCoverVideo(final TextureView tv) {
        MediaPlayer mp = coverVideo;
        if (mp == null || tv == null) return;
        int vw, vh;
        try {
            vw = mp.getVideoWidth();
            vh = mp.getVideoHeight();
        } catch (Exception e) {
            return;
        }
        if (vw <= 0 || vh <= 0) return;
        if (!(tv.getParent() instanceof View)) return;
        View parent = (View) tv.getParent();
        int pw = parent.getWidth();
        int ph = parent.getHeight();
        if (pw <= 0 || ph <= 0) {
            parent.post(new Runnable() {
                @Override public void run() { fitCoverVideo(tv); }
            });
            return;
        }
        // Fill and crop: letterboxing left two black bars that read as a broken
        // frame under the rounded card.
        float scale = Math.max(pw / (float) vw, ph / (float) vh);
        int w = Math.round(vw * scale);
        int h = Math.round(vh * scale);
        android.view.ViewGroup.LayoutParams cur = tv.getLayoutParams();
        if (cur instanceof FrameLayout.LayoutParams
                && cur.width == w && cur.height == h) return;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h,
                Gravity.CENTER);
        tv.setLayoutParams(lp);
        tv.setTransform(new Matrix());
        if (coverPoster != null) {
            coverPoster.setLayoutParams(new FrameLayout.LayoutParams(w, h,
                    Gravity.CENTER));
            coverPoster.setVisibility(View.VISIBLE);
        }
    }

    /** Leaving the app must silence an unmuted clip. */
    public void pauseCover() {
        if (coverVideo != null) {
            try { coverVideo.pause(); } catch (Exception ignored) { }
        }
    }

    public void resumeCover() {
        if (coverVideo != null && showing) {
            try { coverVideo.start(); } catch (Exception ignored) { }
        }
    }

    private void releaseVideo() {
        MediaPlayer mp = coverVideo;
        coverVideo = null;
        coverPoster = null;
        if (mp == null) return;
        try { mp.stop(); } catch (Exception ignored) {}
        try { mp.release(); } catch (Exception ignored) {}
    }

    /** Bottom-right entry to the settings screen (dock no longer carries it). */
    private View buildFooter() {
        // One bubble holding both actions, split by a hairline — the mockup's
        // corner control. Two separate tiles read as two unrelated buttons.
        // Liquid glass at the dock's r angle, matching the dock lens.
        RoundBox pill = new RoundBox(a, Ui.dockR(a));
        pill.setBackground(Glass.menuGlass(a, t, Ui.dockR(a), true));
        pill.setElevation(dp(10));

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        // The pill is barely tinted, so what sits behind it decides the art:
        // a photo cover is veiled dark in both themes, otherwise the panel
        // follows the theme. Pale art only on a dark backdrop.
        // Show what the tap will give: moon in the day, sun at night.
        View night = cornerCell(new ModeIcon(a, Theme.dark(a), t.text),
                "夜间模式");
        night.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean dark = Theme.toggleDark(a);
                host.toast(dark ? "已开启暗色模式" : "已关闭暗色模式");
                host.reloadTheme();
            }
        });
        row.addView(night, new LinearLayout.LayoutParams(dp(46), dp(46)));

        View divider = new View(a);
        divider.setBackgroundColor(Ui.withAlpha(t.text, 0x33));
        row.addView(divider, new LinearLayout.LayoutParams(dp(1), dp(20)));

        ImageView gearIcon = new ImageView(a);
        gearIcon.setImageDrawable(Icons.of(a, Icons.GEAR, t.text));
        View gear = cornerCell(gearIcon, "设置");
        gear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.openSettings(); }
        });
        row.addView(gear, new LinearLayout.LayoutParams(dp(46), dp(46)));

        pill.addView(row, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        return pill;
    }

    private View cornerCell(View icon, String desc) {
        FrameLayout cell = new FrameLayout(a);
        icon.setContentDescription(desc);
        cell.addView(icon, new FrameLayout.LayoutParams(dp(26), dp(26),
                Gravity.CENTER));
        Ui.press(cell);
        return cell;
    }

    /** One size, one shape and ONE icon box for every button down here. */
    private static final int FOOTER_CHIP = 46;
    private static final int FOOTER_ICON = 21;

    /**
     * A 44dp rounded-transparent tile with a 20dp icon centred in it.
     *
     * The icons used to be drawn straight into the button, so each one took
     * whatever the glyph happened to occupy — the filled moon looked twice the
     * size of the outlined speaker. Giving them all the same 20dp box is what
     * actually evens them out.
     */
    private FrameLayout chip(View icon) {
        FrameLayout box = new FrameLayout(a);
        box.setBackground(Ui.round(0x2EFFFFFF, dp(14)));
        box.setLayoutParams(new LinearLayout.LayoutParams(
                dp(FOOTER_CHIP), dp(FOOTER_CHIP)));
        if (icon != null) {
            box.addView(icon, new FrameLayout.LayoutParams(
                    dp(FOOTER_ICON), dp(FOOTER_ICON), Gravity.CENTER));
        }
        Ui.press(box);
        return box;
    }

    private ImageView glyph(int kind) {
        ImageView iv = new ImageView(a);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setImageDrawable(Icons.of(a, kind, Color.WHITE));
        return iv;
    }

    /** Left-hand button: opens 抽屉 › 展示, where the preview lives. */
    private View swapButton() {
        FrameLayout box = chip(glyph(Icons.TOOL_PHOTO));
        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                host.openSettingsTarget(1, 1);
            }
        });
        return box;
    }

    private void paintMute() {
        if (muteBtn == null) return;
        boolean mute = Store.drawerMute(a);
        muteBtn.setImageDrawable(Icons.of(a,
                mute ? Icons.VOLUME_OFF : Icons.VOLUME_ON, Color.WHITE));
    }

    private void toggleMute() {
        boolean mute = !Store.drawerMute(a);
        Store.setDrawerMute(a, mute);
        paintMute();
        if (coverVideo != null) {
            try {
                coverVideo.setVolume(mute ? 0f : 1f, mute ? 0f : 1f);
            } catch (Exception ignored) {
            }
        }
    }

    private void fillBody(LinearLayout parent) {
        final int H = a.getResources().getDisplayMetrics().heightPixels;
        final JSONObject p = Store.profile(a);

        // 32.2% -> 34.1%
        parent.addView(gapPx(Math.round(H * 0.019f)));

        // 34.1% -> 50.1%: the same 2x2 sheet as before, just placed by ratio.
        View card = profileCard(p);
        parent.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // 50.1% -> 56.0%: 相册 at ~54%, where the mockup puts it.
        parent.addView(gapPx(Math.round(H * 0.018f)));
        LinearLayout albumHead = new LinearLayout(a);
        albumHead.setOrientation(LinearLayout.HORIZONTAL);
        albumHead.setGravity(Gravity.CENTER_VERTICAL);
        albumHead.addView(Ui.text(a, "\u2726  相册", 14, Color.WHITE, true));
        albumHead.addView(spacer());
        parent.addView(albumHead, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.round(H * 0.040f)));

        // ONE 4:3 slot. Width fills the content column; the height is derived
        // from it (w * 3 / 4), never guessed — and the media is cropped, not
        // stretched.
        int mw = Math.max(1, panelWidth - dp(32));
        int mh = Math.round(mw * 3f / 4f);
        RoundBox box = new RoundBox(a, dp(18));
        box.addView(buildMedia(), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        parent.addView(box, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, mh));
    }

    private View gapPx(int h) {
        View v = new View(a);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, h)));
        return v;
    }

    // 资料卡的固定色板（交付包 tokens）：半透明蓝紫 + 淡蓝灰描边，
    // 标签用次级灰蓝、数值用近白。
    private static final int CARD_BG = 0xCC263653;
    private static final int CARD_BORDER = 0x40C5D5F2;
    private static final int LABEL_COLOR = 0xFF43516B;
    private static final int VALUE_COLOR = 0xFF15203A;
    private static final int DIVIDER_COLOR = 0x33C5D5F2;

    /**
     * 生日 / 地区 / 星座 / 性别 in two columns, label and value only.
     *
     * <p>Height is driven by the content, not a share of the screen: a fixed
     * 0.16H looked empty with short values and clipped longer ones.
     */
    private View profileCard(JSONObject p) {
        RoundBox card = new RoundBox(a, dp(20));
        card.setBackground(Glass.liquid(a, t, dp(20)));
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));

        String[][] cells = {
            { "生日", Store.meField(a, "birthday") },
            { "地区", Store.meField(a, "region") },
            { "星座", Store.meField(a, "zodiac") },
            { "性别", Store.meField(a, "gender") },
        };
        for (int r = 0; r < 2; r++) {
            if (r > 0) {
                View gap = new View(a);
                col.addView(gap, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(22)));
            }
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            for (int c = 0; c < 2; c++) {
                String[] cellData = cells[r * 2 + c];
                boolean filled = cellData[1].length() > 0;

                LinearLayout cell = new LinearLayout(a);
                cell.setOrientation(LinearLayout.HORIZONTAL);
                cell.setGravity(Gravity.TOP);

                LinearLayout words = new LinearLayout(a);
                words.setOrientation(LinearLayout.VERTICAL);
                words.addView(Ui.text(a, cellData[0], 12, LABEL_COLOR, false));
                TextView v = Ui.text(a, filled ? cellData[1] : "还没填", 15,
                        filled ? VALUE_COLOR : LABEL_COLOR, true);
                v.setSingleLine(true);
                v.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                vlp.topMargin = dp(5);
                words.addView(v, vlp);
                cell.addView(words, new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                row.addView(cell, new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                if (c == 0) {
                    // A hairline only in the middle seam, inset top and bottom:
                    // a full cross turned the card into a table.
                    View div = new View(a);
                    div.setBackgroundColor(DIVIDER_COLOR);
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                            dp(1), dp(46));
                    dlp.leftMargin = dp(8);
                    dlp.rightMargin = dp(12);
                    row.addView(div, dlp);
                }
            }
            col.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        return card;
    }

    /** An empty album cell: dashed-ish plate with a plus, opens 展示. */
    private View emptySlot() {
        RoundBox box = new RoundBox(a, dp(14));
        box.setBackground(Ui.round(0x1FFFFFFF, dp(14)));
        TextView plus = Ui.text(a, "\uFF0B", 22, 0x99FFFFFF, false);
        plus.setGravity(Gravity.CENTER);
        box.addView(plus, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                host.openSettingsTarget(1, 1);
            }
        });
        return box;
    }

    /**
     * Rounded clipping that actually rounds all four corners. Setting a
     * transparent background and relying on setClipToOutline left the bottom
     * corners square, because a fully transparent plate reports no outline.
     */
    private static final class RoundBox extends FrameLayout {
        private final float radius;
        RoundBox(Context c, float radius) {
            super(c);
            this.radius = radius;
            setClipToOutline(true);
            setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                                                  android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(),
                            RoundBox.this.radius);
                }
            });
        }
    }

    /** "会忘事、讲笑话、写作、唱歌" -> the first three, no ellipsis. */
    private static String firstThree(String s) {
        if (s == null || s.length() == 0) return "";
        String[] parts = s.split("[,，、;；/\\s]+");
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (String x : parts) {
            if (x.length() == 0) continue;
            if (sb.length() > 0) sb.append("、");
            sb.append(x);
            if (++n >= 3) break;
        }
        return sb.toString();
    }

    /** The cover: 4:3 band, video / photo / theme gradient. */
    private View buildMedia() {
        coverVideo = null;
        coverVideoView = null;
        coverPoster = null;
        videoReady = false;
        videoPlaying = false;
        videoBadge = null;
        final FrameLayout band = new FrameLayout(a);
        band.setBackground(Glass.header(a, t));
        final String path = Store.drawerShowPath(a);
        if (isVideoPath(path)) {
            attachVideo(band, path);
            // Paused until asked: the drawer opens quietly, and a 4:3 block is
            // big enough that auto-play would be the loudest thing on screen.
            videoBadge = Ui.text(a, "\u25B6", 17, Color.WHITE, true);
            videoBadge.setGravity(Gravity.CENTER);
            videoBadge.setBackground(Ui.oval(0x5C000000));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    dp(46), dp(46), Gravity.CENTER);
            band.addView(videoBadge, blp);
            band.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { toggleVideo(); }
            });
        } else if (path.length() > 0) {
            Bitmap bmp = warmCover != null && path.equals(warmCoverPath)
                    ? warmCover : Avatar.photo(path, 1600);
            if (bmp != null) {
                ImageView pic = new ImageView(a);
                pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
                pic.setImageBitmap(bmp);
                band.addView(pic, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));
            }
        }
        // Long press is the only way to swap it now that the 壁纸 and 声音
        // buttons are gone; tap belongs to play/pause.
        band.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                host.openSettingsTarget(1, 1);
                return true;
            }
        });
        return band;
    }

    private void toggleVideo() {
        MediaPlayer mp = coverVideo;
        if (mp == null || !videoReady) return;
        try {
            if (videoPlaying) {
                mp.pause();
                videoPlaying = false;
            } else {
                mp.start();
                videoPlaying = true;
                if (coverVideoView != null) {
                    coverVideoView.animate().alpha(1f).setDuration(160).start();
                }
                hidePoster();
            }
        } catch (Exception ignored) {
        }
        paintBadge();
    }

    private void paintBadge() {
        if (videoBadge == null) return;
        videoBadge.setText(videoPlaying ? "\u2759\u2759" : "\u25B6");
        videoBadge.setAlpha(videoPlaying ? 0f : 1f);
    }

    private void hidePoster() {
        final ImageView p = coverPoster;
        coverPoster = null;
        if (p == null) return;
        p.animate().alpha(0f).setDuration(200)
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (p.getParent() instanceof ViewGroup) {
                            ((ViewGroup) p.getParent()).removeView(p);
                        }
                    }
                }).start();
    }

    /** 4:3, or a little smaller when the row is short. */
    private static final class MediaBox extends FrameLayout {
        MediaBox(Context c) { super(c); }
        @Override protected void onMeasure(int ws, int hs) {
            int availW = MeasureSpec.getSize(ws);
            int availH = MeasureSpec.getSize(hs);
            int w = availW;
            int h = Math.round(w * 3f / 4f);
            if (availH > 0 && h > availH) {
                h = availH;
                w = Math.round(h * 4f / 3f);
            }
            super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        }
    }

    /** 一段视频的首帧只缓存一张：再打开抽屉就是秒出。 */
    private static String sPosterKey;
    private static Bitmap sPoster;

    static Bitmap firstFrameCached(String path) {
        try {
            java.io.File f = new java.io.File(path);
            String key = path + "#" + f.lastModified();
            if (sPoster != null && !sPoster.isRecycled()
                    && key.equals(sPosterKey)) {
                return sPoster;
            }
            Bitmap b = firstFrame(path);
            if (b != null) {
                sPoster = b;
                sPosterKey = key;
            }
            return b;
        } catch (Throwable e) {
            return firstFrame(path);
        }
    }

    /** A poster frame, so the band is never black before playback starts. */
    static Bitmap firstFrame(String path) {
        android.media.MediaMetadataRetriever r =
                new android.media.MediaMetadataRetriever();
        try {
            r.setDataSource(path);
            return r.getFrameAtTime(0,
                    android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
        } catch (Throwable e) {
            return null;
        } finally {
            try { r.release(); } catch (Throwable ignored) { }
        }
    }

    /**
     * Width rules: the picture always spans the full band, and whatever is
     * left over vertically is split evenly (top and bottom), cropping the
     * overflow. That is what "两边干到头、上下居中" means for both a photo
     * and a clip.
     */
    private void fitImage(final ImageView pic) {
        android.graphics.drawable.Drawable dr = pic.getDrawable();
        if (!(dr instanceof android.graphics.drawable.BitmapDrawable)) return;
        Bitmap b = ((android.graphics.drawable.BitmapDrawable) dr).getBitmap();
        int w = pic.getWidth();
        int h = pic.getHeight();
        if (b == null || b.isRecycled() || w <= 0 || h <= 0) return;
        float scale = w / (float) b.getWidth();
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        m.postTranslate(0, (h - b.getHeight() * scale) / 2f);
        pic.setScaleType(ImageView.ScaleType.MATRIX);
        pic.setImageMatrix(m);
    }

    /** Width : height is fixed by the content, not by the screen. */
    private static final class RatioBox extends FrameLayout {
        private final float ratio;
        RatioBox(Context c, float ratio) {
            super(c);
            this.ratio = ratio;
            setClipToOutline(true);
        }
        @Override protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws);
            int h = Math.round(w * ratio);
            super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        }
    }

    /** Birthday / region / hobbies / skills as a 2x2 block. */
    private View profileGrid(JSONObject p) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        // 真·半透明：frost 在没有壁纸时几乎是实心白，压不住也要透出来。
        android.graphics.drawable.GradientDrawable plate =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable
                                .Orientation.TOP_BOTTOM,
                        new int[] { Ui.withAlpha(t.inputBg, 0xA6),
                                Ui.withAlpha(t.inputBg, 0xBC) });
        plate.setCornerRadius(dp(16));
        plate.setStroke(1, t.isDark ? 0x33FFFFFF : 0x88FFFFFF);
        android.graphics.drawable.GradientDrawable sheen =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable
                                .Orientation.TOP_BOTTOM,
                        new int[] { t.isDark ? 0x22FFFFFF : 0x44FFFFFF,
                                0x00FFFFFF });
        sheen.setCornerRadius(dp(16));
        card.setBackground(new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[] { plate, sheen }));
        card.setPadding(dp(12), dp(8), dp(12), dp(8));

        String[][] cells = {
            { "生日", p.optString("birthday", "") },
            { "地区", p.optString("region", "") },
            { "爱好", p.optString("hobbies", "") },
            { "会些什么", firstThree(p.optString("skills", "")) },
        };
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 2; c++) {
                String[] cellData = cells[r * 2 + c];
                boolean filled = cellData[1].length() > 0;
                LinearLayout cell = new LinearLayout(a);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.addView(Ui.text(a, cellData[0], 10, t.subText, false));
                TextView v = Ui.text(a, filled ? cellData[1] : "还没填",
                        12, filled ? t.text : t.subText, false);
                v.setSingleLine(true);
                v.setEllipsize(TextUtils.TruncateAt.END);
                cell.addView(v);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (c == 0) cp.rightMargin = dp(10);
                row.addView(cell, cp);
            }
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (r == 0) rp.bottomMargin = dp(8);
            card.addView(row, rp);
        }
        return card;
    }

    private View infoRow(String label, String value) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, dp(11), 0, dp(11));
        TextView l = Ui.text(a, label, 12, t.subText, false);
        l.setLayoutParams(new LinearLayout.LayoutParams(dp(72),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        row.addView(l);
        TextView v = Ui.text(a, empty(value, "还没填"),
                13, value.length() > 0 ? t.text : t.subText, false);
        v.setLineSpacing(dp(3), 1f);
        v.setTextIsSelectable(true);
        row.addView(v, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private View divider() {
        return Ui.divider(a, t.border, 1);
    }

    private TextView sectionTitle(String s) {
        TextView tv = Ui.text(a, s, 11, t.primary, true);
        tv.setPadding(dp(2), dp(9), 0, dp(5));
        return tv;
    }

    private View spacer() {
        View v = new View(a);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        return v;
    }

    private String empty(String v, String fallback) {
        return v == null || v.length() == 0 ? fallback : v;
    }

    /**
     * Finger-following left swipe. The card tracks the finger, the scrim fades
     * with it, and on release it either drops off the edge or springs back.
     * <p>Everything is measured in <em>raw</em> screen coordinates: the local
     * coordinates a dragged view receives are already compensated for its own
     * translation, so tracking them makes the card move at a fraction of the
     * finger and stall (the classic "不跟手" bug).
     */
    private class SlidePanel extends FrameLayout {
        private float downRawX;
        private float downRawY;
        private float startTx;
        private float lastRawX;
        private long lastTime;
        private float velocity;
        private boolean dragging;
        private boolean vertical;

        SlidePanel(Context c) { super(c); }

        @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = ev.getRawX();
                    downRawY = ev.getRawY();
                    startTx = getTranslationX();
                    lastRawX = downRawX;
                    lastTime = ev.getEventTime();
                    velocity = 0f;
                    dragging = false;
                    vertical = false;
                    // A running open/animate must yield to the finger: an
                    // animator keeps writing this property every frame, which
                    // is the other half of the "not following" feeling.
                    animate().cancel();
                    if (scrim != null) scrim.animate().cancel();
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (vertical) return false;
                    float dx = ev.getRawX() - downRawX;
                    float dy = Math.abs(ev.getRawY() - downRawY);
                    if (dx < -dp(10) && -dx > dy * 1.15f) {
                        dragging = true;
                        return true;
                    }
                    // A clearly vertical drag belongs to the ScrollView inside.
                    if (dy > dp(10) && dy > Math.abs(dx) * 1.2f) vertical = true;
                    break;
                default:
                    break;
            }
            return super.onInterceptTouchEvent(ev);
        }

        @Override public boolean onTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = ev.getRawX();
                    downRawY = ev.getRawY();
                    startTx = getTranslationX();
                    lastRawX = downRawX;
                    lastTime = ev.getEventTime();
                    velocity = 0f;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float x = ev.getRawX();
                    long now = ev.getEventTime();
                    long dt = now - lastTime;
                    if (dt > 0) {
                        float inst = (x - lastRawX) / dt;
                        velocity = velocity * 0.6f + inst * 0.4f;
                        lastRawX = x;
                        lastTime = now;
                    }
                    int w = Math.max(1, getWidth());
                    float tx = startTx + (x - downRawX);
                    tx = Math.max(-w, Math.min(0f, tx));
                    setTranslationX(tx);
                    if (scrim != null) scrim.setAlpha(Math.max(0f, 1f + tx / w));
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    float tx = getTranslationX();
                    int w = Math.max(1, getWidth());
                    boolean flung = velocity < -0.55f;
                    if (flung || -tx > w * 0.3f) {
                        hide();
                    } else {
                        animate().translationX(0f).setDuration(180)
                                .setInterpolator(new DecelerateInterpolator())
                                .start();
                        if (scrim != null) {
                            scrim.animate().alpha(1f).setDuration(180).start();
                        }
                    }
                    dragging = false;
                    return true;
                }
                default:
                    return true;
            }
        }
    }

    /** Same colour, fully opaque: nothing bleeds through while it moves. */
    private int opaque(int c) {
        return 0xFF000000 | (c & 0x00FFFFFF);
    }

    private int dp(int v) { return Ui.dp(a, v); }
}
