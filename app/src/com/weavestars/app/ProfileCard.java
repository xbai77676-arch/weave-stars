package com.weavestars.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * The profile card that opens when either face is tapped in a conversation.
 *
 * 3.4.0 used the generic action-menu list, which made a person look like a
 * list of commands. This is a real card: the face at the top, then a two-column
 * grid of read-only facts, then one way out to the editor. Tapping the face
 * goes straight to the photo picker — the most obvious thing a face should do.
 */
public final class ProfileCard {

    public interface Actions {
        /** Open the matching editor (资料 › 其他 / 资料 › 我的资料). */
        void onEdit();
    }

    private ProfileCard() {}

    /**
     * @param avatar    a circular bitmap, or null for the letter fallback
     * @param fallback  one glyph for the letter fallback
     * @param fields    { label, value } pairs, laid out two per row
     */
    public static void show(final Activity a, Theme t, Bitmap avatar,
                            String fallback, String name, String sub,
                            String[][] fields, String photoPath,
                            final Actions actions) {
        final Dialog d = new Dialog(a);
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Glass.menuGlass(a, t, Ui.dockR(a), true));
        card.setPadding(Ui.dp(a, 18), Ui.dp(a, 18),
                Ui.dp(a, 18), Ui.dp(a, 16));
        card.setElevation(Ui.dp(a, 18));

        // ------------------------------------------------------------ header
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        final int face = Ui.dp(a, 66);
        View faceView;
        if (avatar != null && !avatar.isRecycled()) {
            ImageView iv = new ImageView(a);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(avatar);
            iv.setLayoutParams(new LinearLayout.LayoutParams(face, face));
            faceView = iv;
        } else {
            String glyph = fallback == null || fallback.length() == 0
                    ? "星" : fallback.substring(0, 1);
            TextView tv = Ui.avatar(a, glyph, t.primary, 66, 24);
            tv.setTextColor(Color.WHITE);
            faceView = tv;
        }
        // A ring and a small camera badge say "this is tappable" without
        // adding another row of buttons.
        LinearLayout faceWrap = new LinearLayout(a);
        faceWrap.setOrientation(LinearLayout.VERTICAL);
        faceWrap.setGravity(Gravity.CENTER_HORIZONTAL);
        faceWrap.addView(faceView);
        faceView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // Keep the profile card underneath: a single tap in the
                // preview returns straight to this menu.
                previewPhoto(a, t, photoPath, avatar);
            }
        });
        Ui.press(faceView);
        head.addView(faceWrap);

        LinearLayout names = new LinearLayout(a);
        names.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        nlp.leftMargin = Ui.dp(a, 14);
        names.setLayoutParams(nlp);
        TextView nm = Ui.text(a, name, 18, t.text, true);
        nm.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                d.dismiss();
                if (actions != null) actions.onEdit();
            }
        });
        Ui.press(nm);
        names.addView(nm);
        if (sub != null && sub.length() > 0) {
            TextView sb = Ui.text(a, sub, 11, t.subText, false);
            sb.setPadding(0, Ui.dp(a, 5), 0, 0);
            sb.setLineSpacing(Ui.dp(a, 2), 1f);
            names.addView(sb);
        }
        head.addView(names);
        card.addView(head);

        // -------------------------------------------------------------- grid
        LinearLayout grid = new LinearLayout(a);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        glp.topMargin = Ui.dp(a, 16);
        grid.setLayoutParams(glp);

        LinearLayout row = null;
        for (int i = 0; i < fields.length; i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
                grid.addView(row);
            }
            LinearLayout cell = new LinearLayout(a);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setBackground(Ui.card(a, t.inputBg, 0, Ui.dp(a, 12)));
            cell.setPadding(Ui.dp(a, 11), Ui.dp(a, 12),
                    Ui.dp(a, 11), Ui.dp(a, 12));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            clp.bottomMargin = Ui.dp(a, 8);
            if (i % 2 == 0) clp.rightMargin = Ui.dp(a, 4);
            else clp.leftMargin = Ui.dp(a, 4);
            cell.setLayoutParams(clp);
            cell.addView(Ui.text(a, fields[i][0], 10, t.subText, false));
            TextView val = Ui.text(a, fields[i][1], 13, t.text, true);
            val.setPadding(0, Ui.dp(a, 4), 0, 0);
            val.setMaxLines(2);
            val.setEllipsize(android.text.TextUtils.TruncateAt.END);
            cell.addView(val);
            row.addView(cell);
        }
        // An odd field leaves a hole in the last row; a spacer keeps both
        // columns the same width instead of stretching the last cell.
        if (fields.length % 2 == 1 && row != null) {
            View spacer = new View(a);
            row.addView(spacer, new LinearLayout.LayoutParams(
                    0, 1, 1f));
        }
        card.addView(grid);

        // Keep very long signatures from pushing the card off a short screen.
        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(card, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));

        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(scroll);
        Window w = d.getWindow();
        if (w != null) {
            Ui.immersiveDialog(w, a);
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(0.55f);
            Glass.blurWindow(w, a);
        }
        card.setScaleX(0.92f);
        card.setScaleY(0.92f);
        card.setAlpha(0f);
        d.show();
        if (w != null) {
            int width = (int) (a.getResources().getDisplayMetrics().widthPixels
                    * 0.88f);
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        card.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(220)
                .setInterpolator(new OvershootInterpolator(1.1f))
                .start();
    }

    /** Tap the face for an enlarged original-ratio photo, not the album picker. */
    private static void previewPhoto(final Activity a, Theme t,
                                     final String path, Bitmap fallback) {
        final Bitmap bmp = (path != null && path.length() > 0)
                ? Avatar.photo(path, 1600) : fallback;
        if (bmp == null) return;
        final Dialog d = new Dialog(a,
                android.R.style.Theme_Translucent_NoTitleBar);
        FrameLayout box = new FrameLayout(a);
        box.setBackgroundColor(0xF20A0F18);
        box.setPadding(0, Ui.statusBarHeight(a), 0, Ui.navInset(a));
        final PhotoZoomView zoom = new PhotoZoomView(a, bmp,
                new PhotoZoomView.OnTap() {
            @Override public void onSingleTap(float x, float y) {
                d.dismiss();
            }
        });
        box.addView(zoom, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            Ui.immersiveDialog(w, a);
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            Glass.blurWindow(w, a);
        }
        d.show();
    }

}
