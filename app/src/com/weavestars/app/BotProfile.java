package com.weavestars.app;

import android.app.Activity;
import android.graphics.Bitmap;

import org.json.JSONObject;

/**
 * The card that opens when her avatar is tapped in a conversation.
 *
 * Since 3.4.0 this is deliberately read-only: the card shows who she is, the
 * one 编辑资料 button goes to 设置 → 资料 → 其他, and tapping her face goes
 * straight to the photo picker. Editing in a popup used to let two screens
 * own the same fields, which is how the two 角色 kept borrowing each
 * other's details.
 */
public final class BotProfile {

    private BotProfile() {}

    /** @param onEdit   open 资料 → 其他 for this conversation
     *  @param onAvatar pick a new photo for this 角色 */
    public static void show(final Activity a, final Theme t,
                            final String convId, final Runnable onEdit,
                            final Runnable onAvatar) {
        final String name = Store.botName(a, convId);
        final String birthday = Store.botField(a, convId, "birthday");
        final String star = Store.botField(a, convId, "zodiac");
        final String autoStar = zodiac(birthday);
        final String sign = Store.botField(a, convId, "signature");
        String gender = Store.botField(a, convId, "gender");
        try {
            JSONObject card = PersonaCard.byConv(a, convId);
            if (card != null) {
                String cardGender = card.optString("gender", "");
                if (cardGender.length() > 0) gender = cardGender;
            }
        } catch (Exception ignored) {}

        String path = Store.botAvatarPath(a, convId);
        if (path == null || path.length() == 0) path = Store.avatarPath(a);
        Bitmap face = Avatar.circular(path, Ui.dp(a, 66));

        String[][] fields = {
                { "姓名", orElse(name, "还没填") },
                { "生日", orElse(birthday, "还没填") },
                { "星座", star.length() > 0 ? star
                        : (autoStar.length() > 0
                            ? autoStar + " · 按生日算" : "还没填") },
                // The signature now sits directly under her name; this row
                // became 认识天数, which is edited in 资料 › 其他.
                { "认识天数", days(Store.botField(a, convId, "metdays")) },
                { "性别", orElse(gender, "还没填") },
        };

        ProfileCard.show(a, t, face, Avatar.glyphOf(name, "星"), name,
                sign.length() > 0 ? sign : "暂无个性签名", fields,
                path,
                new ProfileCard.Actions() {
            @Override public void onEdit() {
                if (onEdit != null) onEdit.run();
            }
        });
    }

    private static String orElse(String v, String fallback) {
        return v == null || v.length() == 0 ? fallback : v;
    }

    /**
     * A start date ("2026-12-06") counts as day 1 and grows by one each day.
     * Plain numbers from older installs are still shown as they were.
     */
    static String days(String v) {
        if (v == null) return "还没填";
        String s = v.trim();
        if (s.length() == 0) return "还没填";
        if (s.matches("\\d{4}-\\d{2}-\\d{2}")) {
            try {
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(
                        "yyyy-MM-dd", java.util.Locale.US);
                java.util.Calendar start = java.util.Calendar.getInstance();
                start.setTime(f.parse(s));
                start.set(java.util.Calendar.HOUR_OF_DAY, 0);
                start.set(java.util.Calendar.MINUTE, 0);
                start.set(java.util.Calendar.SECOND, 0);
                start.set(java.util.Calendar.MILLISECOND, 0);
                java.util.Calendar now = java.util.Calendar.getInstance();
                now.set(java.util.Calendar.HOUR_OF_DAY, 0);
                now.set(java.util.Calendar.MINUTE, 0);
                now.set(java.util.Calendar.SECOND, 0);
                now.set(java.util.Calendar.MILLISECOND, 0);
                long diff = (now.getTimeInMillis() - start.getTimeInMillis())
                        / 86400000L;
                if (diff < 0) return "还没到那天";
                return (diff + 1) + " 天";
            } catch (Exception e) {
                return "还没填";
            }
        }
        return s.endsWith("天") ? s : s + " 天";
    }

    /** Constellation from an ISO birthday; blank until one is set. */
    static String zodiac(String s) {
        if (s == null || s.length() < 10) return "";
        int m, d;
        try {
            m = Integer.parseInt(s.substring(5, 7));
            d = Integer.parseInt(s.substring(8, 10));
        } catch (Exception e) {
            return "";
        }
        if (m < 1 || m > 12 || d < 1 || d > 31) return "";
        int[] cut = { 20, 19, 21, 20, 21, 22, 23, 23, 23, 24, 23, 22 };
        String[] names = { "水瓶座", "双鱼座", "白羊座", "金牛座", "双子座",
                "巨蟹座", "狮子座", "处女座", "天秤座", "天蝎座", "射手座",
                "摩羯座" };
        int i = m - 1;
        if (d < cut[i]) i = (i + 11) % 12;
        return names[i];
    }
}
