package com.weavestars.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/** QQ-zone style feed with posts, comments and a local photo cache. */
public class MomentsPage implements Page {

    private final Page.Host host;
    private final Activity a;
    private final Theme t;
    private final FrameLayout root;
    private final LinearLayout feed;
    /** The feed's small line in the shared header (共 N 条 / 正在读取…). */
    private String feedSub = "";
    private final Hero hero;
    /** Decoded post photos, keyed by their /media path. */
    private final Map<String, Bitmap> photoCache = new HashMap<String, Bitmap>();
    /** Rounded copies for the grid; the untouched bitmap stays in photoCache. */
    private final Map<String, Bitmap> tileCache = new HashMap<String, Bitmap>();
    /** Posts this phone has liked; kept locally so the heart stays filled. */
    private final Set<String> liked;
    /** Likes waiting for the server: a second tap must not double-count. */
    private final Set<String> pressing = new HashSet<String>();
    /** Posts published from this phone: only these get the ⋮ menu. */
    private final Set<String> myIds;
    /** Last rendered payload, reused when the local identity changes. */
    private JSONObject lastData;
    /** Avatar path + nickname at the last render, to spot a change. */
    private String meStamp = "";
    /** avatar_ver seen at the last onShow; forces repaint after any avatar swap. */
    private long avatarVer = -1L;
    /** Scroll offset to restore after a reload (leave the reader in place). */
    private int keepScroll = -1;
    private boolean loading = false;
    /** The last load failed: coming back to the page should try again. */
    private boolean failed;

    public MomentsPage(Page.Host host) {
        this.host = host;
        this.a = host.activity();
        this.t = host.theme();
        this.MOOD_TABS = dynamicWhos();
        this.MOOD_NAMES = dynamicNames();
        this.moodPills = new TextView[MOOD_TABS.length];
        this.moodTicks = new View[MOOD_TABS.length];
        this.liked = new HashSet<String>(Store.p(a).getStringSet(
                "liked_moments", new HashSet<String>()));
        this.myIds = new HashSet<String>(Store.p(a).getStringSet(
                "my_moments", new HashSet<String>()));

        // FrameLayout, not a vertical LinearLayout with two weight=1 children:
        // the diary uses a stack so the detail is full-height DURING the slide.
        // With weights, both layers split the screen and detail grew from half
        // height the instant home was hidden — the body shot up from the middle.
        root = new FrameLayout(a);
        // Same page surface as 日记/消息: the shared glass backdrop, which is
        // transparent once a photo wallpaper is on. A flat t.pageBg made the
        // 动态 tab read as a different colour from its neighbours.
        root.setBackground(homeBackdrop);
        // No root inset: the entry card now lines up with the messages page's
        // conversation rows (both 12dp from the edge). The level-2 feed keeps
        // its own 14dp inset on detailArea so its hero/posts don't shift.
        root.setPadding(0, 0, 0, 0);

        // The same hero card 日记 opens with — one component, two pages.
        // 顶栏小字已经是这句，hero 不再重复（空 kicker 由 Hero 隐藏）。
        hero = new Hero(a, t, "",
                new String[] { "动态", "获赞", "留言" });
        // Hero 是机主自己的卡：点头像打开机主资料，编辑也进「我的资料」。
        bindHeroAvatar();
        // The cover card stays put: only the feed below it scrolls, so a pull
        // refresh never drags the header down with it.
        root.addView(hero.view());

        // 二级页不再自带工具栏：直接共享 App 主顶栏（设置页同方案）——栏不动，
        // 进二级页只把标题换成「空间动态」、小字换成「共 N 条」，回应胶囊顶栏有。
        feed = new LinearLayout(a);
        feed.setOrientation(LinearLayout.VERTICAL);
        // The feed now scrolls all the way to the bottom edge, under the
        // floating dock and the gesture handle; the padding is the clearance.
        feed.setPadding(0, dp(2), 0, dp(104) + Ui.navInset(a));

        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.addView(feed, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        this.scroll = scroll;

        pull = new PullRefreshLayout(a, scroll, t);
        pull.setOnRefresh(new PullRefreshLayout.OnRefresh() {
            @Override public void onRefresh() { load(); }
        });
        // Temporary parent — replaced by detailArea below. FrameLayout takes
        // the view directly; the old LinearLayout weight params are gone.
        root.addView(pull);

        // 动态 is a list of entries now; the feed is one level down.
        // Same pattern as 日记 and 设置: build both roots once, then only flip
        // visibility. Reparenting the cover card reordered the column and put
        // the toolbar under a 1100px card, which is what broke the first try.
        root.removeAllViews();
        detailArea = new LinearLayout(a);
        detailArea.setOrientation(LinearLayout.VERTICAL);
        // The old 14dp inset lived on root; root is now edge-to-edge so the
        // entry card can match the messages rows. Put it back here so the
        // level-2 hero/posts stay exactly where they were.
        detailArea.setPadding(dp(12), 0, dp(12), 0);
        // 实心页底：滑入时彻底盖住下面的 homeArea，否则透明的新页会让
        // 主页的「空间动态」入口条从底下透出来，看着像两页叠在一起。
        // 颜色跟 root 一致（showFeed 里 root 也是 t.solidPage），padding
        // 区露出的 root 同色，不会再漏出壁纸色带。
        // Cache the full-screen backdrop once: creating the radial-gradient
        // LayerDrawable on the first showFeed() stole a frame from the slide.
        detailBackdrop = Glass.glassBackdrop(a, t);
        detailArea.setBackground(detailBackdrop);
        feedBackdrop = Glass.glassBackdrop(a, t);
        homeBackdrop = Glass.glassBackdrop(a, t);
        // 封面块 and the posts scroll as one body now.
        detailArea.addView(pull, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // 今日心情二级页：左侧竖排角色胶囊 + 右侧心情详情，跟日记二级页同构。
        // 不再横滑、不再挂底部 dock：点左边的名字，右边直接换成她那一屏。
        moodRail = new LinearLayout(a);
        moodRail.setOrientation(LinearLayout.VERTICAL);
        moodRail.setPadding(dp(2), dp(4), dp(6), dp(8) + Ui.navInset(a));
        buildMoodRail();

        moodColumn = new LinearLayout(a);
        moodColumn.setOrientation(LinearLayout.VERTICAL);
        moodColumn.setPadding(0, dp(2), 0, dp(104) + Ui.navInset(a));
        ScrollView moodScroll = new ScrollView(a);
        moodScroll.setVerticalScrollBarEnabled(false);
        moodScroll.setFillViewport(true);
        moodScroll.addView(moodColumn, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        moodPull = new PullRefreshLayout(a, moodScroll, t);
        moodPull.setOnRefresh(new PullRefreshLayout.OnRefresh() {
            @Override public void onRefresh() { loadMood(false); }
        });

        LinearLayout moodBody = new LinearLayout(a);
        moodBody.setOrientation(LinearLayout.HORIZONTAL);
        moodBody.setVisibility(View.GONE);
        moodBody.addView(moodRail, new LinearLayout.LayoutParams(
                dp(82), LinearLayout.LayoutParams.MATCH_PARENT));
        moodBody.addView(moodPull, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        detailArea.addView(moodBody, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        moodView = moodBody;

        // 第四、五个二级入口：角色人格卡 与 模型接口（织星本地（纯本机））。
        // 共用 detailArea 与共享顶栏，跟今日心情/二级页同一套返回逻辑。
        personaPage = new PersonaPage(a, t, new Runnable() {
            @Override public void run() {
                if (!qqbotRoleFlow) return;
                qqbotRoleFlow = false;
                entered = false;
                fromHub = true;
                showQQBot();
                if (qqbotPage != null)
                    qqbotPage.openEditAfterRoleCreated(qqbotPendingAppId);
            }
        });
        personaView = new FrameLayout(a);
        personaView.addView(personaPage.view, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        personaView.setVisibility(View.GONE);
        detailArea.addView(personaView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        apiPage = new ApiPage(a, t);
        apiView = new FrameLayout(a);
        apiView.addView(apiPage.view, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        apiView.setVisibility(View.GONE);
        detailArea.addView(apiView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        pluginsPage = new PluginsPage(a, t, new Runnable() {
            @Override public void run() { showStickers(); }
        });
        pluginView = new FrameLayout(a);
        pluginView.addView(pluginsPage.view, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        stickerPage = new StickerPage(a, t, new Runnable() {
            @Override public void run() { hideStickers(); }
        });
        stickerLayer = new FrameLayout(a);
        stickerLayer.addView(stickerPage.view, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        stickerLayer.setVisibility(View.GONE);
        pluginView.addView(stickerLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        pluginView.setVisibility(View.GONE);
        detailArea.addView(pluginView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        starPage = new StarMapPage(a, t);
        starView = new FrameLayout(a);
        starView.addView(starPage.view, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        starView.setVisibility(View.GONE);
        detailArea.addView(starView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));


        dataPage = new DataPage(a, t);
        dataView = new FrameLayout(a);
        dataView.addView(dataPage.view, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        dataView.setVisibility(View.GONE);
        detailArea.addView(dataView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        balancePage = new BalancePage(a, t);
        balanceView = new FrameLayout(a);
        balanceView.addView(balancePage.view, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        balanceView.setVisibility(View.GONE);
        detailArea.addView(balanceView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        qqbotPage = new QQBotPage(a, t, new Runnable() {
            @Override public void run() { openNewRoleForQQBot(); }
        });
        qqbotView = new FrameLayout(a);
        qqbotView.addView(qqbotPage.view, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        qqbotView.setVisibility(View.GONE);
        detailArea.addView(qqbotView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        hubPage = new BotHubPage(a, t, new BotHubPage.OnOpen() {
            @Override public void open(int id) {
                fromHub = true;
                switch (id) {
                    case BotHubPage.PERSONA: showPersona(); break;
                    case BotHubPage.PLUGINS: showPlugins(); break;
                    case BotHubPage.STARMAP: showStarMap(); break;
                    case BotHubPage.API: showApi(); break;
                    case BotHubPage.BALANCE: showBalance(); break;
                    case BotHubPage.DATA: showData(); break;
                    case BotHubPage.QQBOT: showQQBot(); break;
                    default: break;
                }
            }
        });
        hubView = new FrameLayout(a);
        hubView.addView(hubPage.view, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        hubView.setVisibility(View.GONE);
        detailArea.addView(hubView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        homeArea = buildHome();
        root.addView(homeArea, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(detailArea, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        showHome();
        // 预热二级页容器的首次 measure/layout：留到点击当帧会和滑入首帧
        // 抢时间轴。INVISIBLE 参与测量但不绘制，也不挡 homeArea 触摸；
        // 之后 VISIBLE 切换不再触发整套二级页重新布局。
        detailArea.setVisibility(View.INVISIBLE);
        root.post(new Runnable() {
            @Override public void run() {
                int w = root.getWidth();
                int h = root.getHeight();
                if (w > 0 && h > 0) {
                    detailArea.measure(
                            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
                    detailArea.layout(detailArea.getLeft(), detailArea.getTop(),
                            detailArea.getLeft() + detailArea.getMeasuredWidth(),
                            detailArea.getTop() + detailArea.getMeasuredHeight());
                }
            }
        });
    }

    private View homeArea;
    private LinearLayout detailArea;
    private Drawable detailBackdrop;
    private Drawable feedBackdrop;
    private Drawable homeBackdrop;
    private boolean entered;
    /** True while the 今日心情 level-2 page owns the screen. */
    private boolean moodDetail;
    /** Unused: the 3D world entry has been removed. */
    private boolean worldDetail;
    private FrameLayout worldView;
    private WebView worldWeb;
    private boolean worldLoaded;
    /** True while the persona-card or API level-2 page owns the screen. */
    private boolean personaDetail;
    private boolean apiDetail;
    private FrameLayout personaView;
    private FrameLayout apiView;
    private PersonaPage personaPage;
    private ApiPage apiPage;
    private boolean pluginDetail;
    private FrameLayout pluginView;
    private PluginsPage pluginsPage;
    /** Level-3 sticker manager overlaid on the plugin page. */
    private FrameLayout stickerLayer;
    private StickerPage stickerPage;
    private boolean starDetail;
    private FrameLayout starView;
    private StarMapPage starPage;
    private boolean balanceDetail;
    private FrameLayout balanceView;
    private BalancePage balancePage;
    private boolean dataDetail;
    private FrameLayout dataView;
    private DataPage dataPage;
    private boolean hubDetail;
    private FrameLayout hubView;
    private BotHubPage hubPage;
    private FrameLayout qqbotView;
    private QQBotPage qqbotPage;
    private boolean qqbotRoleFlow;
    private String qqbotPendingAppId = "";
    private boolean fromHub;
    private View moodView;
    private LinearLayout moodRail;
    private String[] dynamicWhos() {
        if (a == null) return new String[0];
        JSONArray cards = PersonaCard.all(a);
        String[] out = new String[cards.length()];
        for (int i = 0; i < cards.length(); i++) {
            JSONObject o = cards.optJSONObject(i);
            out[i] = o == null ? "" : o.optString("who", "");
        }
        return out;
    }

    private String[] dynamicNames() {
        if (a == null) return new String[0];
        JSONArray cards = PersonaCard.all(a);
        String[] out = new String[cards.length()];
        for (int i = 0; i < cards.length(); i++) {
            JSONObject o = cards.optJSONObject(i);
            out[i] = o == null ? "" : o.optString("name", "");
        }
        return out;
    }

    private String[] MOOD_TABS;
    private String[] MOOD_NAMES;
    private TextView[] moodPills;
    private View[] moodTicks;
    private LinearLayout moodColumn;
    private PullRefreshLayout moodPull;
    private int moodSelected;
    private boolean moodLoading;
    private int moodGeneration;
    private long moodLoadedAt;
    /**
     * 上一次读完的两份心情。二级页是「返回再进」很频繁的页面，以前每次
     * 进来都清空重读，白屏等半天；有缓存就先画出来，再在后台悄悄补一次。
     */
    private MoodBundle[] moodCache;
    private long moodCacheAt;
    /** 今天 + 最近六天；直接复用对话页心情胶囊用的 /mood/diary。 */
    private static final int MOOD_DAYS = 7;
    private int topInset;

    /**
     * The floating top bar's height. The feed's first row starts below it and
     * scrolls up underneath it; level 1 (the entry list) just starts below it.
     */
    @Override public void setTopInset(int px) {
        if (px == topInset) return;
        topInset = px;
        if (homeArea instanceof LinearLayout) {
            ((LinearLayout) homeArea).setPadding(dp(12), px + dp(14),
                    dp(12), 0);
        }
        // 世界页的 WebView 顶部也让开浮动顶栏，屋子不会被标题压住。
        if (worldView != null) {
            worldView.setPadding(0, px + dp(2), 0, 0);
        }
        applyBottomInset();
    }

    @Override public void onNavInsetChanged() { applyBottomInset(); }

    /**
     * Bottom clearance comes from the live WindowInsets, not a ROM's static
     * navigation_bar_height dimen: gesture bars, three-key bars and OEM
     * insets all differ, and the page background runs under all of them.
     */
    private void applyBottomInset() {
        int nav = Ui.navInset(a);
        int top = topInset + dp(2);
        if (feed != null) feed.setPadding(0, top, 0, dp(104) + nav);
        // 共享顶栏是浮在页面上的：左侧胶囊和右侧正文都要从栏下开始，
        // 否则前三枚胶囊会被顶栏盖住，只剩最下面那枚露出来。
        if (moodRail != null)
            moodRail.setPadding(dp(2), top + dp(2), dp(6), dp(8) + nav);
        if (moodColumn != null)
            moodColumn.setPadding(0, top, 0, dp(104) + nav);
        // Exactly the feed's mechanism: the top clearance belongs to the
        // ScrollView's content root, NOT the outer FrameLayout. Padding on the
        // outer holder stays fixed while scrolling and left a visible band
        // under the top bar; on the content root it scrolls away with the rows
        // so cards pass cleanly under the floating bar.
        int botTop = topInset + dp(8);
        padBotScrollTop(personaView, botTop);
        padBotScrollTop(apiView, botTop);
        padBotScrollTop(pluginView, botTop);
        padBotScrollTop(starView, botTop);
        padBotScrollTop(balanceView, botTop);
        padBotScrollTop(dataView, botTop);
        padBotScrollTop(hubView, botTop);
        padBotScrollTop(qqbotView, botTop);
        if (personaPage != null) personaPage.setFormTopPadding(botTop);
    }

    private static void padBotScrollTop(View holder, int top) {
        if (holder == null) return;
        if (holder instanceof ViewGroup)
            ((ViewGroup) holder).setPadding(0, 0, 0, 0);
        ScrollView sv = firstScrollView(holder);
        if (sv != null && sv.getChildCount() > 0) {
            View content = sv.getChildAt(0);
            content.setPadding(0, top, 0, 0);
        }
    }

    private static ScrollView firstScrollView(View v) {
        if (v instanceof ScrollView) return (ScrollView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                ScrollView found = firstScrollView(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    /** QQ-style entry list: one row, one place to go. */
    private View buildHome() {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(14), dp(12), 0);

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        // 与主页「最近消息」会话行同款液态玻璃：跟随主题的淡色 + 受光描边，
        // 不再是实色平板。padding 也对齐会话行，让描边高光落在内容外侧。
        card.setBackground(Glass.liquid(a, t, dp(22)));
        card.setPadding(dp(15), dp(11), dp(15), dp(11));
        card.setMinimumHeight(dp(64));

        ImageView mark = new ImageView(a);
        mark.setImageDrawable(Icons.of(a, Icons.STAR, 0xFFE8CE91));
        card.addView(mark, new LinearLayout.LayoutParams(dp(24), dp(24)));

        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(12), 0, 0, 0);
        words.addView(Ui.text(a, "空间动态", 15, t.text, true));
        TextView sub = Ui.text(a, "看看她最近写下的说说", 11, t.subText, false);
        sub.setPadding(0, dp(3), 0, 0);
        words.addView(sub);
        card.addView(words, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(Ui.text(a, "\u203A", 22, t.subText, false));

        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showFeed(); }
        });
        Ui.press(card);
        box.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // 第二条目：和「空间动态」同一张液态玻璃卡，只是换成心情图标。
        LinearLayout moodCard = new LinearLayout(a);
        moodCard.setOrientation(LinearLayout.HORIZONTAL);
        moodCard.setGravity(Gravity.CENTER_VERTICAL);
        moodCard.setBackground(Glass.liquid(a, t, dp(22)));
        moodCard.setPadding(dp(15), dp(11), dp(15), dp(11));
        moodCard.setMinimumHeight(dp(64));
        ImageView moodMark = new ImageView(a);
        moodMark.setImageDrawable(Icons.of(a, Icons.HEART, t.primary));
        moodCard.addView(moodMark, new LinearLayout.LayoutParams(dp(24), dp(24)));
        LinearLayout moodWords = new LinearLayout(a);
        moodWords.setOrientation(LinearLayout.VERTICAL);
        moodWords.setPadding(dp(12), 0, 0, 0);
        moodWords.addView(Ui.text(a, "今日心情", 15, t.text, true));
        TextView moodSub = Ui.text(a, "看看她们今天和最近的心情变化", 11,
                t.subText, false);
        moodSub.setPadding(0, dp(3), 0, 0);
        moodWords.addView(moodSub);
        moodCard.addView(moodWords, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        moodCard.addView(Ui.text(a, "\u203A", 22, t.subText, false));
        moodCard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showMood(); }
        });
        Ui.press(moodCard);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(10);
        box.addView(moodCard, mlp);

        box.addView(entryCard("织星bot", "人格卡 · 插件 · 星图 · 接口 · 余额 · 数据",
                Icons.STAR, t.primary, new Runnable() {
                    @Override public void run() { showBotHub(); }
                }));
        return box;
    }

    private View entryCard(String title, String sub, int icon, int color,
                           final Runnable go) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(Glass.liquid(a, t, dp(22)));
        card.setPadding(dp(15), dp(11), dp(15), dp(11));
        card.setMinimumHeight(dp(64));
        ImageView mark = new ImageView(a);
        mark.setImageDrawable(Icons.of(a, icon, color));
        card.addView(mark, new LinearLayout.LayoutParams(dp(24), dp(24)));
        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(12), 0, 0, 0);
        words.addView(Ui.text(a, title, 15, t.text, true));
        TextView s = Ui.text(a, sub, 11, t.subText, false);
        s.setPadding(0, dp(3), 0, 0);
        words.addView(s);
        card.addView(words, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(Ui.text(a, "\u203A", 22, t.subText, false));
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { go.run(); }
        });
        Ui.press(card);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(10);
        card.setLayoutParams(p);
        return card;
    }

    /** True while the entry list is showing (so BACK can step out of the feed). */
    public boolean isHome() { return !entered; }

    /**
     * The shared header's small line is a fixed tagline now, not a live count
     * (「共 N 条」 moved out — the hero used to repeat the same idea). Keeps a
     * stable bar while the feed loads or refreshes.
     */
    private static final String FEED_TAGLINE = "这里记录着她们每天的小心情";

    private void setStatus(String s) {
        feedSub = FEED_TAGLINE;
        if (entered && !moodDetail && !worldDetail && !personaDetail && !apiDetail && !pluginDetail && !starDetail) {
            host.setHeaderText("空间动态", feedSub, true);
        }
    }

    private static final int TRANS_MS = 260;

    private int pageWidth() {
        int w = root.getWidth();
        return w > 0 ? w : a.getResources().getDisplayMetrics().widthPixels;
    }

    /**
     * True during the 260ms slide. Rebuilding the list is heavy (dozens of
     * glass cards + avatars), and doing it while the page translates steals
     * frames from the animation. The data callback parks here and runs the
     * moment the slide lands — the diary does the same with its skeleton.
     */
    private boolean animating;
    private Runnable pendingUI;

    private void afterSlide(Runnable r) {
        if (animating) pendingUI = r;
        else r.run();
    }

    /** Same level-1 → level-2 slide as the diary page. */
    private void animateToDetail() {
        // Some OEM ROMs reset the transparent navigation bar when the dock
        // hides; re-assert edge-to-edge on every level-3 entry.
        if (a instanceof android.app.Activity)
            Ui.immersive((android.app.Activity) a);
        final int w = pageWidth();
        animating = true;
        homeArea.animate().cancel();
        detailArea.animate().cancel();
        // With a photo wallpaper both backdrops are transparent: leaving the
        // home cards visible under the sliding-in page made them bleed through
        // (and an interrupted animation skipped the old GONE end action).
        // Hide the source layer up front; only the incoming page slides.
        homeArea.setVisibility(View.GONE);
        homeArea.setTranslationX(0f);
        homeArea.setAlpha(1f);
        detailArea.setVisibility(View.VISIBLE);
        detailArea.setAlpha(1f);
        detailArea.setTranslationX(w);
        detailArea.animate().translationX(0f).setDuration(TRANS_MS)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        animating = false;
                        if (pendingUI != null) {
                            Runnable r = pendingUI;
                            pendingUI = null;
                            r.run();
                        }
                    }
                }).start();
    }

    /** Same level-2 → level-1 slide as the diary page (reverse). */
    private void animateToHome() {
        final int w = pageWidth();
        animating = true;
        pendingUI = null;   // leaving: drop any render parked for the feed
        // A BACK during the entrance slide interrupts it. Cancel both and
        // reset explicitly — the cancelled animators drop their end actions.
        homeArea.animate().cancel();
        detailArea.animate().cancel();
        // Symmetric with animateToDetail: hide the feed before sliding the
        // home cards back, so nothing from level 2 lingers over the wallpaper.
        detailArea.setVisibility(View.GONE);
        detailArea.setTranslationX(0f);
        detailArea.setAlpha(1f);
        homeArea.setVisibility(View.VISIBLE);
        homeArea.setTranslationX(-w * 0.24f);
        homeArea.setAlpha(0.55f);
        homeArea.animate().translationX(0f).alpha(1f)
                .setDuration(TRANS_MS)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        homeArea.setTranslationX(0f);
                        homeArea.setAlpha(1f);
                        animating = false;
                    }
                }).start();
    }

    public void showHome() {
        if (fromHub) {
            fromHub = false;
            // Back from a level-3 page returns to the 织星bot hub with the
            // same slide-back motion as every other level-2 page.
            View from = null;
            for (int i = 0; i < detailArea.getChildCount(); i++) {
                View v = detailArea.getChildAt(i);
                if (v != null && v != hubView && v.getVisibility() == View.VISIBLE) {
                    from = v;
                    break;
                }
            }
            showBotHubCore();
            if (from != null) animateToHub(from);
            return;
        }
        boolean leaving = entered;
        entered = false;
        moodDetail = false;
        worldDetail = false;
        personaDetail = false;
        apiDetail = false;
        pluginDetail = false;
        starDetail = false;
        balanceDetail = false;
        dataDetail = false;
        hubDetail = false;
        if (pluginView != null) pluginView.setVisibility(View.GONE);
        clearStickerLayer();
        if (starView != null) starView.setVisibility(View.GONE);
        if (balanceView != null) balanceView.setVisibility(View.GONE);
        if (dataView != null) dataView.setVisibility(View.GONE);
        if (qqbotView != null) qqbotView.setVisibility(View.GONE);
        if (hubView != null) hubView.setVisibility(View.GONE);
        if (personaView != null) personaView.setVisibility(View.GONE);
        if (apiView != null) apiView.setVisibility(View.GONE);
        if (worldWeb != null) worldWeb.onPause();
        // A late mood callback must never repaint the entry list.
        moodGeneration++;
        moodLoading = false;
        // Back to the tab surface: wallpaper shows through again.
        root.setBackground(homeBackdrop);
        host.setDockVisible(true);
        host.setPagerEnabled(true);
        host.setHeaderVisible(true);
        host.setHeaderReplyVisible(true);
        // Give the shared header its normal two lines back.
        host.setHeaderText(null, null, false);
        if (!leaving) {
            // Constructed but never entered: no slide, just the entry list.
            homeArea.setVisibility(View.VISIBLE);
            homeArea.setAlpha(1f);
            homeArea.setTranslationX(0f);
            detailArea.setVisibility(View.GONE);
            return;
        }
        animateToHome();
    }

    public void showFeed() {
        if (entered && !fromHub) return;
        entered = true;
        fromHub = false;
        moodDetail = false;
        worldDetail = false;
        personaDetail = false;
        apiDetail = false;
        pluginDetail = false;
        starDetail = false;
        balanceDetail = false;
        dataDetail = false;
        // 所有切页同步工作先做完（两遍重复的 setVisibility 合成一遍），
        // 确保下面两个动画在同一帧干净启动，首帧不被重排/换背景抢走。
        if (worldWeb != null) worldWeb.onPause();
        if (pluginView != null) pluginView.setVisibility(View.GONE);
        clearStickerLayer();
        if (starView != null) starView.setVisibility(View.GONE);
        if (balanceView != null) balanceView.setVisibility(View.GONE);
        if (dataView != null) dataView.setVisibility(View.GONE);
        if (qqbotView != null) qqbotView.setVisibility(View.GONE);
        if (hubView != null) hubView.setVisibility(View.GONE);
        if (personaView != null) personaView.setVisibility(View.GONE);
        if (apiView != null) apiView.setVisibility(View.GONE);
        if (moodView != null) moodView.setVisibility(View.GONE);
        if (worldView != null) worldView.setVisibility(View.GONE);
        // The feed owns the screen below the shared header: the dock steps
        // aside and the page slides in. The header itself STAYS — 设置页同方案,
        // only its two lines change (空间动态 / 共 N 条).
        host.setDockVisible(false);
        host.setPagerEnabled(false);
        host.setHeaderReplyVisible(true);
        // 整页底色画在 root 上：root 的 padding 区域也被盖住，
        // 四周不再漏出一圈壁纸色带（画在 detailArea 上永远盖不到）。
        root.setBackground(feedBackdrop);
        pull.setVisibility(View.VISIBLE);
        // 切页同步工作已在当帧落定；下一帧再一起起跑滑入与顶栏动画，
        // 不让首次布局/换背景吃掉动画首帧（无守卫、不挂 load）。
        root.post(new Runnable() {
            @Override public void run() {
                animateToDetail();
                // force=true 让重复进入（标题已是「空间动态」）也照常播动画。
                host.setHeaderText("空间动态", feedSub, true, true);
                // 先把入场动画走完，再铺缓存或发起 /moments 读取；
                // 网络请求、本地大脑冷启动和卡片重建绝不与滑入并行。
                afterSlide(new Runnable() {
                    @Override public void run() {
                        if (!entered || moodDetail || worldDetail || fromHub) return;
                        if (lastData != null
                                && System.currentTimeMillis() - lastLoadAt < 20000L) {
                            render(lastData);
                        } else {
                            load();
                        }
                    }
                });
            }
        });
    }

    /** 动态页的第二个二级入口：共享顶栏，左侧角色胶囊切换右侧心情详情。 */
    public void showMood() {
        if (entered && !fromHub) return;
        entered = true;
        moodDetail = true;
        worldDetail = false;
        if (worldWeb != null) worldWeb.onPause();
        host.setDockVisible(false);
        host.setPagerEnabled(false);
        // 这一页不要右上角的消息图标：安静看心情。
        host.setHeaderReplyVisible(false);
        root.setBackground(homeBackdrop);
        pull.setVisibility(View.GONE);
        paintMoodRail();
        if (moodView != null) moodView.setVisibility(View.VISIBLE);
        if (worldView != null) worldView.setVisibility(View.GONE);
        if (personaView != null) personaView.setVisibility(View.GONE);
        if (apiView != null) apiView.setVisibility(View.GONE);
        if (pluginView != null) pluginView.setVisibility(View.GONE);
        clearStickerLayer();
        if (starView != null) starView.setVisibility(View.GONE);
        if (balanceView != null) balanceView.setVisibility(View.GONE);
        if (dataView != null) dataView.setVisibility(View.GONE);
        if (qqbotView != null) qqbotView.setVisibility(View.GONE);
        if (hubView != null) hubView.setVisibility(View.GONE);
        root.post(new Runnable() {
            @Override public void run() {
                animateToDetail();
                host.setHeaderText("今日心情", "这里记录着她们的情绪变化", true);
                // 与空间动态一致：等滑入跑完再铺缓存或发起读取，首帧不做卡片重建。
                afterSlide(new Runnable() {
                    @Override public void run() {
                        if (!entered || !moodDetail || fromHub) return;
                        boolean cached = moodCache != null;
                        if (cached) {
                            // 有上一轮的数据就直接铺上，不留白屏。
                            renderMood(moodCache);
                            if (System.currentTimeMillis() - moodCacheAt < 20000L) return;
                        }
                        loadMood(cached);
                    }
                });
            }
        });
    }

    /** Jump straight to 角色人格卡 with the "＋ 新增角色" form open. */
    public void showPersonaCreate() {
        showPersona();
        if (personaPage != null) personaPage.openNewRole();
    }

    public void showPersona() {
        if (entered && !fromHub) return;
        entered = true;
        moodDetail = false;
        worldDetail = false;
        personaDetail = true;
        apiDetail = false;
        if (worldWeb != null) worldWeb.onPause();
        host.setDockVisible(false);
        host.setPagerEnabled(false);
        host.setHeaderText("角色人格卡", "添加或修改人格 · 同步消息页", true);
        host.setHeaderReplyVisible(false);
        root.setBackground(Glass.glassBackdrop(a, t));
        pull.setVisibility(View.GONE);
        PersonaCard.syncAll(a);
        if (moodView != null) moodView.setVisibility(View.GONE);
        if (worldView != null) worldView.setVisibility(View.GONE);
        if (qqbotView != null) qqbotView.setVisibility(View.GONE);
        if (personaView != null) personaView.setVisibility(View.VISIBLE);
        if (personaPage != null) personaPage.syncAvatars();
        if (apiView != null) apiView.setVisibility(View.GONE);
        if (pluginView != null) pluginView.setVisibility(View.GONE);
        clearStickerLayer();
        if (starView != null) starView.setVisibility(View.GONE);
        if (balanceView != null) balanceView.setVisibility(View.GONE);
        if (dataView != null) dataView.setVisibility(View.GONE);
        if (qqbotView != null) qqbotView.setVisibility(View.GONE);
        if (hubView != null) hubView.setVisibility(View.GONE);
        animateToDetail();
    }

    /** 动态页第五个入口：模型接口与织星本地设置。 */
    public void showApi() {
        if (entered && !fromHub) return;
        entered = true;
        moodDetail = false;
        worldDetail = false;
        personaDetail = false;
        apiDetail = true;
        if (worldWeb != null) worldWeb.onPause();
        host.setDockVisible(false);
        host.setPagerEnabled(false);
        host.setHeaderText("模型接口", "织星本地（纯本机） · 自填 API Key", true);
        host.setHeaderReplyVisible(false);
        root.setBackground(Glass.glassBackdrop(a, t));
        pull.setVisibility(View.GONE);
        if (moodView != null) moodView.setVisibility(View.GONE);
        if (worldView != null) worldView.setVisibility(View.GONE);
        if (personaView != null) personaView.setVisibility(View.GONE);
        if (apiView != null) apiView.setVisibility(View.VISIBLE);
        if (pluginView != null) pluginView.setVisibility(View.GONE);
        clearStickerLayer();
        if (starView != null) starView.setVisibility(View.GONE);
        if (balanceView != null) balanceView.setVisibility(View.GONE);
        if (dataView != null) dataView.setVisibility(View.GONE);
        if (qqbotView != null) qqbotView.setVisibility(View.GONE);
        if (hubView != null) hubView.setVisibility(View.GONE);
        animateToDetail();
    }

    /** 动态页入口：插件与主动消息规则。 */
    public void showPlugins() {
        if (entered && !fromHub) return;
        entered = true;
        moodDetail = false;
        worldDetail = false;
        personaDetail = false;
        apiDetail = false;
        pluginDetail = true;
        if (worldWeb != null) worldWeb.onPause();
        host.setDockVisible(false);
        host.setPagerEnabled(false);
        host.setHeaderText("插件", "记忆 / 日记 / 联网 / 表情包 / 主动消息", true);
        host.setHeaderReplyVisible(false);
        root.setBackground(Glass.glassBackdrop(a, t));
        clearStickerLayer();
        pull.setVisibility(View.GONE);
        if (moodView != null) moodView.setVisibility(View.GONE);
        if (worldView != null) worldView.setVisibility(View.GONE);
        if (personaView != null) personaView.setVisibility(View.GONE);
        if (apiView != null) apiView.setVisibility(View.GONE);
        if (pluginView != null) pluginView.setVisibility(View.VISIBLE);
        if (starView != null) starView.setVisibility(View.GONE);
        if (balanceView != null) balanceView.setVisibility(View.GONE);
        if (dataView != null) dataView.setVisibility(View.GONE);
        if (qqbotView != null) qqbotView.setVisibility(View.GONE);
        if (hubView != null) hubView.setVisibility(View.GONE);
        animateToDetail();
    }

    /** 动态页第七个入口：记忆星图（本地 LivingMemory 数据）。 */
    public void showStarMap() {
        if (entered && !fromHub) return;
        entered = true;
        moodDetail = false;
        worldDetail = false;
        personaDetail = false;
        apiDetail = false;
        pluginDetail = false;
        starDetail = true;
        if (worldWeb != null) worldWeb.onPause();
        host.setDockVisible(false);
        host.setPagerEnabled(false);
        host.setHeaderText("记忆星图", "按重要度点亮 · 点星看内容", true);
        host.setHeaderReplyVisible(false);
        root.setBackground(Glass.glassBackdrop(a, t));
        pull.setVisibility(View.GONE);
        if (starPage != null) starPage.refresh();
        if (moodView != null) moodView.setVisibility(View.GONE);
        if (worldView != null) worldView.setVisibility(View.GONE);
        if (personaView != null) personaView.setVisibility(View.GONE);
        if (apiView != null) apiView.setVisibility(View.GONE);
        if (pluginView != null) pluginView.setVisibility(View.GONE);
        if (starView != null) starView.setVisibility(View.VISIBLE);
        if (balanceView != null) balanceView.setVisibility(View.GONE);
        if (dataView != null) dataView.setVisibility(View.GONE);
        if (qqbotView != null) qqbotView.setVisibility(View.GONE);
        if (hubView != null) hubView.setVisibility(View.GONE);
        animateToDetail();
    }

    /** 动态页总入口：织星bot，集人格卡/插件/星图/接口/余额/数据。 */
    /** BACK closes the persona edit screen before leaving the card list. */
    public boolean dismissPersonaEdit() {
        return personaPage != null && personaPage.dismissEdit();
    }

    /** Refresh voice sample labels after a picked audio file was saved. */
    public void onVoiceSampleUpdated() {
        if (apiPage != null) apiPage.refreshVoiceUi();
        if (personaPage != null) personaPage.refreshSampleStatus();
    }

    /** Open / close the sticker manager over the plugin page, with the same slide as level-3 pages. */
    public void showStickers() {
        if (stickerLayer == null || stickerPage == null) return;
        stickerPage.refresh();
        stickerLayer.animate().cancel();
        final int w = pageWidth();
        stickerLayer.setVisibility(View.VISIBLE);
        stickerLayer.setAlpha(1f);
        stickerLayer.setTranslationX(w);
        stickerLayer.animate().translationX(0f).setDuration(TRANS_MS)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
    }

    public void hideStickers() {
        if (stickerLayer == null) return;
        if (stickerLayer.getVisibility() != View.VISIBLE) {
            if (pluginsPage != null) pluginsPage.refreshStickerCount();
            return;
        }
        stickerLayer.animate().cancel();
        final int w = pageWidth();
        stickerLayer.setTranslationX(0f);
        stickerLayer.setAlpha(1f);
        stickerLayer.animate().translationX(w).alpha(0.7f)
                .setDuration(TRANS_MS)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        stickerLayer.setVisibility(View.GONE);
                        stickerLayer.setTranslationX(0f);
                        stickerLayer.setAlpha(1f);
                        if (pluginsPage != null) pluginsPage.refreshStickerCount();
                    }
                }).start();
    }

    /** True while the sticker manager overlay is on screen. */
    public boolean isStickerOpen() {
        return stickerLayer != null && stickerLayer.getVisibility() == View.VISIBLE;
    }

    /** BACK closes the sticker manager back to the plugin page, not the hub. */
    public boolean dismissSticker() {
        if (!isStickerOpen()) return false;
        hideStickers();
        return true;
    }

    /** Instantly clear the sticker overlay when leaving the whole detail area. */
    private void clearStickerLayer() {
        if (stickerLayer == null) return;
        stickerLayer.animate().cancel();
        stickerLayer.setVisibility(View.GONE);
        stickerLayer.setTranslationX(0f);
        stickerLayer.setAlpha(1f);
    }

    /** Refresh sticker views after an import finished in MainActivity. */
    public void onStickersUpdated() {
        if (stickerPage != null) stickerPage.refresh();
        if (pluginsPage != null) pluginsPage.refreshStickerCount();
    }

    /** True when a level-3 page under the 织星bot hub is currently visible. */
    public boolean hasHubChild() {
        if (!hubDetail || detailArea == null || hubView == null) return false;
        for (int i = 0; i < detailArea.getChildCount(); i++) {
            View v = detailArea.getChildAt(i);
            if (v != null && v != hubView && v.getVisibility() == View.VISIBLE)
                return true;
        }
        return false;
    }

    /** Forward the picked-backup restore result and refresh role-based pages. */
    public void showRestoreResult(String msg) {
        if (dataPage != null) dataPage.showRestoreResult(msg);
        if (msg != null && msg.startsWith("导入完成")) {
            buildMoodRail();
            moodCache = null;
            moodCacheAt = 0;
            moodGeneration++;
            if (starPage != null) starPage.refresh();
            if (moodDetail) loadMood(true);
        }
    }

    public void showBotHub() {
        showBotHubCore();
        animateToDetail();
    }

    /** 设置页进「织星bot」：不播 homeArea→detailArea 滑动，免得闪出动态页三个 card。 */
    public void showBotHubInstant() {
        showBotHubCore();
        homeArea.animate().cancel();
        detailArea.animate().cancel();
        homeArea.setVisibility(View.GONE);
        homeArea.setTranslationX(0f);
        homeArea.setAlpha(1f);
        detailArea.setVisibility(View.VISIBLE);
        detailArea.setTranslationX(0f);
        detailArea.setAlpha(1f);
        animating = false;
    }

    private void bindHeroAvatar() {
        hero.avatarView().setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MyProfileCard.show(a, t, host);
            }
        });
        Ui.press(hero.avatarView());
    }

    private void showBotHubCore() {
        fromHub = false;
        entered = true;
        moodDetail = false; worldDetail = false; personaDetail = false;
        apiDetail = false; pluginDetail = false; starDetail = false;
        balanceDetail = false; dataDetail = false; hubDetail = true;
        if (worldWeb != null) worldWeb.onPause();
        host.setDockVisible(false);
        host.setPagerEnabled(false);
        host.setHeaderText("织星bot", "人格 · 插件 · 记忆 · 数据", true);
        host.setHeaderReplyVisible(false);
        root.setBackground(Glass.glassBackdrop(a, t));
        pull.setVisibility(View.GONE);
        if (moodView != null) moodView.setVisibility(View.GONE);
        if (worldView != null) worldView.setVisibility(View.GONE);
        if (personaView != null) personaView.setVisibility(View.GONE);
        if (apiView != null) apiView.setVisibility(View.GONE);
        if (pluginView != null) pluginView.setVisibility(View.GONE);
        clearStickerLayer();
        if (starView != null) starView.setVisibility(View.GONE);
        if (balanceView != null) balanceView.setVisibility(View.GONE);
        if (dataView != null) dataView.setVisibility(View.GONE);
        if (qqbotView != null) qqbotView.setVisibility(View.GONE);
        if (hubView != null) hubView.setVisibility(View.VISIBLE);
    }

    /** 设置 › 织星bot: slide the hub in from the right without flashing the 动态 cards. */
    public void showBotHubAnimated() {
        showBotHubCore();
        final int w = pageWidth();
        homeArea.animate().cancel();
        detailArea.animate().cancel();
        homeArea.setVisibility(View.GONE);
        detailArea.setVisibility(View.VISIBLE);
        detailArea.setAlpha(0.4f);
        detailArea.setTranslationX(w);
        animating = true;
        detailArea.animate().translationX(0f).alpha(1f).setDuration(250)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        animating = false;
                        detailArea.setTranslationX(0f);
                    }
                }).start();
    }

    /** BACK from 设置 › 织星bot: slide the hub out right without showing the 动态 cards. */
    public void hideBotHubAnimated() {
        final int w = pageWidth();
        homeArea.animate().cancel();
        detailArea.animate().cancel();
        animating = true;
        detailArea.animate().translationX(w).alpha(0f)
                .setDuration(200)
                .setInterpolator(new android.view.animation.AccelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        detailArea.setVisibility(View.GONE);
                        detailArea.setTranslationX(0f);
                        detailArea.setAlpha(1f);
                        // Keep the home surface visible: returning from 设置
                        // lands on the 动态 tab without a tab switch, so a
                        // GONE homeArea left the page blank.
                        homeArea.setVisibility(View.VISIBLE);
                        homeArea.setTranslationX(0f);
                        homeArea.setAlpha(1f);
                        entered = false;
                        hubDetail = false;
                        animating = false;
                    }
                }).start();
    }

    /** Slide a level-3 page out to the right and bring the hub back, matching animateToHome(). */
    private void animateToHub(final View from) {
        final int w = pageWidth();
        animating = true;
        from.animate().cancel();
        hubView.animate().cancel();
        from.setTranslationX(0f);
        from.setAlpha(1f);
        hubView.setVisibility(View.VISIBLE);
        hubView.setTranslationX(-w * 0.24f);
        hubView.setAlpha(0.55f);
        from.animate().translationX(w).alpha(0.7f)
                .setDuration(TRANS_MS)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
        hubView.animate().translationX(0f).alpha(1f)
                .setDuration(TRANS_MS)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        from.setVisibility(View.GONE);
                        from.setTranslationX(0f);
                        from.setAlpha(1f);
                        hubView.setTranslationX(0f);
                        hubView.setAlpha(1f);
                        animating = false;
                    }
                }).start();
    }

    /** 模型余额（主模型 / 语音服务两张卡）。 */
    public void showBalance() {
        if (entered && !fromHub) return;
        entered = true;
        moodDetail = false; worldDetail = false; personaDetail = false;
        apiDetail = false; pluginDetail = false; starDetail = false;
        balanceDetail = true; dataDetail = false;
        if (worldWeb != null) worldWeb.onPause();
        host.setDockVisible(false);
        host.setPagerEnabled(false);
        host.setHeaderText("模型余额", "主对话模型 / 语音服务", true);
        host.setHeaderReplyVisible(false);
        if (balancePage != null) balancePage.refreshInfo();
        root.setBackground(Glass.glassBackdrop(a, t));
        pull.setVisibility(View.GONE);
        if (moodView != null) moodView.setVisibility(View.GONE);
        if (worldView != null) worldView.setVisibility(View.GONE);
        if (personaView != null) personaView.setVisibility(View.GONE);
        if (apiView != null) apiView.setVisibility(View.GONE);
        if (pluginView != null) pluginView.setVisibility(View.GONE);
        clearStickerLayer();
        if (starView != null) starView.setVisibility(View.GONE);
        if (balanceView != null) balanceView.setVisibility(View.VISIBLE);
        if (dataView != null) dataView.setVisibility(View.GONE);
        if (qqbotView != null) qqbotView.setVisibility(View.GONE);
        if (hubView != null) hubView.setVisibility(View.GONE);
        animateToDetail();
    }

    /** 动态页第十个入口：本机数据与运行日志。 */
    public void showData() {
        if (entered && !fromHub) return;
        entered = true;
        moodDetail = false; worldDetail = false; personaDetail = false;
        apiDetail = false; pluginDetail = false; starDetail = false;
        balanceDetail = false; dataDetail = true;
        if (worldWeb != null) worldWeb.onPause();
        host.setDockVisible(false);
        host.setPagerEnabled(false);
        host.setHeaderText("数据", "导出备份 · 导入备份 · 查看日志", true);
        host.setHeaderReplyVisible(false);
        root.setBackground(Glass.glassBackdrop(a, t));
        pull.setVisibility(View.GONE);
        if (dataPage != null) dataPage.refreshStats();
        if (moodView != null) moodView.setVisibility(View.GONE);
        if (worldView != null) worldView.setVisibility(View.GONE);
        if (personaView != null) personaView.setVisibility(View.GONE);
        if (apiView != null) apiView.setVisibility(View.GONE);
        if (pluginView != null) pluginView.setVisibility(View.GONE);
        clearStickerLayer();
        if (starView != null) starView.setVisibility(View.GONE);
        if (balanceView != null) balanceView.setVisibility(View.GONE);
        if (dataView != null) dataView.setVisibility(View.VISIBLE);
        if (qqbotView != null) qqbotView.setVisibility(View.GONE);
        if (hubView != null) hubView.setVisibility(View.GONE);
        animateToDetail();
    }

    /** Jump from QQbot to the 新增角色 card page, returning on save. */
    private void openNewRoleForQQBot() {
        qqbotRoleFlow = true;
        qqbotPendingAppId = qqbotPage == null ? "" : qqbotPage.pendingNewRoleAppId;
        entered = false;
        fromHub = true;
        showPersonaCreate();
    }

    /** 织星bot › QQbot：扫码绑定多机器人、角色绑定与双向联动。 */
    public void showQQBot() {
        if (entered && !fromHub) return;
        entered = true;
        moodDetail = false; worldDetail = false; personaDetail = false;
        apiDetail = false; pluginDetail = false; starDetail = false;
        balanceDetail = false; dataDetail = false;
        if (worldWeb != null) worldWeb.onPause();
        host.setDockVisible(false);
        host.setPagerEnabled(false);
        host.setHeaderText("QQbot", "扫码绑定 · 角色联动 · 号主私聊", true);
        host.setHeaderReplyVisible(false);
        root.setBackground(Glass.glassBackdrop(a, t));
        pull.setVisibility(View.GONE);
        if (moodView != null) moodView.setVisibility(View.GONE);
        if (worldView != null) worldView.setVisibility(View.GONE);
        if (personaView != null) personaView.setVisibility(View.GONE);
        if (apiView != null) apiView.setVisibility(View.GONE);
        if (pluginView != null) pluginView.setVisibility(View.GONE);
        clearStickerLayer();
        if (starView != null) starView.setVisibility(View.GONE);
        if (balanceView != null) balanceView.setVisibility(View.GONE);
        if (dataView != null) dataView.setVisibility(View.GONE);
        if (hubView != null) hubView.setVisibility(View.GONE);
        if (qqbotView != null) qqbotView.setVisibility(View.VISIBLE);
        animateToDetail();
    }

    // ---------------------------------------------- 心情页的角色胶囊与详情
    /** (Re)build the left role rail from the current persona cards. */
    private void buildMoodRail() {
        if (moodRail == null) return;
        moodRail.removeAllViews();
        TextView railTitle = Ui.text(a, "角色", 10, t.subText, true);
        railTitle.setPadding(dp(8), 0, 0, dp(8));
        moodRail.addView(railTitle);
        MOOD_TABS = dynamicWhos();
        MOOD_NAMES = dynamicNames();
        moodPills = new TextView[MOOD_TABS.length];
        moodTicks = new View[MOOD_TABS.length];
        if (moodSelected >= MOOD_TABS.length) moodSelected = 0;
        for (int i = 0; i < MOOD_TABS.length; i++) {
            final int idx = i;
            FrameLayout holder = new FrameLayout(a);
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            hp.bottomMargin = dp(6);
            holder.setLayoutParams(hp);
            TextView pill = Ui.text(a, MOOD_NAMES[i], 13, t.text, true);
            pill.setPadding(dp(8), dp(12), dp(9), dp(12));
            pill.setBackground(Glass.liquid(a, t, dp(14)));
            holder.addView(pill, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT));
            View tick = new View(a);
            tick.setBackground(Ui.round(t.primary, dp(2)));
            FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                    dp(3), dp(18), Gravity.END | Gravity.CENTER_VERTICAL);
            tp.rightMargin = dp(2);
            tick.setVisibility(View.GONE);
            holder.addView(tick, tp);
            holder.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selectMoodPerson(idx); }
            });
            Ui.press(holder);
            moodPills[i] = pill;
            moodTicks[i] = tick;
            moodRail.addView(holder);
        }
        paintMoodRail();
    }

    private void selectMoodPerson(int idx) {
        if (idx < 0 || idx >= MOOD_TABS.length) return;
        moodSelected = idx;
        paintMoodRail();
        if (moodCache != null && idx < moodCache.length) renderMood(moodCache);
        else renderMoodLoading();
        if (moodColumn != null && moodColumn.getParent() instanceof ScrollView) {
            ((ScrollView) moodColumn.getParent()).scrollTo(0, 0);
        }
    }

    private void paintMoodRail() {
        for (int i = 0; i < MOOD_TABS.length; i++) {
            TextView pill = moodPills[i];
            if (pill == null) continue;
            boolean on = i == moodSelected;
            pill.setBackground(Glass.liquid(a, t, dp(14), on));
            pill.setTextColor(on ? t.primary : t.text);
            if (moodTicks[i] != null)
                moodTicks[i].setVisibility(on ? View.VISIBLE : View.GONE);
        }
    }

    private ScrollView scroll;
    private PullRefreshLayout pull;

    /** When the feed was last rebuilt from the network. */
    private long lastLoadAt = 0L;

    private String currentMeStamp() {
        return Store.userAvatarPath(a) + "|" + Store.userNicknameRaw(a);
    }

    @Override public View view() { return root; }
    @Override public void onShow() {
        if (worldDetail) return;   // 世界页只靠 WebView 自己活着，不拉说说/心情
        long av = Store.p(a).getLong("avatar_ver", 0L);
        boolean avChanged = avatarVer >= 0 && av != avatarVer;
        avatarVer = av;
        if (moodDetail) {
            if (moodLoading) return;
            if (moodCache != null) {
                // Already on screen from the cache; only refresh when it is
                // old enough that a change could plausibly be waiting.
                if (!avChanged
                        && System.currentTimeMillis() - moodCacheAt < 20000L)
                    return;
                loadMood(true);
                return;
            }
            if (!avChanged && moodLoadedAt > 0
                    && System.currentTimeMillis() - moodLoadedAt < 20000L) {
                return;
            }
            loadMood(false);
            return;
        }
        // A 说说's avatar is read from local storage when the row is built, so
        // a photo or name changed in 设置 would otherwise never show up here.
        if (lastData != null
                && (avChanged || !currentMeStamp().equals(meStamp))) {
            render(lastData);
            return;
        }
        // She may have posted something since the page was built. The feed is
        // cheap to read, and never refreshing it is what made a new 说说
        // invisible until the whole app was restarted.
        if (loading) return;
        // Flipping dock tabs used to tear down and re-inflate every post over
        // the network each time. Twenty seconds still feels live, but avoids
        // the stutter (and the radio wake-up) on a quick page switch.
        if (lastData != null
                && System.currentTimeMillis() - lastLoadAt < 20000L) return;
        load();
    }
    @Override public void onAction() {
        if (worldDetail) return;
        if (moodDetail) loadMood(false);
        else load();
    }

    /** The shared header swaps its corner art to refresh on this page. */
    public boolean isMoodDetail() { return moodDetail; }

    // ------------------------------------------------------------------ data
    private void load() {
        if (loading) {
            if (pull != null) pull.finishRefresh();
            return;
        }
        loading = true;
        lastLoadAt = System.currentTimeMillis();
        // A silent refresh: only announce the read when there is nothing on
        // screen to look at yet.
        if (feed.getChildCount() == 0) setStatus("正在读取…");
        final String url = Store.url(a);
        final String key = Store.key(a);
        new Thread(new Runnable() {
            @Override public void run() {
                ChatClient.fetchJson(url, key, "/moments",
                        new ChatClient.JsonCallback() {
                    @Override public void onDone(final JSONObject data) {
                        a.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                loading = false;
                                afterSlide(new Runnable() {
                                    @Override public void run() {
                                        render(data);
                                        if (pull != null) pull.finishRefresh("刷新成功");
                                    }
                                });
                            }
                        });
                    }
                    @Override public void onError(final String m) {
                        a.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                loading = false;
                                afterSlide(new Runnable() {
                                    @Override public void run() {
                                        setStatus("暂时读不到");
                                        renderError(m);
                                        if (pull != null) pull.finishRefresh("刷新失败，再试一次");
                                    }
                                });
                            }
                        });
                    }
                });
            }
        }).start();
    }

    // ------------------------------------------------------------- 今日心情
    /** 两只角色各自的一份心情：今天 + 最近六天，直接读对话页那个接口。 */
    private static class MoodBundle {
        final String who;
        final String[] dates = new String[MOOD_DAYS];
        final JSONArray[] days = new JSONArray[MOOD_DAYS];
        JSONObject now;
        boolean ok;
        MoodBundle(String w) { who = w; }
    }

    private void loadMood(boolean silent) {
        if (moodLoading) {
            if (moodPull != null && moodPull.isRefreshing())
                moodPull.finishRefresh();
            return;
        }
        moodLoading = true;
        moodLoadedAt = System.currentTimeMillis();
        final int gen = ++moodGeneration;
        // 后台补数据时不动屏幕上已有的卡片，避免闪一下或把滚动位置顶走。
        if (!silent || moodCache == null) renderMoodLoading();
        final String url = Store.url(a);
        final String key = Store.key(a);
        String[] keys = dynamicWhos();
        final MoodBundle[] bundles = new MoodBundle[keys.length];
        for (int i = 0; i < keys.length; i++) bundles[i] = new MoodBundle(keys[i]);
        if (bundles.length == 0) {
            moodLoading = false;
            a.runOnUiThread(new Runnable() {
                @Override public void run() { renderMoodLoading(); }
            });
            return;
        }
        final int[] done = { 0 };
        for (int i = 0; i < bundles.length; i++) {
            final MoodBundle target = bundles[i];
            new Thread(new Runnable() {
                @Override public void run() {
                    try { fetchMoodBundle(url, key, target); }
                    catch (Throwable ignored) {}
                    a.runOnUiThread(new Runnable() {
                        @Override public void run() {
                            done[0]++;
                            if (done[0] < bundles.length) return;
                            if (gen == moodGeneration) moodLoading = false;
                            // 就算这一轮被「返回」打断了，也把完整结果存下来，
                            // 下次进来能直接画。
                            if (gen == moodGeneration || moodCache == null) {
                                moodCache = bundles;
                                moodCacheAt = System.currentTimeMillis();
                            }
                            if (moodPull != null && moodPull.isRefreshing()) {
                                boolean any = false;
                                for (MoodBundle b : bundles) any |= b.ok;
                                moodPull.finishRefresh(any ? "刷新成功"
                                        : "刷新失败，再试一次");
                            }
                            if (gen != moodGeneration || !moodDetail) return;
                            renderMood(bundles);
                        }
                    });
                }
            }).start();
        }
    }

    private void fetchMoodBundle(String url, String key, MoodBundle out) {
        Calendar cal = Calendar.getInstance(
                TimeZone.getTimeZone("Asia/Shanghai"));
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        fmt.setTimeZone(cal.getTimeZone());
        for (int i = 0; i < MOOD_DAYS; i++) {
            final String date = fmt.format(cal.getTime());
            final int slot = i;
            out.dates[slot] = date;
            try {
                ChatClient.fetchJson(url, key, "/mood/diary?who=" + out.who
                        + "&date=" + date, new ChatClient.JsonCallback() {
                    @Override public void onDone(JSONObject d) {
                        // 网关有时会因为会话串线回错身份：宁可空着，也别把
                        // 角色的心情画到 QQ 卡上（用户明确说对不上）。
                        String got = d.optString("who", "");
                        if (got.length() > 0 && !got.equals(out.who)) return;
                        out.ok = true;
                        out.days[slot] = d.optJSONArray("rows");
                    }
                    @Override public void onError(String m) { /* 老网关没这段 */ }
                });
            } catch (Throwable ignored) {}
            cal.add(Calendar.DAY_OF_MONTH, -1);
        }
        // 当前心情直接读对话页同一个 /mood，不拿 /mood/diary 里那份转述，
        // 保证和对话页胶囊显示的一致。
        try {
            ChatClient.fetchJson(url, key, "/mood?who=" + out.who,
                    new ChatClient.JsonCallback() {
                @Override public void onDone(JSONObject d) {
                    String got = d.optString("who", "");
                    if (got.length() > 0 && !got.equals(out.who)) return;
                    out.now = d;
                    out.ok = true;
                }
                @Override public void onError(String m) {}
            });
        } catch (Throwable ignored) {}
    }

    private void renderMoodLoading() {
        if (moodColumn == null) return;
        moodColumn.removeAllViews();
        String name = moodSelected >= 0 && moodSelected < MOOD_NAMES.length
                ? MOOD_NAMES[moodSelected] : "她";
        TextView hint = Ui.text(a, name + "的心情正在读…",
                12, t.subText, false);
        hint.setPadding(dp(16), dp(14), dp(16), dp(10));
        moodColumn.addView(hint);
    }

    private void renderMood(MoodBundle[] bundles) {
        if (!moodDetail || moodColumn == null) return;
        int scrollY = 0;
        if (moodColumn.getParent() instanceof ScrollView) {
            scrollY = ((ScrollView) moodColumn.getParent()).getScrollY();
        }
        moodColumn.removeAllViews();
        int idx = Math.min(moodSelected, bundles.length - 1);
        if (idx < 0) idx = 0;
        View card = moodPersonCard(bundles[idx]);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);
        moodColumn.addView(card);
        TextView foot = Ui.text(a, "心情来自对话里的点点滴滴 · 每天自动记下来",
                11, t.subText, false);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, dp(2), 0, dp(6));
        moodColumn.addView(foot);
        if (scrollY > 0 && moodColumn.getParent() instanceof ScrollView) {
            final ScrollView sv = (ScrollView) moodColumn.getParent();
            final int y = scrollY;
            sv.post(new Runnable() {
                @Override public void run() { sv.scrollTo(0, y); }
            });
        }
    }

    private View moodPersonCard(MoodBundle b) {
        String conv = Store.convForKind(a, b.who);
        String name = Store.botName(a, conv);
        if (name.length() == 0) name = "角色";
        String glyph = name.substring(0, 1);
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Glass.momentCard(a, t, dp(20)));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));

        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Avatar.makeFor(a, t, 42, glyph, t.primary, conv));
        LinearLayout names = new LinearLayout(a);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(dp(10), 0, 0, 0);
        names.addView(Ui.text(a, name, 15, t.primary, true));
        head.addView(names, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        String label = "";
        String why = "";
        String light = "ok";
        if (b.now != null) {
            label = b.now.optString("label", "");
            if (label.length() == 0) {
                label = moodName(b.now.optString("mood", ""));
            }
            why = cleanMoodWhy(b.now.optString("why", ""));
            light = b.now.optString("light", "ok");
        }
        if (label.length() == 0) label = "平静";
        int moodColor = "low".equals(light) ? 0xFFE0765E
                : "good".equals(light) ? 0xFF2FBF71 : t.primary;
        head.addView(Ui.pill(a, label, Ui.withAlpha(moodColor, 0x26),
                moodColor, 10, 5, 14));
        card.addView(head);

        TextView nowLine = Ui.text(a, "现在 · " + label
                + (why.length() > 0 ? "（" + why + "）" : ""),
                12, t.subText, false);
        nowLine.setPadding(0, dp(12), 0, dp(2));
        card.addView(nowLine);

        card.addView(moodSection("今天的心情"));
        JSONArray today = b.days[0];
        if (today == null || today.length() == 0) {
            card.addView(moodEmpty("今天还没有情绪起伏，安安静静地待着。"));
        } else {
            for (int i = Math.max(0, today.length() - 8);
                    i < today.length(); i++) {
                card.addView(moodRow(today.optJSONObject(i)));
            }
        }

        card.addView(Ui.divider(a, t.border, 1));
        card.addView(moodSection("最近的心情"));
        boolean any = false;
        for (int d = 1; d < MOOD_DAYS; d++) {
            JSONArray rows = b.days[d];
            if (rows == null || rows.length() == 0) continue;
            any = true;
            TextView day = Ui.text(a, shortDate(b.dates[d]), 11,
                    t.primary, true);
            day.setPadding(0, dp(8), 0, dp(2));
            card.addView(day);
            for (int i = Math.max(0, rows.length() - 2);
                    i < rows.length(); i++) {
                card.addView(moodRow(rows.optJSONObject(i)));
            }
        }
        if (!any) {
            card.addView(moodEmpty("前几天还没有记录，慢慢就会有了。"));
        }
        return card;
    }

    /** Show 年月日 + 时分 on every post, upgrading legacy HH:mm rows. */
    private String momentTime(JSONObject o) {
        String s = o.optString("time", "").trim();
        String date = o.optString("date", "").trim();
        if (s.matches("^\\d{1,2}:\\d{2}$")) {
            long ts = o.optLong("t", 0);
            if (ts <= 0) ts = o.optLong("created_at", 0);
            if (ts > 0) {
                if (ts < 100000000000L) ts *= 1000L;
                return new SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.CHINA)
                        .format(new java.util.Date(ts));
            }
            return date.length() > 0 ? date + " " + s : s;
        }
        return s;
    }

    private View moodSection(String title) {
        TextView tv = Ui.text(a, title, 12, t.text, true);
        tv.setPadding(0, dp(14), 0, dp(4));
        return tv;
    }

    private View moodEmpty(String text) {
        TextView tv = Ui.text(a, text, 11, t.subText, false);
        tv.setPadding(0, dp(4), 0, dp(4));
        return tv;
    }

    private View moodRow(JSONObject row) {
        if (row == null) return new View(a);
        String clock = row.optString("clock", "");
        String label = moodName(row.optString("mood", ""));
        if (label.length() == 0) label = row.optString("mood", "");
        String why = cleanMoodWhy(row.optString("why", ""));
        double v = row.optDouble("v", 0);
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(4), 0, dp(4));
        View dot = new View(a);
        dot.setBackground(Ui.round(moodDotColor(v), dp(4)));
        r.addView(dot, new LinearLayout.LayoutParams(dp(8), dp(8)));
        TextView tv = Ui.text(a, (clock.length() > 0 ? clock + "　" : "")
                + label + (why.length() > 0 ? " · " + why : ""),
                11, t.text, false);
        tv.setPadding(dp(9), 0, 0, 0);
        r.addView(tv, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return r;
    }

    private int moodDotColor(double v) {
        if (v >= 0.35) return 0xFF2FBF71;
        if (v <= -0.25) return 0xFFE0765E;
        return Ui.withAlpha(t.primary, 0xBB);
    }

    /** QQ 的角色不会这么称呼对方；旧心情记录里的错词在这里兜住。 */
    private static String cleanMoodWhy(String why) {
        if (why == null) return "";
        return why.replace("老公", "主人");
    }

    private static String moodName(String key) {
        if ("happy".equals(key)) return "开心";
        if ("excited".equals(key)) return "兴奋";
        if ("shy".equals(key)) return "害羞";
        if ("needy".equals(key)) return "黏人";
        if ("hurt".equals(key)) return "委屈";
        if ("sad".equals(key)) return "难过";
        if ("angry".equals(key)) return "生气";
        if ("jealous".equals(key)) return "吃醋";
        if ("sleepy".equals(key)) return "困";
        if ("proud".equals(key)) return "得意";
        if ("bored".equals(key)) return "无聊";
        if ("calm".equals(key)) return "平静";
        return "";
    }

    private static String shortDate(String date) {
        if (date == null || date.length() < 10) return "";
        try {
            String[] p = date.split("-");
            return Integer.parseInt(p[1]) + "月" + Integer.parseInt(p[2]) + "日";
        } catch (Exception e) {
            return date;
        }
    }

    private void render(JSONObject data) {
        failed = false;
        // Kept so a changed avatar or nickname can repaint this list without
        // another round trip.
        lastData = data;
        meStamp = currentMeStamp();
        feed.removeAllViews();
        // Her header block and the compose row scroll with the posts.
        hero.refresh();
        bindHeroAvatar();
        hero.setFlat();
        feed.addView(hero.view(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        feed.addView(composeRow());
        JSONArray items = data.optJSONArray("items");
        int count = items == null ? 0 : items.length();
        int likes = 0, comments = 0;
        setStatus(count == 0 ? "还没有动态" : "共 " + count + " 条");
        hero.stats(String.valueOf(data.optInt("total", count)), "—", "—");

        boolean learned = false;
        for (int i = 0; i < count; i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            // The gateway knows which rows came from the app. Remember them
            // locally too, so a gateway restart or an older server still
            // leaves the ⋮ menu on the posts this phone wrote.
            if (o.optBoolean("mine", false)) {
                String mid = o.optString("id", "");
                if (mid.length() > 0 && myIds.add(mid)) learned = true;
            }
            likes += o.optInt("likes", 0);
            comments += o.optInt("comment_count", 0);
            feed.addView(makePost(o));
            if (i < count - 1) feed.addView(rule());
        }
        if (learned) saveMyIds();
        hero.stats(null, String.valueOf(likes), String.valueOf(comments));

        if (count == 0) {
            feed.addView(emptyCard());
        }
        TextView foot = Ui.text(a, "来自TA的空间 · 每天都会长一点新内容",
                11, t.subText, false);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, dp(14), 0, dp(4));
        feed.addView(foot);

        if (keepScroll >= 0) {
            final int y = keepScroll;
            keepScroll = -1;
            feed.post(new Runnable() {
                @Override public void run() { scroll.scrollTo(0, y); }
            });
        }
    }

    private void renderError(String message) {
        failed = true;
        feed.removeAllViews();
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(Glass.momentCard(a, t, dp(18)));
        card.setPadding(dp(18), dp(26), dp(18), dp(22));
        card.addView(Avatar.make(a, t, 54, "星", t.primary));
        TextView h = Ui.text(a, "动态暂时读不出来", 15, t.text, true);
        h.setPadding(0, dp(14), 0, dp(5));
        card.addView(h);
        TextView s = Ui.text(a, message, 12, t.subText, false);
        s.setGravity(Gravity.CENTER);
        card.addView(s);
        TextView retry = Ui.pill(a, "再试一次", t.primary,
                Color.WHITE, 14, 7, 12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        retry.setLayoutParams(lp);
        retry.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { load(); }
        });
        card.addView(retry);
        feed.addView(card);
    }

    private View emptyCard() {
        TextView tv = Ui.text(a, "她还没有发过说说，等一等吧。",
                13, t.subText, false);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(Glass.momentCard(a, t, dp(14)));
        tv.setPadding(dp(16), dp(28), dp(16), dp(28));
        return tv;
    }

    /** The 分享新鲜事 row: tapping it opens the compose screen. */
    private View composeRow() {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        // No extra left inset: root's 14dp already lines this up with the
        // header avatar (and the hero face above it).
        row.setPadding(0, dp(2), 0, dp(12));
        TextView hint = Ui.text(a, "分享新鲜事\u2026", 13, t.subText, false);
        hint.setPadding(dp(14), dp(11), dp(14), dp(11));
        // 实底卡 + 细描边：原来只是 13% 透明白，压在浅色实心页底上几乎看不见。
        android.graphics.drawable.GradientDrawable bg =
                Ui.round(t.solidCard, dp(16));
        bg.setStroke(Math.max(1, dp(1)), Ui.withAlpha(t.border, 0x77));
        hint.setBackground(bg);
        hint.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        hint.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.openPublish(); }
        });
        Ui.press(hint);
        row.addView(hint, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /** Hairline between two posts, inset to the text column. */
    private View rule() {
        View v = new View(a);
        v.setBackgroundColor(Ui.withAlpha(t.border, 0x40));
        // Same left edge as the posts above it (root's 14dp), so the rule
        // doesn't hang further in than the text it separates.
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        v.setLayoutParams(lp);
        return v;
    }

    private View makePost(final JSONObject o) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        // No card any more: the list reads as one sheet with hairlines.
        // Keep top/bottom breathing room but no side inset — root's 14dp
        // already aligns the body with the header avatar.
        card.setBackground(null);
        card.setPadding(0, dp(14), 0, dp(12));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = 0;
        card.setLayoutParams(cp);

        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        // Her posts get her avatar; the ones this phone published carry this
        // phone owner's photo. Everything used to wear 汐's face, so a 说说
        // you had just posted looked like she wrote it — and changing your own
        // avatar changed nothing here.
        final String author = o.optString("author", "角色");
        final String me = Store.userNicknameRaw(a);
        final String id = o.optString("id", "");
        final boolean hidden = o.optBoolean("hidden", false);
        // The qzone plugin keeps ONE shared account name for both 角色, and
        // that name has historically also been the owner's nickname. Guessing
        // "author name == my nickname" therefore misfiled her posts as mine.
        // Trust only the gateway's ownership flag, the local set, and an
        // explicit per-post correction made by long-pressing the card.
        final String fix = Store.momentAuthor(a, id);
        // The plugin's shared qzone name is sometimes hers and sometimes the
        // owner's. Even if a tid ends up in our own-post bookkeeping, a name
        // that is unmistakably one of the 角色 must never wear his photo.
        boolean botNamed = false;
        String[] roleNames = dynamicNames();
        for (String nm : roleNames) {
            if (nm.length() > 0 && author.contains(nm)) botNamed = true;
        }
        String[] whos = dynamicWhos();
        boolean knownKind = false;
        for (String wk : whos) {
            if (wk.equals(fix)) knownKind = true;
        }
        final boolean mine = "me".equals(fix)
                || (!botNamed && !knownKind
                    && (o.optBoolean("mine", false)
                        || (id.length() > 0 && myIds.contains(id))));
        final String kind = fix.length() > 0 ? fix
                : o.optString("author_kind", whos.length > 0 ? whos[0] : "role");
        String conv = Store.convForKind(a, kind);
        if (conv.length() == 0) {
            JSONArray cards = PersonaCard.all(a);
            for (int i = 0; i < cards.length(); i++) {
                JSONObject pc = cards.optJSONObject(i);
                if (pc != null
                        && author.equals(pc.optString("name", "").trim())) {
                    conv = pc.optString("convId", "");
                    break;
                }
            }
        }
        final String herConv = conv;
        final String shownAuthor;
        if (mine) {
            shownAuthor = me.length() > 0 ? me : author;
        } else {
            String named = Store.botName(a, herConv);
            if (named.length() == 0 || "角色".equals(named)) named = author;
            shownAuthor = named.length() > 0 ? named : author;
        }
        final String faceGlyph = shownAuthor.length() > 0
                ? shownAuthor.substring(0, 1) : "星";
        // A tap on the face opens the same profile card the conversation uses:
        // hers for her posts, mine for the ones this phone published.
        View face = mine ? Avatar.makeUser(a, t, 38)
                : Avatar.makeFor(a, t, 38, faceGlyph, t.primary, herConv);
        face.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (mine) {
                    MyProfileCard.show(a, t, host);
                    return;
                }
                BotProfile.show(a, t, herConv,
                        new Runnable() {
                            @Override public void run() {
                                host.openBotEdit(herConv);
                            }
                        },
                        new Runnable() {
                            @Override public void run() {
                                host.pickBotAvatarFor(herConv);
                            }
                        });
            }
        });
        Ui.press(face);
        head.addView(face);

        LinearLayout names = new LinearLayout(a);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(dp(10), 0, 0, 0);
        names.addView(Ui.text(a, shownAuthor, 14, t.primary, true));
        names.addView(Ui.text(a, momentTime(o),
                10, t.subText, false));
        head.addView(names, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (hidden) {
            head.addView(Ui.pill(a, "已隐藏", t.inputBg, t.subText, 8, 3, 12));
        }
        if (o.optBoolean("anon", false)) {
            head.addView(Ui.pill(a, "匿名", t.inputBg, t.subText, 8, 3, 12));
        }
        if (mine) {
            // Only the author's own posts get an overflow affordance. Three
            // bare horizontal dots, no circle behind them; the 40dp box is
            // just a comfortable tap target, not a visible button.
            final ImageView more = new ImageView(a);
            more.setScaleType(ImageView.ScaleType.FIT_CENTER);
            more.setImageDrawable(Icons.of(a, Icons.MORE, t.subText));
            more.setPadding(dp(10), dp(10), dp(10), dp(10));
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    dp(40), dp(40));
            mlp.leftMargin = dp(4);
            more.setLayoutParams(mlp);
            more.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    showPostMenu(o, hidden);
                }
            });
            Ui.press(more);
            head.addView(more);
        }
        card.addView(head);
        // Long press any post to correct who wrote it — the gateway can only
        // guess from a signature she may not have added.
        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                showAuthorMenu(o, id, fix);
                return true;
            }
        });
        if (hidden) card.setAlpha(0.88f);

        TextView body = Ui.text(a,
                hidden ? "这条说说已隐藏 · 只有你能看见"
                       : o.optString("content", ""),
                14, hidden ? t.subText : t.text, false);
        body.setLineSpacing(dp(4), 1f);
        body.setPadding(0, dp(10), 0, dp(4));
        // Deliberately NOT selectable: a text-selectable TextView inside a
        // ScrollView takes the gesture for itself on touch-down, and the card
        // around it stops feeling clickable. Reading is what this is for;
        // copying a 说说 is not worth a dead action row.
        card.addView(body);

        String rt = hidden ? "" : o.optString("retweet", "");
        if (rt.length() > 0) {
            TextView quote = Ui.text(a, "↳ " + rt, 12, t.subText, false);
            quote.setBackground(Glass.momentCard(a, t, dp(8)));
            quote.setPadding(dp(11), dp(12), dp(11), dp(12));
            quote.setTextIsSelectable(true);
            card.addView(quote);
        }

        JSONArray images = hidden ? null : o.optJSONArray("images");
        if (images != null && images.length() > 0) {
            card.addView(imageGrid(images));
        } else if (!hidden && o.optInt("image_count", 0) > 0) {
            // Legacy rows carry a count but no public URLs.
            card.addView(imageGrid(null));
        }

        JSONArray comments = hidden ? null : o.optJSONArray("comments");
        if (comments != null && comments.length() > 0) {
            LinearLayout cmt = new LinearLayout(a);
            cmt.setOrientation(LinearLayout.VERTICAL);
            cmt.setBackground(Glass.momentCard(a, t, dp(9)));
            cmt.setPadding(dp(11), dp(12), dp(11), dp(12));
            for (int i = 0; i < Math.min(comments.length(), 3); i++) {
                // New gateway: {"name": ..., "text": ...}. Older gateways
                // sent the bare text as a string, so both shapes are drawn.
                Object raw = comments.opt(i);
                String who = "";
                String commentText;
                if (raw instanceof JSONObject) {
                    JSONObject co = (JSONObject) raw;
                    who = co.optString("name", "");
                    commentText = co.optString("text", "");
                } else {
                    commentText = comments.optString(i, "");
                }
                if (commentText.length() == 0) continue;
                String prefix = "💬 ";
                String namePart = who.length() > 0 ? who + "：" : "";
                String shown = prefix + namePart + commentText;
                TextView c = Ui.text(a, shown, 11, t.subText, false);
                if (who.length() > 0) {
                    SpannableString sp = new SpannableString(shown);
                    // prefix.length() rather than a literal 2: 💬 is a
                    // supplementary code point and takes two UTF-16 chars.
                    int from = prefix.length();
                    int to = from + namePart.length();
                    sp.setSpan(new ForegroundColorSpan(t.primary),
                            from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sp.setSpan(new StyleSpan(android.graphics.Typeface.BOLD),
                            from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    c.setText(sp);
                }
                c.setPadding(0, dp(2), 0, dp(2));
                cmt.addView(c);
            }
            card.addView(cmt);
        }

        LinearLayout actions = new LinearLayout(a);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(likeAction(o));
        actions.addView(commentAction(o));
        card.addView(actions);
        return card;
    }

    // ---------------------------------------------------------- own posts

    private void saveMyIds() {
        Store.p(a).edit().putStringSet("my_moments",
                new HashSet<String>(myIds)).apply();
    }

    /** Long press: pin the real author when the signature guess was wrong. */
    private void showAuthorMenu(final JSONObject o, final String id,
                                final String current) {
        if (id.length() == 0) {
            host.toast("这条还没有编号，下拉刷新一下再试");
            return;
        }
        String preview = o.optString("content", "").replace("\n", " ").trim();
        if (preview.length() > 22) preview = preview.substring(0, 22) + "…";
        String note = current.length() == 0
                ? "现在是自动判断，点一项可以固定下来"
                : "现在被手动标记为「" + current + "」";
        String[] whos = dynamicWhos();
        String[] roleNames = dynamicNames();
        List<Dialogs.Item> rows = new ArrayList<Dialogs.Item>();
        final Map<String, String> labelToWho = new HashMap<String, String>();
        for (int i = 0; i < whos.length; i++) {
            String label = roleNames[i] + "写的";
            labelToWho.put(label, whos[i]);
            rows.add(Dialogs.Item.of(label, "用TA的名字和头像", Icons.RENAME));
        }
        rows.add(Dialogs.Item.of("是我发的", "用我的名字和头像", Icons.SELECT));
        rows.add(Dialogs.Item.of("跟着自动判断", "清掉手动标记", Icons.CLEAR));
        Dialogs.menu(a, t, "这条是谁写的", note + " · " + preview,
                rows.toArray(new Dialogs.Item[0]),
                new Dialogs.Pick() {
            @Override public void onPick(String which) {
                String kind = labelToWho.containsKey(which)
                        ? labelToWho.get(which)
                        : ("是我发的".equals(which) ? "me" : "");
                Store.setMomentAuthor(a, id, kind);
                if (lastData != null) render(lastData);
                host.toast(kind.length() == 0 ? "已恢复自动判断" : "改好啦");
            }
        });
    }

    /** The ⋮ menu on a post this phone published. */
    private void showPostMenu(final JSONObject o, final boolean hidden) {
        final String id = o.optString("id", "");
        String preview = o.optString("content", "").replace("\n", " ").trim();
        if (preview.length() > 22) preview = preview.substring(0, 22) + "…";
        ArrayList<Dialogs.Item> rows = new ArrayList<Dialogs.Item>();
        // A hidden post's text never leaves the gateway, so offering 编辑
        // would open an empty box and could overwrite the original. Restore
        // it first; then 编辑 comes back.
        if (!hidden) {
            rows.add(Dialogs.Item.of("编辑", "改一改文字，配图保持不变",
                    Icons.RENAME));
        }
        rows.add(hidden
                ? Dialogs.Item.of("取消隐藏", "重新放回动态里", Icons.EYE)
                : Dialogs.Item.of("隐藏", "收起正文，只有你还能看到", Icons.HIDE));
        rows.add(Dialogs.Item.danger("删除", "正文和配图一起删掉，恢复不了",
                Icons.DELETE));
        Dialogs.menu(a, t, "这条说说", preview,
                rows.toArray(new Dialogs.Item[rows.size()]),
                new Dialogs.Pick() {
                    @Override public void onPick(String which) {
                        if (id.length() == 0) {
                            host.toast("这条还没有编号，下拉刷新一下再试");
                            return;
                        }
                        if ("编辑".equals(which)) {
                            askEdit(id, o.optString("content", ""));
                        } else if ("删除".equals(which)) {
                            askDeletePost(id);
                        } else {
                            setHidden(id, !hidden);
                        }
                    }
                });
    }

    private void askEdit(final String id, String content) {
        Dialogs.promptLong(a, t, "编辑这条说说", content, "写点什么…",
                new Dialogs.Text() {
                    @Override public void onText(String text) {
                        if (text.length() == 0) {
                            host.toast("文字不能是空的");
                            return;
                        }
                        JSONObject body = new JSONObject();
                        try {
                            body.put("id", id);
                            body.put("text", text);
                        } catch (Exception ignored) {}
                        postMoment("/moments/edit", body, "改好了");
                    }
                });
    }

    /** Hidden posts stay in the feed as a collapsed plate, so they can be
     *  brought back — a row that simply vanished could never be recovered. */
    private void setHidden(final String id, final boolean hidden) {
        JSONObject body = new JSONObject();
        try {
            body.put("id", id);
            body.put("hidden", hidden);
        } catch (Exception ignored) {}
        postMoment("/moments/hide", body,
                hidden ? "已隐藏，点 ⋮ 可以放回来" : "已放回动态");
    }

    private void askDeletePost(final String id) {
        Dialogs.confirm(a, t, "删除这条说说",
                "正文和配图都会一起删掉，确定吗？", "删除",
                new Runnable() {
                    @Override public void run() {
                        JSONObject body = new JSONObject();
                        try { body.put("id", id); } catch (Exception ignored) {}
                        postMoment("/moments/delete", body, "已删除");
                    }
                });
    }

    /** One round trip, one toast, then a reload that keeps the reader in place. */
    private void postMoment(String path, JSONObject body, final String okText) {
        ChatClient.postJson(Store.url(a), Store.key(a), path, body,
                new ChatClient.JsonCallback() {
            @Override public void onDone(JSONObject data) {
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        host.toast(okText);
                        keepScroll = scroll.getScrollY();
                        load();
                    }
                });
            }
            @Override public void onError(final String m) {
                a.runOnUiThread(new Runnable() {
                    @Override public void run() { host.toast(failureLine(m)); }
                });
            }
        });
    }

    private View imageGrid(final JSONArray urls) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = dp(4);
        box.setLayoutParams(blp);

        int count = urls == null ? 1 : Math.min(urls.length(), 9);
        int perRow = count == 1 ? 1 : (count == 2 || count == 4 ? 2 : 3);
        int tileH = count == 1 ? dp(190) : dp(92);
        LinearLayout row = null;
        for (int i = 0; i < count; i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                rp.bottomMargin = dp(5);
                row.setLayoutParams(rp);
                box.addView(row);
            }
            final ImageView tile = new ImageView(a);
            tile.setScaleType(ImageView.ScaleType.CENTER_CROP);
            tile.setBackground(Ui.softGradient(
                    new int[] { t.inputBg, t.border }, dp(8)));
            // Rounding is done on the bitmap, NOT with clipToOutline: the
            // outline is built while the view still has no size, so the clip
            // is empty and the whole tile paints as a blank plate — which is
            // exactly the white block a sticker post used to show.
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                    0, tileH, 1f);
            tp.rightMargin = dp(5);
            tile.setLayoutParams(tp);
            row.addView(tile);

            final String path = photoPath(urls == null
                    ? "" : urls.optString(i, ""));
            if (path.length() > 0) loadTile(tile, path);
            final int index = i;
            tile.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    showPhoto(urls, index);
                }
            });
        }
        return box;
    }

    /** Last path segment of a stored URL — the part our own gateway serves. */
    private String fileName(String url) {
        if (url == null) return "";
        int cut = url.lastIndexOf('/');
        return cut >= 0 ? url.substring(cut + 1) : url;
    }

    /** Mood stickers live under /sticker, uploaded photos under /media. */
    private String photoPath(String url) {
        String name = fileName(url);
        if (name.length() == 0) return "";
        return url != null && url.contains("/sticker/")
                ? "/sticker/" + name : "/media/" + name;
    }

    /**
     * Full-screen photo viewer. Tapping the middle closes it; with several
     * pictures the left / right thirds step through them. No third-party
     * image library: the bitmap is already in photoCache from the grid.
     */
    private void showPhoto(final JSONArray urls, final int start) {
        if (a.isFinishing() || urls == null || urls.length() == 0) return;
        final Dialog dlg = new Dialog(a,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout box = new FrameLayout(a);
        box.setBackgroundColor(0xFF000000);
        final int[] at = { start };
        final int n = urls.length();
        final Runnable[] showRef = new Runnable[1];
        final PhotoZoomView big = new PhotoZoomView(a, null,
                new PhotoZoomView.OnTap() {
            @Override public void onSingleTap(float x, float y) {
                float w = box.getWidth();
                if (n > 1 && x < w * 0.32f) {
                    at[0] = (at[0] - 1 + n) % n;
                    showRef[0].run();
                } else if (n > 1 && x > w * 0.68f) {
                    at[0] = (at[0] + 1) % n;
                    showRef[0].run();
                } else {
                    dlg.dismiss();
                }
            }
        });
        box.addView(big, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        final TextView label = Ui.text(a, "", 12, 0xFFDDDDDD, false);
        label.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = dp(26);
        box.addView(label, lp);

        final Runnable show = new Runnable() {
            @Override public void run() {
                String path = photoPath(urls.optString(at[0], ""));
                if (path.length() == 0) return;
                Bitmap cached = photoCache.get(path);
                if (cached != null) big.setBitmap(cached);
                else loadZoomPhoto(big, path);
                label.setText(n > 1
                        ? (at[0] + 1) + " / " + n
                          + "   ·   双击或双指缩放 · 点左右切换 · 单击关闭"
                        : "双击或双指缩放 · 单击关闭");
            }
        };
        showRef[0] = show;
        dlg.setContentView(box);
        Ui.immersiveDialog(dlg.getWindow(), a);
        dlg.show();
        show.run();
    }

    /** Full-size viewer version of loadPhoto: feeds a PhotoZoomView. */
    private void loadZoomPhoto(final PhotoZoomView view, final String path) {
        Bitmap cached = photoCache.get(path);
        if (cached != null) {
            view.setBitmap(cached);
            return;
        }
        Bitmap onDisk = ImageStore.disk(a, path);
        if (onDisk != null) {
            photoCache.put(path, onDisk);
            view.setBitmap(onDisk);
            return;
        }
        if (photoCache.size() > 40) photoCache.clear();
        ChatClient.fetchBytes(Store.url(a), Store.key(a), path,
                new ChatClient.BytesCallback() {
            @Override public void onDone(final byte[] data) {
                ImageStore.save(a, path, data);
                final Bitmap bmp = BitmapFactory.decodeByteArray(
                        data, 0, data.length);
                if (bmp == null) return;
                ImageStore.keep(path, bmp);
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        photoCache.put(path, bmp);
                        view.setBitmap(bmp);
                    }
                });
            }
            @Override public void onError(String message) { /* keep the tile */ }
        });
    }

    /**
     * Grid tile: decode, then pre-round the bitmap for the tile's width.
     * The full-size bitmap is kept in photoCache so tapping opens it instantly.
     */
    private void loadTile(final ImageView iv, final String path) {
        Bitmap cached = tileCache.get(path);
        if (cached != null) {
            iv.setImageBitmap(cached);
            return;
        }
        // Already fetched on this phone: decode and go. This is what stops
        // every visit to 动态 from re-downloading the same pictures.
        Bitmap onDisk = ImageStore.disk(a, path);
        if (onDisk != null) {
            Bitmap out = roundedTile(onDisk, iv.getWidth());
            tileCache.put(path, out);
            iv.setImageBitmap(out);
            return;
        }
        if (tileCache.size() > 12) tileCache.clear();
        ChatClient.fetchBytes(Store.url(a), Store.key(a), path,
                new ChatClient.BytesCallback() {
            @Override public void onDone(final byte[] data) {
                ImageStore.save(a, path, data);
                final Bitmap bmp = BitmapFactory.decodeByteArray(
                        data, 0, data.length);
                if (bmp == null) return;
                ImageStore.keep(path, bmp);
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        photoCache.put(path, bmp);
                        Bitmap out = roundedTile(bmp, iv.getWidth());
                        tileCache.put(path, out);
                        iv.setImageBitmap(out);
                    }
                });
            }
            @Override public void onError(String message) { /* keep the plate */ }
        });
    }

    /** Rounded corners sized so they land at 8dp after the tile scales. */
    private Bitmap roundedTile(Bitmap src, int targetW) {
        int radius = dp(8);
        if (targetW > 0 && src.getWidth() > 0) {
            radius = Math.max(2,
                    Math.round(dp(8) * src.getWidth() / (float) targetW));
        }
        return roundBitmap(src, radius);
    }

    private Bitmap roundBitmap(Bitmap src, int radius) {
        try {
            Bitmap out = Bitmap.createBitmap(src.getWidth(), src.getHeight(),
                    Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            RectF r = new RectF(0, 0, src.getWidth(), src.getHeight());
            c.drawRoundRect(r, radius, radius, p);
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
            c.drawBitmap(src, null, r, p);
            return out;
        } catch (Exception e) {
            return src;
        }
    }

    private void loadPhoto(final ImageView iv, final String path) {
        Bitmap cached = photoCache.get(path);
        if (cached != null) {
            iv.setImageBitmap(cached);
            return;
        }
        // Full-size viewer: the file cache serves it without a round trip.
        Bitmap onDisk = ImageStore.disk(a, path);
        if (onDisk != null) {
            photoCache.put(path, onDisk);
            iv.setImageBitmap(onDisk);
            return;
        }
        if (photoCache.size() > 40) photoCache.clear();
        ChatClient.fetchBytes(Store.url(a), Store.key(a), path,
                new ChatClient.BytesCallback() {
            @Override public void onDone(final byte[] data) {
                ImageStore.save(a, path, data);
                final Bitmap bmp = BitmapFactory.decodeByteArray(
                        data, 0, data.length);
                if (bmp == null) return;
                ImageStore.keep(path, bmp);
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        photoCache.put(path, bmp);
                        iv.setImageBitmap(bmp);
                    }
                });
            }
            @Override public void onError(String message) { /* keep the tile */ }
        });
    }

    /** 赞：filled heart once this phone has liked the post. */
    private View likeAction(final JSONObject o) {
        final String id = o.optString("id", "");
        final int[] box = new int[] { o.optInt("like_count", o.optInt("likes", 0)) };
        final TextView tv = Ui.text(a, "", 12, t.subText, false);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, dp(4), 0, dp(2));
        // Compact action row right under the post body, still comfortable to tap.
        tv.setLayoutParams(new LinearLayout.LayoutParams(
                0, dp(36), 1f));
        Ui.press(tv);
        tv.setTag(box);
        paintLike(tv, box[0], liked.contains(id));
        tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleLike(tv, id, box); }
        });
        return tv;
    }

    private void paintLike(TextView tv, int count, boolean on) {
        tv.setText((on ? "♥ 已赞 " : "♡ 赞 ") + count);
        tv.setTextColor(on ? t.primary : t.subText);
    }

    private void toggleLike(final TextView tv, final String id, final int[] box) {
        if (id.length() == 0) {
            host.toast("这条还没有编号，下拉刷新一下再试");
            return;
        }
        if (pressing.contains(id)) return;
        final boolean on = !liked.contains(id);
        final int before = box[0];
        pressing.add(id);
        // Painted before the round-trip: local latency is tens of milliseconds
        // but a tap that does nothing for a moment reads as a broken button.
        // Anything that comes back wrong rolls the heart back.
        if (on) liked.add(id); else liked.remove(id);
        box[0] = on ? before + 1 : Math.max(0, before - 1);
        paintLike(tv, box[0], on);
        saveLiked();

        JSONObject body = new JSONObject();
        try {
            body.put("id", id);
            body.put("on", on);
        } catch (Exception ignored) {
        }
        ChatClient.postJson(Store.url(a), Store.key(a), "/moments/like", body,
                new ChatClient.JsonCallback() {
            @Override public void onDone(final JSONObject data) {
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        pressing.remove(id);
                        int server = data.optInt("like_count",
                                data.optInt("likes", box[0]));
                        box[0] = server;
                        paintLike(tv, server, liked.contains(id));
                        // Her line is filed in the 回应 inbox (top-bar dot),
                        // never popped as a system toast.
                        host.replyArrived();
                    }
                });
            }
            @Override public void onError(final String m) {
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        pressing.remove(id);
                        if (on) liked.remove(id); else liked.add(id);
                        box[0] = before;
                        paintLike(tv, before, liked.contains(id));
                        saveLiked();
                        host.toast(failureLine(m));
                    }
                });
            }
        });
    }

    /**
     * A 404 here means the gateway has not been restarted since /moments/like
     * and /moments/comment were added. Saying "地址可能变了" (the generic 404
     * line) would send the user off to fix the wrong thing entirely.
     *
     * <p>Everything else keeps its raw cause: a toast is the only channel a
     * phone-side failure has, and "暂时没连上" has sent us looking in the
     * wrong place more than once.
     */
    private String failureLine(String m) {
        if (m == null || m.length() == 0) return "没成功，再试一次";
        if (m.contains("404") || m.contains("not found")) {
            return "这个操作没生效，稍后再试";
        }
        if (m.contains("401") || m.contains("403")) {
            return "本地接口认证没通过，去「模型接口」检查 API Key";
        }
        String raw = m.replace("\n", " ").trim();
        if (raw.length() > 60) raw = raw.substring(0, 60);
        return "没成功：" + raw;
    }

    private void saveLiked() {
        Store.p(a).edit().putStringSet("liked_moments",
                new HashSet<String>(liked)).apply();
    }

    /** 留言：single-line compose, then a reload that keeps the reader in place. */
    private View commentAction(final JSONObject o) {
        final String id = o.optString("id", "");
        final TextView tv = Ui.text(a, "💬 " + o.optInt("comment_count", 0),
                12, t.subText, false);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, dp(4), 0, dp(2));
        tv.setLayoutParams(new LinearLayout.LayoutParams(
                0, dp(36), 1f));
        Ui.press(tv);
        tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (id.length() == 0) {
                    host.toast("这条还没有编号，下拉刷新一下再试");
                    load();
                    return;
                }
                Dialogs.prompt(a, t, "给她留一句话", "", "写点什么…", "发布",
                        new Dialogs.Text() {
                    @Override public void onText(String text) {
                        if (text.length() == 0) return;
                        sendComment(id, text);
                    }
                });
            }
        });
        return tv;
    }

    private void sendComment(final String id, String text) {
        JSONObject body = new JSONObject();
        try {
            body.put("id", id);
            body.put("text", text);
            body.put("name", Store.userNickname(a));
        } catch (Exception ignored) {
        }
        ChatClient.postJson(Store.url(a), Store.key(a), "/moments/comment", body,
                new ChatClient.JsonCallback() {
            @Override public void onDone(final JSONObject data) {
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        // Her answer lands under the comment in the feed and
                        // in the 回应 inbox — no system toast needed.
                        host.replyArrived();
                        keepScroll = scroll.getScrollY();
                        load();
                    }
                });
            }
            @Override public void onError(final String m) {
                a.runOnUiThread(new Runnable() {
                    @Override public void run() { host.toast(failureLine(m)); }
                });
            }
        });
    }

    private int dp(int v) { return Ui.dp(a, v); }
}
