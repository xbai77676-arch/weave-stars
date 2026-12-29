package com.weavestars.app;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Level-2 "织星bot" hub on the Moments tab: the single entry point that groups
 * persona cards, plugins, memory star map, model API, balance and backup/data.
 */
public final class BotHubPage {
    public static final int PERSONA = 0;
    public static final int PLUGINS = 1;
    public static final int STARMAP = 2;
    public static final int API = 3;
    public static final int BALANCE = 4;
    public static final int DATA = 5;
    public static final int QQBOT = 6;

    public interface OnOpen { void open(int id); }

    public BotHubPage(Context c, Theme t, final OnOpen onOpen) {
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, 0);

        add(root, c, t, "角色人格卡", "名字、设定、音色",
                Icons.HEART, t.primary, PERSONA, onOpen);
        add(root, c, t, "插件", "记忆 / 日记 / 联网 / 主动消息",
                Icons.HEART, 0xFF9ED9C8, PLUGINS, onOpen);
        add(root, c, t, "记忆星图", "按重要度排列",
                Icons.STAR, 0xFFE8CE91, STARMAP, onOpen);
        add(root, c, t, "模型接口", "自填 API Key 与模型",
                Icons.STAR, 0xFFE8CE91, API, onOpen);
        add(root, c, t, "模型余额", "对话与语音余额",
                Icons.HEART, 0xFF8FB6F5, BALANCE, onOpen);
        add(root, c, t, "数据", "导出备份 · 导入备份 · 查看日志",
                Icons.HEART, t.primary, DATA, onOpen);
        add(root, c, t, "QQbot", "扫码绑定 · 角色联动 · 号主私聊",
                Icons.MESSAGE, 0xFF8FB6F5, QQBOT, onOpen);

        scroll.addView(root);
        view = scroll;
    }

    public final View view;

    private void add(LinearLayout parent, Context c, Theme t, String name,
                     String sub, int icon, int color, final int id,
                     final OnOpen onOpen) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Glass.liquid(c, t, Ui.dp(c, 22)));
        row.setPadding(Ui.dp(c, 15), Ui.dp(c, 11), Ui.dp(c, 15), Ui.dp(c, 11));
        row.setMinimumHeight(Ui.dp(c, 64));
        ImageView mark = new ImageView(c);
        mark.setImageDrawable(Icons.of(c, icon, color));
        row.addView(mark, new LinearLayout.LayoutParams(Ui.dp(c, 24), Ui.dp(c, 24)));
        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(Ui.dp(c, 12), 0, 0, 0);
        words.addView(Ui.text(c, name, 15, t.text, true));
        TextView s = Ui.text(c, sub, 11, t.subText, false);
        s.setPadding(0, Ui.dp(c, 3), 0, 0);
        words.addView(s);
        row.addView(words, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(Ui.text(c, "\u203A", 22, t.subText, false));
        Ui.press(row);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onOpen.open(id); }
        });
        parent.addView(row, lp(0, Ui.dp(c, 8)));
    }

    private LinearLayout.LayoutParams lp(int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = top; p.bottomMargin = bottom;
        return p;
    }
}
