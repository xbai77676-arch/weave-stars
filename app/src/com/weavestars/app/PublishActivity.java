package com.weavestars.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 发布说说：文字 + 最多 3 张图片，落到空间动态同一张表。
 *
 * 商用版独立页面：顶栏跟随主题反色，不写死任何角色身份；发布的 owner
 * 标记让织星本地也把它归到机主名下，与动态页的编辑/隐藏/删除菜单一致。
 * 由动态页「分享新鲜事」入口打开，发布成功后回传 RESULT_OK 刷新列表。
 */
public class PublishActivity extends Activity {

    private static final int REQ_CROP = 3002;
    private static final int MAX_IMAGES = 3;

    private Theme t;
    private EditText input;
    private LinearLayout gallery;
    private TextView sendBtn;
    private TextView hintView;
    private final List<byte[]> photos = new ArrayList<byte[]>();
    /** Photos waiting their turn on the crop screen. */
    private final List<Uri> cropQueue = new ArrayList<Uri>();
    private boolean posting;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        t = Theme.get(this);
        int statusInset = Ui.immersive(this);
        getWindow().setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(t.solidPage);
        root.addView(buildBar(statusInset));
        root.addView(Ui.divider(this, t.border, 1));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(14), dp(16), dp(20) + Ui.navInset(this));
        body.addView(buildCard());
        scroll.addView(body, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        input.requestFocus();
    }

    // ------------------------------------------------------------------- ui
    private View buildBar(int statusInset) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(Glass.headerSolid(t));
        bar.setPadding(dp(8), dp(10) + statusInset, dp(14), dp(10));
        bar.setElevation(dp(3));
        int ink = t.isDark ? 0xFFEDEAF9 : 0xFF2A2440;
        int subInk = t.isDark ? 0xFFD6DFF0 : 0xFF33304F;

        TextView back = Ui.text(this, "‹", 28, ink, false);
        back.setGravity(Gravity.CENTER);
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(38)));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        bar.addView(back);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(4), 0, 0, 0);
        titles.addView(Ui.text(this, "发布说说", 17, ink, true));
        titles.addView(Ui.text(this, "分享这一刻", 10, subInk, false));
        bar.addView(titles, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        sendBtn = Ui.text(this, "发布", 13, ink, true);
        sendBtn.setGravity(Gravity.CENTER);
        sendBtn.setBackground(Ui.round(
                Ui.withAlpha(t.primary, t.isDark ? 0x3C : 0x20), dp(16)));
        sendBtn.setPadding(dp(16), dp(8), dp(16), dp(8));
        Ui.press(sendBtn);
        sendBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { publish(); }
        });
        bar.addView(sendBtn);
        return bar;
    }

    private View buildCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Glass.momentCard(this, t, dp(14)));
        card.setPadding(dp(14), dp(14), dp(14), dp(14));

        input = new EditText(this);
        input.setHint("这一刻想说的…");
        input.setHintTextColor(t.subText);
        input.setTextColor(t.text);
        input.setTextSize(15);
        input.setBackground(null);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinLines(5);
        input.setMaxLines(12);
        input.setLineSpacing(dp(4), 1f);
        card.addView(input);

        gallery = new LinearLayout(this);
        gallery.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        glp.topMargin = dp(12);
        gallery.setLayoutParams(glp);
        card.addView(gallery);

        hintView = Ui.text(this, "最多可以带 " + MAX_IMAGES + " 张图片",
                11, t.subText, false);
        hintView.setPadding(dp(2), dp(10), 0, 0);
        card.addView(hintView);
        renderGallery();
        return card;
    }

    /** Rebuild the thumbnail strip: photos first, then the add tile. */
    private void renderGallery() {
        if (gallery == null) return;
        gallery.removeAllViews();
        int total = photos.size() + (photos.size() < MAX_IMAGES ? 1 : 0);
        if (total == 0) {
            hintView.setText("最多可以带 " + MAX_IMAGES + " 张图片");
            return;
        }
        LinearLayout row = null;
        for (int i = 0; i < total; i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, 0, 0, dp(8));
                gallery.addView(row);
            }
            if (i < photos.size()) row.addView(thumb(photos.get(i), i));
            else row.addView(addTile());
        }
        hintView.setText(photos.size() + " / " + MAX_IMAGES + " 张");
    }

    private View thumb(byte[] data, final int index) {
        FrameLayout box = new FrameLayout(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, dp(88), 1f);
        lp.rightMargin = dp(8);
        box.setLayoutParams(lp);

        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (bmp != null) iv.setImageBitmap(bmp);
        iv.setBackground(Ui.round(t.inputBg, dp(8)));
        box.addView(iv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        TextView del = Ui.text(this, "×", 12, 0xFFFFFFFF, false);
        del.setGravity(Gravity.CENTER);
        del.setBackground(Ui.round(0x99000000, dp(9)));
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                dp(18), dp(18), Gravity.TOP | Gravity.END);
        dlp.topMargin = dp(4);
        dlp.rightMargin = dp(4);
        del.setLayoutParams(dlp);
        del.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (index < photos.size()) photos.remove(index);
                renderGallery();
            }
        });
        box.addView(del);
        return box;
    }

    private View addTile() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackground(Ui.outlineChip(t.inputBg, t.border, dp(8)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, dp(88), 1f);
        lp.rightMargin = dp(8);
        box.setLayoutParams(lp);
        TextView glyph = Ui.text(this, "＋", 22, t.primary, false);
        glyph.setGravity(Gravity.CENTER);
        box.addView(glyph);
        TextView label = Ui.text(this, "图片", 10, t.subText, false);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, dp(4), 0, 0);
        box.addView(label);
        Ui.press(box);
        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pick(); }
        });
        return box;
    }

    // --------------------------------------------------------------- picking
    private void pick() {
        int room = MAX_IMAGES - photos.size();
        if (room <= 0) {
            toast("最多 " + MAX_IMAGES + " 张");
            return;
        }
        GalleryDialog.offerMulti(this, t, room, new GalleryDialog.MultiPick() {
            @Override public void onPick(List<Uri> uris) {
                cropQueue.clear();
                cropQueue.addAll(uris);
                startNextCrop();
            }
        }, null);
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms,
                                                     int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        GalleryDialog.onPermissionResult(this, req, results);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CROP) {
            if (res == RESULT_OK && ImageCropActivity.lastBytes != null) {
                photos.add(shrink(ImageCropActivity.lastBytes));
            }
            ImageCropActivity.lastBytes = null;
            startNextCrop();
        }
    }

    /** Walk the picked photos through the crop screen, one at a time. */
    private void startNextCrop() {
        if (cropQueue.isEmpty()) {
            renderGallery();
            return;
        }
        Uri uri = cropQueue.remove(0);
        try {
            Intent i = new Intent(this, ImageCropActivity.class);
            i.putExtra(ImageCropActivity.EXTRA_URI, uri);
            i.putExtra(ImageCropActivity.EXTRA_SHAPE, "rect");
            i.putExtra(ImageCropActivity.EXTRA_ASPECT, 0f);
            i.putExtra(ImageCropActivity.EXTRA_OUT, 1080);
            startActivityForResult(i, REQ_CROP);
        } catch (Exception e) {
            startNextCrop();
        }
    }

    /** Re-encode a cropped photo for the wire: at most 1080px long side. */
    private byte[] shrink(byte[] jpeg) {
        if (jpeg == null) return new byte[0];
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
            int side = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (side > 0 && side / sample > 2200) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeByteArray(
                    jpeg, 0, jpeg.length, opts);
            if (bmp == null) return jpeg;
            int longSide = Math.max(bmp.getWidth(), bmp.getHeight());
            if (longSide > 1080) {
                float k = 1080f / longSide;
                Bitmap small = Bitmap.createScaledBitmap(bmp,
                        Math.max(1, Math.round(bmp.getWidth() * k)),
                        Math.max(1, Math.round(bmp.getHeight() * k)), true);
                if (small != bmp) bmp.recycle();
                bmp = small;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 78, bos);
            bmp.recycle();
            return bos.toByteArray();
        } catch (Exception e) {
            return jpeg;
        }
    }

    // ------------------------------------------------------------- publishing
    private void publish() {
        if (posting) return;
        final String text = input.getText().toString().trim();
        if (text.length() == 0 && photos.isEmpty()) {
            toast("写点什么，或者加张图");
            return;
        }
        // 织星本地（纯本机）：发布直接落在本机，不需要网关 url/key。
        posting = true;
        sendBtn.setEnabled(false);
        sendBtn.setAlpha(0.6f);
        sendBtn.setText("发布中…");
        hintView.setText(photos.isEmpty()
                ? "正在发布…" : "正在上传 " + photos.size() + " 张图…");

        JSONObject payload = new JSONObject();
        try {
            payload.put("text", text);
            // 织星本地 LocalData.momentPublish 读 content；网关读 text。
            payload.put("content", text);
            payload.put("name", Store.userNickname(this));
            payload.put("owner", true);
            payload.put("mine", true);
            JSONArray arr = new JSONArray();
            for (byte[] p : photos) {
                arr.put(Base64.encodeToString(p, Base64.NO_WRAP));
            }
            payload.put("images", arr);
        } catch (Exception ignored) {
        }

        ChatClient.postJson(Store.url(this), Store.key(this), "/moments",
                payload, new ChatClient.JsonCallback() {
            @Override public void onDone(JSONObject data) {
                final String tid = data == null ? "" : data.optString("id", "");
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        // 记住服务端 id：动态页靠它显示 ⋮ 编辑/隐藏/删除。
                        if (tid.length() > 0) {
                            Set<String> mine = new HashSet<String>(
                                    Store.p(PublishActivity.this).getStringSet(
                                            "my_moments",
                                            new HashSet<String>()));
                            mine.add(tid);
                            Store.p(PublishActivity.this).edit()
                                    .putStringSet("my_moments", mine).apply();
                        }
                        setResult(RESULT_OK);
                        toast("发布好了");
                        finish();
                    }
                });
            }
            @Override public void onError(final String m) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        posting = false;
                        sendBtn.setEnabled(true);
                        sendBtn.setAlpha(1f);
                        sendBtn.setText("发布");
                        String detail = m == null ? "再试一次" : m;
                        if (detail.length() > 100)
                            detail = detail.substring(0, 100);
                        toast("没发出去 · " + detail);
                        hintView.setText("没发出去 · " + detail
                                + " · 再点一次发布重试");
                    }
                });
            }
        });
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) { return Ui.dp(this, v); }
}
