package com.weavestars.app;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 日记, two levels since 3.4.2.
 *
 * Level 1 is a conversation-style list: one card per 角色, ordered by her
 * most recent entry, showing her face, name, 篇数 / 天数 and the exact minute
 * of that last entry. Level 2 is the old date rail + ruled-paper entries, but
 * filtered to the one you tapped — the entry card itself is unchanged.
 *
 * Both levels share {@link DiarySkin}, so choosing a card background in
 * 设置 › 个性装扮 › 主题 repaints the whole diary at once.
 */
public class DiaryPage implements Page {

    private final Page.Host host;
    private final Activity a;
    private final Theme t;

    private final FrameLayout root;
    private final View overview;
    private final View detailView;
    private LinearLayout peopleList;
    private LinearLayout railBox;
    private TextView statusView;
    private TextView detailTitle;
    private TextView detailStatus;
    private LinearLayout rail;
    private LinearLayout feed;
    private PullRefreshLayout pull;
    private PullRefreshLayout detailPull;
    /** Holds the rail+feed row. The loading skeleton lives in the feed
     *  column, so the date rail is never covered. */
    private FrameLayout detailBody;
    private View loadingView;
    private final Map<String, View> dateViews = new HashMap<String, View>();
    private final List<String> dates = new ArrayList<String>();

    // ------------------------------------------------------------- animation
    private static final int TRANS_MS = 260;
    private static final long MIN_LOADING_MS = 340L;
    private boolean animating = false;
    private long loadingShownAt = 0L;
    private long lastTabFadeAt = 0L;
    /** A single pending hide; rapid date taps must not stack up callbacks. */
    private final Runnable hideLoading = new Runnable() {
        @Override public void run() {
            if (loadingView == null) return;
            loadingView.animate().cancel();
            loadingView.animate().alpha(0f).setDuration(170)
                    .withEndAction(new Runnable() {
                        @Override public void run() {
                            if (loadingView != null)
                                loadingView.setVisibility(View.GONE);
                            // 骨架是半透明纸质卡，正文若此刻已淡入就会从灰条
                            // 底下透出来（刷新时的「条形压字」）。所以正文
                            // 只在骨架彻底 GONE 之后才由这个回调淡入。
                            Runnable r = afterLoadingHidden;
                            afterLoadingHidden = null;
                            if (r != null) r.run();
                        }
                    }).start();
        }
    };
    /** Runs once the skeleton is gone — reveals freshly loaded content. */
    private Runnable afterLoadingHidden;

    private boolean indexLoaded = false;
    private boolean personLoaded = false;
    private boolean loading = false;
    private boolean quiet = false;
    private boolean inDetail = false;
    private String detailKey = "";
    private String selectedDate = "";
    private int totalEntries = 0;
    private long lastLoadAt = 0L;
    /** avatar_ver seen at the last onShow; a swapped face must repaint the head. */
    private long avatarVer = -1L;
    /** Old gateway: no /diary?author= yet, so aggregate the days ourselves. */
    private boolean legacyMode = false;
    private final List<String> legacyDates = new ArrayList<String>();
    private final Map<String, JSONArray> legacyEntries =
            new HashMap<String, JSONArray>();

    public DiaryPage(Page.Host host) {
        this.host = host;
        this.a = host.activity();
        this.t = host.theme();

        root = new FrameLayout(a);
        overview = buildOverview();
        detailView = buildDetail();
        root.addView(overview, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(detailView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        detailView.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------- level 1
    private View buildOverview() {
        LinearLayout page = new LinearLayout(a);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackground(Glass.glassBackdrop(a, t));
        page.setPadding(dp(12), 0, dp(12), 0);

        LinearLayout titleLine = new LinearLayout(a);
        titleLine.setOrientation(LinearLayout.HORIZONTAL);
        titleLine.setGravity(Gravity.CENTER_VERTICAL);
        titleLine.setPadding(dp(4), dp(12), dp(4), dp(8));
        titleLine.addView(Ui.text(a, "日记本", 14, t.text, true),
                new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        statusView = Ui.text(a, "正在读取…", 11, t.subText, false);
        statusView.setSingleLine(true);
        statusView.setPadding(dp(8), 0, 0, 0);
        titleLine.addView(statusView);

        peopleList = new LinearLayout(a);
        peopleList.setOrientation(LinearLayout.VERTICAL);
        peopleList.setPadding(dp(2), dp(2), dp(2), dp(104) + Ui.navInset(a));
        // The title line used to be pinned above the list. It now scrolls with
        // it, so the whole page travels up under the floating top bar and
        // melts into the bar's live blur.
        overviewColumn = new LinearLayout(a);
        overviewColumn.setOrientation(LinearLayout.VERTICAL);
        overviewColumn.addView(titleLine);
        overviewColumn.addView(peopleList);
        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.addView(overviewColumn, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        pull = new PullRefreshLayout(a, scroll, t);
        pull.setOnRefresh(new PullRefreshLayout.OnRefresh() {
            @Override public void onRefresh() {
                indexLoaded = false;
                quiet = false;
                loadIndex();
            }
        });
        page.addView(pull, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        return page;
    }

    /** The scrolling column of level 1: title line + the people cards. */
    private LinearLayout overviewColumn;
    /** Level 2's own page, padded down by the floating bar's height. */
    private LinearLayout detailPage;
    private int topInset;

    @Override public void onNavInsetChanged() {
        int nav = Ui.navInset(a);
        if (peopleList != null)
            peopleList.setPadding(dp(2), dp(2), dp(2), dp(104) + nav);
        if (railBox != null)
            railBox.setPadding(0, dp(4), dp(6), dp(8) + nav);
        if (feed != null) feed.setPadding(0, 0, 0, dp(104) + nav);
    }

    @Override public void setTopInset(int px) {
        if (px == topInset) return;
        topInset = px;
        if (overviewColumn != null) overviewColumn.setPadding(0, px, 0, 0);
        // Level 2 keeps its own bar under the app bar, so it only needs to
        // start below it — nothing scrolls under the app bar there.
        if (detailPage != null) detailPage.setPadding(dp(12), px + dp(12),
                dp(12), 0);
    }

    /**
     * One big card per 角色, laid out exactly like a 动态 post: a head with
     * her face, name and time, a roomy content block, then a footer row. Only
     * the facts already on the card are shown — no diary prose is pulled in —
     * but they get the same typographic hierarchy as the feed.
     */
    private View makePersonCard(final JSONObject p) {
        final String key = p.optString("key", "phone");
        final String wk = "phone".equals(key) ? firstWho() : key;
        final String conv = Store.convForKind(a, wk);
        String name = Store.botName(a, conv);
        int count = p.optInt("count", 0);
        int days = p.optInt("days", 0);
        String last = p.optString("last", "");

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(DiarySkin.person(a, t));
        // The hand-drawn foot takes space at the bottom of the plate; keep
        // the stats and footer text clear of it.
        card.setPadding(dp(14), dp(15), dp(14), dp(18));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(12);
        card.setLayoutParams(cp);

        // ---- head: avatar / name / minute-accurate last entry ----
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        // Her face opens the same profile card a conversation does.
        String faceGlyph = name.length() > 0 ? name.substring(0, 1) : "星";
        View face = Avatar.makeFor(a, t, 38, faceGlyph, t.primary, conv);
        face.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                BotProfile.show(a, t, conv,
                        new Runnable() {
                            @Override public void run() {
                                host.openBotEdit(conv);
                            }
                        },
                        new Runnable() {
                            @Override public void run() {
                                host.pickBotAvatarFor(conv);
                            }
                        });
            }
        });
        Ui.press(face);
        head.addView(face);

        LinearLayout names = new LinearLayout(a);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(dp(10), 0, 0, 0);
        LinearLayout titleRow = new LinearLayout(a);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView nameTv = Ui.text(a, name, 14, t.primary, true);
        nameTv.setSingleLine(true);
        nameTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleRow.addView(nameTv);
        long epoch = p.optLong("ts_epoch", 0);
        if (epoch > 0 && System.currentTimeMillis() / 1000 - epoch < 600) {
            TextView fresh = Ui.text(a, "  刚刚更新", 10, t.primary, true);
            titleRow.addView(fresh);
        }
        names.addView(titleRow);
        TextView when = Ui.text(a,
                last.length() == 0 ? "还没写过日记" : "最近 " + shortTime(last),
                10, t.subText, false);
        names.addView(when);
        head.addView(names, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(head);

        // ---- content: the two numbers, given room to breathe ----
        LinearLayout stats = new LinearLayout(a);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setGravity(Gravity.CENTER_VERTICAL);
        stats.setPadding(0, dp(16), 0, dp(14));
        // The divider sits a little LEFT of centre: the left number is
        // shorter, so a 50/50 split read as lopsided. 0.9 / 1.1 moves the
        // line about 15dp left while keeping both numbers comfortably
        // centred in their own column.
        stats.addView(statBlock(String.valueOf(count), "篇", "写下的日记",
                0.9f));
        View split = new View(a);
        split.setBackground(Ui.round(t.border, dp(1)));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                dp(1), dp(38));
        sp.leftMargin = dp(4);
        sp.rightMargin = dp(4);
        stats.addView(split, sp);
        stats.addView(statBlock(String.valueOf(days), "天", "有日记的日子",
                1.1f));
        card.addView(stats);

        // ---- footer: one action row, like the feed's 赞/评论/转发 ----
        card.addView(Ui.divider(a, t.border, 1));
        LinearLayout foot = new LinearLayout(a);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(0, dp(9), 0, 0);
        foot.addView(Ui.text(a, "查看她的日记", 12, t.primary, true),
                new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        foot.addView(Ui.text(a, count + " 篇 · " + days + " 天",
                11, t.subText, false));
        foot.addView(Ui.text(a, "  ›", 15, t.subText, false));
        card.addView(foot);

        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openPerson(key); }
        });
        Ui.press(card);
        return card;
    }

    /** A big number, its unit and a caption: the content block of a card. */
    private View statBlock(String number, String unit, String caption,
                           float weight) {
        LinearLayout block = new LinearLayout(a);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setGravity(Gravity.CENTER_HORIZONTAL);
        block.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, weight));
        LinearLayout line = new LinearLayout(a);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.BOTTOM);
        line.addView(Ui.text(a, number, 27, t.primary, true));
        TextView u = Ui.text(a, unit, 12, t.subText, false);
        u.setPadding(dp(4), 0, 0, dp(4));
        line.addView(u);
        block.addView(line);
        TextView cap = Ui.text(a, caption, 10, t.subText, false);
        cap.setPadding(0, dp(3), 0, 0);
        block.addView(cap);
        return block;
    }

    /** "2026-11-15 16:08" → "11-15 16:08" (keep the year when it differs). */
    private String shortTime(String raw) {
        if (raw == null || raw.length() < 16) return raw == null ? "—" : raw;
        String year = String.valueOf(java.util.Calendar.getInstance()
                .get(java.util.Calendar.YEAR));
        boolean sameYear = raw.startsWith(year);
        return (sameYear ? "" : raw.substring(0, 5))
                + raw.substring(5, 16);
    }

    // ------------------------------------------------------------- level 2
    private View buildDetail() {
        LinearLayout page = new LinearLayout(a);
        detailPage = page;
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackground(Glass.glassBackdrop(a, t));
        page.setPadding(dp(12), topInset + dp(12), dp(12), 0);

        // 顶栏下面不再摆第二道工具栏：共享顶栏已经有标题，这一层只留日期
        // 标题和正文。detailTitle 仍保留为内部状态（列表页卡片会用到）。
        detailTitle = Ui.text(a, "她的日记", 15, t.text, true);
        detailTitle.setSingleLine(true);
        detailTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);

        LinearLayout titleLine = new LinearLayout(a);
        titleLine.setOrientation(LinearLayout.HORIZONTAL);
        titleLine.setGravity(Gravity.CENTER_VERTICAL);
        titleLine.setPadding(dp(4), dp(12), dp(4), dp(6));
        titleLine.addView(Ui.text(a, "按日期", 12, t.text, true),
                new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        detailStatus = Ui.text(a, "正在读取…", 11, t.subText, false);
        detailStatus.setSingleLine(true);
        detailStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleLine.addView(detailStatus);
        page.addView(titleLine);

        final int navPx = Ui.navInset(a);
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.HORIZONTAL);

        railBox = new LinearLayout(a);
        railBox.setOrientation(LinearLayout.VERTICAL);
        railBox.setPadding(0, dp(4), dp(6), dp(8) + navPx);
        TextView railTitle = Ui.text(a, "日期", 10, t.subText, true);
        railTitle.setPadding(dp(9), 0, 0, dp(6));
        railBox.addView(railTitle);
        rail = new LinearLayout(a);
        rail.setOrientation(LinearLayout.VERTICAL);
        ScrollView railScroll = new ScrollView(a);
        railScroll.setVerticalScrollBarEnabled(false);
        railScroll.addView(rail, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        railBox.addView(railScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        body.addView(railBox, new LinearLayout.LayoutParams(
                dp(74), LinearLayout.LayoutParams.MATCH_PARENT));

        FrameLayout right = new FrameLayout(a);
        right.setPadding(dp(13), dp(4), dp(1), 0);
        feed = new LinearLayout(a);
        feed.setOrientation(LinearLayout.VERTICAL);
        feed.setPadding(0, 0, 0, dp(104) + navPx);
        final ScrollView feedScroll = new ScrollView(a);
        feedScroll.setVerticalScrollBarEnabled(false);
        feedScroll.setFillViewport(true);
        feedScroll.addView(feed, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        detailPull = new PullRefreshLayout(a, feedScroll, t);
        detailPull.setOnRefresh(new PullRefreshLayout.OnRefresh() {
            @Override public void onRefresh() {
                personLoaded = false;
                selectedDate = "";
                if (legacyMode) {
                    // A single index pass rebuilds the cached days for both
                    // levels; renderLegacyPerson runs when it finishes.
                    lastLoadAt = 0L;
                    quiet = true;
                    loadIndex();
                } else {
                    loadPerson();
                }
            }
        });
        right.addView(detailPull, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        // The loading state belongs to the FEED column only. It used to be
        // laid over the whole rail+feed row, so a full-bleed blank card hid
        // the date rail every time a day was tapped.
        loadingView = buildLoading();
        loadingView.setVisibility(View.GONE);
        right.addView(loadingView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        body.addView(right, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        detailBody = new FrameLayout(a);
        detailBody.addView(body, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        page.addView(detailBody, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        return page;
    }

    /**
     * A skeleton of her diary, not an empty plate. Three ruled-paper cards
     * with soft placeholder lines keep the page looking like a diary while
     * the real entries arrive; the small spinner rides in a floating chip
     * at the top. No opaque background, so the page's glass backdrop and
     * the date rail on the left stay visible the whole time.
     */
    private View buildLoading() {
        FrameLayout box = new FrameLayout(a);
        // Swallow taps: a second card tap mid-load must not queue two fetches.
        box.setClickable(true);

        LinearLayout skeleton = new LinearLayout(a);
        skeleton.setOrientation(LinearLayout.VERTICAL);
        skeleton.setPadding(0, dp(4), 0, 0);
        int[] widths = { dp(88), dp(70), dp(80) };
        for (int i = 0; i < 3; i++) {
            LinearLayout card = new LinearLayout(a);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(DiarySkin.entry(a, t));
            card.setPadding(dp(12), dp(12), dp(12), dp(20));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            cp.bottomMargin = dp(12);
            card.setLayoutParams(cp);
            for (int j = 0; j < 3; j++) {
                View line = new View(a);
                line.setBackground(Ui.round(skeletonColor(), dp(3)));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        j == 0 ? dp(96) : widths[i] - j * dp(8),
                        j == 0 ? dp(9) : dp(7));
                lp.topMargin = j == 0 ? 0 : dp(9);
                card.addView(line, lp);
            }
            skeleton.addView(card);
        }
        box.addView(skeleton, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout chip = new LinearLayout(a);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setBackground(Glass.liquid(a, t, dp(12)));
        chip.setPadding(dp(12), dp(11), dp(14), dp(11));
        ProgressBar spin = new ProgressBar(a);
        spin.setIndeterminate(true);
        chip.addView(spin, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView label = Ui.text(a, "正在翻她的日记…", 11, t.subText, false);
        label.setPadding(dp(8), 0, 0, 0);
        chip.addView(label);
        FrameLayout.LayoutParams cp2 = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        cp2.topMargin = dp(6);
        box.addView(chip, cp2);
        return box;
    }

    /** A theme-derived placeholder tint that reads in both light and dark. */
    private int skeletonColor() {
        return Color.argb(0x30, Color.red(t.text),
                Color.green(t.text), Color.blue(t.text));
    }

    /** Placeholder date cells so the rail is not an empty strip on entry. */
    private void showRailSkeleton() {
        if (rail == null) return;
        for (int i = 0; i < 5; i++) {
            View cell = new View(a);
            cell.setBackground(Ui.round(skeletonColor(), dp(14)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(42));
            lp.bottomMargin = dp(6);
            rail.addView(cell, lp);
        }
    }

    /**
     * Show / hide the loading plate. Hiding waits for a short minimum display
     * time so a cache-fast gateway still reads as a deliberate transition
     * instead of the content popping into existence.
     */
    private void showLoading(boolean on) { showLoading(on, null); }

    /** `whenHidden` runs only after the skeleton has fully faded away. */
    private void showLoading(boolean on, final Runnable whenHidden) {
        if (loadingView == null) {
            if (whenHidden != null) whenHidden.run();
            return;
        }
        loadingView.removeCallbacks(hideLoading);
        if (on) {
            afterLoadingHidden = null;
            loadingShownAt = System.currentTimeMillis();
            loadingView.animate().cancel();
            loadingView.setAlpha(0f);
            loadingView.setVisibility(View.VISIBLE);
            loadingView.animate().alpha(1f).setDuration(160).start();
        } else {
            // 骨架没在显示（静默刷新/缓存命中）：没有东西要等，直接放正文。
            if (loadingView.getVisibility() != View.VISIBLE) {
                if (whenHidden != null) whenHidden.run();
                return;
            }
            // 新的隐藏请求覆盖旧的回调：连续点日期只放最后一批正文。
            afterLoadingHidden = whenHidden;
            long wait = Math.max(0L, MIN_LOADING_MS
                    - (System.currentTimeMillis() - loadingShownAt));
            loadingView.postDelayed(hideLoading, wait);
        }
    }

    /** The content arrives softly instead of snapping in under the spinner. */
    private void fadeContent() {
        if (feed == null) return;
        feed.animate().cancel();
        feed.setAlpha(0f);
        feed.setTranslationY(dp(10));
        feed.animate().alpha(1f).translationY(0f).setDuration(220)
                .setInterpolator(new DecelerateInterpolator()).start();
        if (rail != null) {
            rail.animate().cancel();
            rail.setAlpha(0.35f);
            rail.animate().alpha(1f).setDuration(240).start();
        }
    }

    private int pageWidth() {
        int w = root.getWidth();
        return w > 0 ? w : a.getResources().getDisplayMetrics().widthPixels;
    }

    /** Level 1 → level 2: the detail slides in from the right. */
    private void animateToDetail() {
        animating = true;
        final int w = pageWidth();
        overview.animate().cancel();
        detailView.animate().cancel();
        detailView.setVisibility(View.VISIBLE);
        detailView.setAlpha(1f);
        detailView.setTranslationX(w);
        overview.setTranslationX(0f);
        overview.setAlpha(1f);
        overview.animate().translationX(-w * 0.24f).alpha(0.55f)
                .setDuration(TRANS_MS)
                .setInterpolator(new DecelerateInterpolator()).start();
        detailView.animate().translationX(0f).setDuration(TRANS_MS)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        overview.setVisibility(View.GONE);
                        overview.setTranslationX(0f);
                        overview.setAlpha(1f);
                        animating = false;
                    }
                }).start();
    }

    /** Level 2 → level 1: the detail slides back out to the right. */
    private void animateToOverview() {
        animating = true;
        final int w = pageWidth();
        // A BACK during the entrance slide interrupts it. Cancelling the
        // animators also drops their end actions, so reset both plates
        // explicitly instead of relying on the old animation to settle.
        overview.animate().cancel();
        detailView.animate().cancel();
        overview.setVisibility(View.VISIBLE);
        overview.setTranslationX(-w * 0.24f);
        overview.setAlpha(0.55f);
        detailView.setTranslationX(0f);
        detailView.setAlpha(1f);
        detailView.animate().translationX(w).alpha(0.7f)
                .setDuration(TRANS_MS)
                .setInterpolator(new DecelerateInterpolator()).start();
        overview.animate().translationX(0f).alpha(1f)
                .setDuration(TRANS_MS)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        detailView.setVisibility(View.GONE);
                        detailView.setTranslationX(0f);
                        detailView.setAlpha(1f);
                        overview.setTranslationX(0f);
                        overview.setAlpha(1f);
                        animating = false;
                    }
                }).start();
    }

    /**
     * Dock tab entering the diary. No positional movement at all: the old
     * 10dp translationY made the WHOLE page drop a little and spring back on
     * every tab flip, which read as the diary bouncing. Opacity only, and
     * barely enough to notice — not a single pixel moves.
     */
    private void playTabFade() {
        if (System.currentTimeMillis() - lastTabFadeAt < 240L) return;
        lastTabFadeAt = System.currentTimeMillis();
        root.animate().cancel();
        root.setTranslationY(0f);
        root.setAlpha(0.94f);
        root.animate().alpha(1f).setDuration(140)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    /** Dock tab leaving the diary: a short fade before the pager slides. */
    public void onLeave() {
        root.animate().cancel();
        root.animate().alpha(0.88f).setDuration(120)
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        root.setAlpha(1f);
                        root.setTranslationY(0f);
                    }
                }).start();
    }

    private void openPerson(String key) {
        if (animating) return;
        detailKey = key;
        personLoaded = false;
        selectedDate = "";
        quiet = false;
        inDetail = true;
        host.setPagerEnabled(false);   // 二级页不该被横滑带走
        host.setDockVisible(false);    // 画面归二级页所有
        String conv = Store.convForKind(a, "phone".equals(key) ? firstWho() : key);
        detailTitle.setText(Store.botName(a, conv) + "的日记");
        // Start from an empty, loading state: switching between the two
        // diaries must never show the previous person's dates for a frame.
        dates.clear();
        dateViews.clear();
        rail.removeAllViews();
        showRailSkeleton();
        feed.removeAllViews();
        detailStatus.setText("正在读取…");
        showLoading(true);
        animateToDetail();
        loadPerson();
    }

    /** BACK inside the diary tab: level 2 → level 1, otherwise let the shell. */
    public boolean isDetail() { return inDetail; }

    public boolean stepBack() {
        if (!inDetail) return false;
        inDetail = false;
        host.setPagerEnabled(true);
        host.setDockVisible(true);
        detailKey = "";
        if (loadingView != null) {
            loadingView.removeCallbacks(hideLoading);
            loadingView.animate().cancel();
            loadingView.setVisibility(View.GONE);
        }
        // 退场时丢弃挂起的正文淡入，别让上一次请求在返回后闪一下。
        afterLoadingHidden = null;
        animateToOverview();
        // Rebuilding the big cards is deferred until the slide is over, so
        // the return animation keeps a clean frame clock.
        root.postDelayed(new Runnable() {
            @Override public void run() {
                // A new entry may have landed while we were reading her diary.
                // With an old gateway the day payloads are already cached.
                lastLoadAt = 0L;
                quiet = true;
                if (legacyMode && !legacyDates.isEmpty()) finishLegacy();
                else loadIndex();
            }
        }, TRANS_MS + 20L);
        return true;
    }

    // ------------------------------------------------------------------ data
    @Override public View view() { return root; }

    @Override public void onShow() {
        // Dock tabs settle with a soft page fade. This runs before the quiet
        // short-circuit below, so a tab flip still animates even when the data
        // is fresh and no network call is needed.
        playTabFade();
        long av = Store.p(a).getLong("avatar_ver", 0L);
        boolean avChanged = avatarVer >= 0 && av != avatarVer;
        avatarVer = av;
        if (loading) return;
        // Local data is in-process and instant: always reload so a diary just
        // written in chat shows up immediately when switching to this tab.
        if (!LocalBrain.enabled(a)
                && System.currentTimeMillis() - lastLoadAt < 3000L
                && (inDetail ? personLoaded : indexLoaded) && !avChanged) return;
        quiet = true;
        if (inDetail) loadPerson(); else loadIndex();
    }

    @Override public void onAction() {
        quiet = false;
        lastLoadAt = 0L;
        if (legacyMode) {
            // The old gateway has no per-person endpoint: one index refresh
            // rebuilds both levels from the same cached day payloads.
            indexLoaded = false;
            selectedDate = "";
            loadIndex();
            return;
        }
        if (inDetail) {
            personLoaded = false;
            selectedDate = "";
            loadPerson();
        } else {
            indexLoaded = false;
            loadIndex();
        }
    }

    private void loadIndex() {
        if (loading) {
            if (pull != null) pull.finishRefresh();
            return;
        }
        loading = true;
        if (!quiet) statusView.setText("正在读取日记目录…");
        final String url = Store.url(a);
        final String key = Store.key(a);
        new Thread(new Runnable() {
            @Override public void run() {
                ChatClient.fetchJson(url, key, "/diary",
                        new ChatClient.JsonCallback() {
                    @Override public void onDone(final JSONObject data) {
                        a.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                loading = false;
                                lastLoadAt = System.currentTimeMillis();
                                indexLoaded = true;
                                if (data.optJSONArray("people") != null) {
                                    legacyMode = false;
                                    renderPeople(data);
                                    if (pull != null)
                                        pull.finishRefresh("刷新成功");
                                } else {
                                    // A gateway built before 3.4.2 answers
                                    // with just the global date list. Gather
                                    // the same statistics locally so the new
                                    // diary works before the service restart.
                                    legacyMode = true;
                                    loadLegacy(data.optJSONArray("dates"));
                                }
                            }
                        });
                    }
                    @Override public void onError(final String m) {
                        a.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                loading = false;
                                statusView.setText("目录没读出来");
                                showPeopleError(m);
                                if (pull != null) pull.finishRefresh("刷新失败，再试一次");
                            }
                        });
                    }
                });
            }
        }).start();
    }

    private void renderPeople(JSONObject data) {
        JSONArray arr = data.optJSONArray("people");
        totalEntries = data.optInt("total", 0);
        peopleList.removeAllViews();
        if (arr == null || arr.length() == 0) {
            statusView.setText("还没有日记");
            showPeopleError("还没有写下第一篇日记");
            return;
        }
        List<JSONObject> people = new ArrayList<JSONObject>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) people.add(o);
        }
        // 角色 may not have written anything yet, but she is still one of the
        // people on this page — show her card with zero counts instead of
        // hiding her until the first entry lands.
        String[] extra = dynamicWhos();
        for (String ek : extra) {
            boolean has = false;
            for (JSONObject p : people) {
                if (ek.equals(p.optString("key", ""))) {
                    has = true;
                    break;
                }
            }
            if (has) continue;
            JSONObject p = new JSONObject();
            try {
                p.put("key", ek);
                p.put("count", 0);
                p.put("days", 0);
                p.put("ts", "");
                p.put("last", "");
            } catch (Exception ignored) {}
            people.add(p);
        }
        java.util.Collections.sort(people,
                new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject x, JSONObject y) {
                return y.optString("ts", "").compareTo(x.optString("ts", ""));
            }
        });
        for (JSONObject p : people) peopleList.addView(makePersonCard(p));
        String recent = people.get(0).optString("last", "");
        statusView.setText(people.size() + " 位 · 共 " + totalEntries + " 篇"
                + (recent.length() == 0 ? "" : " · " + shortTime(recent)));
        TextView tip = Ui.text(a, "点开卡片，按日期看她写过的每一篇", 11,
                t.subText, false);
        tip.setPadding(dp(4), dp(4), 0, 0);
        peopleList.addView(tip);
    }

    // ------------------------------------------------- old-gateway fallback
    /**
     * A gateway that has not been restarted since 3.4.2 still answers /diary
     * with the global day list only. Read each day once (the diary is small —
     * a few dozen days), then build the very same per-person statistics the
     * new endpoint would have returned. Cached in memory for both levels.
     */
    private void loadLegacy(final JSONArray dateArr) {
        legacyDates.clear();
        legacyEntries.clear();
        if (dateArr != null) {
            for (int i = 0; i < dateArr.length(); i++) {
                JSONObject o = dateArr.optJSONObject(i);
                if (o == null) continue;
                String d = o.optString("date", "");
                if (d.length() >= 10) legacyDates.add(d);
            }
        }
        if (legacyDates.isEmpty()) {
            loading = false;
            lastLoadAt = System.currentTimeMillis();
            renderPeople(new JSONObject());
            if (pull != null) pull.finishRefresh("刷新成功");
            if (detailPull != null) detailPull.finishRefresh("刷新成功");
            return;
        }
        // Hold the same guard through the whole day-by-day pass: onShow()
        // must not start a second copy while these requests are in flight.
        loading = true;
        if (!quiet) statusView.setText("正在整理日记…");
        final String url = Store.url(a);
        final String key = Store.key(a);
        new Thread(new Runnable() {
            @Override public void run() { fetchLegacyDay(url, key, 0); }
        }).start();
    }

    private void fetchLegacyDay(final String url, final String key,
                                final int idx) {
        if (idx >= legacyDates.size()) {
            a.runOnUiThread(new Runnable() {
                @Override public void run() { finishLegacy(); }
            });
            return;
        }
        final String date = legacyDates.get(idx);
        ChatClient.fetchJson(url, key, "/diary?date=" + date,
                new ChatClient.JsonCallback() {
            @Override public void onDone(JSONObject data) {
                JSONArray e = data.optJSONArray("entries");
                legacyEntries.put(date, e == null ? new JSONArray() : e);
                fetchLegacyDay(url, key, idx + 1);
            }
            @Override public void onError(String m) {
                legacyEntries.put(date, new JSONArray());
                fetchLegacyDay(url, key, idx + 1);
            }
        });
    }

    private void finishLegacy() {
        loading = false;
        lastLoadAt = System.currentTimeMillis();
        if (pull != null) pull.finishRefresh("刷新成功");
        if (detailPull != null) detailPull.finishRefresh("刷新成功");
        Map<String, Integer> counts = new HashMap<String, Integer>();
        Map<String, java.util.Set<String>> seen =
                new HashMap<String, java.util.Set<String>>();
        Map<String, String> last = new HashMap<String, String>();
        int total = 0;
        for (String date : legacyDates) {
            JSONArray entries = legacyEntries.get(date);
            if (entries == null) continue;
            for (int i = 0; i < entries.length(); i++) {
                JSONObject e = entries.optJSONObject(i);
                if (e == null) continue;
                String k = legacyKey(e.optString("author", ""));
                Integer n = counts.get(k);
                counts.put(k, n == null ? 1 : n + 1);
                java.util.Set<String> set = seen.get(k);
                if (set == null) {
                    set = new java.util.HashSet<String>();
                    seen.put(k, set);
                }
                set.add(date);
                String ts = date + " " + e.optString("time", "00:00");
                String old = last.get(k);
                if (old == null || ts.compareTo(old) > 0) last.put(k, ts);
                total++;
            }
        }
        JSONArray people = new JSONArray();
        String[] keys = new String[1 + dynamicWhos().length];
        keys[0] = "phone";
        System.arraycopy(dynamicWhos(), 0, keys, 1, dynamicWhos().length);
        for (String k : keys) {
            Integer n = counts.get(k);
            if (n == null || n <= 0) continue;
            JSONObject p = new JSONObject();
            try {
                p.put("key", k);
                p.put("count", n);
                p.put("days", seen.get(k).size());
                p.put("ts", last.get(k));
                p.put("last", last.get(k));
            } catch (Exception ignored) {}
            people.put(p);
        }
        JSONObject data = new JSONObject();
        try {
            data.put("people", people);
            data.put("total", total);
        } catch (Exception ignored) {}
        renderPeople(data);
        if (inDetail) renderLegacyPerson(detailKey);
    }

    private String legacyKey(String author) {
        String a0 = author == null ? "" : author;
        for (String w : dynamicWhos()) {
            if (a0.equals(w)) return w;
        }
        return "phone";
    }

    private String[] dynamicWhos() {
        JSONArray cards = PersonaCard.all(a);
        String[] out = new String[cards.length()];
        for (int i = 0; i < cards.length(); i++) {
            JSONObject o = cards.optJSONObject(i);
            out[i] = o == null ? "" : o.optString("who", "");
        }
        return out;
    }

    private String firstWho() {
        String[] ws = dynamicWhos();
        return ws.length > 0 ? ws[0] : "role";
    }

    /** Rail + feed for one 角色, straight from the cached day payloads. */
    private void renderLegacyPerson(String key) {
        dates.clear();
        dateViews.clear();
        rail.removeAllViews();
        Map<String, Integer> perDay = new HashMap<String, Integer>();
        int total = 0;
        String lastMonth = "";
        for (String date : legacyDates) {
            JSONArray entries = legacyEntries.get(date);
            if (entries == null) continue;
            int n = 0;
            for (int i = 0; i < entries.length(); i++) {
                JSONObject e = entries.optJSONObject(i);
                if (e != null && key.equals(legacyKey(e.optString("author", ""))))
                    n++;
            }
            if (n == 0) continue;
            perDay.put(date, n);
            total += n;
            String month = date.substring(0, 7);
            if (!month.equals(lastMonth)) {
                TextView m = Ui.text(a, month.replace('-', '.')
                        .substring(2), 9, t.subText, true);
                m.setPadding(dp(9), dp(9), 0, dp(3));
                rail.addView(m);
                lastMonth = month;
            }
            dates.add(date);
            View cell = makeDateCell(date, n);
            dateViews.put(date, cell);
            rail.addView(cell);
        }
        detailStatus.setText(total + " 篇 · " + dates.size() + " 天");
        if (dates.isEmpty()) {
            feed.removeAllViews();
            showEmpty();
            return;
        }
        String pick = selectedDate.length() > 0 && dates.contains(selectedDate)
                ? selectedDate : dates.get(0);
        selectDate(pick, false);
    }

    private void renderLegacyDay(String date) {
        JSONArray out = new JSONArray();
        JSONArray src = legacyEntries.get(date);
        if (src != null) {
            for (int i = 0; i < src.length(); i++) {
                JSONObject e = src.optJSONObject(i);
                if (e != null && detailKey.equals(
                        legacyKey(e.optString("author", "")))) out.put(e);
            }
        }
        JSONObject data = new JSONObject();
        try { data.put("entries", out); } catch (Exception ignored) {}
        renderDay(data);
    }

    private void loadPerson() {
        if (legacyMode) {
            renderLegacyPerson(detailKey);
            personLoaded = true;
            lastLoadAt = System.currentTimeMillis();
            return;
        }
        if (loading) {
            if (detailPull != null) detailPull.finishRefresh();
            return;
        }
        if (detailKey.length() == 0) return;
        loading = true;
        if (!quiet) detailStatus.setText("正在读取她的日记…");
        final String url = Store.url(a);
        final String key = Store.key(a);
        final String path = "/diary?author=" + detailKey;
        new Thread(new Runnable() {
            @Override public void run() {
                ChatClient.fetchJson(url, key, path,
                        new ChatClient.JsonCallback() {
                    @Override public void onDone(final JSONObject data) {
                        a.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                loading = false;
                                lastLoadAt = System.currentTimeMillis();
                                // The reader may have gone back to level 1
                                // while this request was in flight. Never let
                                // the old person's dates land in the new one.
                                if (!inDetail) return;
                                personLoaded = true;
                                renderPersonIndex(data);
                                if (detailPull != null)
                                    detailPull.finishRefresh("刷新成功");
                            }
                        });
                    }
                    @Override public void onError(final String m) {
                        a.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                loading = false;
                                if (!inDetail) return;
                                detailStatus.setText("日记没读出来");
                                showError(m, new View.OnClickListener() {
                                    @Override public void onClick(View v) {
                                        loadPerson();
                                    }
                                });
                                if (detailPull != null)
                                    detailPull.finishRefresh("刷新失败，再试一次");
                            }
                        });
                    }
                });
            }
        }).start();
    }

    private void renderPersonIndex(JSONObject data) {
        dates.clear();
        dateViews.clear();
        rail.removeAllViews();
        JSONArray arr = data.optJSONArray("dates");
        int total = data.optInt("total", 0);
        int days = data.optInt("days", 0);
        if (arr == null || arr.length() == 0) {
            detailStatus.setText("她还没有日记");
            showEmpty();
            return;
        }
        String lastMonth = "";
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            final String date = o.optString("date", "");
            if (date.length() < 10) continue;
            String month = date.substring(0, 7);
            if (!month.equals(lastMonth)) {
                TextView m = Ui.text(a, month.replace('-', '.')
                        .substring(2), 9, t.subText, true);
                m.setPadding(dp(9), dp(9), 0, dp(3));
                rail.addView(m);
                lastMonth = month;
            }
            dates.add(date);
            View cell = makeDateCell(date, o.optInt("count", 0));
            dateViews.put(date, cell);
            rail.addView(cell);
        }
        detailStatus.setText(total + " 篇 · " + days + " 天");
        String pick = quiet && selectedDate.length() > 0
                && dates.contains(selectedDate) ? selectedDate : dates.get(0);
        selectDate(pick, quiet);
    }

    private View makeDateCell(final String date, int count) {
        final FrameLayout holder = new FrameLayout(a);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        holder.setLayoutParams(lp);

        final LinearLayout cell = new LinearLayout(a);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(8), dp(12), dp(9), dp(12));
        cell.setBackground(Glass.liquid(a, t, dp(8)));
        holder.addView(cell, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));

        final TextView d = Ui.text(a, date.substring(5).replace('-', '/'),
                13, t.text, true);
        d.setGravity(Gravity.CENTER);
        cell.addView(d);
        final TextView c = Ui.text(a, count + " 篇", 10, t.subText, false);
        c.setGravity(Gravity.CENTER);
        c.setPadding(0, dp(2), 0, 0);
        cell.addView(c);

        final View tick = new View(a);
        tick.setBackground(Ui.round(t.primary, dp(2)));
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                dp(3), dp(18), Gravity.END | Gravity.CENTER_VERTICAL);
        tp.rightMargin = dp(2);
        tick.setVisibility(View.GONE);
        holder.addView(tick, tp);

        holder.setTag(new Object[] { cell, tick, new TextView[] { d, c } });
        holder.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selectDate(date); }
        });
        return holder;
    }

    private void highlightDate(String date) {
        for (Map.Entry<String, View> e : dateViews.entrySet()) {
            View v = e.getValue();
            boolean on = e.getKey().equals(date);
            Object tag = v.getTag();
            if (!(tag instanceof Object[])) continue;
            Object[] parts = (Object[]) tag;
            ((View) parts[0]).setBackground(Glass.liquid(a, t, dp(8), on));
            ((View) parts[1]).setVisibility(on ? View.VISIBLE : View.GONE);
            TextView[] tvs = (TextView[]) parts[2];
            tvs[0].setTextColor(on ? t.primary : t.text);
            tvs[1].setTextColor(on ? t.primary : t.subText);
            tvs[1].setAlpha(on ? 0.78f : 1f);
        }
    }

    private void selectDate(final String date) { selectDate(date, false); }

    private void selectDate(final String date, final boolean quiet) {
        if (!quiet && date.equals(selectedDate) && feed.getChildCount() > 0) return;
        selectedDate = date;
        highlightDate(date);
        if (legacyMode) {
            renderLegacyDay(date);
            return;
        }
        if (!quiet) {
            detailStatus.setText(prettyDate(date) + " · 读取中…");
            feed.removeAllViews();
            showLoading(true);
        }
        final String url = Store.url(a);
        final String key = Store.key(a);
        final String path = "/diary?date=" + date + "&author=" + detailKey;
        new Thread(new Runnable() {
            @Override public void run() {
                ChatClient.fetchJson(url, key, path,
                        new ChatClient.JsonCallback() {
                    @Override public void onDone(final JSONObject data) {
                        a.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (!inDetail || !date.equals(selectedDate))
                                    return;
                                renderDay(data);
                            }
                        });
                    }
                    @Override public void onError(final String m) {
                        a.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (!inDetail || !date.equals(selectedDate))
                                    return;
                                showError(m, new View.OnClickListener() {
                                    @Override public void onClick(View v) {
                                        selectedDate = "";
                                        selectDate(date);
                                    }
                                });
                            }
                        });
                    }
                });
            }
        }).start();
    }

    private void renderDay(final JSONObject data) {
        // 正文先备好但保持透明，等骨架彻底退场再淡入——否则半透明骨架的
        // 灰条会压在新写的文字上，看起来像刷新时文字和占位条叠在一起。
        feed.removeAllViews();
        feed.setAlpha(0f);
        JSONArray entries = data.optJSONArray("entries");
        if (entries == null || entries.length() == 0) {
            detailStatus.setText(prettyDate(selectedDate));
            showEmpty();   // 空态自己负责淡入
            return;
        }
        detailStatus.setText(prettyDate(selectedDate) + " · "
                + entries.length() + " 篇");
        for (int i = 0; i < entries.length(); i++) {
            JSONObject o = entries.optJSONObject(i);
            if (o != null) feed.addView(makeEntryCard(o));
        }
        showLoading(false, new Runnable() {
            @Override public void run() { fadeContent(); }
        });
    }

    /** One entry as a page of ruled paper — unchanged from 3.4.1. */
    private View makeEntryCard(JSONObject o) {
        String tier = o.optString("tier", "normal");
        int color = tierColor(tier);
        String tierName = "unforgettable".equals(tier) ? "难忘"
                : "important".equals(tier) ? "重要" : "日常";

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(DiarySkin.entry(a, t));
        // The entry body and its footer sit flush with the plate; reserve the
        // hand-drawn foot so the last line never disappears under it.
        card.setPadding(0, 0, 0, dp(12));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(12);
        card.setLayoutParams(cp);

        LinearLayout meta = new LinearLayout(a);
        meta.setOrientation(LinearLayout.VERTICAL);
        meta.setPadding(dp(14), dp(12), dp(12), 0);

        LinearLayout stamps = new LinearLayout(a);
        stamps.setOrientation(LinearLayout.HORIZONTAL);
        stamps.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = Ui.pill(a, tierName, color, Color.WHITE, 8, 2, 8);
        badge.setTextSize(10);
        stamps.addView(badge);
        String author = o.optString("author", "");
        String herConv = Store.convForKind(a, author.length() > 0 ? author : firstWho());
        TextView who = Ui.pill(a, Store.botName(a, herConv),
                color, Color.WHITE, 8, 2);
        who.setTextSize(9);
        who.setSingleLine(true);
        who.setMaxWidth(dp(116));
        who.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        wp.leftMargin = dp(6);
        who.setLayoutParams(wp);
        stamps.addView(who);

        stamps.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView time = Ui.text(a, o.optString("time", ""), 11, t.subText, false);
        time.setSingleLine(true);
        time.setGravity(Gravity.END);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.leftMargin = dp(8);
        time.setLayoutParams(tp);
        stamps.addView(time);
        meta.addView(stamps, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        String mood = o.optString("mood", "");
        if (mood.length() > 0) {
            TextView moodTv = Ui.text(a, mood, 10, t.subText, false);
            moodTv.setTypeface(Typeface.DEFAULT, Typeface.ITALIC);
            moodTv.setSingleLine(true);
            moodTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            mp.topMargin = dp(5);
            moodTv.setLayoutParams(mp);
            meta.addView(moodTv);
        }
        card.addView(meta);

        NotebookText body = new NotebookText(a, t);
        body.setNotebookText(o.optString("content", ""));
        body.setTextIsSelectable(true);
        card.addView(body, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        String unsaid = o.optString("unsaid", "");
        if (unsaid.length() > 0) {
            LinearLayout foot = new LinearLayout(a);
            foot.setOrientation(LinearLayout.HORIZONTAL);
            foot.setGravity(Gravity.TOP);
            foot.setPadding(dp(32), 0, dp(13), dp(15));

            View bar = new View(a);
            bar.setBackground(Ui.round(Ui.withAlpha(color, 0x66), dp(2)));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    dp(2), LinearLayout.LayoutParams.MATCH_PARENT);
            blp.rightMargin = dp(8);
            foot.addView(bar, blp);

            TextView us = Ui.text(a, unsaid, 11, t.subText, false);
            us.setTypeface(Typeface.DEFAULT, Typeface.ITALIC);
            us.setLineSpacing(dp(3), 1f);
            us.setTextIsSelectable(true);
            foot.addView(us, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(foot);
        } else {
            View pad = new View(a);
            pad.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(6)));
            card.addView(pad);
        }
        return card;
    }

    private int tierColor(String tier) {
        if ("unforgettable".equals(tier)) return 0xFFE0608C;
        if ("important".equals(tier)) return 0xFFE0A03D;
        return 0xFF4C9BE8;
    }

    private String prettyDate(String date) {
        try {
            Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                    .parse(date);
            if (d == null) return date;
            String md = new SimpleDateFormat("M月d日", Locale.getDefault())
                    .format(d);
            String week = new SimpleDateFormat("EEEE", Locale.getDefault())
                    .format(d);
            return md + " · " + week;
        } catch (Exception e) {
            return date;
        }
    }

    // --------------------------------------------------------------- states
    private void showEmpty() {
        feed.removeAllViews();
        feed.setAlpha(0f);
        LinearLayout e = new LinearLayout(a);
        e.setOrientation(LinearLayout.VERTICAL);
        e.setGravity(Gravity.CENTER_HORIZONTAL);
        e.setPadding(dp(8), dp(40), dp(8), dp(16));
        e.addView(Ui.avatar(a, "记", t.primary, 54, 20));
        TextView h = Ui.text(a, "这一天还没有日记", 15, t.text, true);
        h.setPadding(0, dp(14), 0, dp(4));
        e.addView(h);
        TextView s = Ui.text(a, "换个日期看看，或等她写下新的一篇", 11,
                t.subText, false);
        s.setGravity(Gravity.CENTER);
        e.addView(s);
        feed.addView(e);
        showLoading(false, new Runnable() {
            @Override public void run() { fadeContent(); }
        });
    }

    private void showError(String message, View.OnClickListener retry) {
        feed.removeAllViews();
        feed.setAlpha(0f);
        LinearLayout e = new LinearLayout(a);
        e.setOrientation(LinearLayout.VERTICAL);
        e.setGravity(Gravity.CENTER_HORIZONTAL);
        e.setPadding(dp(8), dp(34), dp(8), dp(16));
        TextView h = Ui.text(a, "日记没读出来", 15, t.text, true);
        e.addView(h);
        TextView s = Ui.text(a, message, 11, t.subText, false);
        s.setGravity(Gravity.CENTER);
        s.setPadding(0, dp(8), 0, dp(14));
        e.addView(s);
        TextView btn = Ui.pill(a, "重试", t.primary, Color.WHITE, 14, 7, 12);
        btn.setOnClickListener(retry);
        e.addView(btn);
        feed.addView(e);
        showLoading(false, new Runnable() {
            @Override public void run() { fadeContent(); }
        });
    }

    private void showPeopleError(String message) {
        peopleList.removeAllViews();
        LinearLayout e = new LinearLayout(a);
        e.setOrientation(LinearLayout.VERTICAL);
        e.setGravity(Gravity.CENTER_HORIZONTAL);
        e.setPadding(dp(16), dp(52), dp(16), dp(16));
        e.addView(Ui.avatar(a, "记", t.primary, 58, 21));
        TextView h = Ui.text(a, "日记本还是空的", 15, t.text, true);
        h.setPadding(0, dp(14), 0, dp(6));
        e.addView(h);
        TextView s = Ui.text(a, message, 11, t.subText, false);
        s.setGravity(Gravity.CENTER);
        e.addView(s);
        TextView btn = Ui.pill(a, "重新读取", t.primary, Color.WHITE, 14, 7, 12);
        btn.setPadding(dp(16), dp(8), dp(16), dp(8));
        btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                indexLoaded = false;
                quiet = false;
                loadIndex();
            }
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(16);
        btn.setLayoutParams(bp);
        e.addView(btn);
        peopleList.addView(e);
    }

    private int dp(int v) { return Ui.dp(a, v); }
}
