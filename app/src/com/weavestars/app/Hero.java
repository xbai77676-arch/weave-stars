package com.weavestars.app;

import android.app.Activity;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The big card both 日记 and 动态 open with: avatar, name, signature, one line
 * of framing text and three numbers. Both pages used to build their own
 * version and drifted apart; one class keeps them identical, which is the
 * whole point of "统一样式".
 */
public class Hero {

    private final Activity a;
    private final Theme t;
    private final LinearLayout root;
    private final TextView kicker;
    private HanddrawnBubbleView bubble;
    private final TextView signature;
    private final TextView nickname;
    private final TextView[] stats = new TextView[3];
    /** The phone owner's face: the page wires this to their profile card. */
    private android.view.View avatar;

    public Hero(Activity a, Theme t, String kickerText, String[] labels) {
        this.a = a;
        this.t = t;

        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        // Same theme-gradient-over-blur material as the feed cards below:
        // the dynamic page now has one surface instead of a white hero and
        // paper-coloured posts.
        root.setBackground(Glass.momentCard(a, t, dp(18)));
        root.setPadding(dp(18), dp(17), dp(18), dp(17));

        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        avatar = Avatar.makeUser(a, t, 52);
        top.addView(avatar);

        LinearLayout names = new LinearLayout(a);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(dp(12), 0, 0, 0);
        String meName = Store.userNicknameRaw(a);
        nickname = Ui.text(a, meName.length() > 0 ? meName : "我",
                17, t.text, true);
        names.addView(nickname);
        String meSign = Store.meField(a, "signature");
        signature = Ui.text(a, meSign.length() > 0 ? meSign : "将故事写成我们",
                11, t.subText, false);
        signature.setPadding(0, dp(3), 0, 0);
        names.addView(signature);
        top.addView(names, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(top);

        kicker = Ui.text(a, kickerText, 11, t.primary, false);
        kicker.setPadding(0, dp(13), 0, 0);
        // 空文案（副标题已移到共享顶栏）时整行隐藏，别在头像和分割线
        // 之间留一条空白；分割线的上边距也一并收掉。
        boolean noKicker = kickerText == null || kickerText.length() == 0;
        if (noKicker) kicker.setVisibility(android.view.View.GONE);
        if (t.index == Theme.ANIME) {
            // 看板娘 + 手绘气泡：只加装饰层，不碰原有头像/昵称/点击事件。
            kicker.setVisibility(android.view.View.GONE);
            LinearLayout mascotRow = new LinearLayout(a);
            mascotRow.setOrientation(LinearLayout.HORIZONTAL);
            mascotRow.setGravity(Gravity.CENTER_VERTICAL);
            mascotRow.setPadding(0, dp(10), 0, 0);

            bubble = new HanddrawnBubbleView(a);
            bubble.setMessage(kickerText);
            bubble.setColors(0xFFFFFFFF, HanddrawnCardLayout.INK, t.text);
            mascotRow.addView(bubble, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            ImageView mascot = new ImageView(a);
            mascot.setVisibility(android.view.View.GONE);
            mascot.setAdjustViewBounds(true);
            mascot.setScaleType(ImageView.ScaleType.FIT_CENTER);
            mascot.setContentDescription("动漫小人");
            mascotRow.addView(mascot, new LinearLayout.LayoutParams(
                    dp(76), dp(76)));
            root.addView(mascotRow);
        } else {
            root.addView(kicker);
        }

        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        dlp.topMargin = dp(noKicker ? 15 : 13);
        LinearLayout divider = new LinearLayout(a);
        divider.setBackgroundColor(Ui.withAlpha(t.border, 0x90));
        root.addView(divider, dlp);

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(11), 0, 0);
        for (int i = 0; i < 3; i++) {
            LinearLayout cell = new LinearLayout(a);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            stats[i] = Ui.text(a, "—", 16, t.primary, true);
            cell.addView(stats[i]);
            TextView label = Ui.text(a, labels[i], 10, t.subText, false);
            label.setPadding(0, dp(2), 0, 0);
            cell.addView(label);
            cell.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(cell);
        }
        root.addView(row);
    }

    /** QQ-style flat header: no card plate, just the face and the numbers. */
    public void setFlat() {
        root.setBackground(null);
        root.setPadding(0, dp(14), 0, dp(10));
    }

    public LinearLayout view() { return root; }

    /** The owner's face, so a page can open their profile card when tapped. */
    public android.view.View avatarView() { return avatar; }

    /** Rebuild the owner's face and text after 我的资料 changed. */
    public void refresh() {
        android.view.ViewGroup parent =
                avatar.getParent() instanceof android.view.ViewGroup
                ? (android.view.ViewGroup) avatar.getParent() : null;
        if (parent != null) {
            int idx = parent.indexOfChild(avatar);
            parent.removeViewAt(idx);
            avatar = Avatar.makeUser(a, t, 52);
            parent.addView(avatar, idx);
        }
        String meName = Store.userNicknameRaw(a);
        nickname.setText(meName.length() > 0 ? meName : "我");
        String meSign = Store.meField(a, "signature");
        signature.setText(meSign.length() > 0 ? meSign : "将故事写成我们");
    }

    /** Three numbers, left to right. A null entry keeps the dash. */
    public Hero stats(String first, String second, String third) {
        String[] v = { first, second, third };
        for (int i = 0; i < 3; i++) {
            if (v[i] != null) stats[i].setText(v[i]);
        }
        return this;
    }

    public Hero kicker(String s) {
        if (s != null) {
            kicker.setText(s);
            if (bubble != null) bubble.setMessage(s);
        }
        return this;
    }

    public Hero signature(String s) {
        if (s != null && s.length() > 0) signature.setText(s);
        return this;
    }

    public Hero nickname(String s) {
        if (s != null && s.length() > 0) nickname.setText(s);
        return this;
    }

    private int dp(int v) { return Ui.dp(a, v); }
}
