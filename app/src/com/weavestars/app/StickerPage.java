package com.weavestars.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Locale;

/**
 * Level-3 sticker manager opened from the 表情包插件 card.
 * Import PNG/JPG/WEBP/BMP/GIF images or ZIP packs, tag/categorise, search,
 * preview (animated GIFs play) and delete. All files stay on the phone.
 */
public final class StickerPage {
    public final View view;
    private final Context c;
    private final Theme t;
    private final Runnable onBack;
    private TextView countView;
    private TextView status;
    private EditText search;
    private LinearLayout catRow, grid;
    private String cat = "全部";

    public StickerPage(Context c, Theme t, Runnable onBack) {
        this.c = c; this.t = t; this.onBack = onBack;
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        // Level-3 sticker manager overlays the plugin page: give it the same
        // solid glass backdrop used by other level-3 pages so nothing shows through.
        scroll.setBackground(Glass.glassBackdrop(c, t));
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 28));

        TextView back = Ui.pill(c, "返回", Ui.withAlpha(t.subText, 0x18), t.text, 12, 7);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (onBack != null) onBack.run(); }
        });
        root.addView(back);

        root.addView(Ui.text(c, "表情包管理", 18, t.text, true), lp(Ui.dp(c, 12), 0));
        countView = Ui.text(c, "", 11, t.subText, false);
        root.addView(countView, lp(Ui.dp(c, 4), 0));
        root.addView(Ui.text(c, "支持 PNG / JPG / WEBP / BMP / GIF，单张 ≤8MB，"
                + "多选图片或整包 ZIP 导入；GIF 在聊天里会动。标签同时也是角色调用表情包的关键词。"
                + "「打包备份」导出到 Download，再用导入 ZIP 连同标签分类一起恢复。",
                11, t.subText, false), lp(Ui.dp(c, 6), Ui.dp(c, 10)));

        LinearLayout bar = row();
        TextView importBtn = btn("导入图片 / ZIP", Ui.withAlpha(t.primary, 0x18), t.primary);
        importBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ((android.app.Activity) c).startActivityForResult(
                        StickerStore.pickIntent(), MainActivity.REQ_STICKER_IMPORT);
            }
        });
        bar.addView(importBtn, cellLp());
        TextView exportBtn = btn("打包备份", Ui.withAlpha(t.primary, 0x18), t.primary);
        exportBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { exportPack(); }
        });
        bar.addView(exportBtn, cellLp());
        root.addView(bar, lp(Ui.dp(c, 4), Ui.dp(c, 4)));

        status = Ui.text(c, "", 11, t.subText, false);
        root.addView(status, lp(Ui.dp(c, 2), Ui.dp(c, 8)));

        search = new EditText(c);
        search.setHint("搜索标签 / 分类 / 文件名");
        search.setTextSize(13);
        search.setTextColor(t.text);
        search.setHintTextColor(t.subText);
        search.setSingleLine(true);
        search.setPadding(Ui.dp(c, 12), Ui.dp(c, 9), Ui.dp(c, 12), Ui.dp(c, 9));
        search.setBackground(Glass.liquid(c, t, Ui.dp(c, 12)));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) { refresh(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        root.addView(search, lp(Ui.dp(c, 4), Ui.dp(c, 8)));

        catRow = row();
        root.addView(catRow, lp(0, Ui.dp(c, 8)));

        grid = new LinearLayout(c);
        grid.setOrientation(LinearLayout.VERTICAL);
        root.addView(grid, lp(0, Ui.dp(c, 16)));

        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        view = scroll;
        refresh();
    }

    /** Rebuild the grid after an import or an edit. Always called on the UI thread. */
    public void refresh() {
        JSONArray all = StickerStore.all(c);
        countView.setText("已导入 " + all.length() + " 张 · 纯本地保存");
        String[] cats = StickerStore.categories(c);
        catRow.removeAllViews();
        if (!"全部".equals(cat)) {
            boolean exists = false;
            for (int i = 0; i < cats.length; i++) if (cats[i].equals(cat)) exists = true;
            if (!exists) cat = "全部";
        }
        addCatChip("全部");
        for (int i = 0; i < cats.length; i++) addCatChip(cats[i]);

        grid.removeAllViews();
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        LinearLayout line = null;
        int col = 0;
        for (int i = 0; i < all.length(); i++) {
            final JSONObject o = all.optJSONObject(i);
            if (o == null) continue;
            String ccat = o.optString("cat", "默认");
            if (!"全部".equals(cat) && !cat.equals(ccat)) continue;
            String hay = (o.optString("tag", "") + " " + ccat + " "
                    + o.optString("name", "")).toLowerCase(Locale.ROOT);
            if (q.length() > 0 && !hay.contains(q)) continue;
            if (col % 4 == 0) {
                line = new LinearLayout(c);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setGravity(Gravity.CENTER_VERTICAL);
                grid.addView(line, lp(0, Ui.dp(c, 8)));
            }
            line.addView(cell(o), cellLp());
            col++;
        }
        if (col == 0) {
            grid.addView(Ui.text(c, all.length() == 0
                    ? "还没有表情包，点上面「导入图片 / ZIP」开始"
                    : "没有符合条件的表情包", 12, t.subText, false),
                    lp(Ui.dp(c, 20), 0));
        }
    }

    /** Export every sticker (plus tags/categories) as a ZIP in Download. */
    private void exportPack() {
        status.setText("正在打包备份…");
        new Thread(new Runnable() {
            @Override public void run() {
                String text;
                try {
                    String path = StickerStore.exportPack(c);
                    text = "备份已导出：" + path + "（可用「导入图片 / ZIP」恢复）";
                } catch (Exception e) {
                    text = "导出失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage());
                }
                final String msg = text;
                ((android.app.Activity) c).runOnUiThread(new Runnable() {
                    @Override public void run() { status.setText(msg); }
                });
            }
        }).start();
    }

    private void addCatChip(final String name) {
        TextView chip = Ui.pill(c, name,
                name.equals(cat) ? Ui.withAlpha(t.primary, 0x2C) : Ui.withAlpha(t.subText, 0x14),
                name.equals(cat) ? t.primary : t.subText, 11, 5);
        LinearLayout.LayoutParams p = rowLp();
        p.rightMargin = Ui.dp(c, 6);
        chip.setLayoutParams(p);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cat = name; refresh(); }
        });
        catRow.addView(chip);
    }

    private View cell(final JSONObject o) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackground(Glass.liquid(c, t, Ui.dp(c, 12)));
        box.setPadding(Ui.dp(c, 4), Ui.dp(c, 6), Ui.dp(c, 4), Ui.dp(c, 6));

        ImageView iv = new ImageView(c);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        byte[] data = StickerStore.read(c, o);
        if (data != null) {
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = 2;
            Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, opt);
            if (bmp != null) iv.setImageBitmap(bmp);
        }
        iv.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(c, 56), Ui.dp(c, 56)));
        box.addView(iv);

        String tag = o.optString("tag", "");
        if (tag.length() > 6) tag = tag.substring(0, 6) + "…";
        TextView label = Ui.text(c, tag.length() > 0 ? tag : "未命名", 10, t.subText, false);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);
        label.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(c, 64), LinearLayout.LayoutParams.WRAP_CONTENT));
        box.addView(label, lp(Ui.dp(c, 4), 0));
        if (StickerStore.isGif(o.optString("file", ""))) {
            TextView gif = Ui.text(c, "GIF", 9, t.primary, true);
            gif.setGravity(Gravity.CENTER);
            box.addView(gif, lp(Ui.dp(c, 2), 0));
        }
        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showItem(o); }
        });
        Ui.press(box);
        return box;
    }

    /** Preview (animated GIFs play) plus tag/category editing and deletion. */
    private void showItem(final JSONObject o) {
        final String id = o.optString("id", "");
        final android.app.Activity a = (android.app.Activity) c;
        Dialogs.pickList(a, t, o.optString("tag", "表情包"),
                new String[]{"预览", "编辑标签", "编辑分类", "删除"},
                -1, new Dialogs.PickIndex() {
            @Override public void onPick(int which) {
                if (which == 0) {
                    preview(o);
                } else if (which == 1) {
                    Dialogs.prompt(a, t, "编辑标签", o.optString("tag", ""),
                            "角色会按这个关键词找表情包", new Dialogs.Text() {
                        @Override public void onText(String val) {
                            StickerStore.update(c, id, val, o.optString("cat", ""));
                            refresh();
                        }
                    });
                } else if (which == 2) {
                    Dialogs.prompt(a, t, "编辑分类", o.optString("cat", "默认"),
                            "如：可爱 / 委屈 / 开心", new Dialogs.Text() {
                        @Override public void onText(String val) {
                            StickerStore.update(c, id, o.optString("tag", ""), val);
                            refresh();
                        }
                    });
                } else if (which == 3) {
                    Dialogs.confirm(a, t, "删除表情包", "确定删除「"
                            + o.optString("tag", "") + "」吗？", "删除", new Runnable() {
                        @Override public void run() {
                            StickerStore.remove(c, id);
                            refresh();
                        }
                    });
                }
            }
        });
    }

    private void preview(JSONObject o) {
        final android.app.Dialog d = new android.app.Dialog(c);
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setBackground(Glass.menuGlass(c, t, Ui.dp(c, 18)));
        card.setPadding(Ui.dp(c, 16), Ui.dp(c, 14), Ui.dp(c, 16), Ui.dp(c, 14));

        ImageView iv = new ImageView(c);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        byte[] data = StickerStore.read(c, o);
        if (data != null) {
            if (!StickerGif.show(iv, data)) {
                BitmapFactory.Options opt = new BitmapFactory.Options();
                opt.inSampleSize = 2;
                Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, opt);
                if (bmp != null) iv.setImageBitmap(bmp);
            }
        }
        iv.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(c, 220), Ui.dp(c, 220)));
        card.addView(iv);
        card.addView(Ui.text(c, o.optString("tag", "") + " · "
                + o.optString("cat", "默认"), 12, t.text, true), lp(Ui.dp(c, 8), 0));
        TextView close = Ui.pill(c, "关闭", Ui.withAlpha(t.primary, 0x18), t.primary, 12, 7);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        card.addView(close, lp(Ui.dp(c, 10), 0));
        d.setContentView(card);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            Ui.immersiveDialog(w, c);
            Glass.blurWindow(w, c);
            w.setDimAmount(0.55f);
            android.view.WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = Ui.dp(c, 280);
            lp.height = LinearLayout.LayoutParams.WRAP_CONTENT;
            w.setAttributes(lp);
        }
        d.show();
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private TextView btn(String s, int bg, int fg) {
        TextView b = Ui.pill(c, s, bg, fg, 12, 7);
        b.setTextSize(12);
        Ui.press(b);
        return b;
    }

    private LinearLayout.LayoutParams lp(int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = top;
        p.bottomMargin = bottom;
        return p;
    }

    private LinearLayout.LayoutParams rowLp() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams cellLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        p.rightMargin = Ui.dp(c, 6);
        return p;
    }
}
