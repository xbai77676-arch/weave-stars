package com.weavestars.app;

import android.app.Activity;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Settings for 3.4.x: a searchable three-level tree.
 *
 * Level 1 is four groups (资料 / 个性装扮 / 通用 / 关于), level 2 is the list
 * inside a group, level 3 is the actual form. The search field sits directly
 * under the shell's title bar and jumps straight to any level-3 page.
 *
 * The old 蓝汐 page used to carry 她的大脑 / 存储 / 后台收消息 as extra
 * sections; those now live under 通用. 资料 holds only 我的资料 and 其他.
 */
public class SettingsPage implements Page {

    /** Index of 通用, kept for older callers that used CONNECTION. */
    public static final int CONNECTION = 2;

    private static final String[] GROUPS = {
        "资料", "个性装扮", "通用", "关于"
    };
    private static final String[] GROUP_DESC = {
        "你的资料、角色资料与织星设置",
        "主题、抽屉和聊天气泡",
        "织星bot、后台、记录与清理",
        "版本、日志与功能说明"
    };
    private static final String[] GROUP_ICON = { "资", "扮", "通", "关" };

    private static final String[][] ITEMS = {
        { "我的资料", "其他" },
        { "主题", "抽屉", "气泡装扮" },
        { "织星bot", "存储", "后台收消息" },
        { "版本号", "更新日志", "安卓版本支持", "功能介绍" },
    };
    private static final String[][] ITEM_DESC = {
        { "你的头像、生日、地区、性别与签名",
          "按对话列出角色，点进去改资料" },
        { "照片背景与主题色", "抽屉封面与展示画面",
          "样式配形状，默认就是现在这款" },
        { "人格卡 · 插件 · 记忆星图 · 接口 · 数据",
          "图片缓存占了多少、清掉它", "本地定时主动消息与后台保活" },
        { "当前安装的版本", "每个版本都改了什么", "支持哪些安卓系统",
          "功能与特性一览" },
    };
    private static final String[][] ITEM_ICON = {
        { "我", "他" },
        { "色", "屉", "泡" },
        { "星", "储", "后" },
        { "版", "志", "安", "介" },
    };

    /** Extra words the search matches, so 搜「电池」也能找到后台设置. */
    private static final String[][] KEYS = {
        { "我 昵称 头像 生日 地区 星座 性别 个性签名 签名 资料",
          "对话 列表 角色 编辑资料 名字 头像 会话" },
        { "主题 背景 壁纸 主题色 照片 颜色 换肤 渐变 裁切 相册",
          "抽屉 封面 视频 舞台 背景 图片 动画 循环",
          "气泡 装扮 气泡装扮 样式 形状 轮廓 胶囊 尖角 聊天框 皮肤 颜色" },
        { "织星bot 织星本地 本地 模型接口 api 备份 记忆 插件 离线",
          "存储 缓存 图片 清除缓存 空间 清理",
          "后台收消息 后台 电池优化 自启动 同步 保活 通知 锁屏" },
        { "版本号 版本 version 更新 1.0",
          "更新日志 日志 更新 changelog 历史",
          "安卓版本支持 android 系统 版本 兼容 最低",
          "功能介绍 功能 特性 介绍 说明" },
    };

    private final Page.Host host;
    private final Activity a;
    private final Theme t;
    /** Root = search field (top) + the navigation stage (below). */
    private final LinearLayout root;
    private final FrameLayout stage;
    private final boolean editOnly;
    private final ArrayList<Screen> stack = new ArrayList<Screen>();
    private EditText search;
    private View resultsView;
    private View searchBar;
    /** Chat-card entry: saving a form closes settings and shows the card. */
    private boolean closeOnSave = false;

    public void setCloseOnSave(boolean on) { closeOnSave = on; }

    private static final class Screen {
        final View view;
        final String title, sub;
        final int group, item;
        Screen(View v, String title, String sub, int group, int item) {
            this.view = v;
            this.title = title;
            this.sub = sub;
            this.group = group;
            this.item = item;
        }
    }

    /** Detail pages are built through this so 其他 can push a dynamic one. */
    private interface Fill { void fill(LinearLayout body); }

    public SettingsPage(Page.Host host) {
        this(host, false);
    }

    /**
     * {@code editOnly} builds just 编辑资料 with its own title bar, used by the
     * profile drawer as a screen of its own rather than the settings shell.
     */
    public SettingsPage(Page.Host host, boolean editOnly) {
        this.host = host;
        this.a = host.activity();
        this.t = host.theme();
        this.editOnly = editOnly;

        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Glass.settingsBackdrop(a, t));

        if (!editOnly) {
            searchBar = buildSearchBar();
            root.addView(searchBar);
        }
        stage = new FrameLayout(a);
        root.addView(stage, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        if (editOnly) {
            push(buildDetailPage(new Fill() {
                @Override public void fill(LinearLayout body) {
                    fillLanxi(body);
                }
            }, true, "编辑资料"), "编辑资料", "", 0, 0, false);
        } else {
            push(buildLevel1(), "设置", "让一切刚刚好", -1, -1, false);
        }
    }

    @Override public View view() { return root; }
    @Override public void onShow() {}
    @Override public void onAction() {}

    /**
     * Settings owns its own bar (the settings layer replaces the app header
     * entirely), so there is no floating bar to scroll under: the inset is
     * accepted and ignored.
     */
    @Override public void setTopInset(int px) {}

    /** Back one level. Returns false when the caller should close settings. */
    public boolean stepBack() {
        if (editOnly) return false;
        // A live search overlay is on top of the tree: BACK clears it first,
        // otherwise it would stay up while the pages underneath walked back.
        if (resultsView != null
                || (search != null && search.getText().length() > 0)) {
            closeSearch();
            return true;
        }
        return pop();
    }

    /** The one and only way back to the level-1 menu. */
    public void resetLevel() {
        if (editOnly) return;
        while (stack.size() > 1) {
            Screen cur = stack.remove(stack.size() - 1);
            if (cur.view.getParent() == stage) stage.removeView(cur.view);
        }
        Screen top = stack.get(0);
        top.view.setTranslationX(0f);
        top.view.setAlpha(1f);
        host.setSettingsTitle(top.title, top.sub, true);
    }

    public boolean inSub() { return stack.size() > 1; }

    /** Which group is open, so the shell can restore it after a recreate. */
    public int subIndex() {
        if (stack.isEmpty()) return -1;
        return stack.get(stack.size() - 1).group;
    }

    /**
     * The whole navigation stack as flat (group, item) pairs. A theme change
     * recreates the activity; saving only the group used to drop the reader
     * back to level 2, which felt like leaving the page they were on.
     */
    public int[] navState() {
        int[] out = new int[stack.size() * 2];
        for (int i = 0; i < stack.size(); i++) {
            out[i * 2] = stack.get(i).group;
            out[i * 2 + 1] = stack.get(i).item;
        }
        return out;
    }

    /** Rebuild that stack in place, with no slide: it is a colour refresh. */
    public void restoreNav(int[] flat) {
        if (editOnly || flat == null || flat.length < 4) return;
        closeSearch();
        resetLevel();
        int lastGroup = -1;
        for (int i = 0; i + 1 < flat.length; i += 2) {
            final int g = flat[i];
            final int item = flat[i + 1];
            if (g < 0 || g >= GROUPS.length) continue;
            if (lastGroup != g) {
                lastGroup = g;
                push(buildGroup(g), GROUPS[g], GROUP_DESC[g], g, -1, false);
            }
            if (g == 2 && item == 0) continue;
            if (item >= 0 && item < ITEMS[g].length) {
                push(buildDetail(g, item), ITEMS[g][item],
                        ITEM_DESC[g][item], g, item, false);
            }
        }
        if (stack.isEmpty()) return;
        Screen top = stack.get(stack.size() - 1);
        top.view.setTranslationX(0f);
        top.view.setAlpha(1f);
        host.setSettingsTitle(top.title, top.sub, false);
    }

    /** Legacy entry point: a bare index means "open that group". */
    public void openSub(int idx) { openGroup(idx); }

    public void openGroup(int g) {
        if (editOnly || g < 0 || g >= GROUPS.length) return;
        resetLevel();
        push(buildGroup(g), GROUPS[g], GROUP_DESC[g], g, -1, true);
    }

    /** Restore 设置 › 通用 without animation or the double-tap nav lock. */
    public void showGroupInstant(int g) {
        if (editOnly || g < 0 || g >= GROUPS.length) return;
        closeSearch();
        resetLevel();
        push(buildGroup(g), GROUPS[g], GROUP_DESC[g], g, -1, false);
    }

    /** Jump from anywhere (including another activity) to one detail page. */
    public void openTarget(int g, int item) {
        if (editOnly || g < 0 || g >= GROUPS.length) return;
        if (item < 0 || item >= ITEMS[g].length) { openGroup(g); return; }
        if (g == 2 && item == 0) {
            closeSearch();
            host.openBotHubFromSettings();
            return;
        }
        closeSearch();
        resetLevel();
        // No inner animation: the settings layer itself slides in, and two
        // nested slides at once read as a stutter.
        push(buildGroup(g), GROUPS[g], GROUP_DESC[g], g, -1, false);
        push(buildDetail(g, item), ITEMS[g][item], ITEM_DESC[g][item],
                g, item, false);
    }

    /**
     * 「编辑资料」 from a conversation avatar: land on that conversation's
     * form inside 资料 → 其他, with 其他 one back-press away.
     */
    public void openBotEdit(final String convId) {
        if (editOnly || convId == null || convId.length() == 0) return;
        closeSearch();
        resetLevel();
        push(buildGroup(0), GROUPS[0], GROUP_DESC[0], 0, -1, false);
        push(buildDetail(0, 1), ITEMS[0][1], ITEM_DESC[0][1], 0, 1, false);
        final String name = Store.botName(a, convId);
        push(buildDetailPage(new Fill() {
            @Override public void fill(LinearLayout body) {
                fillBotEdit(body, convId);
            }
        }, false, ""), name, "编辑这位角色的资料", 0, 2, false);
    }

    private int width() {
        int w = root.getWidth();
        return w > 0 ? w : a.getResources().getDisplayMetrics().widthPixels;
    }

    /** 连点保护：转场这 300ms 里，第二次点击不该再进一页。 */
    private long navLockUntil = 0;

    private void push(View v, String title, String sub, int g, int item,
                      boolean animate) {
        if (animate) {
            long now = System.currentTimeMillis();
            // A fast double tap used to run two pushes and stack the same
            // third-level page twice.
            if (now < navLockUntil) return;
            navLockUntil = now + 300;
        }
        final Screen prev = stack.isEmpty()
                ? null : stack.get(stack.size() - 1);
        stack.add(new Screen(v, title, sub, g, item));
        stage.addView(v, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        if (!editOnly) host.setSettingsTitle(title, sub, animate && prev != null);
        int w = width();
        if (animate && prev != null) {
            v.setTranslationX(w);
            v.setAlpha(0.4f);
            v.animate().translationX(0f).alpha(1f).setDuration(250)
                    .setInterpolator(new DecelerateInterpolator()).start();
            prev.view.animate().translationX(-w * 0.18f).alpha(0.55f)
                    .setDuration(250)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(new Runnable() {
                        @Override public void run() {
                            if (prev.view.getParent() == stage) {
                                prev.view.setAlpha(0f);
                            }
                        }
                    }).start();
            // Only the page directly underneath may show during the slide.
            // Every deeper level used to keep its 0.55 alpha as well, so a
            // third-level push exposed two half-faded screens stacked behind
            // the incoming one.
            for (int i = 0; i < stack.size() - 2; i++) {
                stack.get(i).view.setAlpha(0f);
            }
        } else {
            v.setTranslationX(0f);
            v.setAlpha(1f);
            if (prev != null) {
                prev.view.setTranslationX(-w * 0.18f);
                prev.view.setAlpha(0f);
            }
        }
    }

    private boolean pop() {
        if (stack.size() <= 1) return false;
        // 同样的道理：连按两次返回不该一次退两页。
        long now = System.currentTimeMillis();
        if (now < navLockUntil) return true;
        navLockUntil = now + 250;
        final Screen cur = stack.remove(stack.size() - 1);
        final Screen back = stack.get(stack.size() - 1);
        if (!editOnly) host.setSettingsTitle(back.title, back.sub, true);
        int w = width();
        cur.view.animate().translationX(w).alpha(0f).setDuration(200)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (cur.view.getParent() == stage) {
                            stage.removeView(cur.view);
                        }
                    }
                }).start();
        back.view.animate().translationX(0f).alpha(1f).setDuration(240)
                .setInterpolator(new DecelerateInterpolator()).start();
        // Anything below the page we are returning to stays invisible, so the
        // exit does not reveal a deeper level through it.
        for (int i = 0; i < stack.size() - 1; i++) {
            stack.get(i).view.setAlpha(0f);
        }
        return true;
    }

    /** Rebuild the top detail in place (used after a bubble outfit is picked). */
    private void refreshDetail(final int g, final int item) {
        if (stack.isEmpty()) return;
        Screen cur = stack.remove(stack.size() - 1);
        if (cur.view.getParent() == stage) stage.removeView(cur.view);
        push(buildDetail(g, item), ITEMS[g][item], ITEM_DESC[g][item],
                g, item, false);
    }

    // ------------------------------------------------------------- search bar
    private View buildSearchBar() {
        LinearLayout wrap = new LinearLayout(a);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.CENTER_VERTICAL);
        // The exact same liquid glass as the conversation list's field.
        wrap.setBackground(Glass.liquid(a, t, dp(18)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(14);
        lp.rightMargin = dp(14);
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(4);
        wrap.setLayoutParams(lp);
        wrap.setPadding(dp(13), dp(5), dp(10), dp(5));

        ImageView loupe = new ImageView(a);
        loupe.setImageDrawable(Icons.of(a, Icons.SEARCH, t.subText));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                dp(17), dp(17));
        ilp.rightMargin = dp(8);
        loupe.setLayoutParams(ilp);
        wrap.addView(loupe);

        search = new EditText(a);
        search.setHint("搜索设置，比如「气泡」「后台」");
        search.setHintTextColor(t.subText);
        search.setTextColor(t.text);
        search.setTextSize(13);
        search.setSingleLine(true);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setPadding(0, dp(6), 0, dp(6));
        search.setCursorVisible(false);
        search.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                search.setCursorVisible(hasFocus);
            }
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,
                                                    int x, int y, int z) {}
            @Override public void onTextChanged(CharSequence s,
                                                int x, int y, int z) {
                onSearch(s == null ? "" : s.toString().trim());
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        wrap.addView(search, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView clear = Ui.text(a, "清空", 11, t.subText, false);
        clear.setPadding(dp(7), dp(5), dp(2), dp(5));
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeSearch(); }
        });
        wrap.addView(clear);
        return wrap;
    }

    private void onSearch(String raw) {
        if (editOnly) return;
        if (resultsView != null && resultsView.getParent() == stage) {
            stage.removeView(resultsView);
        }
        resultsView = null;
        final String q = raw.toLowerCase(Locale.getDefault());
        if (q.length() == 0) return;
        resultsView = buildResults(q);
        stage.addView(resultsView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        resultsView.bringToFront();
    }

    private void closeSearch() {
        if (resultsView != null && resultsView.getParent() == stage) {
            stage.removeView(resultsView);
        }
        resultsView = null;
        if (search != null) {
            search.setText("");
            search.clearFocus();
            search.setCursorVisible(false);
            try {
                InputMethodManager imm = (InputMethodManager)
                        a.getSystemService(Activity.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
                }
            } catch (Exception ignored) {
            }
        }
    }

    private View buildResults(final String q) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.TRANSPARENT);
        box.setPadding(dp(14), dp(8), dp(14), dp(28) + Ui.navInset(a));

        final ArrayList<int[]> hits = new ArrayList<int[]>();
        for (int g = 0; g < GROUPS.length; g++) {
            for (int i = 0; i < ITEMS[g].length; i++) {
                String hay = (ITEMS[g][i] + " " + ITEM_DESC[g][i] + " "
                        + KEYS[g][i] + " " + GROUPS[g])
                        .toLowerCase(Locale.getDefault());
                if (hay.contains(q)) hits.add(new int[] { g, i });
            }
        }
        TextView count = Ui.text(a, hits.isEmpty()
                ? "没有找到「" + q + "」相关的设置"
                : "找到 " + hits.size() + " 项设置", 11, t.subText, true);
        count.setPadding(dp(4), dp(6), 0, dp(8));
        box.addView(count);

        LinearLayout group = new LinearLayout(a);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setBackground(Glass.card(a, t, t.cardBg, dp(14)));
        for (int n = 0; n < hits.size(); n++) {
            final int g = hits.get(n)[0];
            final int i = hits.get(n)[1];
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(12), dp(14), dp(12));
            TextView icon = Ui.avatar(a, ITEM_ICON[g][i], t.inputBg, 32, 12);
            icon.setTextColor(t.primary);
            row.addView(icon);
            LinearLayout texts = new LinearLayout(a);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(12), 0, 0, 0);
            texts.addView(Ui.text(a, ITEMS[g][i], 14, t.text, false));
            TextView path = Ui.text(a, GROUPS[g] + " › " + ITEM_DESC[g][i],
                    10, t.subText, false);
            path.setSingleLine(true);
            path.setEllipsize(TextUtils.TruncateAt.END);
            path.setPadding(0, dp(2), 0, 0);
            texts.addView(path);
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(Ui.text(a, "›", 20, t.subText, false));
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openTarget(g, i); }
            });
            Ui.press(row);
            group.addView(row);
            if (n < hits.size() - 1) group.addView(Ui.divider(a, t.border, 1));
        }
        if (!hits.isEmpty()) box.addView(group);

        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        // Opaque: the result sheet covers the tree, so a short list must not
        // let the level-1 menu show through below it.
        scroll.setBackground(Glass.settingsBackdrop(a, t));
        scroll.addView(box, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    // -------------------------------------------------------------- level 1
    private View buildLevel1() {
        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackground(Glass.settingsBackdrop(a, t));
        scroll.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v,
                                             android.view.MotionEvent ev) {
                if (ev.getAction() == android.view.MotionEvent.ACTION_DOWN
                        && search != null && search.hasFocus()) {
                    search.clearFocus();
                }
                return false;
            }
        });

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(8), dp(14), dp(28) + Ui.navInset(a));

        TextView section = Ui.text(a, "设置", 12, t.subText, true);
        section.setPadding(dp(4), dp(18), 0, dp(8));
        box.addView(section);

        LinearLayout group = new LinearLayout(a);
        group.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < GROUPS.length; i++) {
            group.addView(makeGroupRow(i));
        }
        box.addView(group);

        scroll.addView(box, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private View makeGroupRow(final int g) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Glass.liquid(a, t, dp(22)));
        row.setPadding(dp(15), dp(11), dp(15), dp(11));
        LinearLayout.LayoutParams grp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        grp.bottomMargin = dp(8);
        row.setLayoutParams(grp);

        TextView icon = Ui.avatar(a, GROUP_ICON[g], t.inputBg, 36, 14);
        icon.setTextColor(t.primary);
        row.addView(icon);

        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, 0, 0);
        texts.addView(Ui.text(a, GROUPS[g], 15, t.text, true));
        TextView sub = Ui.text(a, GROUP_DESC[g], 11, t.subText, false);
        sub.setPadding(0, dp(2), 0, 0);
        texts.addView(sub);
        row.addView(texts, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tally = Ui.text(a, ITEMS[g].length + " 项",
                10, t.subText, false);
        tally.setPadding(0, 0, dp(6), 0);
        row.addView(tally);
        row.addView(Ui.text(a, "›", 20, t.subText, false));
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openGroup(g); }
        });
        Ui.press(row);
        return row;
    }

    // -------------------------------------------------------------- level 2
    private View buildGroup(final int g) {
        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackground(Glass.settingsBackdrop(a, t));
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(28) + Ui.navInset(a));

        box.addView(infoCard(GROUP_DESC[g] + "，共 "
                + ITEMS[g].length + " 项。"));

        LinearLayout group = new LinearLayout(a);
        group.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < ITEMS[g].length; i++) {
            group.addView(makeItemRow(g, i));
        }
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        glp.topMargin = dp(12);
        box.addView(group, glp);

        scroll.addView(box, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private View makeItemRow(final int g, final int i) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Glass.liquid(a, t, dp(22)));
        row.setPadding(dp(15), dp(11), dp(15), dp(11));
        LinearLayout.LayoutParams irp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        irp.bottomMargin = dp(8);
        row.setLayoutParams(irp);

        TextView icon = Ui.avatar(a, ITEM_ICON[g][i], t.inputBg, 34, 13);
        icon.setTextColor(t.primary);
        row.addView(icon);

        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, 0, 0);
        texts.addView(Ui.text(a, ITEMS[g][i], 15, t.text, false));
        TextView sub = Ui.text(a, ITEM_DESC[g][i], 11, t.subText, false);
        sub.setPadding(0, dp(2), 0, 0);
        texts.addView(sub);
        row.addView(texts, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(Ui.text(a, "›", 20, t.subText, false));
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (g == 2 && i == 0) {
                    host.openBotHubFromSettings();
                    return;
                }
                push(buildDetail(g, i), ITEMS[g][i], ITEM_DESC[g][i],
                        g, i, true);
            }
        });
        Ui.press(row);
        return row;
    }

    // -------------------------------------------------------------- level 3
    private View buildDetail(final int g, final int item) {
        return buildDetailPage(new Fill() {
            @Override public void fill(LinearLayout body) {
                dispatchFill(g, item, body);
            }
        }, false, "");
    }

    private View buildDetailPage(Fill fill, boolean ownBar, String barTitle) {
        LinearLayout page = new LinearLayout(a);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackground(Glass.settingsBackdrop(a, t));

        if (ownBar) {
            LinearLayout bar = new LinearLayout(a);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setBackground(Glass.headerSolid(t));
            bar.setPadding(dp(8), dp(10) + Ui.statusBarHeight(a), dp(14), dp(10));
            bar.setElevation(dp(3));
            int ink = t.isDark ? 0xFFEDEAF9 : 0xFF2A2440;
            TextView back = new TextView(a);
            back.setText("‹");
            back.setTextSize(26);
            back.setTextColor(ink);
            back.setGravity(Gravity.CENTER);
            back.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(38)));
            back.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { host.closeEdit(); }
            });
            bar.addView(back);
            bar.addView(Ui.text(a, barTitle, 16, ink, true));
            page.addView(bar);
            page.addView(Ui.divider(a, t.border, 1));
        }

        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(12), dp(16), dp(34) + Ui.navInset(a));
        fill.fill(body);

        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.addView(body, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        page.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        return page;
    }

    private void dispatchFill(int g, int i, LinearLayout body) {
        if (g == 0) {
            if (i == 0) fillMe(body);
            else fillOther(body);
        } else if (g == 1) {
            if (i == 0) fillTheme(body);
            else if (i == 1) fillDrawer(body);
            else fillBubbleStyle(body);
        } else if (g == 2) {
            // ITEMS[2] = 织星bot / 存储 / 后台收消息
            if (i == 0) host.openBotHubFromSettings();
            else if (i == 1) fillStorage(body);
            else if (i == 2) fillBackground(body);
        } else {
            if (i == 0) fillAboutVersion(body);
            else if (i == 1) fillAboutLog(body);
            else if (i == 2) fillAboutAndroid(body);
            else fillAboutFeatures(body);
        }
    }

    // ------------------------------------------------------- 资料 / 蓝汐
    private void fillLanxi(LinearLayout body) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(Glass.card(a, t, t.cardBg, dp(14)));
        card.setPadding(dp(16), dp(22), dp(16), dp(18));
        // Slot so the frame picker below can redraw just the face. The main
        // 角色 (who = "") is the one on the home header and the drawer, and
        // this was the only identity with no frame swatches of its own.
        final FrameLayout slot = new FrameLayout(a);
        slot.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        fillMainAvatar(slot);
        slot.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.pickAvatar(); }
        });
        card.addView(slot);
        TextView change = Ui.text(a, "点击更换头像", 12, t.primary, true);
        change.setPadding(0, dp(10), 0, 0);
        change.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.pickAvatar(); }
        });
        card.addView(change);
        card.addView(frameStrip("", "星", new Runnable() {
            @Override public void run() { fillMainAvatar(slot); }
        }));
        body.addView(card);

        final JSONObject p = Store.profile(a);
        final EditText eName = field(body, "昵称",
                p.optString("nickname", "角色"), "她的名字");
        final EditText eSign = field(body, "签名",
                p.optString("signature", ""), "一句话介绍她");

        final PickRow rBirth = pickRow(body, "生日",
                p.optString("birthday", ""), "点一下选日期");
        rBirth.row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickDate(rBirth); }
        });

        final PickRow rRegion = pickRow(body, "地区",
                p.optString("region", ""), "点一下选省市");
        rRegion.row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickRegion(rRegion); }
        });

        final PickRow rHobby = pickRow(body, "爱好",
                p.optString("hobbies", ""), "点一下挑几个");
        rHobby.row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Dialogs.tags(a, t, "她的爱好", HOBBIES, rHobby.text,
                        "还想补充的（用、分隔）", new Dialogs.Tags() {
                            @Override public void onTags(String joined) {
                                rHobby.set(joined);
                            }
                        });
            }
        });

        final PickRow rSkill = pickRow(body, "会些什么",
                p.optString("skills", ""), "点一下挑几个");
        rSkill.row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Dialogs.tags(a, t, "她会些什么", SKILLS, rSkill.text,
                        "还想补充的（用、分隔）", new Dialogs.Tags() {
                            @Override public void onTags(String joined) {
                                rSkill.set(joined);
                            }
                        });
            }
        });

        final EditText eBio = field(body, "关于她",
                p.optString("bio", ""), "想让大家知道的事");

        TextView save = primaryButton("保存资料");
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                JSONObject o = new JSONObject();
                try {
                    o.put("nickname", value(eName, "角色"));
                    o.put("signature", value(eSign, ""));
                    o.put("birthday", rBirth.text);
                    o.put("region", rRegion.text);
                    o.put("hobbies", rHobby.text);
                    o.put("skills", rSkill.text);
                    o.put("bio", value(eBio, ""));
                    o.put("live2d", Store.profile(a).optString("live2d", ""));
                } catch (Exception ignored) {
                }
                Store.saveProfile(a, o);
                host.toast("资料已保存");
                if (editOnly) host.closeEdit();
                else if (closeOnSave) host.backToLevelOne();
                else pop();
            }
        });
        body.addView(save);
        body.addView(infoCard("这里放的是「这一位」角色的公共资料。"
                + "每个对话还各有一份自己的资料，在「资料 › 其他」里改。"));
    }

    // ---------------------------------------------------- 资料 / 我的资料
    private void fillMe(LinearLayout body) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(Glass.card(a, t, t.cardBg, dp(14)));
        card.setPadding(dp(16), dp(22), dp(16), dp(18));
        final FrameLayout slot = new FrameLayout(a);
        slot.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        fillUserAvatar(slot);
        slot.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.pickUserAvatar(); }
        });
        card.addView(slot);
        TextView change = Ui.text(a, "点击更换头像", 12, t.primary, true);
        change.setPadding(0, dp(10), 0, 0);
        change.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.pickUserAvatar(); }
        });
        card.addView(change);
        body.addView(card);

        final EditText eName = field(body, "昵称",
                Store.userNicknameRaw(a), "聊天时显示的名字");

        // Every finite answer is picked, never typed. Only 昵称 / 个性签名
        // accept free text — that is the whole point of the card.
        final PickRow rBirth = pickRow(body, "生日",
                Store.meField(a, "birthday"), "点一下选日期");
        final PickRow rStar = pickRow(body, "星座",
                zodiacOf(Store.meField(a, "birthday")), "选好生日自动算");
        rStar.row.setOnClickListener(null);
        rBirth.row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                pickDate(rBirth, new Runnable() {
                    @Override public void run() {
                        rStar.set(zodiacOf(rBirth.text));
                    }
                });
            }
        });

        final PickRow rRegion = pickRow(body, "地区",
                Store.meField(a, "region"), "点一下选省市");
        rRegion.row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Dialogs.choose(a, t, "你的地区", Dialogs.regions(),
                        rRegion.text, new Dialogs.Pick() {
                            @Override public void onPick(String s) {
                                rRegion.set(s);
                            }
                        });
            }
        });

        final PickRow rGender = pickRow(body, "性别",
                Store.meField(a, "gender"), "选一个，或先不展示");
        rGender.row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Dialogs.choose(a, t, "你的性别", GENDERS, rGender.text,
                        new Dialogs.Pick() {
                            @Override public void onPick(String s) {
                                rGender.set(s);
                            }
                        });
            }
        });

        final EditText eSign = field(body, "个性签名",
                Store.meField(a, "signature"), "写一句此刻的心情");

        TextView save = primaryButton("保存我的资料");
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String s = eName.getText().toString().trim();
                Store.setUserNickname(a, s);
                Store.setMeField(a, "birthday", rBirth.text);
                Store.setMeField(a, "region", rRegion.text);
                Store.setMeField(a, "zodiac", zodiacOf(rBirth.text));
                Store.setMeField(a, "gender", rGender.text);
                Store.setMeField(a, "signature",
                        eSign.getText().toString().trim());
                fillUserAvatar(slot);
                host.toast("我的资料已保存");
                if (closeOnSave) host.backToLevelOne();
            }
        });
        body.addView(save);
    }

    /** Constellation from a 「M月d日」 birthday; empty when unset. */
    private static String zodiacOf(String s) {
        if (s == null) return "";
        Matcher m = Pattern.compile("(\\d{1,2})\\s*月\\s*(\\d{1,2})")
                .matcher(s);
        if (!m.find()) return "";
        int month, day;
        try {
            month = Integer.parseInt(m.group(1));
            day = Integer.parseInt(m.group(2));
        } catch (Exception e) {
            return "";
        }
        if (month < 1 || month > 12 || day < 1 || day > 31) return "";
        int[] cut = { 20, 19, 21, 20, 21, 22, 23, 23, 23, 24, 23, 22 };
        int i = month - 1;
        if (day < cut[i]) i = (i + 11) % 12;
        return ZODIACS[i];
    }

    // --------------------------------------------------------- 资料 / 其他
    private void fillOther(LinearLayout body) {
        JSONArray arr = Store.conversations(a);
        TextView tally = Ui.text(a, "共 " + arr.length() + " 个对话",
                12, t.text, true);
        tally.setPadding(dp(4), dp(14), 0, dp(8));
        body.addView(tally);

        for (int n = 0; n < arr.length(); n++) {
            JSONObject o = arr.optJSONObject(n);
            if (o == null) continue;
            final String id = o.optString("id", "");
            if (id.length() == 0) continue;
            final String name = Store.botName(a, id);
            String title = o.optString("title", "新的对话");

            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Glass.card(a, t, t.cardBg, dp(12)));
            row.setPadding(dp(12), dp(11), dp(12), dp(11));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(9);
            row.setLayoutParams(rlp);

            String face = Avatar.glyphOf(Store.botName(a, id), "星");
            row.addView(Avatar.makeFor(a, t, 42, face, t.primary, id));
            LinearLayout texts = new LinearLayout(a);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(12), 0, 0, 0);
            texts.addView(Ui.text(a, name, 14, t.text, true));
            TextView sub = Ui.text(a, "对话：" + title,
                    11, t.subText, false);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            sub.setPadding(0, dp(2), 0, 0);
            texts.addView(sub);
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(Ui.text(a, "›", 20, t.subText, false));
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    push(buildDetailPage(new Fill() {
                        @Override public void fill(LinearLayout b) {
                            fillBotEdit(b, id);
                        }
                    }, false, ""), name, "编辑这位角色的资料", 0, 2, true);
                }
            });
            Ui.press(row);
            body.addView(row);
        }
        if (arr.length() == 0) {
            body.addView(infoCard("还没有对话，回到消息页新建一个就有了。"));
        }
    }

    /** The per-conversation card: same fields as the avatar menu, editable. */
    private void fillBotEdit(final LinearLayout body, final String convId) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(Glass.card(a, t, t.cardBg, dp(14)));
        card.setPadding(dp(16), dp(20), dp(16), dp(18));
        final FrameLayout slot = new FrameLayout(a);
        slot.removeAllViews();
        slot.addView(Avatar.makeFor(a, t, 70, Avatar.glyphOf(Store.botName(a, convId), "星"), t.primary, convId),
                new FrameLayout.LayoutParams(dp(70), dp(70)));
        slot.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                host.pickBotAvatarFor(convId);
            }
        });
        card.addView(slot);
        TextView change = Ui.text(a, "点击更换她的头像",
                12, t.primary, true);
        change.setPadding(0, dp(10), 0, 0);
        change.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                host.pickBotAvatarFor(convId);
            }
        });
        card.addView(change);
        body.addView(card);

        final EditText eName = field(body, "姓名",
                Store.botName(a, convId), "她的名字");
        final String birthday = Store.botField(a, convId, "birthday");
        final PickRow rBirth = pickRow(body, "生日", birthday,
                "点一下选日期");
        final PickRow rStar = pickRow(body, "星座",
                BotProfile.zodiac(birthday), "选好生日自动算");
        rStar.row.setOnClickListener(null);
        rBirth.row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                pickIsoDate(rBirth, new Runnable() {
                    @Override public void run() {
                        rStar.set(BotProfile.zodiac(rBirth.text));
                    }
                });
            }
        });

        String cardGender = "";
        try {
            org.json.JSONObject perCard = PersonaCard.byConv(a, convId);
            if (perCard != null) cardGender = perCard.optString("gender", "");
        } catch (Exception ignored) {}
        final PickRow rGender = pickRow(body, "性别",
                cardGender.length() > 0 ? cardGender
                        : Store.botField(a, convId, "gender"),
                "选一个，或先不展示");
        rGender.row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Dialogs.choose(a, t, "她的性别", GENDERS, rGender.text,
                        new Dialogs.Pick() {
                            @Override public void onPick(String s) {
                                rGender.set(s);
                            }
                        });
            }
        });

        final EditText eSign = field(body, "个性签名",
                Store.botField(a, convId, "signature"), "她挂在心里的一句话");
        // Shown on her profile card; the signature moved up under her name.
        final PickRow rMet = pickRow(body, "认识日期",
                Store.botField(a, convId, "metdays"), "点一下选认识那天");
        rMet.row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickIsoDate(rMet); }
        });

        TextView save = primaryButton("保存她的资料");
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String name = eName.getText().toString().trim();
                if (name.length() > 0) {
                    Store.setBotName(a, convId, name);
                    Store.renameConversation(a, convId, name);
                }
                Store.setBotField(a, convId, "birthday", rBirth.text);
                Store.setBotField(a, convId, "zodiac",
                        BotProfile.zodiac(rBirth.text));
                Store.setBotField(a, convId, "signature",
                        eSign.getText().toString().trim());
                Store.setBotField(a, convId, "metdays", rMet.text);
                Store.setBotField(a, convId, "gender", rGender.text);
                try {
                    org.json.JSONObject perCard = PersonaCard.byConv(a, convId);
                    if (perCard != null) {
                        perCard.put("gender", rGender.text);
                        PersonaCard.save(a, perCard);
                    }
                } catch (Exception ignored) {}
                host.toast("资料已保存");
                if (closeOnSave) host.backToLevelOne();
                else pop();
            }
        });
        body.addView(save);
    }

    // ------------------------------------------------- 个性装扮 / 气泡装扮
    private void fillBubbleStyle(final LinearLayout body) {
        body.addView(infoCard("下面这一张是当前的「样式 + 形状」组合。"
                + "样式管颜色和描边，形状管轮廓，两样可以任意搭配，"
                + "聊天页里已经发过的消息也会跟着变。"));
        body.addView(bubblePreview());

        body.addView(section("样式"));
        bubbleGrid(body, false);
        body.addView(section("形状"));
        bubbleGrid(body, true);

        TextView reset = outlineButton("恢复默认气泡");
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                BubbleStyle.set(a, 0);
                BubbleShape.set(a, 1);
                host.toast("已经换回默认气泡");
                refreshDetail(1, 2);
            }
        });
        body.addView(reset);
    }

    /** One live preview of the exact combination the chat page will draw. */
    private View bubblePreview() {
        final int s = BubbleStyle.current(a);
        final int sh = BubbleShape.current(a);
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.card(a,
                BubbleStyle.paleMine(a) ? 0xFF20303C : t.inputBg,
                0, dp(14)));
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(12);
        card.setLayoutParams(clp);
        card.addView(Ui.text(a, "正在使用 · " + BubbleStyle.NAMES[s]
                + " + " + BubbleShape.NAMES[sh], 12, t.primary, true));

        LinearLayout herRow = new LinearLayout(a);
        herRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(11);
        herRow.setLayoutParams(hlp);
        TextView her = Ui.text(a, "今天也要开开心心呀", 12,
                BubbleStyle.textColorAt(s, a, t, false), false);
        her.setBackground(BubbleStyle.bubbleAtShape(s, sh, a, t, false,
                dp(14), dp(4)));
        her.setPadding(dp(11), dp(8), dp(11), dp(8));
        herRow.addView(her);
        card.addView(herRow);

        LinearLayout myRow = new LinearLayout(a);
        myRow.setOrientation(LinearLayout.HORIZONTAL);
        myRow.setGravity(Gravity.END);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(9);
        myRow.setLayoutParams(mlp);
        TextView mine = Ui.text(a, "好呀，一起去看海", 12,
                BubbleStyle.textColorAt(s, a, t, true), false);
        mine.setBackground(BubbleStyle.bubbleAtShape(s, sh, a, t, true,
                dp(14), dp(4)));
        mine.setPadding(dp(11), dp(8), dp(11), dp(8));
        myRow.addView(mine);
        card.addView(myRow);
        return card;
    }

    /** Compact 4-column picker, four to eight times shorter than a card list. */
    private void bubbleGrid(LinearLayout body, final boolean shapes) {
        final int n = shapes ? BubbleShape.count() : BubbleStyle.count();
        for (int i = 0; i < n; i += 4) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(7);
            row.setLayoutParams(rlp);
            for (int j = i; j < Math.min(i + 4, n); j++) {
                View chip = bubbleChip(shapes, j);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (j > i) cp.leftMargin = dp(6);
                chip.setLayoutParams(cp);
                row.addView(chip);
            }
            // Keep the last row's cells the same width as the others.
            for (int j = Math.min(i + 4, n); j < i + 4; j++) {
                View spacer = new View(a);
                LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                        0, 1, 1f);
                sp.leftMargin = dp(6);
                row.addView(spacer, sp);
            }
            body.addView(row);
        }
    }

    private View bubbleChip(final boolean shapes, final int idx) {
        final boolean chosen = shapes
                ? BubbleShape.current(a) == idx
                : BubbleStyle.current(a) == idx;
        LinearLayout cell = new LinearLayout(a);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setBackground(Ui.card(a,
                chosen ? Ui.withAlpha(t.primary, 0x18) : t.cardBg,
                chosen ? t.primary : t.border, dp(12)));
        cell.setPadding(dp(7), dp(11), dp(7), dp(11));

        // The swatch is drawn with the *other* half of the pair still applied,
        // so a shape tile shows the current colour and a style tile shows the
        // current silhouette.
        Drawable face = shapes
                ? BubbleStyle.bubbleAtShape(BubbleStyle.current(a), idx,
                        a, t, true, dp(14), dp(4))
                : BubbleStyle.bubbleAtShape(idx, BubbleShape.current(a),
                        a, t, true, dp(14), dp(4));
        View swatch = new View(a);
        swatch.setBackground(face);
        swatch.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(30)));
        cell.addView(swatch);

        TextView label = Ui.text(a,
                shapes ? BubbleShape.NAMES[idx] : BubbleStyle.NAMES[idx],
                10, chosen ? t.primary : t.text, chosen);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);
        label.setPadding(0, dp(5), 0, 0);
        cell.addView(label);

        cell.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (chosen) return;
                if (shapes) {
                    BubbleShape.set(a, idx);
                    host.toast("气泡形状换成「" + BubbleShape.NAMES[idx] + "」啦");
                } else {
                    BubbleStyle.set(a, idx);
                    host.toast("气泡样式换成「" + BubbleStyle.NAMES[idx] + "」啦");
                }
                refreshDetail(1, 2);
            }
        });
        Ui.press(cell);
        return cell;
    }

    // -------------------------------------------------------- 个性装扮 / 主题
    private void fillTheme(LinearLayout body) {
        body.addView(section("自定义照片主题"));
        LinearLayout photo = new LinearLayout(a);
        photo.setOrientation(LinearLayout.VERTICAL);
        photo.setBackground(Glass.card(a, t, t.cardBg, dp(12)));
        photo.setPadding(dp(14), dp(12), dp(12), dp(12));
        Bitmap shot = Glass.has(a) ? Glass.wallpaper(a) : null;
        if (shot != null) {
            ImageView preview = new ImageView(a);
            preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            preview.setAdjustViewBounds(true);
            preview.setImageBitmap(shot);
            preview.setBackground(Ui.round(t.inputBg, dp(12)));
            photo.addView(preview, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        LinearLayout tools = new LinearLayout(a);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setPadding(0, dp(10), 0, 0);
        TextView pick = themedButton("上传本地照片", true);
        pick.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.pickBackground(); }
        });
        TextView reset = themedButton("恢复默认", false);
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.clearBackground(); }
        });
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        half.rightMargin = dp(8);
        tools.addView(pick, half);
        tools.addView(reset, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        photo.addView(tools);
        body.addView(photo);

        body.addView(section("选择主题色"));
        final int current = Theme.index(a);
        final boolean wallpaper = Glass.has(a);
        for (int i = 0; i < Theme.NAMES.length; i++) {
            final int idx = i;
            LinearLayout cell = new LinearLayout(a);
            cell.setOrientation(LinearLayout.HORIZONTAL);
            cell.setGravity(Gravity.CENTER_VERTICAL);
            cell.setBackground(Ui.card(a, t.cardBg,
                    (i == current && !wallpaper) ? t.primary : t.border, dp(12)));
            cell.setPadding(dp(12), dp(11), dp(12), dp(11));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(9);
            cell.setLayoutParams(lp);

            Theme pv = previewTheme(i);
            View swatch = new View(a);
            swatch.setBackground(Ui.softGradient(
                    new int[] { pv.accent, pv.primary }, dp(10)));
            swatch.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
            cell.addView(swatch);

            LinearLayout texts = new LinearLayout(a);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(12), 0, 0, 0);
            texts.addView(Ui.text(a, Theme.NAMES[i], 15, t.text, true));
            texts.addView(Ui.text(a, THEME_DESCS[i % THEME_DESCS.length],
                    11, t.subText, false));
            cell.addView(texts, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            if (i == current && !wallpaper) {
                cell.addView(Ui.pill(a, "使用中", t.primary,
                        Color.WHITE, 9, 4, 8));
            } else {
                cell.addView(Ui.text(a, "›", 18, t.subText, false));
            }
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (Theme.index(a) == idx) return;
                    Store.clearTint(a);
                    Theme.set(a, idx);
                    Theme.applyPreset(a, idx);
                    host.toast("已切换到「" + Theme.NAMES[idx] + "」");
                    host.reloadTheme();
                }
            });
            body.addView(cell);
        }
        // 日记大卡固定为跟随主题的玻璃效果，原来的大卡皮肤选择器已隐藏。

    }

    private static final String[] THEME_DESCS = {
        "清透冰蓝配雾白，夜里转深海底蓝",
        "雾蓝紫配薰衣草，夜里切成深靛月光白",
        "深海靛蓝配鎏金，夜里星光蓝",
        "浅灰青配松绿，夜里转墨绿浅青",
        "中性石墨灰，夜里纯黑冷白高光"
    };

    private Theme previewTheme(int i) {
        return Theme.palette(a, i);
    }

    // -------------------------------------------------------- 个性装扮 / 抽屉
    private void fillDrawer(LinearLayout body) {
        body.addView(section("封面"));
        body.addView(imagePicker(Ui.drawerCoverAspect(a), Store.drawerCoverPath(a),
                720, "选一张封面", "换一张封面",
                new Runnable() {
                    @Override public void run() { host.pickDrawerCover(); }
                },
                new Runnable() {
                    @Override public void run() { host.clearDrawerCover(); }
                }));

        body.addView(section("展示"));
        body.addView(showPreview());

        // One button: the album lists photos and clips side by side, so there
        // is no separate "go find a video in the files app" path.
        TextView pick = primaryButton("换画面");
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(10);
        pick.setLayoutParams(plp);
        pick.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.pickDrawerShow(); }
        });
        body.addView(pick);

        TextView clear = outlineButton("恢复默认（主题渐变）");
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(8);
        clear.setLayoutParams(clp);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.clearDrawerShow(); }
        });
        body.addView(clear);

        body.addView(infoCard("展示是顶栏下面那块 4:3 的画面。"
                + "点击播放视频，离开抽屉自动停下，建议 20 MB 以内。"));
    }

    /** 9:16 preview of what the drawer is showing right now. */
    private View showPreview() {
        String path = Store.drawerShowPath(a);
        String low = path.toLowerCase(java.util.Locale.US);
        boolean video = low.endsWith(".mp4") || low.endsWith(".webm")
                || low.endsWith(".3gp") || low.endsWith(".mkv");

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Glass.card(a, t, t.cardBg, dp(14)));
        card.setPadding(dp(10), dp(14), dp(10), dp(14));

        FrameLayout box = new FrameLayout(a);
        box.setBackground(Ui.softGradient(
                new int[] { t.primary, t.dark }, dp(12)));
        Bitmap shot = null;
        if (video) {
            shot = ProfileDrawer.firstFrame(path);
        } else if (path.length() > 0) {
            shot = Avatar.photo(path, 1200);
        }
        if (shot != null) {
            ImageView iv = new ImageView(a);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(shot);
            box.addView(iv, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        }
        card.addView(box, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(200)));

        TextView label = Ui.text(a, path.length() == 0
                ? "当前：主题渐变（还没设置）"
                : (video ? "当前：视频 · 点击播放" : "当前：图片"),
                11, t.subText, false);
        label.setPadding(0, dp(8), 0, 0);
        card.addView(label);
        return card;
    }

    private View imagePicker(float aspect, String path, int maxSide,
                             String emptyLabel, String filledLabel,
                             final Runnable pick, final Runnable clear) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Glass.card(a, t, t.cardBg, dp(14)));
        card.setPadding(dp(12), dp(12), dp(12), dp(12));

        final float ratio = Math.max(0.4f, aspect);
        final FrameLayout preview = new FrameLayout(a);
        preview.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(108)));
        preview.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int top,
                                                 int r, int b,
                                                 int ol, int ot, int or, int ob) {
                int w = r - l;
                if (w <= 0) return;
                int want = Math.round(w / ratio);
                ViewGroup.LayoutParams lp = v.getLayoutParams();
                if (lp != null && lp.height != want) {
                    lp.height = want;
                    v.setLayoutParams(lp);
                }
            }
        });
        preview.setBackground(Glass.header(a, t));
        preview.setClipToOutline(true);
        preview.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(10));
            }
        });

        Bitmap photo = path.length() > 0 ? Avatar.photo(path, maxSide) : null;
        if (photo != null) {
            ImageView iv = new ImageView(a);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(photo);
            preview.addView(iv, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        } else {
            TextView blank = Ui.text(a, emptyLabel, 12, 0xFFD8E8FA, false);
            blank.setGravity(Gravity.CENTER);
            preview.addView(blank, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        }
        card.addView(preview);

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(10), 0, 0);
        TextView choose = Ui.text(a, photo == null ? emptyLabel : filledLabel,
                12, Color.WHITE, true);
        choose.setGravity(Gravity.CENTER);
        choose.setBackground(Ui.softGradient(
                new int[] { t.accent, t.primary }, dp(12)));
        choose.setPadding(dp(18), dp(9), dp(18), dp(9));
        choose.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pick.run(); }
        });
        row.addView(choose);

        if (photo != null) {
            TextView reset = Ui.text(a, "恢复默认", 12, t.subText, false);
            reset.setGravity(Gravity.CENTER);
            reset.setBackground(Ui.outlineChip(t.inputBg, t.border, dp(8)));
            reset.setPadding(dp(12), dp(6), dp(12), dp(6));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.leftMargin = dp(10);
            reset.setLayoutParams(rlp);
            reset.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { clear.run(); }
            });
            row.addView(reset);
        }
        card.addView(row);
        return card;
    }

    /** Replace the avatar circle inside the slot with the current one. */
    private void fillUserAvatar(FrameLayout slot) {
        slot.removeAllViews();
        View av = Avatar.makeUser(a, t, 76);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(76), dp(76));
        slot.addView(av, lp);
    }

    /** The main 角色 — the face on the home header and in the drawer. */
    private void fillMainAvatar(FrameLayout slot) {
        slot.removeAllViews();
        View av = Avatar.make(a, t, 76, "星", t.primary);
        slot.addView(av, new FrameLayout.LayoutParams(dp(76), dp(76)));
    }

    /**
     * A row of frame swatches for one identity. Each swatch is the real face
     * with that frame, so the choice reads without a legend; the unused ones
     * sit at 45% so the current pick is obvious without an extra badge.
     */
    private View frameStrip(final String who, final String glyph,
                            final Runnable onChanged) {
        LinearLayout wrap = new LinearLayout(a);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER_HORIZONTAL);
        wrap.setPadding(0, dp(14), 0, 0);

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);

        final java.util.List<Integer> styles = new java.util.ArrayList<Integer>();
        styles.add(0);
        styles.add(FramedAvatar.GRADIENT);
        String[] assets = FramedAvatar.assetFrames(a);
        for (int i = 0; i < assets.length; i++) {
            styles.add(FramedAvatar.ASSET_BASE + i);
        }

        final java.util.List<View> swatches = new java.util.ArrayList<View>();
        int selected = Store.avatarFrame(a, who);
        for (int i = 0; i < styles.size(); i++) {
            final int style = styles.get(i);
            FrameLayout cell = new FrameLayout(a);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    dp(50), dp(50));
            clp.rightMargin = dp(8);
            cell.setLayoutParams(clp);
            View sw = Avatar.preview(a, t, 44, glyph, t.primary, who, style);
            sw.setAlpha(style == selected ? 1f : 0.45f);
            cell.addView(sw, new FrameLayout.LayoutParams(dp(44), dp(44),
                    Gravity.CENTER));
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Store.setAvatarFrame(a, who, style);
                    for (int j = 0; j < swatches.size(); j++) {
                        swatches.get(j).setAlpha(
                                styles.get(j) == style ? 1f : 0.45f);
                    }
                    if (onChanged != null) onChanged.run();
                    host.toast(style == 0 ? "已取消头像框" : "头像框换好啦");
                }
            });
            swatches.add(sw);
            row.addView(cell);
        }
        // Six frames no longer fit on a phone: the row has to scroll, or the
        // last ones are simply clipped off the edge and look missing.
        android.widget.HorizontalScrollView hs =
                new android.widget.HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        hs.setFillViewport(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        // Full width: the column centres its children, and a wrap_content
        // scroller wider than the card got centred right off the left edge.
        hs.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        // Full width: the column centres its children, and a wrap_content
        // scroller wider than the card got centred right off the left edge.
        hs.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        hs.addView(row, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        wrap.addView(hs);

        TextView note = Ui.text(a, "点头像框预览即可切换，左右滑动看更多",
                11, t.subText, false);
        note.setPadding(0, dp(6), 0, 0);
        wrap.addView(note);
        return wrap;
    }

    // ---------------------------------------------------------- 通用 / 存储
    private void fillStorage(LinearLayout body) {
        body.addView(infoCard("聊天图片、说说配图等看过的图片会缓存在"
                + "这台手机上，方便下次快速打开。存得多了可以清掉，"
                + "聊天记录和说说文字都不受影响，只是下次看会重新加载。"));
        final TextView cacheBtn = outlineButton("清除图片缓存 · 统计中…");
        new Thread(new Runnable() {
            @Override public void run() {
                final String pretty = ImageStore.pretty(ImageStore.size(a));
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        cacheBtn.setText("清除图片缓存 · " + pretty);
                    }
                });
            }
        }).start();
        cacheBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Dialogs.confirm(a, t, "清除图片缓存？",
                        "只删已经下载的图片，下次看会重新下载。",
                        "清除", new Runnable() {
                            @Override public void run() {
                                cacheBtn.setEnabled(false);
                                new Thread(new Runnable() {
                                    @Override public void run() {
                                        ImageStore.clear(a);
                                        a.runOnUiThread(new Runnable() {
                                            @Override public void run() {
                                                cacheBtn.setEnabled(true);
                                                cacheBtn.setText("清除图片缓存 · 0 B");
                                                host.toast("图片缓存清掉了");
                                            }
                                        });
                                    }
                                }).start();
                            }
                        });
            }
        });
        body.addView(cacheBtn);
    }

    // ------------------------------------------------------ 通用 / 后台收消息
    private void fillBackground(LinearLayout body) {
        body.addView(infoCard(
                "她主动说话由这台手机自己定时生成。常驻一条静默通知，"
                + "熄屏后也能按时醒来；如果系统仍然清理后台，"
                + "请把电池优化设为「不优化」，并允许自启动、在最近任务里锁定织星。"));
        final TextView state = (TextView) infoCard("");
        body.addView(state);
        final Runnable refresh = new Runnable() {
            @Override public void run() {
                long last = Store.lastInboxPull(a);
                String ago = last <= 0 ? "还没有成功触发过"
                        : (Math.max(0, System.currentTimeMillis() - last)
                                / 60000L) + " 分钟前";
                state.setText("本地定时：运行中"
                        + "\n上次触发：" + ago
                        + "\n后台保活：" + (Store.p(a).getBoolean("keepalive_on", true)
                                ? "开" : "关")
                        + "\n电池优化：" + (batteryWhitelisted()
                                ? "已允许后台" : "未允许（建议开启）"));
            }
        };
        refresh.run();
        root.postDelayed(refresh, 15000);

        final TextView allow = outlineButton("允许后台运行");
        allow.setTextColor(t.primary);
        allow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                requestBatteryWhitelist();
                root.postDelayed(refresh, 1500);
            }
        });
        body.addView(allow);

        final TextView keep = outlineButton("");
        final Runnable refreshKeep = new Runnable() {
            @Override public void run() {
                boolean on = Store.p(a).getBoolean("keepalive_on", true);
                keep.setText("常驻后台保活：" + (on ? "开（点此关闭）" : "关（点此开启）"));
            }
        };
        keep.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !Store.p(a).getBoolean("keepalive_on", true);
                Store.p(a).edit().putBoolean("keepalive_on", on).apply();
                KeepAliveService.sync(a);
                refreshKeep.run();
                refresh.run();
            }
        });
        refreshKeep.run();
        body.addView(keep);

        final TextView detail = outlineButton("打开应用详情 / 自启动设置");
        detail.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    a.startActivity(new Intent(
                            android.provider.Settings
                                    .ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + a.getPackageName())));
                } catch (Exception e) {
                    host.toast("打不开系统设置，去设置里搜「自启动」手动允许");
                }
            }
        });
        body.addView(detail);

        final TextView check = outlineButton("立刻触发一次本地消息检查");
        check.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                LocalScheduler.tick(a);
                root.postDelayed(refresh, 3000);
                host.toast("已触发一次本地检查，符合条件就会开口");
            }
        });
        body.addView(check);
    }

    private boolean batteryWhitelisted() {
        if (android.os.Build.VERSION.SDK_INT < 23) return true;
        try {
            android.os.PowerManager pm = (android.os.PowerManager)
                    a.getSystemService(android.content.Context.POWER_SERVICE);
            return pm == null
                    || pm.isIgnoringBatteryOptimizations(a.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    private void requestBatteryWhitelist() {
        if (android.os.Build.VERSION.SDK_INT < 23) return;
        try {
            Intent i = new Intent(android.provider.Settings
                    .ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + a.getPackageName()));
            a.startActivity(i);
            return;
        } catch (Exception ignored) {
        }
        try {
            a.startActivity(new Intent(android.provider.Settings
                    .ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (Exception e) {
            host.toast("这台机器不给直接跳转，请到系统设置里搜「电池优化」");
        }
    }

    // ------------------------------------------------------------- 关于
    private void fillAboutVersion(LinearLayout body) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(Ui.softGradient(
                new int[] { t.primary, t.dark }, dp(16)));
        card.setPadding(dp(18), dp(30), dp(18), dp(26));
        ImageView emblem = new ImageView(a);
        emblem.setImageResource(R.drawable.splash_emblem);
        emblem.setScaleType(ImageView.ScaleType.FIT_CENTER);
        card.addView(emblem, new LinearLayout.LayoutParams(dp(72), dp(72)));
        TextView name = Ui.text(a, "织星 · Weave Stars", 20, Color.WHITE, true);
        name.setPadding(0, dp(12), 0, dp(3));
        card.addView(name);
        TextView ver = Ui.text(a, "版本 " + Store.VERSION,
                13, 0xFFD8E8FA, true);
        card.addView(ver);
        body.addView(card);

        body.addView(section("构建信息"));
        body.addView(infoCard("版本号：" + Store.VERSION
                + "\n大版本：1.0.x（本地版）"
                + "\n包名：com.weavestars.app"

                + "\n数据：全部保存在本机，备份包放在手机 Download"));
        // Diagnostics, always shown: "no record" is information too. A Java
        // handler cannot see ANRs or low-memory kills, so the system's own
        // exit history is printed next to it.
        String crash = Crash.summary(a);
        String exits = Crash.exitHistory(a);
        StringBuilder diag = new StringBuilder();
        diag.append(crash.length() > 0
                ? "最近一次异常：\n" + crash
                : "最近一次异常：没有记录");
        if (exits.length() > 0) {
            diag.append("\n\n最近几次退出：\n").append(exits);
        }
        body.addView(section("运行记录"));
        body.addView(infoCard(diag.toString()));
    }

    private void fillAboutLog(LinearLayout body) {
        body.addView(aboutBlock("1.0.88 · 测试版",
                "当前版本为测试版，暂时轮空。"));
    }
    private void fillAboutAndroid(LinearLayout body) {
        body.addView(aboutBlock("最低支持",
                "Android 7.0 Nougat（API 24）及以上。"));
        body.addView(aboutBlock("适配目标",
                "以 Android 9（API 28）为适配基准，"
                + "兼容更高版本的 Android 系统。"));
        body.addView(aboutBlock("新系统",
                "Android 11 及以上使用 IME inset 跟随软键盘；"
                + "更早的版本走兼容的 resize 通道。深色状态栏、手势导航条"
                + "和刘海屏都做了沉浸适配。"));
        body.addView(aboutBlock("需要注意",
                "国产 ROM 的「强制停止」会连闹钟一起取消，"
                + "详见「通用 › 后台收消息」。"));
    }

    private void fillAboutFeatures(LinearLayout body) {
        body.addView(aboutBlock("自己创建角色",
                "在「动态 › 织星bot › 角色人格卡」里新建角色、"
                + "填写人设与音色提示词，消息页会自动出现对应对话。"));
        body.addView(aboutBlock("聊天",
                "支持文字、图片、表情、引用回复、语音与联网搜索；"
                + "长按气泡可复制、选择、回复或切换气泡装扮。"
                + "角色会按人设回复，并记住本机保存的对话与记忆。"));
        body.addView(aboutBlock("群聊",
                "在消息页自己创建群聊，把已创建的角色拉进群里一起说话，"
                + "也可以让角色定时主动发言。"));
        body.addView(aboutBlock("说说与日记",
                "角色会按各自的设定写日记、发说说；你也能发布图文。"
                + "日记按角色分卡片、按日期翻页，照片缓存在本机。"));
        body.addView(aboutBlock("个性装扮",
                "自定义照片墙纸与 5 套主题（冰蓝 Iris、仲夏夜之梦、鲸落沧溟、晨雾青灰、深夜黑，"
                + "夜色由抽屉的月亮按钮单独切换）、抽屉封面与展示画面，"
                + "以及 8 套气泡样式和 4 种形状，默认海盐蓝配胶囊。"));
        body.addView(aboutBlock("资料",
                "你的资料与每个角色各自的资料分开保存；"
                + "生日、地区、星座、性别都点选，不弹键盘。"));
        body.addView(aboutBlock("模型接口与隐私",
                "在「动态 › 织星bot › 模型接口」自填 OpenAI 兼容地址与 API Key；"
                + "语音可单独配接口，自动识别 MiMo、Breeze 微风蓝、火山豆包与 OpenAI 兼容协议，"
                + "也支持任意格式订阅 Key。"
                + "这些信息只保存在这台手机上，聊天直接走你填的接口；"
                + "App 不含预设云端地址、密钥或管理后台。"));
    }

    private View aboutBlock(String title, String text) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Glass.card(a, t, t.cardBg, dp(12)));
        box.setPadding(dp(14), dp(12), dp(14), dp(13));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(9);
        box.setLayoutParams(lp);
        box.addView(Ui.text(a, title, 13, t.primary, true));
        TextView body = Ui.text(a, text, 12, t.text, false);
        body.setLineSpacing(dp(4), 1f);
        body.setPadding(0, dp(7), 0, 0);
        box.addView(body);
        return box;
    }

    // --------------------------------------------------------------- helpers
    private TextView themedButton(String label, boolean primary) {
        TextView tv = Ui.text(a, label, 12,
                primary ? Color.WHITE : t.primary, true);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(primary
                ? Ui.softGradient(new int[] { t.accent, t.primary }, dp(8))
                : Ui.card(a, t.inputBg, t.border, dp(8)));
        tv.setPadding(dp(10), dp(7), dp(10), dp(7));
        return tv;
    }

    private TextView section(String s) {
        TextView tv = Ui.text(a, s, 12, t.primary, true);
        tv.setPadding(0, dp(16), 0, dp(6));
        return tv;
    }

    private TextView hint(String s) {
        TextView tv = Ui.text(a, s, 11, t.subText, false);
        tv.setPadding(dp(4), dp(5), 0, 0);
        return tv;
    }

    // ------------------------------------------------------- pickers (资料)
    private static final String[] HOBBIES = {
        "听歌", "看番", "读书", "画画", "旅行", "摄影", "游戏", "做饭",
        "撸猫", "追剧", "跑步", "手作", "咖啡", "电影",
    };
    private static final String[] SKILLS = {
        "写代码", "做饭", "唱歌", "画画", "日语", "英语", "钢琴",
        "讲笑话", "安慰人", "拍照", "剪辑", "写作", "翻译", "设计",
    };
    private static final String[] ZODIACS = {
        "水瓶座", "双鱼座", "白羊座", "金牛座", "双子座", "巨蟹座",
        "狮子座", "处女座", "天秤座", "天蝎座", "射手座", "摩羯座"
    };
    static final String[] GENDERS = { "男", "女", "暂不展示" };
    private static final String[] CITIES = {
        "北京", "上海", "广州", "深圳", "杭州", "南京", "成都", "重庆",
        "武汉", "西安", "苏州", "天津", "长沙", "郑州", "青岛", "厦门",
        "合肥", "福州", "济南", "宁波", "东莞", "佛山", "无锡", "大连",
        "沈阳", "昆明", "南昌", "贵阳", "南宁", "太原", "石家庄", "哈尔滨",
        "珠海", "中山", "温州", "常州", "泉州", "海口", "兰州", "香港",
        "澳门", "台北", "国外", "暂不填写"
    };

    /** One label + tappable value row; the value is what gets saved. */
    private final class PickRow {
        final View row;
        final TextView value;
        final String hint;
        String text;

        PickRow(View row, TextView value, String hint, String text) {
            this.row = row;
            this.value = value;
            this.hint = hint;
            this.text = text;
        }

        void set(String v) {
            text = v == null ? "" : v;
            value.setText(text.length() == 0 ? hint : text);
            value.setTextColor(text.length() == 0 ? t.subText : t.text);
        }
    }

    private PickRow pickRow(LinearLayout parent, String label, String current,
                            String hint) {
        parent.addView(section(label));
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(Ui.card(a, t.cardBg, t.border, dp(10)));
        box.setPadding(dp(12), dp(11), dp(10), dp(11));

        String shown = current == null ? "" : current;
        TextView v = Ui.text(a, shown.length() == 0 ? hint : shown, 13,
                shown.length() == 0 ? t.subText : t.text, false);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(v, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(Ui.text(a, "▾", 11, t.subText, false));
        parent.addView(box, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return new PickRow(box, v, hint, shown);
    }

    private void pickDate(final PickRow r) { pickDate(r, null); }

    private void pickDate(final PickRow r, final Runnable after) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        Matcher m = Pattern.compile("(\\d{1,2})\\s*月\\s*(\\d{1,2})")
                .matcher(r.text);
        if (m.find()) {
            c.set(java.util.Calendar.MONTH,
                    Math.max(0, Math.min(11,
                            Integer.parseInt(m.group(1)) - 1)));
            c.set(java.util.Calendar.DAY_OF_MONTH,
                    Math.max(1, Math.min(31,
                            Integer.parseInt(m.group(2)))));
        }
        new android.app.DatePickerDialog(a,
                new android.app.DatePickerDialog.OnDateSetListener() {
                    @Override public void onDateSet(
                            android.widget.DatePicker view,
                            int year, int month, int day) {
                        r.set((month + 1) + "月" + day + "日");
                        if (after != null) after.run();
                    }
                }, c.get(java.util.Calendar.YEAR),
                c.get(java.util.Calendar.MONTH),
                c.get(java.util.Calendar.DAY_OF_MONTH)).show();
    }

    /** The per-conversation card stores birthdays as yyyy-MM-dd. */
    private void pickIsoDate(final PickRow r) { pickIsoDate(r, null); }

    private void pickIsoDate(final PickRow r, final Runnable after) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        try {
            if (r.text.length() >= 10) {
                c.set(Integer.parseInt(r.text.substring(0, 4)),
                        Integer.parseInt(r.text.substring(5, 7)) - 1,
                        Integer.parseInt(r.text.substring(8, 10)));
            }
        } catch (Exception ignored) {
        }
        new android.app.DatePickerDialog(a,
                new android.app.DatePickerDialog.OnDateSetListener() {
                    @Override public void onDateSet(
                            android.widget.DatePicker view,
                            int y, int m, int d) {
                        r.set(String.format(Locale.US, "%04d-%02d-%02d",
                                y, m + 1, d));
                        if (after != null) after.run();
                    }
                }, c.get(java.util.Calendar.YEAR),
                c.get(java.util.Calendar.MONTH),
                c.get(java.util.Calendar.DAY_OF_MONTH)).show();
    }

    private void pickRegion(final PickRow r) {
        String current = r.text;
        String province = current.split("\\s+")[0];
        Dialogs.choose(a, t, "她在哪里", Dialogs.regions(), province,
                new Dialogs.Pick() {
                    @Override public void onPick(final String pv) {
                        final String rest = r.text.startsWith(pv)
                                ? r.text.substring(pv.length()).trim() : "";
                        Dialogs.prompt(a, t, "具体到城市（可留空）", rest,
                                "比如 深圳", new Dialogs.Text() {
                                    @Override public void onText(String city) {
                                        r.set(city.length() == 0
                                                ? pv : pv + " " + city);
                                    }
                                });
                    }
                });
    }

    private EditText field(LinearLayout parent, String label, String value,
                           String hint) {
        parent.addView(section(label));
        return styledField(parent, value, hint);
    }

    private String value(EditText e, String fallback) {
        String s = e.getText().toString().trim();
        return s.length() == 0 ? fallback : s;
    }

    private EditText styledField(LinearLayout parent, String value,
                                 String hint) {
        EditText et = new EditText(a);
        et.setText(value);
        et.setHint(hint);
        et.setHintTextColor(t.subText);
        et.setTextSize(13);
        et.setSingleLine(true);
        et.setTextColor(t.text);
        et.setBackground(Ui.card(a, t.cardBg, t.border, dp(8)));
        et.setPadding(dp(12), dp(9), dp(12), dp(9));
        parent.addView(et, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return et;
    }

    private TextView primaryButton(String label) {
        TextView tv = Ui.text(a, label, 14, Color.WHITE, true);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(Ui.softGradient(
                new int[] { t.accent, t.primary }, dp(8)));
        tv.setPadding(dp(14), dp(8), dp(14), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView dangerButton(String label) {
        TextView tv = Ui.text(a, label, 14, 0xFFD0454B, true);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(Ui.card(a, t.cardBg, 0xFFF0C9CB, dp(8)));
        tv.setPadding(dp(14), dp(8), dp(14), dp(8));
        return tv;
    }

    private TextView outlineButton(String label) {
        TextView tv = Ui.text(a, label, 12, t.primary, false);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(Ui.card(a, t.cardBg, t.border, dp(8)));
        tv.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        tv.setLayoutParams(lp);
        return tv;
    }

    private View infoCard(String s) {
        TextView tv = Ui.text(a, s, 12, t.subText, false);
        tv.setLineSpacing(dp(4), 1f);
        tv.setBackground(Ui.card(a, t.inputBg, 0, dp(8)));
        tv.setPadding(dp(13), dp(9), dp(13), dp(9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private int dp(int v) { return Ui.dp(a, v); }
}
