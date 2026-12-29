package com.weavestars.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One look for every popup in the app.
 *
 * The stock AlertDialog drew a light system card with Roboto buttons, which
 * clashed with the frosted surfaces everywhere else. These are built by hand:
 * a rounded glass card, a title, optional body, and a gradient action button;
 * the card scales in instead of the platform's plain fade.
 */
public final class Dialogs {

    public interface Text { void onText(String value); }
    public interface Pick { void onPick(String value); }
    public interface Tags { void onTags(String joined); }
    public interface PickIndex { void onPick(int index); }

    private static final String[] REGIONS = {
        "北京", "天津", "上海", "重庆", "河北", "山西", "辽宁", "吉林",
        "黑龙江", "江苏", "浙江", "安徽", "福建", "江西", "山东", "河南",
        "湖北", "湖南", "广东", "海南", "四川", "贵州", "云南", "陕西",
        "甘肃", "青海", "台湾", "内蒙古", "广西", "西藏", "宁夏", "新疆",
        "香港", "澳门",
    };

    private Dialogs() {}

    // ------------------------------------------------------------------ kinds

    public static void alert(Activity a, Theme t, String title, String msg) {
        confirm(a, t, title, msg, "知道了", null);
    }

    public static void confirm(Activity a, Theme t, String title, String msg,
                               String okLabel, final Runnable ok) {
        confirm(a, t, title, msg, okLabel, ok, false);
    }

    /** @param danger true paints the warning title and confirm button red. */
    public static void confirm(Activity a, Theme t, String title, String msg,
                               String okLabel, final Runnable ok,
                               boolean danger) {
        final Dialog d = new Dialog(a);
        LinearLayout card = card(a, t);
        TextView head = title(a, t, title);
        if (danger) head.setTextColor(DANGER);
        card.addView(head);
        if (msg != null && msg.length() > 0) {
            card.addView(body(a, t, msg));
        }
        card.addView(buttons(a, t, "取消",
                new Runnable() {
                    @Override public void run() { d.dismiss(); }
                },
                okLabel,
                new Runnable() {
                    @Override public void run() {
                        d.dismiss();
                        if (ok != null) ok.run();
                    }
                }, danger));
        show(a, d, card);
    }

    /** Single-line input, prefilled and selected so a rename is one tap away. */
    public static void prompt(Activity a, Theme t, String title, String value,
                              String hint, final Text cb) {
        prompt(a, t, title, value, hint, "保存", cb);
    }

    /** Same, with a verb that fits the action ("发布" instead of "保存"). */
    public static void prompt(Activity a, Theme t, String title, String value,
                              String hint, String okLabel, final Text cb) {
        final Dialog d = new Dialog(a);
        LinearLayout card = card(a, t);
        card.addView(title(a, t, title));

        final EditText input = new EditText(a);
        input.setText(value == null ? "" : value);
        input.setHint(hint == null ? "" : hint);
        input.setSingleLine(true);
        input.setTextSize(14);
        input.setTextColor(t.text);
        input.setHintTextColor(t.subText);
        input.setPadding(Ui.dp(a, 12), Ui.dp(a, 12),
                Ui.dp(a, 12), Ui.dp(a, 12));
        input.setBackground(Glass.liquid(a, t, Ui.dockR(a)));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = Ui.dp(a, 12);
        card.addView(input, ilp);

        card.addView(buttons(a, t, "取消",
                new Runnable() {
                    @Override public void run() { d.dismiss(); }
                },
                okLabel == null || okLabel.length() == 0 ? "保存" : okLabel,
                new Runnable() {
                    @Override public void run() {
                        d.dismiss();
                        cb.onText(input.getText().toString().trim());
                    }
                }));
        show(a, d, card);
        input.requestFocus();
    }

    /**
     * Multi-line version of {@link #prompt}: editing a 说说 is prose, and a
     * single-line field would fold everything into one unreadable row.
     */
    public static void promptLong(Activity a, Theme t, String title,
                                  String value, String hint, final Text cb) {
        final Dialog d = new Dialog(a);
        LinearLayout card = card(a, t);
        card.addView(title(a, t, title));

        final EditText input = new EditText(a);
        input.setText(value == null ? "" : value);
        input.setHint(hint == null ? "" : hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setSingleLine(false);
        input.setMinLines(5);
        input.setMaxLines(9);
        input.setGravity(Gravity.TOP);
        input.setHorizontallyScrolling(false);
        input.setTextSize(14);
        input.setTextColor(t.text);
        input.setHintTextColor(t.subText);
        input.setLineSpacing(Ui.dp(a, 3), 1f);
        input.setPadding(Ui.dp(a, 12), Ui.dp(a, 12),
                Ui.dp(a, 12), Ui.dp(a, 12));
        input.setBackground(Glass.liquid(a, t, Ui.dockR(a)));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = Ui.dp(a, 12);
        card.addView(input, ilp);

        card.addView(buttons(a, t, "取消",
                new Runnable() {
                    @Override public void run() { d.dismiss(); }
                }, "保存",
                new Runnable() {
                    @Override public void run() {
                        d.dismiss();
                        cb.onText(input.getText().toString().trim());
                    }
                }));
        show(a, d, card);
        input.requestFocus();
        input.setSelection(input.getText().length());
    }

    /** Single-choice list; the current value is ticked in the accent colour. */
    public static void choose(Activity a, Theme t, String title, String[] items,
                              String current, final Pick cb) {
        final Dialog d = new Dialog(a);
        LinearLayout card = card(a, t);
        card.addView(title(a, t, title));

        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, Ui.dp(a, 6), 0, 0);
        for (int i = 0; i < items.length; i++) {
            final String item = items[i];
            boolean on = item.equals(current);
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(a, 12), Ui.dp(a, 11),
                    Ui.dp(a, 12), Ui.dp(a, 11));
            row.setBackground(Ui.round(on ? Ui.withAlpha(t.primary, 0x1F)
                    : Color.TRANSPARENT, Ui.dp(a, 14)));

            TextView label = Ui.text(a, item, 14,
                    on ? t.primary : t.text, on);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            if (on) {
                TextView tick = Ui.text(a, "✓", 14, t.primary, true);
                row.addView(tick);
            }
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    d.dismiss();
                    cb.onPick(item);
                }
            });
            list.addView(row);
        }
        scroll.addView(list);
        // The card is WRAP_CONTENT, so a weighted child would measure to zero:
        // measure the list and cap the viewport instead.
        int maxH = (int) (a.getResources().getDisplayMetrics().heightPixels
                * 0.52f);
        list.measure(View.MeasureSpec.makeMeasureSpec(
                        a.getResources().getDisplayMetrics().widthPixels,
                        View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0,
                        View.MeasureSpec.UNSPECIFIED));
        int listH = Math.min(list.getMeasuredHeight(), maxH);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, listH));
        slp.topMargin = Ui.dp(a, 4);
        card.addView(scroll, slp);
        card.addView(buttons(a, t, "取消",
                new Runnable() {
                    @Override public void run() { d.dismiss(); }
                }, null, null));
        show(a, d, card);
    }

    /** One row of {@link #menu}: a glyph, a label, and an optional hint. */
    public static class Item {
        public final String label;
        public final String hint;
        public final int icon;
        public final boolean danger;

        public Item(String label, String hint, int icon, boolean danger) {
            this.label = label;
            this.hint = hint;
            this.icon = icon;
            this.danger = danger;
        }

        public static Item of(String label, String hint, int icon) {
            return new Item(label, hint, icon, false);
        }

        /** An action that cannot be undone: red, and never the first tap. */
        public static Item danger(String label, String hint, int icon) {
            return new Item(label, hint, icon, true);
        }
    }

    /** Destructive rows use the same red as the dock's unread dot. */
    public static final int DANGER = 0xFFE2534D;

    /**
     * Action menu: a tinted icon plate, the verb, one line of explanation and a
     * hairline between rows.
     *
     * {@link #choose} stays for picking a value (地区、爱好) — there a tick is the
     * right affordance. This one is for doing things: every row carries a
     * glyph, and 删除 is drawn in red so it is never hit by accident.
     */
    public static void menu(Activity a, final Theme t, String title, String sub,
                            final Item[] items, final Pick cb) {
        final Dialog d = new Dialog(a);
        LinearLayout card = card(a, t, true);
        card.addView(title(a, t, title));
        if (sub != null && sub.length() > 0) {
            TextView s = Ui.text(a, sub, 11, t.subText, false);
            s.setSingleLine(true);
            s.setEllipsize(TextUtils.TruncateAt.END);
            s.setPadding(0, Ui.dp(a, 4), 0, 0);
            card.addView(s);
        }

        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        llp.topMargin = Ui.dp(a, 8);
        card.addView(list, llp);

        for (int i = 0; i < items.length; i++) {
            final Item it = items[i];
            if (i > 0) {
                // Inset to the text column: a full-bleed rule would chop the
                // card into strips instead of grouping the rows.
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 1);
                dlp.leftMargin = Ui.dp(a, 50);
                dlp.rightMargin = Ui.dp(a, 4);
                list.addView(Ui.divider(a, Ui.withAlpha(t.border, 0x99), 1), dlp);
            }

            int tint = it.danger ? DANGER : t.primary;
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(a, 3), Ui.dp(a, 9),
                    Ui.dp(a, 6), Ui.dp(a, 9));
            row.setBackground(Ui.round(Color.TRANSPARENT, Ui.dp(a, 14)));

            FrameLayout plate = new FrameLayout(a);
            GradientDrawable plateBg = new GradientDrawable();
            plateBg.setShape(GradientDrawable.OVAL);
            plateBg.setColor(Ui.withAlpha(tint, t.isDark ? 0x30 : 0x1A));
            plate.setBackground(plateBg);
            ImageView glyph = new ImageView(a);
            int gs = Ui.dp(a, 19);
            plate.addView(glyph, new FrameLayout.LayoutParams(
                    gs, gs, Gravity.CENTER));
            glyph.setImageDrawable(Icons.of(a, it.icon, tint));
            row.addView(plate, new LinearLayout.LayoutParams(
                    Ui.dp(a, 38), Ui.dp(a, 38)));

            LinearLayout texts = new LinearLayout(a);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(Ui.dp(a, 11), 0, 0, 0);
            texts.addView(Ui.text(a, it.label, 14,
                    it.danger ? DANGER : t.text, false));
            if (it.hint != null && it.hint.length() > 0) {
                TextView h = Ui.text(a, it.hint, 11, t.subText, false);
                h.setPadding(0, Ui.dp(a, 3), 0, 0);
                texts.addView(h);
            }
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    d.dismiss();
                    cb.onPick(it.label);
                }
            });
            Ui.press(row);
            list.addView(row);
        }

        card.addView(buttons(a, t, "取消",
                new Runnable() {
                    @Override public void run() { d.dismiss(); }
                }, null, null));
        show(a, d, card);
    }

    /**
     * Multi-select chips plus one free-text line for anything not in the list.
     * Result is stored as "、" joined text, the format the profile already used.
     */
    public static void tags(Activity a, final Theme t, String title,
                           String[] presets, String current, String hint,
                           final Tags cb) {
        final Dialog d = new Dialog(a);
        final LinearLayout card = card(a, t);
        card.addView(title(a, t, title));

        final List<String> chosen = split(current);
        final Set<String> presetSet = new HashSet<String>(Arrays.asList(presets));
        final List<String> extras = new ArrayList<String>();
        for (String s : chosen) if (!presetSet.contains(s)) extras.add(s);

        final FlowLayout flow = new FlowLayout(a, Ui.dp(a, 7), Ui.dp(a, 7));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        flp.topMargin = Ui.dp(a, 12);
        card.addView(flow, flp);

        final List<TextView> chips = new ArrayList<TextView>();
        for (int i = 0; i < presets.length; i++) {
            final String tag = presets[i];
            final TextView chip = Ui.text(a, tag, 12,
                    chosen.contains(tag) ? Color.WHITE : t.text, false);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(Ui.dp(a, 12), Ui.dp(a, 7),
                    Ui.dp(a, 12), Ui.dp(a, 7));
            paintChip(a, t, chip, chosen.contains(tag));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (chosen.contains(tag)) chosen.remove(tag);
                    else chosen.add(tag);
                    paintChip(a, t, chip, chosen.contains(tag));
                }
            });
            chips.add(chip);
            flow.addView(chip);
        }

        final EditText extra = new EditText(a);
        StringBuilder sb = new StringBuilder();
        for (String s : extras) {
            if (sb.length() > 0) sb.append("、");
            sb.append(s);
        }
        extra.setText(sb.toString());
        extra.setHint(hint == null ? "还想补充点什么" : hint);
        extra.setSingleLine(true);
        extra.setTextSize(13);
        extra.setTextColor(t.text);
        extra.setHintTextColor(t.subText);
        extra.setInputType(InputType.TYPE_CLASS_TEXT);
        extra.setPadding(Ui.dp(a, 12), Ui.dp(a, 12),
                Ui.dp(a, 12), Ui.dp(a, 12));
        extra.setBackground(Glass.liquid(a, t, Ui.dockR(a)));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        elp.topMargin = Ui.dp(a, 12);
        card.addView(extra, elp);

        card.addView(buttons(a, t, "取消",
                new Runnable() {
                    @Override public void run() { d.dismiss(); }
                },
                "保存",
                new Runnable() {
                    @Override public void run() {
                        d.dismiss();
                        List<String> all = new ArrayList<String>(chosen);
                        all.addAll(split(extra.getText().toString()));
                        cb.onTags(join(all));
                    }
                }));
        show(a, d, card);
    }

    public static String[] regions() { return REGIONS.clone(); }

    /**
     * Free-form card: a title, whatever view the caller built, and one button.
     * Used by the transcript search, where the body updates as you type.
     */
    public static Dialog custom(Activity a, Theme t, String title,
                                View content, String okLabel) {
        final Dialog d = new Dialog(a);
        LinearLayout card = card(a, t);
        card.addView(title(a, t, title));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Ui.dp(a, 10);
        card.addView(content, clp);
        card.addView(buttons(a, t, null, null, okLabel,
                new Runnable() {
                    @Override public void run() { d.dismiss(); }
                }));
        show(a, d, card);
        return d;
    }

    // ----------------------------------------------------------------- internals

    private static void paintChip(Activity a, Theme t, TextView chip, boolean on) {
        chip.setTextColor(on ? Color.WHITE : t.text);
        chip.setBackground(on
                ? Ui.softGradient(new int[] { t.accent, t.primary }, Ui.dp(a, 11))
                : Glass.liquid(a, t, Ui.dockR(a)));
    }

    public static List<String> split(String v) {
        List<String> out = new ArrayList<String>();
        if (v == null) return out;
        for (String s : v.split("[,，、/\\s]+")) {
            String k = s.trim();
            if (k.length() > 0 && !out.contains(k)) out.add(k);
        }
        return out;
    }

    public static String join(List<String> tags) {
        StringBuilder sb = new StringBuilder();
        for (String s : tags) {
            if (sb.length() > 0) sb.append("、");
            sb.append(s);
        }
        return sb.toString();
    }

    private static LinearLayout card(Activity a, Theme t) {
        return card(a, t, false);
    }

    /**
     * @param sheet true for the action menus: a tinted sheet rather than
     *              printer white. A tall list of rows on pure white read as a
     *              blank page with words floating in it.
     */
    private static LinearLayout card(Activity a, Theme t, boolean sheet) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        // Same liquid glass as the sticker manager's photo preview, with a
        // little more body on action sheets so long lists stay legible.
        card.setBackground(Glass.menuGlass(a, t, Ui.dockR(a), sheet));
        card.setPadding(Ui.dp(a, 20), Ui.dp(a, 18),
                Ui.dp(a, 20), Ui.dp(a, 16));
        card.setElevation(Ui.dp(a, 18));
        return card;
    }

    /**
     * The menu's base colour: cool paper with a little of the theme in it, a
     * shade below the page so the card still reads as a sheet laid on top.
     * The night palette only needs to sit a touch above the page instead.
     */
    private static int sheetBase(Theme t) {
        if (t.isDark) return 0xFF212B38;
        return Glass.mix(0xFFEDF1F8, t.primary, 0.09f);
    }

    private static TextView title(Activity a, Theme t, String text) {
        TextView tv = Ui.text(a, text, 16, t.text, true);
        tv.setPadding(0, 0, 0, 0);
        return tv;
    }

    private static TextView body(Activity a, Theme t, String text) {
        TextView tv = Ui.text(a, text, 13, t.subText, false);
        tv.setLineSpacing(Ui.dp(a, 3), 1f);
        tv.setPadding(0, Ui.dp(a, 9), 0, 0);
        return tv;
    }

    /** Two-button footer; a null positive label leaves only 取消. */
    private static View buttons(Activity a, Theme t, String cancelLabel,
                                final Runnable onCancel, String okLabel,
                                final Runnable onOk) {
        return buttons(a, t, cancelLabel, onCancel, okLabel, onOk, false);
    }

    private static View buttons(Activity a, Theme t, String cancelLabel,
                                final Runnable onCancel, String okLabel,
                                final Runnable onOk, boolean danger) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Ui.dp(a, 16);
        row.setLayoutParams(rlp);

        if (cancelLabel != null) {
            TextView cancel = Ui.text(a, cancelLabel, 13, t.subText, false);
            cancel.setGravity(Gravity.CENTER);
            cancel.setPadding(Ui.dp(a, 16), Ui.dp(a, 10),
                    Ui.dp(a, 16), Ui.dp(a, 10));
            cancel.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { onCancel.run(); }
            });
            row.addView(cancel);
        }
        if (okLabel != null) {
            TextView ok = Ui.text(a, okLabel, 13,
                    danger ? DANGER : Color.WHITE, true);
            ok.setGravity(Gravity.CENTER);
            ok.setBackground(danger
                    ? Ui.round(Ui.withAlpha(DANGER, 0x22), Ui.dockR(a))
                    : Ui.softGradient(
                            new int[] { t.accent, t.primary }, Ui.dockR(a)));
            ok.setPadding(Ui.dp(a, 20), Ui.dp(a, 10),
                    Ui.dp(a, 20), Ui.dp(a, 10));
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            olp.leftMargin = Ui.dp(a, 6);
            ok.setLayoutParams(olp);
            ok.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { onOk.run(); }
            });
            row.addView(ok);
        }
        return row;
    }

    private static void show(Activity a, Dialog d, LinearLayout card) {
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(card);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            Ui.immersiveDialog(w, a);
            Glass.blurWindow(w, a);
            w.setDimAmount(0.55f);
            // The host activity is immersive full-screen, where ADJUST_RESIZE
            // is ignored. Give the dialog its own resize mode so a prompt's
            // EditText never sits underneath the keyboard.
            w.setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        card.setScaleX(0.9f);
        card.setScaleY(0.9f);
        card.setAlpha(0f);
        d.show();
        // The window only exists once shown; setting the width before that is
        // silently dropped and the card would collapse to its content width.
        if (w != null) {
            int width = (int) (a.getResources().getDisplayMetrics().widthPixels
                    * 0.86f);
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        card.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(220)
                .setInterpolator(new OvershootInterpolator(1.1f))
                .start();
    }

    /** Glass rounded single-choice menu, tinted with the active theme. */
    public static void pickList(Activity a, Theme t, String title,
                                final String[] items, int selected,
                                final PickIndex cb) {
        final Dialog d = new Dialog(a);
        LinearLayout card = card(a, t, true);
        card.addView(title(a, t, title));
        final ScrollView sv = new ScrollView(a);
        LinearLayout rows = new LinearLayout(a);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            boolean active = i == selected;
            TextView row = Ui.text(a, items[i], 13,
                    active ? Color.WHITE : t.text, true);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(a, 12), Ui.dp(a, 9),
                    Ui.dp(a, 12), Ui.dp(a, 9));
            row.setBackground(Ui.round(active ? t.primary
                    : Ui.withAlpha(t.primary, 0x0a), Ui.dp(a, 14)));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rp.topMargin = Ui.dp(a, 4);
            row.setLayoutParams(rp);
            Ui.press(row);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    d.dismiss();
                    if (cb != null) cb.onPick(idx);
                }
            });
            rows.addView(row);
        }
        sv.addView(rows);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = Ui.dp(a, 10);
        sv.setLayoutParams(sp);
        card.addView(sv);

        TextView cancel = Ui.text(a, "取消", 13, t.subText, false);
        cancel.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        cancel.setPadding(Ui.dp(a, 14), Ui.dp(a, 6), Ui.dp(a, 4), Ui.dp(a, 2));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.topMargin = Ui.dp(a, 6);
        card.addView(cancel, cp);

        d.setCanceledOnTouchOutside(true);
        show(a, d, card);
        final int maxH = (int) (a.getResources().getDisplayMetrics().heightPixels * 0.58f);
        sv.post(new Runnable() {
            @Override public void run() {
                if (sv.getHeight() > maxH) {
                    LinearLayout.LayoutParams p =
                            (LinearLayout.LayoutParams) sv.getLayoutParams();
                    p.height = maxH;
                    sv.setLayoutParams(p);
                }
            }
        });
    }
}
