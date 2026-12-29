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
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** The group's own profile sheet: photo, name, roster, creation time, edits. */
public final class GroupInfoDialog {

    public interface Saved { void onSaved(JSONObject group); }

    private GroupInfoDialog() {}

    public static void show(final Activity a, final Theme t, final String gid,
                            final Saved saved) {
        final Dialog d = new Dialog(a,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        JSONObject g = Store.group(a, gid);
        if (g == null) g = new JSONObject();
        final String gidFinal = gid;
        final JSONArray cards = PersonaCard.all(a);
        final String[] WHOS = new String[cards.length()];
        final String[] NAMES = new String[cards.length()];
        for (int i = 0; i < cards.length(); i++) {
            JSONObject o = cards.optJSONObject(i);
            WHOS[i] = o == null ? "" : o.optString("who", "");
            NAMES[i] = o == null ? "" : o.optString("name", "");
        }
        String name = g.optString("name", "群聊");
        long created = g.optLong("created", 0) * 1000L;

        LinearLayout shell = new LinearLayout(a);
        shell.setOrientation(LinearLayout.VERTICAL);
        int edge = Ui.dp(a, 8);
        shell.setPadding(edge, Ui.statusBarHeight(a) + edge, edge, edge);
        d.setContentView(shell, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Glass.card(a, t, t.solidPage, Ui.dockR(a)));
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
        bar.addView(Ui.text(a, "群聊资料", 17, t.text, true),
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = Ui.pill(a, "关闭", t.inputBg, t.subText, 12, 7, 14);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { GalleryDialog.slideOut(d); }
        });
        bar.addView(close);

        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Ui.dp(a, 16), Ui.dp(a, 6), Ui.dp(a, 16),
                Ui.dp(a, 20) + Ui.navInset(a));
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final FrameLayout avatarBox = new FrameLayout(a);
        avatarBox.setBackground(Glass.liquid(a, t, Ui.dp(a, 16)));
        final ImageView avatar = new ImageView(a);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap photo = Avatar.circular(
                Store.groupAvatarPath(a, gidFinal), Ui.dp(a, 72));
        if (photo == null) photo = glyph(a, "群", t.primary, Ui.dp(a, 72));
        avatar.setImageBitmap(photo);
        avatarBox.addView(avatar, new FrameLayout.LayoutParams(
                Ui.dp(a, 72), Ui.dp(a, 72), Gravity.CENTER));
        body.addView(avatarBox, new LinearLayout.LayoutParams(
                Ui.dp(a, 88), Ui.dp(a, 88)));

        final EditText nameField = new EditText(a);
        nameField.setHint("群聊名称");
        nameField.setHintTextColor(t.subText);
        nameField.setTextColor(t.text);
        nameField.setTextSize(16);
        nameField.setSingleLine(true);
        nameField.setBackground(null);
        nameField.setPadding(Ui.dp(a, 12), Ui.dp(a, 8), Ui.dp(a, 12), Ui.dp(a, 8));
        nameField.setText(name);
        nameField.setEnabled(false);
        LinearLayout plate = new LinearLayout(a);
        plate.setBackground(Glass.liquid(a, t, Ui.dp(a, 12)));
        plate.addView(nameField, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(plate, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        nameField.post(new Runnable() {
            @Override public void run() { nameField.setSelection(nameField.length()); }
        });

        String createdText = created > 0
                ? "建立于 " + new SimpleDateFormat("yyyy年M月d日 HH:mm",
                        Locale.getDefault()).format(new Date(created))
                : "建立时间未知";
        TextView when = Ui.text(a, createdText, 11, t.subText, false);
        when.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.topMargin = Ui.dp(a, 6);
        when.setLayoutParams(wlp);
        body.addView(when);

        final JSONArray initial = g.optJSONArray("members");
        final boolean[] on = new boolean[WHOS.length];
        for (int i = 0; i < WHOS.length; i++) {
            for (int j = 0; initial != null && j < initial.length(); j++) {
                if (WHOS[i].equals(initial.optString(j))) on[i] = true;
            }
        }
        int count = 1;
        for (boolean b : on) if (b) count++;
        final TextView rosterTitle = Ui.text(a,
                "群成员（" + count + "）", 13, t.text, true);
        rosterTitle.setPadding(0, Ui.dp(a, 18), 0, Ui.dp(a, 8));
        body.addView(rosterTitle);

        LinearLayout roster = new LinearLayout(a);
        roster.setOrientation(LinearLayout.VERTICAL);
        body.addView(roster, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout me = new LinearLayout(a);
        me.setOrientation(LinearLayout.HORIZONTAL);
        me.setGravity(Gravity.CENTER_VERTICAL);
        me.setPadding(Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 8));
        me.setBackground(Glass.liquid(a, t, Ui.dp(a, 14)));
        View myAvatar = Avatar.makeUser(a, t, 34);
        me.addView(myAvatar, new LinearLayout.LayoutParams(
                Ui.dp(a, 34), Ui.dp(a, 34)));
        TextView myLabel = Ui.text(a, " 我 · " + Store.userNickname(a),
                14, t.text, false);
        me.addView(myLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams meLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        meLp.bottomMargin = Ui.dp(a, 8);
        me.setLayoutParams(meLp);
        roster.addView(me);

        final TextView[] chips = new TextView[WHOS.length];
        for (int i = 0; i < WHOS.length; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(a, 8), Ui.dp(a, 6), Ui.dp(a, 8), Ui.dp(a, 6));
            row.setBackground(Glass.liquid(a, t, Ui.dp(a, 14)));
            row.addView(Avatar.makeFor(a, t, 34, NAMES[i].substring(0, 1),
                    t.primary, Store.convForKind(a, WHOS[i])),
                    new LinearLayout.LayoutParams(Ui.dp(a, 34), Ui.dp(a, 34)));
            TextView label = Ui.text(a, " " + NAMES[i], 14, t.text, false);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView state = Ui.pill(a, on[i] ? "在群里" : "未加入",
                    t.inputBg, on[i] ? t.primary : t.subText, 11, 6);
            chips[i] = state;
            row.addView(state);
            row.setTag(Boolean.FALSE);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (!Boolean.TRUE.equals(v.getTag())) return;
                    on[idx] = !on[idx];
                    chips[idx].setText(on[idx] ? "在群里" : "未加入");
                    chips[idx].setTextColor(on[idx] ? t.primary : t.subText);
                    int n = 1;
                    for (boolean b : on) if (b) n++;
                    rosterTitle.setText("群成员（" + n + "）");
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Ui.dp(a, 8);
            row.setLayoutParams(lp);
            roster.addView(row);
        }

        final TextView action = Ui.pill(a, "编辑资料", t.primary,
                t.isDark ? 0xFF1A1426 : 0xFFFFFFFF, 14, 10);
        action.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        ap.topMargin = Ui.dp(a, 10);
        action.setLayoutParams(ap);
        body.addView(action);

        // 群聊资料最下方：解散群聊，红字。
        final TextView dissolve = Ui.text(a, "解散群聊", 14, Dialogs.DANGER, true);
        dissolve.setGravity(Gravity.CENTER);
        dissolve.setPadding(Ui.dp(a, 12), Ui.dp(a, 12),
                Ui.dp(a, 12), Ui.dp(a, 12));
        dissolve.setBackground(Ui.round(
                Ui.withAlpha(Dialogs.DANGER, 0x18), Ui.dockR(a)));
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        dl.topMargin = Ui.dp(a, 16);
        dissolve.setLayoutParams(dl);
        Ui.press(dissolve);
        body.addView(dissolve);
        dissolve.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Dialogs.confirm(a, t, "解散群聊",
                        "「" + name + "」和它的聊天记录会一起清掉，确定吗？",
                        "解散", new Runnable() {
                    @Override public void run() {
                        dissolve.setEnabled(false);
                        JSONObject req = new JSONObject();
                        try { req.put("gid", gidFinal); } catch (Exception ignored) {}
                        ChatClient.postJson(Store.url(a), Store.key(a),
                                "/group/delete", req,
                                new ChatClient.JsonCallback() {
                            @Override public void onDone(JSONObject data) {
                                finishDissolve();
                            }
                            @Override public void onError(String m) {
                                finishDissolve();
                            }
                        });
                    }
                    private void finishDissolve() {
                        a.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                Store.dropGroup(a, gidFinal);
                                GalleryDialog.slideOut(d);
                                if (saved != null) saved.onSaved(null);
                            }
                        });
                    }
                });
            }
        });

        final byte[][] avatarBytes = new byte[1][];
        final boolean[] editMode = { false };
        avatarBox.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!editMode[0]) return;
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
                                        if (bm != null) avatar.setImageBitmap(bm);
                                    }
                                });
                            }
                        }).start();
                    }
                }, null);
            }
        });

        action.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!editMode[0]) {
                    editMode[0] = true;
                    nameField.setEnabled(true);
                    nameField.requestFocus();
                    action.setText("保存");
                    for (int i = 0; i < roster.getChildCount(); i++) {
                        roster.getChildAt(i).setTag(Boolean.TRUE);
                    }
                    Toast.makeText(a, "可改群名、头像和成员，保存后生效",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                final String title = nameField.getText().toString().trim();
                if (title.length() == 0) {
                    Toast.makeText(a, "给群聊起个名字", Toast.LENGTH_SHORT).show();
                    return;
                }
                final JSONArray members = new JSONArray();
                for (int i = 0; i < WHOS.length; i++) {
                    if (on[i]) members.put(WHOS[i]);
                }
                if (members.length() == 0) {
                    Toast.makeText(a, "至少留一位角色", Toast.LENGTH_SHORT).show();
                    return;
                }
                action.setEnabled(false);
                final Runnable fireSaved = new Runnable() {
                    @Override public void run() {
                        a.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                GalleryDialog.slideOut(d);
                                if (saved != null) {
                                    saved.onSaved(Store.group(a, gidFinal));
                                }
                            }
                        });
                    }
                };
                JSONObject body = new JSONObject();
                try {
                    body.put("gid", gidFinal);
                    body.put("name", title);
                    body.put("members", members);
                } catch (Exception ignored) {}
                ChatClient.postJson(Store.url(a), Store.key(a),
                        "/group/edit", body, new ChatClient.JsonCallback() {
                    @Override public void onDone(final JSONObject data) {
                        // ChatClient already stripped the {"status","data"}
                        // envelope: `data` IS the updated group object. Looking
                        // for a second "data" layer reported a false failure
                        // on every save, including the avatar edit.
                        JSONObject updated = data.optString("id").length() > 0
                                ? data : data.optJSONObject("data");
                        if (updated == null) {
                            a.runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    action.setEnabled(true);
                                    Toast.makeText(a, "保存失败，请重试",
                                            Toast.LENGTH_SHORT).show();
                                }
                            });
                            return;
                        }
                        Store.putGroup(a, updated);
                        if (avatarBytes[0] != null) {
                            Store.saveGroupAvatar(a, gidFinal, avatarBytes[0]);
                            ChatClient.uploadBytes(Store.url(a), Store.key(a),
                                    "/group/avatar?gid=" + gidFinal,
                                    avatarBytes[0], "group.jpg", "image/jpeg",
                                    new ChatClient.UploadCallback() {
                                        @Override public void onDone(String n) {
                                            fireSaved.run();
                                        }
                                        @Override public void onError(String m) {
                                            fireSaved.run();
                                        }
                                    });
                        } else {
                            fireSaved.run();
                        }
                    }
                    @Override public void onError(final String m) {
                        a.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                action.setEnabled(true);
                                Toast.makeText(a, "保存失败：" + m,
                                        Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                });
            }
        });

        // The dialog was fully built but never shown, so the ☰ looked dead.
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

    /** A round themed placeholder that can live inside an ImageView. */
    private static Bitmap glyph(Context c, String text, int fill, int px) {
        Bitmap bm = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(bm);
        android.graphics.Paint paint = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(android.graphics.Paint.Style.FILL);
        paint.setColor(fill);
        canvas.drawCircle(px / 2f, px / 2f, px / 2f, paint);
        paint.setColor(Color.WHITE);
        paint.setTextAlign(android.graphics.Paint.Align.CENTER);
        paint.setTextSize(px * 0.42f);
        android.graphics.Paint.FontMetrics fm = paint.getFontMetrics();
        canvas.drawText(text, px / 2f,
                px / 2f - (fm.ascent + fm.descent) / 2f, paint);
        return bm;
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
