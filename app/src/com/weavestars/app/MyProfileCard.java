package com.weavestars.app;

import android.app.Activity;
import android.graphics.Bitmap;

/**
 * The phone owner's own profile card, shown when their avatar is tapped on
 * 日记 / 动态. Same card and same two exits as the one in a conversation;
 * only the "where do I go from here" callbacks differ, and those come in
 * through {@link Page.Host} so a tab does not need a conversation.
 */
public final class MyProfileCard {

    private MyProfileCard() {}

    public static void show(final Activity a, Theme t, final Page.Host host) {
        final String name = Store.userNickname(a);
        String path = Store.userAvatarPath(a);
        Bitmap face = path.length() > 0
                ? Avatar.circular(path, Ui.dp(a, 66)) : null;
        String glyph = name.length() == 0 ? "我" : name.substring(0,
                name.offsetByCodePoints(0, 1));
        String sign = Store.meField(a, "signature");
        // Same layout as her card: signature under the name, fields below.
        String[][] fields = {
                { "昵称", blank(name) },
                { "生日", blank(Store.meField(a, "birthday")) },
                { "地区", blank(Store.meField(a, "region")) },
                { "星座", blank(Store.meField(a, "zodiac")) },
                { "性别", blank(Store.meField(a, "gender")) },
        };
        ProfileCard.show(a, t, face, glyph, name,
                sign.length() > 0 ? sign : "暂无个性签名", fields,
                path,
                new ProfileCard.Actions() {
                    @Override public void onEdit() {
                        if (host != null) host.openSettingsTarget(0, 0);
                    }
                });
    }

    private static String blank(String v) {
        return v == null || v.length() == 0 ? "还没填" : v;
    }
}
