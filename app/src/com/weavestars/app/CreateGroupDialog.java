package com.weavestars.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/** Create-a-group sheet: name, album avatar and a pick of the four girls. */
public final class CreateGroupDialog {

    public interface Done { void onCreated(JSONObject group); }

    private CreateGroupDialog() {}

    public static void show(final Activity a, final Theme t, final Done done) {
        final JSONArray cards = PersonaCard.all(a);
        final String[] WHOS = new String[cards.length()];
        final String[] NAMES = new String[cards.length()];
        for (int i = 0; i < cards.length(); i++) {
            JSONObject o = cards.optJSONObject(i);
            WHOS[i] = o == null ? "" : o.optString("who", "");
            NAMES[i] = o == null ? "" : o.optString("name", "");
        }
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
        GalleryDialog.closeOnOutsideTap(shell, root, d);

        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(a, 16), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 8));
        root.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        bar.addView(Ui.text(a, "创建群聊", 17, t.text, true),
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView cancel = Ui.pill(a, "取消", t.inputBg, t.subText, 12, 7, 14);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { GalleryDialog.slideOut(d); }
        });
        bar.addView(cancel);

        final ScrollView formScroll = new ScrollView(a);
        formScroll.setVerticalScrollBarEnabled(false);
        final LinearLayout form = new LinearLayout(a);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(Ui.dp(a, 16), Ui.dp(a, 6), Ui.dp(a, 16),
                Ui.dp(a, 16) + Ui.navInset(a));
        formScroll.addView(form, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(formScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final FrameLayout avatarBox = new FrameLayout(a);
        final int avatarPx = Ui.dp(a, 64);
        final TextView defaultAvatar = Ui.avatar(a, "群", t.primary, 64, 24);
        avatarBox.addView(defaultAvatar, new FrameLayout.LayoutParams(
                avatarPx, avatarPx, Gravity.CENTER));
        final ImageView avatar = new ImageView(a);
        avatar.setScaleType(ImageView.ScaleType.FIT_CENTER);
        avatar.setVisibility(View.GONE);
        avatarBox.addView(avatar, new FrameLayout.LayoutParams(
                avatarPx, avatarPx, Gravity.CENTER));
        form.addView(avatarBox, new LinearLayout.LayoutParams(
                Ui.dp(a, 80), Ui.dp(a, 80)));
        TextView avatarHint = Ui.text(a, "点击选择群头像", 11, t.subText, false);
        avatarHint.setGravity(Gravity.CENTER);
        form.addView(avatarHint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        final EditText name = new EditText(a);
        name.setHint("群聊名称");
        name.setHintTextColor(t.subText);
        name.setTextColor(t.text);
        name.setTextSize(15);
        name.setSingleLine(true);
        name.setBackgroundColor(Color.TRANSPARENT);
        name.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 10));
        name.setBackground(Glass.liquid(a, t, Ui.dockR(a)));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = Ui.dp(a, 16);
        form.addView(name, nlp);

        TextView whoTitle = Ui.text(a, "群成员（至少选两位）", 12, t.subText, true);
        whoTitle.setPadding(0, Ui.dp(a, 16), 0, Ui.dp(a, 6));
        form.addView(whoTitle);

        final LinearLayout chips = new LinearLayout(a);
        chips.setOrientation(LinearLayout.VERTICAL);
        form.addView(chips, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        final boolean[] on = new boolean[WHOS.length];
        for (int i = 0; i < Math.min(2, on.length); i++) on[i] = true;
        final TextView[] chipViews = new TextView[WHOS.length];
        for (int i = 0; i < WHOS.length; i++) {
            final int idx = i;
            final LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 8));
            row.setBackground(Glass.liquid(a, t, Ui.dockR(a), on[idx]));

            String initial = NAMES[i].length() > 0 ? NAMES[i].substring(0, 1) : "星";
            row.addView(Avatar.makeFor(a, t, 34, initial,
                    t.primary, Store.convForKind(a, WHOS[i])),
                    new LinearLayout.LayoutParams(Ui.dp(a, 34), Ui.dp(a, 34)));

            TextView label = Ui.text(a, NAMES[i], 14, t.text, false);
            label.setPadding(Ui.dp(a, 10), 0, 0, 0);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            final TextView check = new TextView(a);
            check.setGravity(Gravity.CENTER);
            check.setTextSize(14);
            check.setIncludeFontPadding(false);
            chipViews[i] = check;
            styleChip(check, t, on[idx]);
            row.addView(check, new LinearLayout.LayoutParams(
                    Ui.dp(a, 24), Ui.dp(a, 24)));

            final View rowView = row;
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    on[idx] = !on[idx];
                    styleChip(check, t, on[idx]);
                    rowView.setBackground(Glass.liquid(a, t, Ui.dockR(a), on[idx]));
                }
            });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.bottomMargin = Ui.dp(a, 8);
            chips.addView(row, cp);
        }

        final byte[][] avatarBytes = new byte[1][];
        View.OnClickListener pickAvatar = new View.OnClickListener() {
            @Override public void onClick(View v) {
                GalleryDialog.offer(a, t, new GalleryDialog.Pick() {
                    @Override public void onPick(final Uri uri) {
                        // Reading and decoding a full-size photo on the UI
                        // thread stalls the dialog on large camera images.
                        new Thread(new Runnable() {
                            @Override public void run() {
                                final byte[] bytes = read(a, uri);
                                if (bytes == null) return;
                                BitmapFactory.Options o = new BitmapFactory.Options();
                                o.inJustDecodeBounds = true;
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
                                int side = Math.max(o.outWidth, o.outHeight);
                                int sample = 1;
                                while (side / sample > 256) sample *= 2;
                                BitmapFactory.Options d = new BitmapFactory.Options();
                                d.inSampleSize = sample;
                                final Bitmap bm = BitmapFactory.decodeByteArray(
                                        bytes, 0, bytes.length, d);
                                avatarBytes[0] = bytes;
                                a.runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        if (bm != null) {
                                            Bitmap circle = Avatar.circular(bm, avatarPx);
                                            if (circle != null) {
                                                avatar.setImageBitmap(circle);
                                                defaultAvatar.setVisibility(View.GONE);
                                                avatar.setVisibility(View.VISIBLE);
                                            }
                                        }
                                    }
                                });
                            }
                        }).start();
                    }
                }, null);
            }
        };
        avatarBox.setOnClickListener(pickAvatar);
        avatarHint.setOnClickListener(pickAvatar);

        final TextView create = Ui.pill(a, "创建", t.primary,
                t.isDark ? 0xFF1A1426 : 0xFFFFFFFF, 14, 11);
        create.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(a, 12);
        form.addView(create, bp);
        create.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int picked = 0;
                final JSONArray members = new JSONArray();
                for (int i = 0; i < WHOS.length; i++) {
                    if (on[i]) { picked++; members.put(WHOS[i]); }
                }
                if (picked < 2) {
                    Toast.makeText(a, "至少选两位成员", Toast.LENGTH_SHORT).show();
                    return;
                }
                final String title = name.getText().toString().trim();
                if (title.length() == 0) {
                    Toast.makeText(a, "给群聊起个名字", Toast.LENGTH_SHORT).show();
                    return;
                }
                create.setEnabled(false);
                JSONObject body = new JSONObject();
                try {
                    body.put("name", title);
                    body.put("members", members);
                } catch (Exception ignored) {}
                ChatClient.postJson(Store.url(a), Store.key(a),
                        "/group/create", body, new ChatClient.JsonCallback() {
                    @Override public void onDone(final JSONObject data) {
                        final JSONObject group = data.optJSONObject("data");
                        if (group == null) {
                            a.runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    create.setEnabled(true);
                                    Toast.makeText(a, "创建失败，请重试",
                                            Toast.LENGTH_SHORT).show();
                                }
                            });
                            return;
                        }
                        Store.putGroup(a, group);
                        saveAvatarLocal(a, group.optString("id"), avatarBytes[0]);
                        if (avatarBytes[0] != null) {
                            ChatClient.uploadBytes(Store.url(a), Store.key(a),
                                    "/group/avatar?gid=" + group.optString("id"),
                                    avatarBytes[0], "group.jpg", "image/jpeg",
                                    new ChatClient.UploadCallback() {
                                        @Override public void onDone(String name) {
                                            fireDone(group);
                                        }
                                        @Override public void onError(String m) {
                                            fireDone(group);
                                        }
                                    });
                        } else {
                            fireDone(group);
                        }
                    }
                    @Override public void onError(final String m) {
                        a.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                create.setEnabled(true);
                                Toast.makeText(a, "创建失败：" + m,
                                        Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                });
                fireDoneCallback = done;
                fireDialog = d;
                fireActivity = a;
            }
        });

        // The sheet was built but never shown, so "创建群聊" appeared dead.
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

    private static Done fireDoneCallback;
    private static Dialog fireDialog;
    private static Activity fireActivity;

    private static void fireDone(final JSONObject group) {
        final Activity act = fireActivity;
        if (act != null) act.runOnUiThread(new Runnable() {
            @Override public void run() {
                GalleryDialog.slideOut(fireDialog);
                if (fireDoneCallback != null) fireDoneCallback.onCreated(group);
            }
        });
    }

    private static void saveAvatarLocal(Context c, String gid, byte[] bytes) {
        if (bytes == null || gid == null) return;
        try {
            File f = new File(c.getFilesDir(), "group_avatar_" + gid + ".jpg");
            FileOutputStream out = new FileOutputStream(f);
            out.write(bytes);
            out.close();
        } catch (Exception ignored) {}
    }

    /** Right-hand selection box for a group member row. */
    private static void styleChip(TextView box, Theme t, boolean on) {
        Context c = box.getContext();
        box.setText(on ? "✓" : "");
        box.setTextColor(Color.WHITE);
        box.setBackground(Ui.round(on ? t.primary : Color.TRANSPARENT,
                Ui.dp(c, 6)));
        box.setPadding(Ui.dp(c, 4), 0, Ui.dp(c, 4), 0);
    }

    private static byte[] read(Context c, Uri uri) {
        try {
            InputStream in = c.getContentResolver().openInputStream(uri);
            if (in == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }
}
