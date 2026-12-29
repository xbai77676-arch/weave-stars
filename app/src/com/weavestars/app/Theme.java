package com.weavestars.app;

import android.content.Context;
import android.content.SharedPreferences;

/** Five selectable palettes with a separate night mode toggled from the drawer. */
public final class Theme {

    public static final String[] NAMES = {
        "冰蓝 Iris", "仲夏夜之梦", "鲸落沧溟", "晨雾青灰", "深夜黑"
    };

    private static final int PRIMARY = 0;
    private static final int DARK = 1;
    private static final int ACCENT = 2;
    private static final int PAGE = 3;
    private static final int CARD = 4;
    private static final int TEXT = 5;
    private static final int SUB = 6;
    private static final int BORDER = 7;
    private static final int INPUT = 8;
    private static final int NAV = 9;

    private static final int DAY = 0;
    private static final int NIGHT = 1;

    /** Kept for older call sites; never matches now. */
    public static final int ANIME = 6;

    /**
     * Each palette has a day row and a night row:
     * primary, dark, accent, page, card, text, sub, border, input, nav.
     */
    private static final int[][][] P = {
        {
            // 冰蓝 Iris · 白昼：清透冰蓝配雾白
            { 0xFF2C7BE5, 0xFF16467F, 0xFF5AB0F3, 0xFFF2F7FC, 0xFFFFFFFF,
              0xFF172B3D, 0xFF61788E, 0xFFD8E6F2, 0xFFF7FBFF, 0xFFFFFFFF },
            // 冰蓝 Iris · 夜色：深海底蓝配冰蓝高光
            { 0xFF5AA9F0, 0xFF0B1B2B, 0xFF7CC4FA, 0xFF0C1723, 0xFF152535,
              0xFFEAF4FC, 0xFF9AB2C6, 0xFF263E54, 0xFF1A2D40, 0xFF122130 },
        },
        {
            // 仲夏夜之梦 · 白昼：雾蓝紫配薰衣草
            { 0xFF6C6FE0, 0xFF3B3A8E, 0xFF9B8CF0, 0xFFF3F2FC, 0xFFFFFFFF,
              0xFF221E3A, 0xFF7B7699, 0xFFE4E1F7, 0xFFF6F4FD, 0xFFFFFFFF },
            // 仲夏夜之梦 · 夜色：深靛配月光白
            { 0xFF8A8CF5, 0xFF0E0E22, 0xFFB39CF7, 0xFF0F0F24, 0xFF1A1A34,
              0xFFEDEAF9, 0xFF9C97C4, 0xFF2C2A4A, 0xFF1E1C3A, 0xFF16162E },
        },
        {
            // 鲸落沧溟 · 白昼：深海蓝配鎏金
            { 0xFF1E5B9A, 0xFF0E2E52, 0xFFC9A24B, 0xFFEEF4FA, 0xFFFFFFFF,
              0xFF102A44, 0xFF5A7188, 0xFFD2E2F0, 0xFFF6FAFE, 0xFFFFFFFF },
            // 鲸落沧溟 · 夜色：深靛夜空配星光蓝、鎏金
            { 0xFF4A90D9, 0xFF071A2F, 0xFFD9B35C, 0xFF081626, 0xFF102438,
              0xFFE6F1FA, 0xFF92AAC0, 0xFF24405C, 0xFF132A42, 0xFF0C1C2E },
        },
        {
            // 晨雾青灰 · 白昼：浅灰青配松绿
            { 0xFF2F8F83, 0xFF1C5C54, 0xFF67B7A8, 0xFFF2F7F5, 0xFFFFFFFF,
              0xFF1B312E, 0xFF66807B, 0xFFD7E7E2, 0xFFF7FBFA, 0xFFFFFFFF },
            // 晨雾青灰 · 夜色：墨绿配浅青
            { 0xFF62C2B2, 0xFF0C2320, 0xFF8FD8CA, 0xFF0D1B19, 0xFF162A27,
              0xFFE8F5F1, 0xFF94B2AB, 0xFF27443E, 0xFF1B332F, 0xFF122522 },
        },
        {
            // 深夜黑 · 白昼：中性石墨灰
            { 0xFF3D4754, 0xFF222A33, 0xFF6B7888, 0xFFF4F5F6, 0xFFFFFFFF,
              0xFF1D242B, 0xFF6B7682, 0xFFDDE1E5, 0xFFF9FAFB, 0xFFFFFFFF },
            // 深夜黑 · 夜色：纯黑底配冷白高光
            { 0xFF8FA0B2, 0xFF050709, 0xFFB5C2CF, 0xFF050709, 0xFF11161C,
              0xFFF2F5F8, 0xFF9AA6B2, 0xFF242C35, 0xFF151B22, 0xFF0B0F14 },
        },
    };

    public final int primary, dark, accent, pageBg, cardBg, text, subText,
            border, inputBg, navBg;
    /** Solid twins of pageBg / cardBg: screens that must never show the photo. */
    public final int solidPage, solidCard;
    public final int index;
    public final boolean isDark;

    private Theme(Context c, int i, boolean useTint) {
        index = i;
        boolean darkTheme = dark(c);
        int[] p = P[i][darkTheme ? NIGHT : DAY];

        int tPrimary = p[PRIMARY];
        int tDark = p[DARK];
        int tAccent = p[ACCENT];
        int tPage = p[PAGE];
        int tCard = p[CARD];
        int tSub = p[SUB];
        int tBorder = p[BORDER];
        int tInput = p[INPUT];
        int tNav = p[NAV];

        // A photo can override the accent colours across the whole app.
        int custom = useTint ? Store.tint(c, "primary") : 0;
        if (custom != 0) {
            if (darkTheme) {
                // tintFrom clamps the photo's average hue to a mid-dark value
                // (0.40..0.68), which made t.primary unreadable as text on dark
                // glass. Keep the hue but lift it into a legible night range.
                float[] hsv = new float[3];
                android.graphics.Color.colorToHSV(custom, hsv);
                hsv[1] = Math.min(0.58f, hsv[1]);
                hsv[2] = 0.90f;
                tPrimary = android.graphics.Color.HSVToColor(0xFF, hsv);
                tDark = android.graphics.Color.HSVToColor(0xFF, new float[] {
                        hsv[0], Math.min(1f, hsv[1] * 1.05f), 0.22f });
                tAccent = android.graphics.Color.HSVToColor(0xFF, new float[] {
                        hsv[0], Math.max(0.22f, hsv[1] * 0.72f), 0.96f });
            } else {
                tPrimary = custom;
                tDark = Store.tint(c, "dark");
                tAccent = Store.tint(c, "accent");
            }
        }

        // With a wallpaper every surface turns translucent: the blurred photo
        // shows through and cards read as frosted glass. In night mode the
        // plates and secondary text stay dark/strong enough for white ink.
        if (useTint && Glass.has(c)) {
            tPage = 0x00000000;
            tCard = darkTheme ? 0xE6000000 | (p[CARD] & 0x00FFFFFF) : 0xDAFFFFFF;
            tInput = darkTheme ? 0xC8000000 | (p[CARD] & 0x00FFFFFF) : 0xBAFFFFFF;
            tBorder = darkTheme ? 0x33FFFFFF : 0x66FFFFFF;
            tNav = tCard;
            if (darkTheme) tSub = Glass.mix(tSub, 0xFFFFFFFF, 0.35f);
        }

        primary = tPrimary;
        dark = tDark;
        accent = tAccent;
        pageBg = tPage;
        cardBg = tCard;
        text = p[TEXT];
        subText = tSub;
        border = tBorder;
        inputBg = tInput;
        navBg = tNav;
        // 设置这类“实心”页面不跟着壁纸变透明，否则会透出主页。
        solidPage = p[PAGE];
        solidCard = p[CARD];
        isDark = darkTheme;
    }

    public static int index(Context c) {
        int i = prefs(c).getInt("theme", 0);
        return Math.max(0, Math.min(NAMES.length - 1, i));
    }

    public static void set(Context c, int i) {
        prefs(c).edit().putInt("theme",
                Math.max(0, Math.min(NAMES.length - 1, i))).apply();
    }

    /** Switching theme also picks the matching bubble outfit. */
    public static void applyPreset(Context c, int i) {
        if (i == 2) BubbleStyle.set(c, 7); // 鲸落沧溟 → 星河鲸语
        else BubbleStyle.set(c, 0);        // 其他 → 跟随主题
    }

    public static Theme get(Context c) {
        return new Theme(c, index(c), true);
    }

    /** Pure preset palette for swatches: ignores the wallpaper's derived tint. */
    public static Theme palette(Context c, int i) {
        i = Math.max(0, Math.min(NAMES.length - 1, i));
        return new Theme(c, i, false);
    }

    /** Night palette in use? */
    public static boolean dark(Context c) {
        return Store.darkMode(c);
    }

    /** Flip between the night palette and the day palette. */
    public static boolean toggleDark(Context c) {
        boolean night = !Store.darkMode(c);
        Store.setDarkMode(c, night);
        return night;
    }

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("weavestars", Context.MODE_PRIVATE);
    }
}
