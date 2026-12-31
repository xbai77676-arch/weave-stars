package com.weavestars.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;

import java.io.File;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * WeChat-style shell: three pages (消息 / 日记 / 动态) in a one-page-at-a-time
 * pager, a floating frosted dock, and the settings screen opened from the
 * bottom-right corner of the avatar menu.
 */
public class MainActivity extends Activity
        implements Page.Host, PagerHost.Callback {

    private static final int REQ_AVATAR = 2001;
    private static final int REQ_ASSET = 2002;
    private static final int REQ_BACKGROUND = 2003;
    private static final int REQ_USER_AVATAR = 2004;
    private static final int REQ_PUBLISH = 2005;
    private static final int REQ_DRAWER_COVER = 2006;
    /** The crop screen sits between a picker and the save step. */
    private static final int REQ_CROP = 2007;
    private static final int REQ_STAGE_BG = 2008;
    private static final int REQ_CONV_BOT_AVATAR = 2009;
    private static final int REQ_DIARY_BG = 2010;
    static final int REQ_RESTORE_BACKUP = 2011;
    static final int REQ_VOICE_CLONE = 2012;
    static final int REQ_STICKER_IMPORT = 2013;

    /** Which slot the pending crop result belongs to. */
    private static final int CROP_BOT_AVATAR = 1;
    private static final int CROP_USER_AVATAR = 2;
    private static final int CROP_DRAWER_COVER = 3;
    private static final int CROP_STAGE_BG = 4;
    private static final int CROP_CONV_BOT_AVATAR = 5;
    private static final int CROP_DIARY_BG = 6;
    private int pendingCrop = 0;
    /** Conversation whose 角色 photo the next crop belongs to. */
    private String pendingBotAvatarConv = "";

    /** A conversation can jump straight to any settings detail page. */
    public static final String EXTRA_SETTINGS_GROUP = "settings_group";
    public static final String EXTRA_SETTINGS_ITEM = "settings_item";
    public static final String EXTRA_BOT_EDIT = "bot_edit_conv";
    /** 从对话页跳进设置：退出时直接 finish，回到那个对话。 */
    public static final String EXTRA_BACK_TO_CHAT = "back_to_chat";
    /** 空间消息通知：打开动态页并展开空间消息（回应）层。 */
    public static final String EXTRA_OPEN_REPLIES = "open_replies";

    private static final String[] TITLES = { "消息", "日记", "动态" };
    private static final String[] SUBS = {
        "", "把每一天都记下来", "我的空间"
    };
    /** Drawn corner glyphs: new chat, refresh, publish. */
    private static final int[] ACTION_ICONS = {
        Icons.NEW, Icons.REFRESH, Icons.PUBLISH
    };

    private Theme theme;
    private FrameLayout rootFrame;
    private PagerHost pager;
    private TextView headerTitle;
    private TextView headerSub;
    private View headerAvatar;
    private long headerAvatarVer = -1L;
    /** Feed mode: the shared header stays put, only its two lines change. */
    private boolean feedHeaderMode;
    private String feedTitle, feedSubText;
    private LinearLayout headerAction;
    private ImageView headerActionIcon;
    private final DockIcon[] icons = new DockIcon[TITLES.length];
    private final TextView[] navLabels = new TextView[TITLES.length];
    private final View[] dots = new View[TITLES.length];
    private Page[] pages;
    private ProfileDrawer drawer;
    private DockBar dockView;
    private View dockRow;
    private View dockPill;
    /** Real glass bubble that swells out of the tab under the finger. */
    private com.example.liquidglass.LiquidGlassView dockLens;
    /** The bar's height is pinned once so the taller lens cannot inflate it. */
    /** Vertical swell of the bubble: it pokes out equally above and below. */
    private static final float LENS_BULGE = 1.08f;
    private boolean lensShown;
    private android.animation.ValueAnimator lensHandoverAnim;
    private boolean lensHandover;
    private float lensDownX;
    /** Tab the bubble is over during a drag; -1 when no drag has happened. */
    private int lensTabPreview = -1;
    private LiquidDockGlass dockGlass;
    /** Navigation-bar height in px, measured once and then never revisited. */
    private int dockNavPx = -1;
    private View headerFade;
    /** Live-blurred backdrop of the floating top bar. */
    private FrostHeader frost;
    private boolean dockDragging;
    /** Bubble offset in <em>pixels</em> at the moment the dock drag began. */
    private float dockDragFromPx;
    private View headerView;
    private int dockTabW;
    private int current = 0;
    private int[] pickedTint;
    private int statusInset;

    /** Settings is an overlay, not a dock tab. */
    private FrameLayout settingsLayer;
    private SettingsPage settingsPage;
    private View settingsBar;
    private TextView settingsBarTitle;
    private TextView settingsBarSub;
    private boolean settingsOpen = false;
    /** 设置 › 织星bot opened the 织星bot hub; BACK returns to 设置 › 通用. */
    private boolean settingsToBotHub = false;
    private int settingsSub = -1;
    /** Flat (group,item) pairs of the settings stack, for theme recreates. */
    private int[] settingsNav = null;
    /** Settings was opened from the drawer: closing it must give the drawer
     *  back instead of dropping the user on the home page. */
    private boolean fromDrawer = false;
    /** Settings was opened as a leaf from the chat screen (编辑资料 / 装扮):
     *  BACK must close the whole tree and land on 消息, not walk up to 设置. */
    private boolean settingsFromChat = false;
    /** Settings was entered straight at one leaf from the drawer (换画面):
     *  BACK closes the whole tree and gives the drawer back in one step. */
    private boolean settingsLeaf = false;
    /** 这次设置是从对话页跳上来的，关掉后要回到对话而不是主页。 */
    private boolean backToChat = false;
    /** Settings was opened from a level-2 card (说说/日记 detail): BACK must
     *  land straight back there, and the dock stays hidden after the return. */
    private boolean settingsFromFeed = false;

    /** 编辑资料 is its own screen, stacked above everything else. */
    private FrameLayout editLayer;
    private SettingsPage editPage;

    /** 动态顶栏的「消息」：角色对点赞/评论的回应，独立二级界面。 */
    private FrameLayout headerReply;
    private boolean headerReplyWanted = true;
    private TextView replyDot;
    private FrameLayout repliesLayer;
    private RepliesPage repliesPage;
    /**
     * Replies this screen knows about without asking the server: one per
     * like/comment that just came back. It only ever raises the badge (the
     * server count is the floor), and opening the inbox clears it.
     */
    private int localUnread;
    /** Id of the newest reply the badge logic has already counted. */
    private String latestReplyId = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (Theme.index(this) == Theme.ANIME) setTheme(R.style.AnimeTheme);
        super.onCreate(savedInstanceState);
        Store.ensureDefaults(this);
        Ui.setGlass(Glass.has(this));
        theme = Theme.get(this);
        // Immersive: page glass shows through the transparent status bar.
        statusInset = Ui.immersive(this);
        // The landing screen never pops the keyboard; only a tap on a field does.
        getWindow().setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                        | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (savedInstanceState != null) {
            current = savedInstanceState.getInt("tab", 0);
            if (current < 0 || current >= TITLES.length) current = 0;
            settingsOpen = savedInstanceState.getBoolean("settings_open", false);
            settingsSub = savedInstanceState.getInt("settings_sub", -1);
            settingsNav = savedInstanceState.getIntArray("settings_nav");
            fromDrawer = savedInstanceState.getBoolean("from_drawer", false);
            settingsFromChat = savedInstanceState.getBoolean(
                    "settings_from_chat", false);
            settingsLeaf = savedInstanceState.getBoolean(
                    "settings_leaf", false);
            settingsFromFeed = savedInstanceState.getBoolean(
                    "settings_from_feed", false);
            backToChat = savedInstanceState.getBoolean("back_to_chat", false);
        }
        if (Store.conversations(this).length() == 0) {
            // A phone with nothing local is either brand new or freshly wiped.
            // Either way it should land in the session that is already on the
            // server, not open a sixth one — see Sync.adoptServerSession.
            Store.createDefaultConversation(this);
        }

        buildUi();
        pages = new Page[] {
            new MessagesPage(this),
            new DiaryPage(this),
            new MomentsPage(this),
        };
        View[] views = new View[pages.length];
        for (int i = 0; i < pages.length; i++) views[i] = pages[i].view();
        pager.setPages(views, this);
        drawer = new ProfileDrawer(this, theme, rootFrame, this);
        // The drawer sits above the floating bars but is not part of the page
        // they belong to: exclude its whole layer from the blur samples, so
        // opening or closing it never paints the drawer into the bars.
        drawer.setOnLayerChanged(new Runnable() {
            @Override public void run() {
                updateBlurSkips();
                // While the drawer is over the page the scrim is fading in or
                // out. A blur captured in that window bakes the dark scrim into
                // the dock and it crawls along with the sliding panel. Hold the
                // last clean frame instead, and only re-sample once the layer
                // is really gone from the tree.
                boolean drawerUp = drawer != null && drawer.layer() != null;
                if (dockGlass != null) {
                    if (drawerUp) dockGlass.freeze();
                    else dockGlass.unfreeze();
                }
                if (frost != null) frost.refresh();
            }
        });
        // A reply finished in the background: repaint the list and the badge.
        ChatBus.setReplyHook(new Runnable() {
            @Override public void run() { refreshAfterReply(); }
        });
        pager.goTo(current, false);
        onPageSelected(current);
        // Pre-decode and blur the drawer cover after the first frame so the
        // first slide-in of a fresh process does not stall the UI thread.
        rootFrame.post(new Runnable() {
            @Override public void run() {
                if (drawer != null) drawer.warmUp();
            }
        });
        // A theme change recreates the activity; the drawer it was opened from
        // comes back underneath the settings layer.
        if (savedInstanceState != null
                && savedInstanceState.getBoolean("drawer_open", false)) {
            // Theme toggle recreates the Activity: bring the drawer straight
            // back in the new colours instead of collapsing then sliding in.
            drawer.showInstant();
        }
        if (settingsOpen) {
            showSettings(settingsSub, true);
            // Same leaf, same title, fresh colours — no slide, no "leaving
            // the page" feeling when a theme colour is picked.
            if (settingsNav != null && settingsPage != null)
                settingsPage.restoreNav(settingsNav);
        }
        if (savedInstanceState != null
                && savedInstanceState.getBoolean("edit_open", false)) {
            showEdit(true);
        }
        trackSettingsKeyboard();
        updatePresence();
        handleSettingsIntent(getIntent());
    }

    /**
     * A tap on 编辑资料 (or 装扮) inside a conversation comes back here with
     * a target, so the settings tree opens at the right leaf instead of the
     * top-level menu. CLEAR_TOP + SINGLE_TOP reuses this very instance.
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleSettingsIntent(intent);
    }

    private void handleSettingsIntent(Intent i) {
        if (i == null) return;
        if (i.getBooleanExtra(EXTRA_OPEN_REPLIES, false)) {
            i.removeExtra(EXTRA_OPEN_REPLIES);
            // 空间消息通知：落到动态页并展开回应层，而不是角色对话页。
            if (pager != null) pager.goTo(2, false);
            onPageSelected(2);
            if (rootFrame != null) rootFrame.post(new Runnable() {
                @Override public void run() { openRepliesInternal(); }
            });
            return;
        }
        if (i.getBooleanExtra(EXTRA_BACK_TO_CHAT, false)) {
            i.removeExtra(EXTRA_BACK_TO_CHAT);
            backToChat = true;
        }
        final String conv = i.getStringExtra(EXTRA_BOT_EDIT);
        if (conv != null && conv.length() > 0) {
            i.removeExtra(EXTRA_BOT_EDIT);
            // Came from a conversation: one BACK closes the whole settings
            // tree and returns to 消息 (never to the level-1 设置 menu).
            fromDrawer = false;
            settingsFromChat = true;
            if (drawer != null && drawer.isShowing()) drawer.hide();
            showSettings(-1);
            if (settingsPage != null) {
                settingsPage.openBotEdit(conv);
                settingsPage.setCloseOnSave(true);
            }
            return;
        }
        if (i.hasExtra(EXTRA_SETTINGS_GROUP)) {
            int g = i.getIntExtra(EXTRA_SETTINGS_GROUP, -1);
            int item = i.getIntExtra(EXTRA_SETTINGS_ITEM, -1);
            i.removeExtra(EXTRA_SETTINGS_GROUP);
            i.removeExtra(EXTRA_SETTINGS_ITEM);
            if (g >= 0) {
                // Also a jump from another screen, so it does not owe the
                // drawer a return trip.
                fromDrawer = false;
                settingsFromChat = true;
                if (drawer != null && drawer.isShowing()) drawer.hide();
                showSettings(-1);
                if (settingsPage != null) {
                    if (item >= 0) settingsPage.openTarget(g, item);
                    else settingsPage.openGroup(g);
                    settingsPage.setCloseOnSave(true);
                }
            }
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        syncSettingsState();
        out.putInt("tab", current);
        out.putBoolean("settings_open", settingsOpen);
        out.putInt("settings_sub", settingsSub);
        out.putIntArray("settings_nav", settingsNav);
        out.putBoolean("drawer_open",
                drawer != null && drawer.isShowing());
        out.putBoolean("edit_open", editLayer != null);
        out.putBoolean("from_drawer", fromDrawer);
        out.putBoolean("settings_from_chat", settingsFromChat);
        out.putBoolean("settings_leaf", settingsLeaf);
        out.putBoolean("settings_from_feed", settingsFromFeed);
        out.putBoolean("back_to_chat", backToChat);
    }

    /**
     * Re-assert what the current level needs from the chrome. Called after any
     * overlay closes (回应 / 发布): they hand the dock back, but a level-2 page
     * underneath still owns the screen.
     */
    private void syncChrome() {
        if (pages == null) return;
        boolean feed = current == 2 && pages[2] instanceof MomentsPage
                && !((MomentsPage) pages[2]).isHome();
        boolean diary = current == 1 && pages[1] instanceof DiaryPage
                && ((DiaryPage) pages[1]).isDetail();
        if (feed || diary) {
            applyDockVisible(false);
            if (pager != null) pager.setPagingEnabled(false);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        Ui.requestHighRefresh(this);
        syncChrome();
        syncHeaderAvatar();
        if (pages != null) {
            pages[current].onShow();
            updateSub();
            updateDock();
            // Idempotent: whatever happened while the chat was on top, the
            // dock sits at the same height it had when the app opened.
            applyDockClearance();
        }
        KeepAliveService.sync(this);
        LocalScheduler.schedule(this);
        if (drawer != null) drawer.resumeCover();
    }

    @Override
    protected void onPause() {
        // A muted clip may have been unmuted: leaving the app must silence it.
        if (drawer != null) drawer.pauseCover();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ChatBus.setReplyHook(null);
        super.onDestroy();
    }

    private void refreshAfterReply() {
        if (isFinishing() || isDestroyed()) return;
        if (pages != null) {
            if (current == 0) pages[0].onShow();
            updateSub();
            updateDock();
        }
    }

    /**
     * Back never walks a settings sub page one level at a time unless the
     * settings screen is actually open; the level-1 menu is otherwise reached
     * only by leaving the screen.
     */
    @Override
    public void onBackPressed() {
        if (BubbleColumnMenu.dismissActive()) return;
        if (pages != null && pages.length > 2 && pages[2] instanceof MomentsPage
                && ((MomentsPage) pages[2]).dismissPersonaEdit()) return;
        // 表情包管理 sits over the 插件 page: BACK must slide it away and leave
        // the user on the level-3 插件 page, not jump straight to the 织星bot hub.
        if (pages != null && pages.length > 2 && pages[2] instanceof MomentsPage
                && ((MomentsPage) pages[2]).dismissSticker()) return;
        // From 设置 › 织星bot: the hub is back, but the settings screen is
        // still alive underneath it — return to 设置 › 通用, not to 动态.
        if (settingsToBotHub) {
            // Inside the 织星bot hub a level-3 page (人格卡 / 插件 / 数据 …)
            // must step back to the hub first; only BACK on the hub itself
            // returns to 设置.
            if (pages != null && pages.length > 2 && pages[2] instanceof MomentsPage
                    && ((MomentsPage) pages[2]).hasHubChild()) {
                ((MomentsPage) pages[2]).showHome();
                return;
            }
            settingsToBotHub = false;
            final FrameLayout backLayer = settingsLayer;
            if (backLayer != null && backLayer.getParent() == rootFrame) {
                backLayer.setTranslationX(0f);
                backLayer.setAlpha(1f);
                backLayer.setVisibility(View.VISIBLE);
                if (settingsPage != null) settingsPage.showGroupInstant(2);
                int bw = getResources().getDisplayMetrics().widthPixels;
                backLayer.setTranslationX(-bw * 0.18f);
                backLayer.setAlpha(0.55f);
                backLayer.animate().translationX(0f).alpha(1f)
                        .setDuration(240)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .start();
            } else {
                showSettings(2);
            }
            if (pages != null && pages.length > 2 && pages[2] instanceof MomentsPage)
                ((MomentsPage) pages[2]).hideBotHubAnimated();
            applyDockVisible(false);
            return;
        }
        // 她的回应 inbox sits directly under the header, above the pages.
        if (repliesLayer != null) {
            closeReplies();
            return;
        }
        // 编辑资料 sits on top of everything, including settings.
        if (editLayer != null) {
            closeEdit();
            return;
        }
        // Settings sits above the drawer, which may still be open below it.
        if (settingsOpen) {
            // A leaf opened from 编辑资料 / 气泡装扮 in a conversation owes
            // the user a direct way home: one BACK closes the entire tree and
            // lands on 消息, never on the level-1 设置 menu.
            if (settingsFromChat || settingsLeaf || settingsFromFeed) {
                closeSettings();
                return;
            }
            // 3.4.x: settings is a three-level tree, so BACK walks up one
            // level at a time and only closes the screen at level 1.
            if (settingsPage != null && settingsPage.stepBack()) {
                settingsSub = settingsPage.subIndex();
            } else {
                closeSettings();
            }
            return;
        }
        if (drawer != null && drawer.isShowing()) {
            drawer.hide();
            return;
        }
        // 日记 has its own level 2 (one 角色's dated entries).
        if (current == 1 && pages != null && pages[1] instanceof DiaryPage
                && ((DiaryPage) pages[1]).stepBack()) {
            return;
        }
        // 动态 › 空间动态 sits above "jump back to 消息": BACK must close the
        // feed first, not carry the level-2 screen over to another tab.
        if (current == 2 && pages != null && pages[2] instanceof MomentsPage
                && !((MomentsPage) pages[2]).isHome()) {
            ((MomentsPage) pages[2]).showHome();
            return;
        }
        if (current != 0 && pager != null) {
            pager.goTo(0, true);
            return;
        }
        super.onBackPressed();
    }

    // ------------------------------------------------------- pager callbacks
    /** Horizontal page moves use child layouts, not scroll, so no global
     *  OnScrollChanged happens: re-sample the floating blur layers ourselves. */
    @Override public void onPageMoved() {
        if (dockGlass != null) dockGlass.onContentMoved();
        if (frost != null) frost.onContentMoved();
    }

    @Override public void onPageSelected(int index) {
        // Any tab switch brings the dock back: the feed hides it while open.
        if (index != 2) {
            // Only tidy up when the feed is NOT open. Returning from 发布 makes
            // the pager report page 0 for a moment before settling back on 2,
            // and the old code closed the feed on that transient event.
            boolean feedOpen = pages != null && pages[2] instanceof MomentsPage
                    && !((MomentsPage) pages[2]).isHome();
            if (!feedOpen) {
                applyDockVisible(true);
                if (pager != null) pager.setPagingEnabled(true);
            }
        }
        // Leaving the diary tab: let the page fade out before the pager
        // slides it away. Entering is handled by DiaryPage.onShow().
        if (pages != null && current != index && current >= 0
                && current < pages.length
                && pages[current] instanceof DiaryPage) {
            ((DiaryPage) pages[current]).onLeave();
        }
        current = index;
        if (feedHeaderMode) {
            // Feed is open on this tab: the header belongs to it — keep the
            // shared bar's two lines on the feed text, not the tab title.
            headerTitle.setText(feedTitle);
            headerSub.setText(feedSubText);
        } else {
            headerTitle.setText(TITLES[index]);
            updateSub();
        }
        updateHeaderCorner();
        if (headerReply != null)
            headerReply.setVisibility(index == 2 && headerReplyWanted
                    ? View.VISIBLE : View.GONE);
        if (index == 2) refreshReplyDot();
        updateDock();
    }

    @Override public void onPageSettled(int index) {
        current = index;
        if (pages != null) pages[index].onShow();
        updateSub();
        // The switch runs as a 250ms slide: onPageSelected fires at the START,
        // when the OLD page is still the one behind the bar, so its capture was
        // what the dock kept showing on every other tab. Re-sample once the
        // slide has actually landed.
        if (dockGlass != null) dockGlass.refresh();
        if (frost != null) frost.refresh();
    }

    /** A right drag on the message list pulls the avatar menu out with the finger. */
    @Override public boolean onDrawerDragStart() {
        return drawer != null && drawer.beginDrag();
    }

    @Override public void onDrawerDrag(float dx) {
        if (drawer != null) drawer.dragOpen(dx);
    }

    @Override public void onDrawerDragEnd(boolean open) {
        if (drawer != null) drawer.endDrag(open);
    }

    /** 发布: 打开独立的「发布说说」页，成功后 REQ_PUBLISH 回调刷新动态。 */
    @Override public void openPublish() {
        startActivityForResult(new Intent(this, PublishActivity.class),
                REQ_PUBLISH);
    }

    // ------------------------------------------------------------- host API
    @Override public Activity activity() { return this; }
    @Override public Theme theme() { return theme; }
    @Override public void toast(final String s) {
        // A Toast needs a Looper. Callbacks that arrive on a network thread
        // used to hit this directly and take the whole app down with
        // "Can't create handler inside thread that has not called
        // Looper.prepare()".
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
        } else {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    Toast.makeText(MainActivity.this, s,
                            Toast.LENGTH_SHORT).show();
                }
            });
        }
    }
    @Override public void openChat(String convId) {
        Intent i = new Intent(this, ChatActivity.class);
        i.putExtra("conv_id", convId);
        // The animation rides along with the launch itself. Calling
        // overridePendingTransition() after startActivity() leaves a window
        // where the new screen can be committed before its transition is
        // attached, which shows the finished page for a frame, snaps it back
        // to the right edge and then slides it in — the "yanked away and
        // pulled back" flash.
        startActivity(i, android.app.ActivityOptions.makeCustomAnimation(
                this, R.anim.chat_open_in, R.anim.chat_open_out).toBundle());
    }
    /** 新建入口直接去角色人格卡新增角色，不再创建空白对话。 */
    @Override public void newConversation() {
        if (pager != null) pager.goTo(2, false);
        if (pages != null && pages.length > 2 && pages[2] instanceof MomentsPage) {
            ((MomentsPage) pages[2]).showPersonaCreate();
        }
    }

    /** The one entry point for the 消息 tab's top-right "+" icon. */
    @Override public void newMenu() {
        if (current != 0) { newConversation(); return; }
        Dialogs.Item[] items = new Dialogs.Item[] {
            Dialogs.Item.of("新建对话", "开一个新的私聊", Icons.NEW),
            Dialogs.Item.of("创建群聊", "把角色拉进一个群里", Icons.MORE)
        };
        BubbleColumnMenu.show(this, theme,
                headerAction != null ? headerAction : getWindow().getDecorView(),
                items, new Dialogs.Pick() {
            @Override public void onPick(String which) {
                if ("创建群聊".equals(which)) openCreateGroup();
                else newConversation();
            }
        });
    }

    /** Kept separate so both the menu and any future deep link can open it. */
    private void openCreateGroup() {
        CreateGroupDialog.show(this, theme, new CreateGroupDialog.Done() {
            @Override public void onCreated(JSONObject group) {
                if (pages != null && pages.length > 0) pages[0].onShow();
                updateSub();
                openGroupChat(group.optString("id"));
            }
        });
    }

    @Override public void openGroupChat(String gid) {
        if (gid == null || gid.length() == 0) return;
        Intent i = new Intent(this, GroupChatActivity.class);
        i.putExtra("gid", gid);
        startActivity(i, android.app.ActivityOptions.makeCustomAnimation(
                this, R.anim.chat_open_in, R.anim.chat_open_out).toBundle());
    }
    @Override public void reloadTheme() {
        syncSettingsState();
        recreate();
    }
    @Override public void openProfile() {
        if (drawer != null) drawer.show();
    }

    /**
     * 编辑资料 reached from a card on 日记 / 动态. Unlike the chat entry this
     * is not a leaf of the conversation: BACK closes settings and lands on the
     * tab the reader was on, not on 消息.
     */
    @Override public void openBotEdit(String convId) {
        if (convId == null || convId.length() == 0) return;
        fromDrawer = false;
        settingsFromChat = false;
        // A card on a level-2 page (说说 / 日记) opens the same edit form as
        // a chat card, but its way home is that page — not 消息. Remember it
        // so one BACK closes the whole settings tree and the dock stays off.
        settingsFromFeed = inLevel2Page();
        if (drawer != null && drawer.isShowing()) drawer.hide();
        showSettings(-1);
        if (settingsPage != null) settingsPage.openBotEdit(convId);
    }

    /** True while a level-2 page (说说 detail / 日记 detail) owns the screen. */
    private boolean inLevel2Page() {
        if (pages == null) return false;
        if (current == 2 && pages[2] instanceof MomentsPage)
            return !((MomentsPage) pages[2]).isHome();
        if (current == 1 && pages[1] instanceof DiaryPage)
            return ((DiaryPage) pages[1]).isDetail();
        return false;
    }

    /** A tab card jumping into one settings leaf (我的资料). */
    @Override public void openSettingsTarget(int group, int item) {
        // The drawer's 换画面 button jumps here: coming back out of settings
        // has to land on the drawer again, not on the tab underneath.
        fromDrawer = drawer != null && drawer.isShowing();
        settingsFromChat = false;
        // 换画面 是"跳进来办一件事"：退出应该直接回到抽屉，
        // 而不是一级一级往回退。
        settingsLeaf = fromDrawer;
        if (drawer != null && drawer.isShowing()) drawer.hide();
        showSettingsTarget(group, item);
    }

    @Override public void openSettings() {
        // Settings is a full screen of its own, but it was reached *from* the
        // drawer: remember that so closing it returns to the drawer rather
        // than dumping the user back on the home page.
        fromDrawer = drawer != null && drawer.isShowing();
        settingsFromChat = false;
        if (drawer != null && drawer.isShowing()) drawer.hide();
        showSettings(-1);
    }

    @Override public void openLanxiSettings() {
        // Same rule as the footer entry: the drawer comes back on the way out.
        fromDrawer = drawer != null && drawer.isShowing();
        settingsFromChat = false;
        if (drawer != null && drawer.isShowing()) drawer.hide();
        showSettingsTarget(0, 0);
    }

    /**
     * 编辑资料 is not the settings screen: it slides in on its own, and leaving
     * it always lands back on the page it came from.
     */
    @Override public void openEditProfile() {
        fromDrawer = drawer != null && drawer.isShowing();
        if (drawer != null && drawer.isShowing()) drawer.hide();
        showEdit(false);
    }

    /**
     * 设置 › 织星bot: hide the settings overlay (keeping its stack), switch to
     * the 动态 tab and open the 织星bot hub. Back returns to 设置 › 通用.
     */
    @Override public void openBotHubFromSettings() {
        if (settingsLayer == null) {
            showSettings(2);
            return;
        }
        settingsToBotHub = true;
        // 先把动态页切到 hub，再让设置层左滑退场、hub 从右滑入；
        // homeArea 全程隐藏，过渡帧不会露出动态页三张 card。
        if (pager != null) pager.goTo(2, false);
        final FrameLayout layer = settingsLayer;
        if (pages != null && pages.length > 2 && pages[2] instanceof MomentsPage)
            ((MomentsPage) pages[2]).showBotHubAnimated();
        int w = getResources().getDisplayMetrics().widthPixels;
        layer.animate().cancel();
        layer.setTranslationX(0f);
        layer.setAlpha(1f);
        layer.animate().translationX(-w * 0.18f).alpha(0f)
                .setDuration(250)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        layer.setVisibility(View.GONE);
                        layer.setTranslationX(0f);
                        layer.setAlpha(1f);
                    }
                }).start();
        applyDockVisible(false);
    }

    @Override public void closeEdit() {
        if (editLayer == null) return;
        final FrameLayout layer = editLayer;
        editLayer = null;
        editPage = null;
        applyDockVisible(true);
        restoreDrawer();
        int w = getResources().getDisplayMetrics().widthPixels;
        layer.animate().translationX(w * 0.22f).alpha(0f)
                .setDuration(200)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (layer.getParent() == rootFrame) rootFrame.removeView(layer);
                    }
                }).start();
    }

    private void showEdit(boolean instant) {
        if (editLayer != null || rootFrame == null) return;
        editPage = new SettingsPage(this, true);
        editLayer = new FrameLayout(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(theme.solidPage);
        box.addView(editPage.view(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        editLayer.addView(box, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        applyDockVisible(false);
        // Same reason as the settings layer: empty taps must not reach the
        // header's 新建 button underneath.
        editLayer.setClickable(true);
        // Above the drawer panel (26) and the dock (16): the top layer wins.
        editLayer.setElevation(dp(32));
        rootFrame.addView(editLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        int w = getResources().getDisplayMetrics().widthPixels;
        if (instant) return;
        editLayer.setTranslationX(w * 0.22f);
        editLayer.setAlpha(0f);
        editLayer.animate().translationX(0f).alpha(1f)
                .setDuration(240)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    // ------------------------------------------ 她的回应 (moments 消息 button)

    @Override public void openReplies() { openRepliesInternal(); }

    /** 心情页不想在右上角露出消息入口：只藏这个图标，点进别的页会自己回来。 */
    @Override public void setHeaderReplyVisible(boolean visible) {
        headerReplyWanted = visible;
        if (headerReply != null) {
            headerReply.setVisibility(visible && current == 2
                    ? View.VISIBLE : View.GONE);
        }
        updateHeaderCorner();
    }

    /** 心情二级页的右上角换成日记同款刷新图标，其余页维持原状。 */
    private void updateHeaderCorner() {
        if (headerAction == null || headerActionIcon == null) return;
        boolean mood = current == 2 && pages != null && pages.length > 2
                && pages[2] instanceof MomentsPage
                && ((MomentsPage) pages[2]).isMoodDetail();
        int art = current >= 0 && current < ACTION_ICONS.length
                ? current : 0;
        headerActionIcon.setImageDrawable(Icons.of(this,
                mood ? Icons.REFRESH : ACTION_ICONS[art], headerInk()));
        headerAction.setVisibility(mood || current != 2
                ? View.VISIBLE : View.GONE);
    }

    private void openRepliesInternal() {
        if (repliesLayer != null || rootFrame == null) return;
        repliesPage = new RepliesPage(this, theme, new Runnable() {
            @Override public void run() { closeReplies(); }
        }, new RepliesPage.OnRead() {
            @Override public void onRead(String newestId) {
                markRepliesRead(newestId);
            }
        });
        repliesLayer = new FrameLayout(this);
        repliesLayer.addView(repliesPage.view(), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        repliesLayer.setClickable(true);
        repliesLayer.setElevation(dp(32));
        rootFrame.addView(repliesLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        applyDockVisible(false);
        int w = getResources().getDisplayMetrics().widthPixels;
        repliesLayer.setTranslationX(w * 0.2f);
        repliesLayer.setAlpha(0f);
        repliesLayer.animate().translationX(0f).alpha(1f)
                .setDuration(240)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (repliesPage != null) repliesPage.onShow();
                    }
                }).start();
        // Opening the inbox marks everything read. The mark is the newest id
        // we know of; RepliesPage refines it the moment its list is on screen,
        // so a line that lands between these two moments still counts.
        markRepliesSeen(latestReplyId);
        localUnread = 0;
        showBadge(0);
    }

    private void closeReplies() {
        if (repliesLayer == null) return;
        final FrameLayout layer = repliesLayer;
        repliesLayer = null;
        repliesPage = null;
        applyDockVisible(true);
        syncChrome();
        int w = getResources().getDisplayMetrics().widthPixels;
        layer.animate().translationX(w * 0.2f).alpha(0f)
                .setDuration(200)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (layer.getParent() == rootFrame)
                            rootFrame.removeView(layer);
                        refreshReplyDot();
                    }
                }).start();
    }

    /** Count unread replies and badge them. */
    private void refreshReplyDot() {
        if (replyDot == null) return;
        ChatClient.fetchJson(Store.url(this), Store.key(this),
                "/moments/replies", new ChatClient.JsonCallback() {
            @Override public void onDone(JSONObject data) {
                final int unread = unreadReplyCount(data);
                JSONArray items = data == null ? null
                        : data.optJSONArray("items");
                JSONObject first = items == null || items.length() == 0
                        ? null : items.optJSONObject(0);
                if (first != null) latestReplyId = first.optString("id", "");
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        showBadge(Math.max(unread, localUnread));
                    }
                });
            }
            @Override public void onError(String m) { /* keep current badge */ }
        });
    }

    @Override public void replyChanged() { refreshReplyDot(); }

    /**
     * One of her lines was just caused from this screen. Raise the badge at
     * once — do not depend on a second round-trip to notice it.
     */
    @Override public void replyArrived() {
        localUnread++;
        showBadge(localUnread);
        refreshReplyDot();
    }

    private void showBadge(int unread) {
        if (replyDot == null) return;
        if (unread <= 0) {
            replyDot.setVisibility(View.GONE);
            return;
        }
        replyDot.setText(unread > 9 ? "9+" : String.valueOf(unread));
        replyDot.setVisibility(View.VISIBLE);
    }

    /**
     * Replies newer than what has been read.
     * <p>The mark is the id of the newest reply the inbox was opened on, not a
     * clock reading: server times are whole seconds and the phone's clock can
     * sit a little ahead of the server's, which made a fresh reply compare as
     * "already read" and never raise the badge. Falling back to the old
     * timestamp watermark only when no id mark exists (first run, or the mark
     * aged out of the bounded list).
     */
    private int unreadReplyCount(JSONObject data) {
        if (data == null) return 0;
        JSONArray items = data.optJSONArray("items");
        if (items == null || items.length() == 0) return 0;
        String seenId = Store.p(this).getString("moments_replies_seen_id", "");
        long seen = Store.p(this).getLong("moments_replies_seen", 0L);
        if (seenId.length() > 0) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.optJSONObject(i);
                if (o != null && seenId.equals(o.optString("id", ""))) return i;
            }
            // The mark is no longer in the list: fall through to the clock.
        } else {
            // Nothing read yet: adopt the current newest so a fresh install
            // does not open on a bogus "9+".
            JSONObject first = items.optJSONObject(0);
            if (seen == 0L && first != null) {
                markRepliesSeen(first.optString("id", ""));
                return 0;
            }
        }
        int n = 0;
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            // Server time is seconds; watermark is System.currentTimeMillis().
            if (o.optLong("time", 0L) * 1000L > seen) n++;
        }
        return n;
    }

    /** Everything up to (and including) this reply id counts as read. */
    private void markRepliesSeen(String newestId) {
        android.content.SharedPreferences.Editor e = Store.p(this).edit();
        e.putLong("moments_replies_seen", System.currentTimeMillis());
        if (newestId != null && newestId.length() > 0) {
            latestReplyId = newestId;
            e.putString("moments_replies_seen_id", newestId);
        }
        e.apply();
    }

    @Override public void markRepliesRead(String newestId) {
        markRepliesSeen(newestId);
        localUnread = 0;
        showBadge(0);
    }

    /** Used by the settings back arrow: one level up, then close. */
    @Override public void backToLevelOne() {
        // A leaf jump owes the same one-step exit as BACK does.
        if (settingsFromChat || settingsLeaf || settingsFromFeed) {
            closeSettings();
            return;
        }
        if (settingsPage != null && settingsPage.inSub()) {
            settingsPage.resetLevel();
            settingsSub = -1;
        } else {
            closeSettings();
        }
    }

    @Override public void pickAvatar() {
        pickPhoto(REQ_AVATAR);
    }
    @Override public void pickUserAvatar() {
        pickPhoto(REQ_USER_AVATAR);
    }
    @Override public void pickBotAvatarFor(String convId) {
        pendingBotAvatarConv = convId == null ? "" : convId;
        pickPhoto(REQ_CONV_BOT_AVATAR);
    }
    @Override public void pickDrawerCover() {
        pickPhoto(REQ_DRAWER_COVER);
    }

    /**
     * A short clip for the drawer cover. It plays muted on a loop, so the
     * useful ceiling is size and length, not resolution: past ~20MB the
     * decode starts costing more than the effect is worth.
     */
    @Override public void pickDrawerCoverVideo() {
        FileDialog.offer(this, theme, new FileDialog.Pick() {
            @Override public void onPick(Uri uri, String name) {
                onCoverVideoPicked(uri, name);
            }
        });
    }

    /**
     * 换画面: the same album that lists photos and clips, so a video is
     * picked there instead of being hunted down in the file manager.
     */
    @Override public void pickDrawerShow() {
        GalleryDialog.offerVideo(this, theme, new GalleryDialog.VideoPick() {
            @Override public void onPick(Uri uri, boolean video) {
                saveDrawerShow(uri, video);
            }
        }, null);
    }

    @Override public void pickDrawerShowImage() {
        GalleryDialog.offer(this, theme, new GalleryDialog.Pick() {
            @Override public void onPick(Uri uri) { saveDrawerShow(uri, false); }
        }, null);
    }

    @Override public void pickDrawerShowVideo() {
        FileDialog.offer(this, theme, new FileDialog.Pick() {
            @Override public void onPick(Uri uri, String name) {
                saveDrawerShow(uri, true);
            }
        });
    }

    @Override public void clearDrawerShow() {
        Store.setDrawerShowPath(this, "");
        toast("展示区恢复成主题渐变");
        syncSettingsState();
        recreate();
    }

    private void saveDrawerShow(Uri uri, boolean video) {
        try {
            File f = ChatMedia.save(this, uri, video ? "show.mp4" : "show.jpg");
            if (f == null || !f.isFile() || f.length() == 0) {
                toast("这个文件读不出来");
                return;
            }
            if (video && f.length() > 20L * 1024 * 1024) {
                f.delete();
                toast("视频太大了，换 20 MB 以内的");
                return;
            }
            Store.setDrawerShowPath(this, f.getAbsolutePath());
            toast(video ? "展示视频已换好" : "展示图片已换好");
            syncSettingsState();
            recreate();
        } catch (Exception e) {
            toast("没存下来，再试一次");
        }
    }

    private void onCoverVideoPicked(Uri uri, String name) {
        if (uri == null) return;
        try {
            File f = ChatMedia.save(this, uri, name);
            if (f == null || !f.isFile() || f.length() == 0) {
                toast("这个视频读不出来");
                return;
            }
            if (f.length() > 20L * 1024 * 1024) {
                f.delete();
                toast("视频太大了，换一个 20 MB 以内的");
                return;
            }
            Store.setDrawerCoverPath(this, f.getAbsolutePath());
            toast("封面视频已换好");
            syncSettingsState();
            recreate();
        } catch (Exception e) {
            toast("视频没存下来：" + String.valueOf(e.getMessage()));
        }
    }
    @Override public void pickStageBg() {
        pickPhoto(REQ_STAGE_BG);
    }
    @Override public void pickBackground() {
        pickPhoto(REQ_BACKGROUND);
    }
    @Override public void pickDiaryCardBg() {
        pickPhoto(REQ_DIARY_BG);
    }
    @Override public void clearDiaryCardBg() {
        DiarySkin.clear(this);
        toast("日记卡片换回默认背景");
        syncSettingsState();
        recreate();
    }
    @Override public void clearDrawerCover() {
        Store.setDrawerCoverPath(this, "");
        toast("已经换回默认封面");
        syncSettingsState();
        recreate();
    }
    @Override public void clearStageBg() {
        Store.setStageBgPath(this, "");
        toast("舞台恢复成原来的样子");
        syncSettingsState();
        recreate();
    }

    /**
     * Every photo slot opens the same in-app album, so the sheet rises and
     * drops the same way whether it is an avatar, a cover or the wallpaper.
     */
    private void pickPhoto(final int req) {
        GalleryDialog.offer(this, theme, new GalleryDialog.Pick() {
            @Override public void onPick(Uri uri) { applyPickedPhoto(req, uri); }
        }, null);
    }
    @Override public void pickAsset() {
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("*/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(i, "选择 Live2D 模型包"),
                    REQ_ASSET);
        } catch (Exception e) {
            toast("打不开文件管理器");
        }
    }
    @Override public void clearBackground() {
        Glass.clear(this);
        Store.setWallpaperOn(this, false);
        Store.clearTint(this);
        toast("已经恢复默认主题");
        syncSettingsState();
        recreate();
    }

    @Override public void updateSub() {
        if (headerSub == null) return;
        // Feed owns the header's small line while it is open.
        if (feedHeaderMode) {
            headerSub.setText(feedSubText);
            return;
        }
        String base;
        if (current == 0) {
            int n = Store.conversations(this).length();
            int unread = Store.totalUnread(this) + Store.totalGroupUnread(this);
            base = n == 0
                    ? "还没有对话，点右上角新建"
                    : n + " 个对话";
            if (unread > 0) base = base + " · " + unread + " 条未读";
        } else {
            base = SUBS[current];
        }
        headerSub.setText(withPresence(base));
        if (headerSub.getMovementMethod() == null) {
            headerSub.setMovementMethod(LinkMovementMethod.getInstance());
            // No grey flash on tap: the status is a link, not selectable text.
            headerSub.setHighlightColor(0x00000000);
        }
    }

    /**
     * "● 在线 · 3 个对话…" — the status sits in front of the subtitle, on the
     * same line under the title, instead of competing for room on the right.
     */
    private CharSequence withPresence(String base) {
        boolean on = true;
        final String head = on ? "\u25CF 在线" : "\u25CF 离线";
        final int tint = on ? 0xFF6BE3A2 : 0xFFFF8B7A;
        SpannableString s = new SpannableString(head + "  \u00B7  " + base);
        // Only "\u25CF 在线" is a link; the rest of the line is plain text and
        // does nothing when tapped.
        s.setSpan(new ClickableSpan() {
            @Override public void onClick(View v) {
                showSettingsTarget(2, 0);
            }
            @Override public void updateDrawState(TextPaint ds) {
                ds.setColor(tint);
                ds.setUnderlineText(false);
            }
        }, 0, head.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    /** The dot moved into the subtitle, so a presence change repaints that. */
    private void updatePresence() {
        updateSub();
    }

    // ------------------------------------------------------------- settings
    private void showSettings(int sub) { showSettings(sub, false); }

    /** silent = restoring after a recreate: no slide, no fade. */
    private void showSettings(int sub, boolean silent) {
        settingsOpen = true;
        settingsSub = sub;
        // Rebuilding replaces any settings layer that is already on screen.
        if (settingsLayer != null && settingsLayer.getParent() == rootFrame) {
            rootFrame.removeView(settingsLayer);
        }
        settingsBar = null; // the old bar belongs to the layer being replaced
        settingsBarTitle = null;
        settingsBarSub = null;
        settingsPage = new SettingsPage(this);
        settingsLayer = new FrameLayout(this);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        // Follows the wallpaper theme: transparent with a photo, so the
        // blurred wallpaper painted by Glass.wrap shows through settings too.
        box.setBackground(Glass.settingsBackdrop(this, theme));
        settingsBar = buildSettingsBar();
        box.addView(settingsBar);
        box.addView(settingsPage.view(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        settingsLayer.addView(box, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // The dock belongs to the page shell, not to settings.
        applyDockVisible(false);
        // Swallow taps that land on empty space (the settings bar's top-right
        // corner, gaps between rows). Without this the event fell through to
        // the header underneath, where that corner is 新建 — so a tap in the
        // top-right of any settings page opened a brand-new conversation.
        settingsLayer.setClickable(true);
        // Settings owns the whole screen, even if the drawer is still mounted.
        settingsLayer.setElevation(dp(32));
        rootFrame.addView(settingsLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        // Slide in from the right, so entering and leaving read as one
        // gesture — except when we are just putting a recreated colour back.
        if (!silent) {
            int w = getResources().getDisplayMetrics().widthPixels;
            settingsLayer.setTranslationX(w * 0.2f);
            settingsLayer.animate().translationX(0f)
                    .setDuration(230)
                    .setInterpolator(new DecelerateInterpolator()).start();
            Ui.fadeIn(settingsLayer);
        }
        // On a silent restore the full stack is rebuilt by restoreNav();
        // openGroup would add an animated extra level underneath it.
        if (sub >= 0 && !silent) settingsPage.openGroup(sub);
    }

    /** Open the settings tree straight at one leaf (group + item). */
    private void showSettingsTarget(int group, int item) {
        // A jump from the shell itself is not a jump from a conversation.
        settingsFromChat = false;
        showSettings(-1);
        if (settingsPage != null) settingsPage.openTarget(group, item);
    }

    /**
     * One bar for the whole settings screen. Sub pages do not build their own:
     * the bar stays put and only its two lines of text cross-fade, so entering
     * a page no longer looks like a different top bar sliding in.
     */
    @Override
    public void setSettingsTitle(final String title, final String sub,
                                 boolean animate) {
        final TextView head = settingsBarTitle;
        final TextView tail = settingsBarSub;
        if (head == null || tail == null) return;
        head.animate().cancel();
        tail.animate().cancel();
        boolean same = head.getText().toString().contentEquals(title);
        if (!animate || same) {
            head.setText(title);
            head.setAlpha(1f);
            head.setTranslationY(0f);
            tail.setText(sub);
            tail.setAlpha(1f);
            return;
        }
        head.animate().alpha(0f).translationY(-dp(8)).setDuration(110)
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        head.setText(title);
                        head.setTranslationY(dp(8));
                        head.animate().translationY(0f).alpha(1f)
                                .setDuration(170).start();
                    }
                }).start();
        tail.animate().alpha(0f).setDuration(90)
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        tail.setText(sub);
                        tail.animate().alpha(1f).setDuration(200).start();
                    }
                }).start();
    }

    /**
     * 设置页同方案给说说二级页用：顶栏是共享的，栏不动，只有标题和小字
     * 交叉淡化。{@code title == null} 恢复当前 tab 的正常两行。
     */
    @Override
    public void setHeaderText(final String title, final String sub,
                              boolean animate) {
        setHeaderText(title, sub, animate, false);
    }

    @Override
    public void setHeaderText(final String title, final String sub,
                              boolean animate, boolean force) {
        if (headerTitle == null || headerSub == null) return;
        if (title == null) {
            if (!feedHeaderMode) return;
            feedHeaderMode = false;
            // Back to the wallpaper-backed tabs: the soft edge belongs there.
            if (headerFade != null) headerFade.setVisibility(View.VISIBLE);
            headerTitle.setText(TITLES[current]);
            updateSub();
            return;
        }
        feedHeaderMode = true;
        // The feed owns a solid dark surface; its own background meets the
        // bar cleanly, so the soft edge only draws a band there. User tested
        // both gradients and preferred none.
        if (headerFade != null) headerFade.setVisibility(View.GONE);
        feedTitle = title;
        feedSubText = sub;
        headerTitle.animate().cancel();
        headerSub.animate().cancel();
        boolean same = headerTitle.getText().toString().contentEquals(title);
        if (!animate || (same && !force)) {
            headerTitle.setText(title);
            headerTitle.setAlpha(1f);
            headerTitle.setTranslationY(0f);
            headerSub.setText(sub);
            headerSub.setAlpha(1f);
            return;
        }
        headerTitle.animate().alpha(0f).translationY(-dp(8)).setDuration(110)
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        headerTitle.setText(title);
                        headerTitle.setTranslationY(dp(8));
                        headerTitle.animate().translationY(0f).alpha(1f)
                                .setDuration(170).start();
                    }
                }).start();
        headerSub.animate().alpha(0f).setDuration(90)
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        headerSub.setText(sub);
                        headerSub.animate().alpha(1f).setDuration(200).start();
                    }
                }).start();
    }

    /**
     * Keep the floating dock clear of the navigation bar by a fixed amount.
     * <p>The clearance is measured once, from the first real inset, and then
     * frozen. It must not follow live insets: when the chat screen covers this
     * one the window reports a zero bottom inset, so the dock used to drop to
     * the very bottom edge while the conversation was open and climb back on
     * return — the little "shift" that was visible after every chat.
     */
    private void applyDockClearance() {
        if (dockView == null) return;
        android.view.ViewGroup.LayoutParams lp = dockView.getLayoutParams();
        if (!(lp instanceof android.view.ViewGroup.MarginLayoutParams)) return;
        android.view.ViewGroup.MarginLayoutParams m =
                (android.view.ViewGroup.MarginLayoutParams) lp;
        int nav = dockNavPx > 0 ? dockNavPx
                : Math.min(Ui.navInset(this), dp(96));
        int want = dp(12) + nav;
        if (m.bottomMargin != want) {
            m.bottomMargin = want;
            dockView.setLayoutParams(m);
        }
    }

    /** Latch the real navigation-bar height and keep every page in sync. */
    private void measureDockInset() {
        final View decor = getWindow().getDecorView();
        decor.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public android.view.WindowInsets onApplyWindowInsets(
                    View v, android.view.WindowInsets in) {
                int bottom = in.getSystemWindowInsetBottom();
                // 0 means "covered / unknown"; anything huge is the IME.
                if (bottom > 0 && bottom <= dp(120)) {
                    if (dockNavPx < 0) {
                        dockNavPx = bottom;
                        applyDockClearance();
                    }
                    if (Ui.setNavInset(bottom) && pages != null) {
                        for (int i = 0; i < pages.length; i++) {
                            if (pages[i] != null) pages[i].onNavInsetChanged();
                        }
                    }
                }
                return in;
            }
        });
        try {
            decor.requestApplyInsets();
        } catch (Exception ignored) {
        }
    }

    @Override public void setDockVisible(boolean visible) { applyDockVisible(visible); }

    @Override public void setHeaderVisible(boolean visible) {
        if (headerView != null) headerView.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (headerFade != null) headerFade.setVisibility(visible ? View.VISIBLE : View.GONE);
        // The frost belongs to the bar: no bar, nothing to blur under.
        if (frost != null) {
            frost.setVisibility(visible ? View.VISIBLE : View.GONE);
            // Coming back from a level-2 page the blur still holds that page's
            // background; sample again once the bar is on screen again.
            if (visible) frost.refresh();
        }
    }

    @Override public void setPagerEnabled(boolean enabled) {
        if (pager != null) pager.setPagingEnabled(enabled);
    }

    private void applyDockVisible(final boolean visible) {
        if (dockView == null) return;
        // Already in the requested state: re-running the fade made the dock
        // blink every time a swipe fired onPageSelected.
        if (visible && dockView.getVisibility() == View.VISIBLE
                && dockView.getAlpha() == 1f
                && dockView.getTranslationY() == 0f) {
            return;
        }
        if (!visible && dockView.getVisibility() != View.VISIBLE) return;
        dockView.animate().cancel();
        if (visible) {
            dockView.setVisibility(View.VISIBLE);
            dockView.setAlpha(0f);
            dockView.setTranslationY(dp(34));
            // The dock was invisible while a level-2 page owned the screen, so
            // sampling during either the bar fade-in or that page's exit would
            // leave the old page's blur on the returning dock. Hold a clean
            // plate until both animations have settled, then take one sample.
            if (dockGlass != null) dockGlass.hold(360);
            dockView.animate().alpha(1f).translationY(0f)
                    .setDuration(220).start();
            // Two passes after the dock and the level-2 page have landed: the
            // first catches a settled page, the second covers slow layouts.
            Runnable settleCapture = new Runnable() {
                @Override public void run() {
                    if (dockGlass != null && dockView != null
                            && dockView.getVisibility() == View.VISIBLE
                            && dockView.getAlpha() == 1f) {
                        dockGlass.refresh();
                    }
                }
            };
            dockView.postDelayed(settleCapture, 380);
            dockView.postDelayed(settleCapture, 560);
        } else {
            // Start the exit slide from a settled dock. If the entrance
            // (220ms) is still running when the user taps into a level-2
            // page, the dock is mid-fade and only slides a few pixels — it
            // reads as an instant pop instead of the diary's downward slide.
            dockView.setAlpha(1f);
            dockView.setTranslationY(0f);
            dockView.animate().alpha(0f).translationY(dp(34))
                    .setDuration(160)
                    .withEndAction(new Runnable() {
                        @Override public void run() {
                            if (dockView != null) {
                                dockView.setVisibility(View.INVISIBLE);
                            }
                        }
                    }).start();
        }
    }

    private View buildSettingsBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        // Same near-opaque wash as the home header: legible on any wallpaper.
        bar.setBackground(Glass.headerSolid(theme));
        bar.setPadding(dp(8), dp(12) + statusInset, dp(14), dp(12));
        bar.setElevation(dp(4));

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(28);
        back.setTextColor(theme.isDark ? 0xFFEDEAF9 : 0xFF2A2440);
        back.setGravity(Gravity.CENTER);
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(38)));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onBackPressed(); }
        });
        bar.addView(back);

        // The title block is shared by the menu and every sub page: only the
        // two texts change, so the bar itself never moves.
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(4), 0, 0, 0);
        settingsBarTitle = Ui.text(this, "设置", 18,
                theme.isDark ? 0xFFEDEAF9 : 0xFF2A2440, true);
        titles.addView(settingsBarTitle);
        settingsBarSub = Ui.text(this, "让一切刚刚好", 11,
                theme.isDark ? 0xFFD6DFF0 : 0xFF33304F, false);
        settingsBarSub.setPadding(0, dp(2), 0, 0);
        titles.addView(settingsBarSub);
        bar.addView(titles, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return bar;
    }

    /** Leaving a screen opened from the drawer lands back on the drawer. */
    private void restoreDrawer() {
        if (!fromDrawer) return;
        fromDrawer = false;
        if (drawer != null && !drawer.isShowing()) drawer.show();
    }

    private void closeSettings() {
        settingsToBotHub = false;
        settingsOpen = false;
        settingsSub = -1;
        settingsLeaf = false;
        final boolean backToMessages = settingsFromChat;
        final boolean backToFeed = settingsFromFeed;
        settingsFromChat = false;
        settingsFromFeed = false;
        if (backToMessages && current != 0 && pager != null) {
            pager.goTo(0, true);
        }
        final FrameLayout layer = settingsLayer;
        settingsLayer = null;
        settingsBar = null;
        settingsBarTitle = null;
        settingsBarSub = null;
        settingsPage = null;
        if (layer != null && layer.getParent() == rootFrame) {
            // Slide back out to the right before detaching: no hard cut.
            int w = getResources().getDisplayMetrics().widthPixels;
            layer.animate().translationX(w * 0.2f).alpha(0f)
                    .setDuration(200)
                    .setInterpolator(new AccelerateInterpolator())
                    .withEndAction(new Runnable() {
                        @Override public void run() {
                            if (layer.getParent() == rootFrame) {
                                rootFrame.removeView(layer);
                            }
                        }
                    }).start();
        }
        // Coming back to a level-2 page: its dock was hidden on entry and
        // must stay hidden — showing it here put the dock on the 说说 detail.
        // A chat-originated jump lands on 消息 instead, where dock belongs.
        applyDockVisible(!(backToFeed || (!backToMessages && inLevel2Page())));
        restoreDrawer();
        // 从对话页跳上来的设置：关掉之后连同这一层主界面一起收掉，
        // 露出下面那个还在的对话页。
        if (backToChat) {
            backToChat = false;
            finish();
        }
    }

    /** Keep the restore point in sync before an activity recreation. */
    private void syncSettingsState() {
        if (settingsPage == null) return;
        settingsSub = settingsPage.subIndex();
        settingsNav = settingsPage.navState();
    }

    // ---------------------------------------------------------------- layout
    /**
     * This window is immersive (LAYOUT_FULLSCREEN | LAYOUT_HIDE_NAVIGATION).
     * Android silently ignores ADJUST_RESIZE in that mode, so the IME just
     * covers whatever field sits under it — and the settings pages have a lot
     * of fields. Measuring the visible frame ourselves and padding the root by
     * exactly the keyboard's height restores the resize behaviour without
     * giving up the edge-to-edge glass.
     */
    private int imePad = 0;

    private void trackSettingsKeyboard() {
        final View decor = getWindow().getDecorView();
        decor.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                if (rootFrame == null) return;
                android.graphics.Rect r = new android.graphics.Rect();
                decor.getWindowVisibleDisplayFrame(r);
                int hidden = decor.getHeight() - r.bottom;
                if (hidden < dp(120)) hidden = 0;
                if (hidden != imePad) {
                    imePad = hidden;
                    rootFrame.setPadding(0, 0, 0, hidden);
                }
            }
        });
        // Padding alone shrinks the page; a field near the bottom still has to
        // be scrolled into that shorter viewport. Focus tells us which one.
        decor.getViewTreeObserver().addOnGlobalFocusChangeListener(
                new android.view.ViewTreeObserver
                        .OnGlobalFocusChangeListener() {
            @Override public void onGlobalFocusChanged(View oldFocus,
                                                        final View newFocus) {
                if (!(newFocus instanceof android.widget.EditText)) return;
                newFocus.post(new Runnable() {
                    @Override public void run() { revealField(newFocus); }
                });
            }
        });
    }

    private void revealField(View field) {
        View v = field;
        int y = 0;
        while (v.getParent() instanceof View) {
            View parent = (View) v.getParent();
            y += v.getTop();
            if (parent instanceof android.widget.ScrollView) {
                android.widget.ScrollView sv =
                        (android.widget.ScrollView) parent;
                int bottom = y + field.getHeight();
                int need = bottom + dp(16)
                        - (sv.getScrollY() + sv.getHeight());
                if (need > 0) sv.smoothScrollBy(0, need);
                return;
            }
            v = parent;
        }
    }

    private void buildUi() {
        rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(theme.pageBg);
        // Grab focus so no EditText auto-opens the keyboard on launch.
        rootFrame.setFocusableInTouchMode(true);
        rootFrame.requestFocus();

        // The pages fill the whole screen and the bar floats on top of them:
        // content travels up underneath it and melts into its live blur
        // (FrostHeader), the way the reference top bar does.
        FrameLayout base = new FrameLayout(this);
        pager = new PagerHost(this);
        pager.setBackgroundColor(Color.TRANSPARENT);
        // No bottom padding: the feed scrolls underneath the floating dock.
        pager.setPadding(0, 0, 0, 0);
        base.addView(pager, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Blur layer first, bar second: the bar's own background is now
        // transparent, so the frost is what the title sits on.
        frost = new FrostHeader(this, theme, pager);
        // Exactly the top bar's height: blur lives inside the bar (including
        // the status bar area), never as a fog tail over the body's first row.
        base.addView(frost, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(64),
                Gravity.TOP));

        headerView = buildHeader();
        // Pin the shared bar to ONE fixed height on every tab and level-2
        // page. wrap_content let the frost layer and each page's top inset
        // drift by several dp depending on which two lines happened to be
        // installed (动态/说说 used a different sub than 消息/日记), which is
        // why those pages' header looked shorter. Content stays single-line
        // (singleLine + ellipsize), so this exact height always fits.
        int headerH = dp(70) + statusInset;
        base.addView(headerView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                headerH, Gravity.TOP));
        rootFrame.addView(base, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // The bar's real height (it carries the status-bar inset) drives both
        // the frost's opaque part and the pages' top inset, so the first row of
        // every list starts just below the bar and then scrolls under it.
        headerView.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t0, int r,
                                                 int b, int ol, int ot,
                                                 int or, int ob) {
                int h = v.getHeight();
                if (h <= 0) return;
                if (frost != null) {
                    frost.setBarHeight(h);
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams)
                            frost.getLayoutParams();
                    if (lp.height != h) {
                        lp.height = h;
                        frost.setLayoutParams(lp);
                    }
                }
                if (pages != null) {
                    for (int i = 0; i < pages.length; i++) {
                        if (pages[i] != null) pages[i].setTopInset(h);
                    }
                }
            }
        });

        // Compact and centred: three tabs sitting close together read as one
        // control, while a full-width bar spread them into three islands.
        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        dockLp.bottomMargin = dp(12);
        dockView = buildDock();
        rootFrame.addView(dockView, dockLp);
        // The bar samples the page underneath it, but it lives in a different
        // view, so nothing tells it when that page scrolls — the blur froze at
        // whatever was behind the bar when the screen was first drawn. Any
        // scroll in the tree now re-samples it (the glass throttles itself).
        rootFrame.getViewTreeObserver().addOnScrollChangedListener(
                new android.view.ViewTreeObserver.OnScrollChangedListener() {
                    @Override public void onScrollChanged() {
                        if (dockGlass != null) dockGlass.onContentMoved();
                        if (frost != null) frost.onContentMoved();
                    }
                });
        // Cold-start intro sits on top of the shell; it removes itself when the
        // clip ends. Added before setContentView so the first frame is already
        // black instead of a flash of the message list. The callback lifts the
        // shell while the black dissolves.
        // Park the shell BEFORE the intro can possibly finish (a decoder error
        // dismisses it immediately), otherwise the reveal would run first and
        // then be undone by the parking. A warm start has no intro, so it is
        // never parked and simply appears.
        if (Splash.pending()) parkShell();
        Splash.attach(this, rootFrame, theme, new Runnable() {
            @Override public void run() { playShellIntro(); }
        });
        setContentView(Glass.wrap(this, rootFrame, theme));
        // Both blur layers sample the finished screen — the wrap adds the
        // wallpaper layer under the pages, so sampling only the pager showed a
        // page background where the screen actually shows the wallpaper. The
        // bar and the dock sit out the capture so the blur never samples
        // itself.
        View screen = getWindow().getDecorView().findViewById(android.R.id.content);
        View shell = screen != null ? ((android.view.ViewGroup) screen).getChildAt(0) : null;
        if (shell == null) shell = rootFrame;
        if (frost != null) frost.setSource(shell);
        if (dockGlass != null) dockGlass.setSource(shell);
        updateBlurSkips();
        // The gesture handle floats over the page: lift the dock clear of it.
        // Measured once and frozen — see applyDockClearance().
        applyDockClearance();
        measureDockInset();
        // Keep the focus off the search field until it is tapped.
        rootFrame.post(new Runnable() {
            @Override public void run() {
                if (rootFrame != null) rootFrame.requestFocus();
            }
        });
    }

    /**
     * Rebuild the list of views that must sit out a blur capture. Anything
     * layered over the page — the intro, the drawer — belongs to the screen,
     * but not to the surface the floating bars are blurring.
     */
    private void updateBlurSkips() {
        View splash = Splash.layer();
        View drawerLayer = drawer != null ? drawer.layer() : null;
        if (frost != null) {
            java.util.ArrayList<View> list = new java.util.ArrayList<View>();
            list.add(frost);
            if (headerView != null) list.add(headerView);
            if (splash instanceof SkipDraw) list.add(splash);
            if (drawerLayer instanceof SkipDraw) list.add(drawerLayer);
            frost.setSkipViews(list.toArray(new View[list.size()]));
        }
        if (dockGlass != null) {
            java.util.ArrayList<View> list = new java.util.ArrayList<View>();
            if (dockView != null) list.add(dockView);
            if (splash instanceof SkipDraw) list.add(splash);
            if (drawerLayer instanceof SkipDraw) list.add(drawerLayer);
            dockGlass.setSkipViews(list.toArray(new View[list.size()]));
        }
    }

    private int headerInk() {
        return theme != null && theme.isDark ? 0xFFEDEAF9 : 0xFF2A2440;
    }

    private View buildHeader() {
        SkipLayout header = new SkipLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.TRANSPARENT);
        header.setPadding(dp(14), dp(13) + statusInset, dp(10), dp(13));
        // No elevation: the bar is a floating frost layer now, and a shadow
        // over a blurred backdrop only reads as a dirty band.
        header.setElevation(0f);

        int ink = theme.isDark ? 0xFFEDEAF9 : 0xFF2A2440;
        headerAvatarVer = Store.p(this).getLong("avatar_ver", 0L);
        View avatar = Avatar.makeUser(this, theme, 38);
        headerAvatar = avatar;
        LinearLayout.LayoutParams av =
                (LinearLayout.LayoutParams) avatar.getLayoutParams();
        av.rightMargin = dp(11);
        avatar.setLayoutParams(av);
        avatar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openProfile(); }
        });
        header.addView(avatar);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        headerTitle = Ui.text(this, TITLES[current], 18, ink, true);
        headerTitle.setSingleLine(true);
        headerTitle.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(headerTitle);
        headerSub = Ui.text(this, "", 11,
                theme.isDark ? 0xFFD6DFF0 : 0xFF33304F, false);
        headerSub.setPadding(0, dp(2), 0, 0);
        // One line, cut with an ellipsis: the presence chip to its right needs
        // the room, and a wrapped sub-title would push the bar taller.
        headerSub.setSingleLine(true);
        headerSub.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(headerSub);
        header.addView(titles, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // One bare illustration in the same square on every tab. No capsule,
        // no caption: the artwork carries its own outline, and the one fixed
        // box keeps the three pages pixel-aligned while swiping.
        headerAction = new LinearLayout(this);
        headerActionIcon = new ImageView(this);
        headerActionIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        headerActionIcon.setImageDrawable(Icons.of(this,
                ACTION_ICONS[current], ink));
        // The art is only 30dp; the touch target must still be a comfortable
        // 44dp, and the icon itself must be clickable so a tap that lands on
        // the pixels is never swallowed by the image view.
        headerAction.setMinimumWidth(dp(44));
        headerAction.setMinimumHeight(dp(44));
        headerAction.setGravity(Gravity.CENTER);
        headerAction.setClickable(true);
        headerActionIcon.setClickable(true);
        headerAction.addView(headerActionIcon, new LinearLayout.LayoutParams(
                dp(30), dp(30)));
        View.OnClickListener corner = new View.OnClickListener() {
            @Override public void onClick(View v) {
                // 今日心情二级页借日记页那枚刷新图标；空间动态的发布仍在页内。
                if (current == 2) {
                    if (pages != null && pages[2] instanceof MomentsPage
                            && ((MomentsPage) pages[2]).isMoodDetail()) {
                        pages[2].onAction();
                    } else {
                        openPublish();
                    }
                    return;
                }
                if (current == 0) { newMenu(); return; }
                if (pages != null) pages[current].onAction();
            }
        };
        headerAction.setOnClickListener(corner);
        headerActionIcon.setOnClickListener(corner);
        // 动态页顶栏并排两个胶囊：消息（她的回应）在左，发布在右。
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        headerReply = buildReplyButton();
        // The two buttons are mutually exclusive (动态 shows 消息, the other
        // tabs show the corner action), so neither carries a left margin:
        // both 44dp boxes share the same right edge in the shared header.
        LinearLayout.LayoutParams replyLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        headerReply.setLayoutParams(replyLp);
        actions.addView(headerReply);
        LinearLayout.LayoutParams actionLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        headerAction.setLayoutParams(actionLp);
        actions.addView(headerAction);
        headerAction.bringToFront();
        header.addView(actions);
        refreshReplyDot();
        return header;
    }

    /** The bare 消息 illustration with her unread count on its corner. */
    private FrameLayout buildReplyButton() {
        FrameLayout box = new FrameLayout(this);
        // Same 44dp touch box and centred 30dp glyph as headerAction, so the
        // corner icon sits at one pixel-identical spot on every tab.
        box.setMinimumWidth(dp(44));
        box.setMinimumHeight(dp(44));
        ImageView icon = new ImageView(this);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImageDrawable(Icons.of(this, Icons.MESSAGE, headerInk()));
        box.addView(icon, new FrameLayout.LayoutParams(
                dp(30), dp(30), Gravity.CENTER));

        // Same 30dp box as the other corners; the badge floats on the icon's
        // top right instead of riding inside a caption that no longer exists.
        replyDot = new TextView(this);
        replyDot.setTextSize(9.5f);
        replyDot.setTextColor(Color.WHITE);
        replyDot.setGravity(Gravity.CENTER);
        replyDot.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        replyDot.setIncludeFontPadding(false);
        replyDot.setBackground(Ui.round(theme != null ? theme.accent
                : Color.parseColor("#FF6B8A"), dp(8)));
        replyDot.setMinWidth(dp(15));
        replyDot.setPadding(dp(4), 0, dp(4), 0);
        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, dp(15));
        dotLp.gravity = Gravity.TOP | Gravity.RIGHT;
        replyDot.setLayoutParams(dotLp);
        replyDot.setVisibility(View.GONE);
        box.addView(replyDot);

        box.setClickable(true);
        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openRepliesInternal(); }
        });
        return box;
    }

    private DockBar buildDock() {
        dockTabW = dp(62);
        DockBar dock = new DockBar(this);
        // Same frosted plate as a conversation row: the dock belongs to the
        // same surface language as the list it sits under. The plate is now an
        // AGSL liquid-glass surface with a bubble; Glass.liquid is its fallback.
        dock.setElevation(dp(16));
        // HXAudio's dock is a fixed frosted pill: the bar itself never changes
        // shape while dragging. The selected state is a rounded highlight
        // INSIDE the bar (dockPill), scaled up on tap. No extra padding is
        // needed — nothing sticks out of the bar any more.
        dock.setPadding(dp(8), dp(6), dp(8), dp(5));

        // The highlight travels under the tabs instead of jumping between
        // them, so a page change reads as one continuous motion. Glass too,
        // just lit a little warmer than the plate it rides on.
        dockPill = new View(this);
        // HXAudio keeps the bar itself perfectly still while dragging; the
        // selected state is a rounded highlight INSIDE the bar which grows on
        // tap. The glass background (LiquidDockGlass) only draws the fixed
        // frosted pill and never morphs for the selection.
        dockPill.setBackground(dockPillBg());
        dockGlass = new LiquidDockGlass(this, theme, pager, dock, dockPill);
        dock.setBackground(dockGlass);
        // Fixed height on purpose: MATCH_PARENT inside a wrap_content parent is
        // measured against the whole available screen, which inflated the dock
        // into a full-height sheet. It is then matched to the tab height once
        // the row has been laid out.
        final FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                dockTabW - dp(4), dp(42));
        plp.leftMargin = dp(2);
        plp.gravity = Gravity.CENTER_VERTICAL;
        dock.addView(dockPill, plp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < TITLES.length; i++) {
            row.addView(makeTab(i), new LinearLayout.LayoutParams(
                    dockTabW, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        dock.addView(row, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        dockRow = row;
        // Taps go straight to the tab row, never through the glass lens: the
        // library's view claims every touch it is offered, so a lens left on
        // screen would silently swallow clicks on the whole bar.
        dock.setTapTarget(row);
        row.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t0, int r,
                                                 int b, int ol, int ot,
                                                 int or, int ob) {
                int h = v.getHeight();
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams)
                        dockPill.getLayoutParams();
                if (h > 0 && lp.height != h) {
                    lp.height = h;
                    dockPill.setLayoutParams(lp);
                }
                if (h > 0 && dockLens != null) {
                    // Exactly the bar's height: the lens may never be measured
                    // into the bar, or the bar itself grows. The overhang is a
                    // draw-time vertical scale (see LENS_BULGE), which stays
                    // centred on the lens and so stays equal above and below.
                    FrameLayout.LayoutParams llp = (FrameLayout.LayoutParams)
                            dockLens.getLayoutParams();
                    if (llp.height != h) {
                        llp.height = h;
                        dockLens.setLayoutParams(llp);
                        dockLens.setCornerRadius(h * 0.36f);
                    }
                }
            }
        });
        dock.setOnDrag(new DockBar.OnDrag() {
            @Override public void onDragStart() {
                dockDragging = true;
                // The bubble is the only thing that moves: the pages are left
                // alone until the finger lifts, the way the system launcher
                // treats its page indicator. `current` cannot be the datum
                // mid-drag, so the start offset is captured here.
                dockDragFromPx = current * (float) Math.max(dockTabW, 1);
                if (dockPill != null) dockPill.animate().cancel();
                if (dockGlass != null) dockGlass.invalidateSelf();
            }
            @Override public void onDrag(float dx) {
                // dragLens() already drives the pill from the same clamped
                // centre as the lens; never push it from dx independently.
                if (dockPill == null) return;
                dockPill.animate().cancel();
                if (dockGlass != null) dockGlass.invalidateSelf();
            }
            @Override public void onDragEnd(float dx) {
                dockDragging = false;
                float w = Math.max(1f, dockTabW);
                // The lens already committed the switch as it crossed icons;
                // the pill follows that decision, not a separate rounding.
                int tab = lensTabPreview >= 0 ? lensTabPreview
                        : (int) Math.round(pillX(dx) / w);
                tab = Math.max(0, Math.min(TITLES.length - 1, tab));
                // Dropping on the tab you came from is not a page change, so
                // nothing else will move the bubble: land it now.
                if (pager == null || tab == current) {
                    snapPill();
                } else {
                    pager.goTo(tab, true);
                }
            }
        });
        // The lens sits above the icons on purpose: it refracts the tab it
        // covers, which is the whole point of the effect. It appears on the
        // press itself, so a tap forms it too; the tab underneath still gets
        // its click because the lens was GONE when the DOWN was routed.
        dockLens = buildDockLens(dock);
        dock.setClipChildren(false);
        // The bubble overhangs the bar's padding box as well as its bounds.
        dock.setClipToPadding(false);
        // Same height as the bar; the visible overhang is the LENS_BULGE scale
        // in revealLens(), which is symmetric because it grows from the centre.
        FrameLayout.LayoutParams lensLp = new FrameLayout.LayoutParams(
                dockTabW, dp(48));
        lensLp.gravity = Gravity.CENTER_VERTICAL;
        dock.addView(dockLens, lensLp);
        dock.setOnPress(new DockBar.OnPress() {
            @Override public void onPressStart(float x) {
                if (dockLens == null) return;
                lensDownX = x;
                lensTabPreview = -1;
                revealLens(x);
            }
            @Override public void onPressMove(float x) {
                if (!lensShown) return;
                dragLens(x);
            }
            @Override public void onPressEnd(float x, boolean cancelled) {
                // Page switching on a drag is the dock's own job (onDragEnd);
                // a tap is the tab's click. All that is left here is dropping
                // the bubble on the nearest tab.
                if (lensShown) settleLens();
            }
        });
        return dock;
    }

    /** Build the refracting bubble that rides on the dock's own icons. */
    private com.example.liquidglass.LiquidGlassView buildDockLens(
            final DockBar dock) {
        com.example.liquidglass.LiquidGlassView lens =
                new com.example.liquidglass.LiquidGlassView(this);
        // The lens pipeline only runs from API 33; older devices keep the plain
        // frosted plate and lose the refraction, not the bar itself.
        lens.setCornerRadius(dp(20));
        lens.setMaterial(com.example.liquidglass.GlassMaterial.CLEAR);
        // A magnifier, not a rim: the bending band has to cover the whole
        // bubble, otherwise only a thin ring distorts and the icon in the
        // middle stays at 1:1 — which reads as "nothing happened".
        lens.setBevelWidth(dp(18));
        lens.setRefractionHeight(dp(8));
        lens.setRefractionFalloff(1.1f);
        lens.setDispersionStrength(0.18f);
        lens.setEdgeHighlightOpacity(55f);
        lens.setGlassTint(Ui.withAlpha(
                Glass.mix(theme.primary, 0xFFFFFFFF, 0.62f), 0x10));
        lens.setAdaptiveLensScale(false);
        // A magnifier has to stay sharp: the plate underneath is already
        // frosted, so blurring the sample again turns the icon into grey soup.
        lens.setEnableBackdropBlur(false);
        lens.setDownsampleScale(1);
        // Our press handling drives the scale; the library must not fight it.
        lens.setEnablePressEffect(false);
        lens.setEnableSensorHighlight(false);
        lens.setEnableDynamicBackground(true);
        lens.setCollectFrameStats(false);
        // Its direct parent (the bar) is exactly the backdrop we want: the
        // frosted plate plus the icons the bubble is covering.
        lens.setVisibility(View.GONE);
        return lens;
    }

    /** Half the lens width, in px — the layout pass is what really decides. */
    private float lensHalf() {
        int w = dockLens != null ? dockLens.getWidth() : 0;
        return (w > 0 ? w : dockTabW) * 0.5f;
    }

    /**
     * Where the lens sits before any translation. FrameLayout lays a child out
     * at the bar's left padding, while every centre below is in the bar's own
     * coordinates. Forgetting this shifted the whole lens one padding right:
     * a gap on the left tab, a clipped edge on the right one.
     */
    private float lensBaseX() {
        return dockLens != null ? dockLens.getLeft() : 0f;
    }

    /**
     * Centre of a tab, in the bar's own coordinates. The row sits inside the
     * bar's padding, so its left edge is the origin the tabs are laid out
     * from; using 0 there put the bubble a tab to the right of the finger.
     */
    private float tabCentre(int tab) {
        float origin = dockRow != null ? dockRow.getLeft() : dp(8);
        return origin + tab * (float) Math.max(dockTabW, 1) + dockTabW * 0.5f;
    }

    private int tabAt(float x) {
        float origin = dockRow != null ? dockRow.getLeft() : dp(8);
        // 分界落在图标边界而不是图标中心：round 会把 tab 中心（0.5）判成
        // 下一个 tab，点消息就冒出日记的透镜；floor 才是正确的格子归属。
        int t = (int) Math.floor((x - origin) / (float) Math.max(dockTabW, 1));
        return Math.max(0, Math.min(TITLES.length - 1, t));
    }

    /** Swell the bubble out of the spot the finger landed on. */
    private void revealLens(float x) {
        if (dockLens == null || dockView == null || dockTabW <= 0) return;
        lensShown = true;
        if (lensHandoverAnim != null) {
            lensHandoverAnim.cancel();
            lensHandoverAnim = null;
        }
        lensHandover = false;
        dockLens.animate().cancel();
        // Under the finger, not under the tab's centre: snapping to the centre
        // here made a plain tap shove the bubble sideways before it was even
        // lifted. It settles onto the nearest tab on release, which is where
        // that snap belongs.
        float half = lensHalf();
        int barW = dockView.getWidth();
        float centre = barW > half ? Math.max(half, Math.min(barW - half, x)) : x;
        dockLens.setTranslationX(centre - half - lensBaseX());
        dockLens.setTranslationY(0f);
        dockLens.setScaleX(0.6f);
        dockLens.setScaleY(0.6f);
        dockLens.setAlpha(1f);
        dockLens.setVisibility(View.VISIBLE);
        // The lens is genuinely taller than the bar (see the layout listener),
        // so the overhang is the same above and below without any scaling.
        dockLens.animate().scaleX(1f).scaleY(LENS_BULGE)
                .setDuration(280)
                .setInterpolator(new OvershootInterpolator(1.7f))
                .start();
        // Keep the pill visible under the lens: fading it all the way out on
        // a quick tap made the selection appear a beat late on release.
        if (dockPill != null) {
            dockPill.animate().cancel();
            dockPill.animate().alpha(0.55f).setDuration(80).start();
        }
    }

    /** Follow the finger, stretching slightly along the travel. */
    private void dragLens(float x) {
        if (dockLens == null || dockRow == null) return;
        float half = lensHalf();
        int barW = dockView != null ? dockView.getWidth() : 0;
        float travel = Math.abs(x - lensDownX) / Math.max(1f, dockTabW * 1.5f);
        float stretch = 1f + Math.min(0.18f, travel * 0.18f);
        // A small, equal gap at both ends. The glass can only sample the bar's
        // own pixels: flush against the half-round end there is no backdrop
        // left, and the rim turns into a flat band. Six dp keeps it clear on
        // both sides, so the two ends look the same.
        float grow = half * stretch + dp(6);
        float left = grow;
        float right = barW > 0 ? barW - grow : x;
        if (right < left) right = left;
        float centre = Math.max(left, Math.min(right, x));
        dockLens.animate().cancel();
        dockLens.setTranslationX(centre - half - lensBaseX());
        // Pages do not slide with the finger: crossing an icon commits the
        // switch, so dragging from the last tab to the first passes through
        // the middle one the way a selection does.
        //
        // Which tab that is comes from the FINGER, not from the clamped centre:
        // reading the tab off the clamped position left the first tab
        // permanently one step out of reach.
        float sel = Math.max(tabCentre(0) - dp(2),
                Math.min(tabCentre(TITLES.length - 1) + dp(2), x));
        int over = tabAt(sel);
        if (over != lensTabPreview) {
            lensTabPreview = over;
            if (pager != null && over != current) pager.goTo(over, true);
        }
        dockLens.setScaleX(stretch);
        dockLens.setScaleY(LENS_BULGE / Math.max(0.9f, stretch));
        // One clamped centre for both surfaces: pressing off a tab's centre or
        // dragging into either end used to leave the pill trailing the lens.
        if (dockPill != null && dockPill.getWidth() > 0) {
            float pillBase = dockPill.getLeft() + dockPill.getWidth() * 0.5f;
            float maxPill = (TITLES.length - 1) * (float) Math.max(dockTabW, 1);
            float pillTarget = Math.max(0f, Math.min(maxPill,
                    centre - pillBase));
            dockPill.animate().cancel();
            dockPill.setTranslationX(pillTarget);
            if (dockGlass != null) dockGlass.invalidateSelf();
        }
    }

    /**
     * Release: the bubble slides onto the nearest tab and fades away there, so
     * the bar goes back to exactly the way it looked before the finger touched
     * it. It deliberately does not shrink: a glass view drawn at a fraction of
     * its size shows a small square patch of its backdrop sample instead of a
     * smaller bubble.
     */
    private void settleLens() {
        if (dockLens == null || dockView == null) return;
        lensShown = false;
        float centre = dockLens.getTranslationX() + lensBaseX() + lensHalf();
        // Nearest to where the finger lifted; the drag already committed that
        // tab, so the bubble lands where the page went.
        final boolean tapOnly = lensTabPreview < 0;
        final int tab = tapOnly ? tabAt(centre) : lensTabPreview;
        dockLens.animate().cancel();
        int lensW = Math.max(1, dockLens.getWidth());
        float pillW = Math.max(1, dockTabW - dp(4));
        final float endScale = Math.min(1f, pillW / (float) lensW);
        final float lensFromX = dockLens.getTranslationX();
        final float lensToX = tabCentre(tab) - lensHalf() - lensBaseX();
        final float lensFromSx = dockLens.getScaleX();
        final float lensFromSy = dockLens.getScaleY();
        final float pillFromX = dockPill != null ? dockPill.getTranslationX() : 0f;
        final float pillFromAlpha = dockPill != null ? dockPill.getAlpha() : 1f;
        final float pillToX = (float) tab * dockTabW;

        // One animator drives BOTH surfaces: the refracting lens narrows into
        // the capsule while the capsule rises underneath on the exact same
        // curve. Separate View.animate() calls used to cancel each other as
        // soon as the tab click or drag-end moved the pill, leaving a
        // half-lit capsule or an empty frame between the two.
        if (lensHandoverAnim != null) lensHandoverAnim.cancel();
        lensHandover = true;
        lensHandoverAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        lensHandoverAnim.setDuration(tapOnly ? 120 : 200);
        lensHandoverAnim.setInterpolator(new DecelerateInterpolator(1.2f));
        lensHandoverAnim.addUpdateListener(
                new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                float f = a.getAnimatedFraction();
                if (dockLens != null) {
                    dockLens.setTranslationX(lensFromX + (lensToX - lensFromX) * f);
                    dockLens.setScaleX(lensFromSx + (endScale - lensFromSx) * f);
                    dockLens.setScaleY(lensFromSy + (1f - lensFromSy) * f);
                }
                if (dockPill != null) {
                    dockPill.setTranslationX(pillFromX + (pillToX - pillFromX) * f);
                    dockPill.setAlpha(pillFromAlpha
                            + (1f - pillFromAlpha) * Math.min(1f, f * 1.6f));
                }
                if (dockGlass != null) dockGlass.invalidateSelf();
            }
        });
        lensHandoverAnim.addListener(new android.animation.Animator.AnimatorListener() {
            @Override public void onAnimationStart(android.animation.Animator a) { }
            @Override public void onAnimationCancel(android.animation.Animator a) {
                lensHandover = false;
                restoreLens();
            }
            @Override public void onAnimationEnd(android.animation.Animator a) {
                lensHandover = false;
                restoreLens();
                // A tap landing on a different tab than the press position, or
                // a page change arriving mid-handover, gets one final settle.
                if (dockPill != null && dockTabW > 0
                        && Math.abs(dockPill.getTranslationX()
                                - (float) current * dockTabW) > 1f) {
                    snapPill();
                }
            }
            @Override public void onAnimationRepeat(android.animation.Animator a) { }
        });
        lensHandoverAnim.start();
        // Watchdog: a remeasure or cancelled traversal must never leave the
        // glass bubble stuck on screen.
        dockLens.postDelayed(new Runnable() {
            @Override public void run() {
                if (dockLens != null && !lensShown) {
                    restoreLens();
                    if (dockPill != null) dockPill.setAlpha(1f);
                }
            }
        }, 500);
    }

    private void restoreLens() {
        if (dockLens == null) return;
        dockLens.setVisibility(View.GONE);
        dockLens.setAlpha(1f);
        dockLens.setScaleX(1f);
        dockLens.setScaleY(1f);
        dockLens.setTranslationY(0f);
    }

    /**
     * Where the bubble sits under the finger, in pixels.
     *
     * <p>Drag right and the bubble goes right: {@code + dx}, not {@code - dx}.
     * Both operands are pixels, so nothing is mixed up — the earlier version
     * subtracted a tab <em>fraction</em> from a pixel offset, which made the
     * bubble run away from the finger. Clamped to the two end tabs, because
     * the bar ends there.
     */
    private float pillX(float dx) {
        float w = Math.max(1f, dockTabW);
        float max = (TITLES.length - 1) * w;
        float x = dockDragFromPx + dx;
        return Math.max(0f, Math.min(max, x));
    }

    /** Settle the bubble on the current tab (a cancelled drag springs back). */
    private void snapPill() {
        if (lensHandover) return;
        if (dockPill == null || dockTabW <= 0) return;
        float target = (float) current * dockTabW;
        if (dockPill.getTranslationX() == target) return;
        dockPill.animate().translationX(target)
                .setDuration(230)
                .setInterpolator(new DecelerateInterpolator())
                .setUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(
                            android.animation.ValueAnimator animation) {
                        if (dockGlass != null) dockGlass.invalidateSelf();
                    }
                }).start();
    }

    private Drawable dockPillBg() {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                theme.isDark
                        ? new int[] { 0x8A222C3C, 0x78161F2C }
                        : new int[] {
                            Ui.withAlpha(theme.primary, 0x24),
                            Ui.withAlpha(theme.accent, 0x12)
                        });
        // Matches the lens corner (h * 0.36 ≈ 17dp) so the pill and the
        // refracting bubble share one outline.
        d.setCornerRadius(dp(17));
        d.setStroke(1, Ui.withAlpha(theme.primary,
                theme.isDark ? 0x80 : 0x33));
        return d;
    }

    /** Everything the intro will reveal: parked off its final position. */
    private void parkShell() {
        if (headerView != null) {
            headerView.setAlpha(0f);
            headerView.setTranslationY(-dp(26));
        }
        if (pager != null) {
            pager.setAlpha(0f);
            pager.setScaleX(0.986f);
            pager.setScaleY(0.986f);
        }
        if (dockView != null) {
            dockView.setAlpha(0f);
            dockView.setTranslationY(dp(30));
        }
    }

    /**
     * The reveal itself: top bar drops in, the page settles out of a barely
     * smaller scale, the dock springs up last. Three short staggered moves
     * replace the old hard cut from the clip to a finished screen.
     */
    private void playShellIntro() {
        if (isFinishing() || isDestroyed()) return;
        // The intro is sliding away now: drop it from the blur samples and
        // take a clean one of the page it was covering.
        updateBlurSkips();
        if (frost != null) frost.refresh();
        if (dockGlass != null) dockGlass.refresh();
        if (headerView != null) {
            headerView.animate().alpha(1f).translationY(0f)
                    .setDuration(460)
                    .setInterpolator(new DecelerateInterpolator(1.4f)).start();
        }
        if (pager != null) {
            pager.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(540).setStartDelay(30)
                    .setInterpolator(new DecelerateInterpolator(1.2f)).start();
        }
        if (dockView != null && dockView.getVisibility() == View.VISIBLE) {
            dockView.animate().alpha(1f).translationY(0f)
                    .setDuration(540).setStartDelay(120)
                    .setInterpolator(new OvershootInterpolator(0.9f)).start();
        }
    }

    private View makeTab(final int idx) {
        LinearLayout tab = new LinearLayout(this);
        tab.setOrientation(LinearLayout.VERTICAL);
        tab.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
        tab.setPadding(0, dp(2), 0, dp(1));

        DockIcon icon = new DockIcon(this, idx);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(24), dp(24)));
        // Lucide vector glyphs; no illustrated bow/star PNGs on the dock.
        icon.setDarkTheme(Theme.dark(this));
        icons[idx] = icon;
        tab.addView(icon);

        TextView label = Ui.text(this, TITLES[idx], 10,
                theme.subText, false);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, dp(2), 0, 0);
        navLabels[idx] = label;
        tab.addView(label);

        View dot = new View(this);
        LinearLayout.LayoutParams dotLp =
                new LinearLayout.LayoutParams(dp(3), dp(3));
        dotLp.topMargin = dp(2);
        dot.setLayoutParams(dotLp);
        dot.setBackground(Ui.oval(Color.TRANSPARENT));
        dots[idx] = dot;
        tab.addView(dot);

        tab.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onDockTap(idx); }
        });
        Ui.press(tab);
        return tab;
    }

    /** A dock tap returns the current page to its top level. */
    private void onDockTap(int idx) {
        // A dock tap always lands on a first-level page: close whatever second
        // level is open and give horizontal paging back.
        if (pager != null) pager.setPagingEnabled(true);
        if (current == 2 && idx != 2 && pages != null
                && pages[2] instanceof MomentsPage) {
            ((MomentsPage) pages[2]).showHome();
        }
        if (current == 1 && idx != 1 && pages != null
                && pages[1] instanceof DiaryPage) {
            ((DiaryPage) pages[1]).stepBack();
        }
        // Leaving 动态 while its feed is open must bring the dock back.
        if (current == 2 && idx != 2 && pages != null
                && pages[2] instanceof MomentsPage) {
            ((MomentsPage) pages[2]).showHome();
        }
        if (drawer != null && drawer.isShowing()) drawer.hide();
        if (settingOpenAndInSub()) settingsPage.resetLevel();
        // HXAudio's highlight grows from small to full on tap — a quick
        // scale pop on the pill, independent of the (static) glass bar.
        if (dockPill != null) {
            dockPill.animate().cancel();
            dockPill.setPivotX(dockPill.getWidth() * 0.5f);
            dockPill.setPivotY(dockPill.getHeight() * 0.5f);
            dockPill.setScaleX(0.62f);
            dockPill.setScaleY(0.62f);
            dockPill.animate().scaleX(1f).scaleY(1f)
                    .setDuration(260)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.1f))
                    .start();
        }
        pager.goTo(idx, true);
    }

    private boolean settingOpenAndInSub() {
        return settingsPage != null && settingsPage.inSub();
    }

    private void updateDock() {
        int unread = Store.totalUnread(this) + Store.totalGroupUnread(this);
        for (int i = 0; i < TITLES.length; i++) {
            boolean on = i == current;
            int activeInk = theme.primary;
            int idleInk = theme.isDark
                    ? Ui.withAlpha(theme.text, 0xDC) : theme.subText;
            icons[i].setState(on, activeInk, idleInk);
            navLabels[i].setTextColor(on ? activeInk : idleInk);
            navLabels[i].setTypeface(on
                    ? android.graphics.Typeface.DEFAULT_BOLD
                    : android.graphics.Typeface.DEFAULT);
            // The message tab keeps a red dot while something is unread.
            boolean red = i == 0 && unread > 0;
            dots[i].setBackground(Ui.oval(red
                    ? 0xFFE2534D
                    : (on ? theme.primary : Color.TRANSPARENT)));
        }
        if (dockPill != null && dockTabW > 0 && !dockDragging && !lensHandover) {
            float target = (float) current * dockTabW;
            if (dockPill.getWidth() == 0) {
                // Not laid out yet: the restored tab must not slide in.
                dockPill.setTranslationX(target);
            } else if (dockPill.getTranslationX() != target) {
                dockPill.animate().translationX(target)
                        .setDuration(260)
                        .setInterpolator(new DecelerateInterpolator())
                        .setUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                            @Override public void onAnimationUpdate(
                                    android.animation.ValueAnimator animation) {
                                if (dockGlass != null) dockGlass.invalidateSelf();
                            }
                        }).start();
            }
        }
        if (dockGlass != null) dockGlass.refresh();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms,
                                           int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        // The album asked for photo access and opens itself from here.
        GalleryDialog.onPermissionResult(this, req, results);
    }

    // ---------------------------------------------------------- file picking
    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        // Compose returns no Uri, so it is handled before the picker guard.
        if (req == REQ_PUBLISH) {
            if (res == RESULT_OK && pages != null && pages.length > 2) {
                pager.goTo(2, false);
                pages[2].onAction();
            }
            return;
        }
        // User picked a backup JSON from Download / Files.
        if (req == REQ_RESTORE_BACKUP) {
            if (res == RESULT_OK && data != null && data.getData() != null) {
                final android.net.Uri uri = data.getData();
                new Thread(new Runnable() {
                    @Override public void run() {
                        String text = null;
                        try {
                            java.io.InputStream is = getContentResolver().openInputStream(uri);
                            if (is != null) {
                                java.io.ByteArrayOutputStream bos =
                                        new java.io.ByteArrayOutputStream();
                                byte[] buf = new byte[8192];
                                int n;
                                while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
                                is.close();
                                text = new String(bos.toByteArray(), "UTF-8");
                            }
                        } catch (Exception ignored) {}
                        final String msg = text == null
                                ? "导入失败：备份包读不出来"
                                : LocalBackup.restoreJson(MainActivity.this, text);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (pages != null && pages.length > 2
                                        && pages[2] instanceof MomentsPage)
                                    ((MomentsPage) pages[2]).showRestoreResult(msg);
                            }
                        });
                    }
                }).start();
            }
            return;
        }
        // User picked an mp3/wav reference sample for MiMo voiceclone.
        if (req == REQ_VOICE_CLONE) {
            final String who = VoiceClone.consumePendingWho();
            if (res == RESULT_OK && data != null && data.getData() != null) {
                final android.net.Uri uri = data.getData();
                new Thread(new Runnable() {
                    @Override public void run() {
                        String msg;
                        try {
                            msg = "已保存克隆样本：" + VoiceClone.saveFromUri(
                                    MainActivity.this, uri, who);
                        } catch (Exception e) {
                            msg = "保存克隆样本失败：" + e.getMessage();
                        }
                        final String out = msg;
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                toast(out);
                                if (pages != null && pages.length > 2
                                        && pages[2] instanceof MomentsPage)
                                    ((MomentsPage) pages[2]).onVoiceSampleUpdated();
                            }
                        });
                    }
                }).start();
            }
            return;
        }
        // User picked sticker images and/or a ZIP archive to import locally.
        if (req == REQ_STICKER_IMPORT) {
            final java.util.List<android.net.Uri> uris = StickerStore.urisFrom(data);
            if (res == RESULT_OK && !uris.isEmpty()) {
                new Thread(new Runnable() {
                    @Override public void run() {
                        final String msg = StickerStore.importUris(MainActivity.this, uris);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                toast(msg);
                                if (pages != null && pages.length > 2
                                        && pages[2] instanceof MomentsPage)
                                    ((MomentsPage) pages[2]).onStickersUpdated();
                            }
                        });
                    }
                }).start();
            }
            return;
        }
        // The crop screen hands back bytes rather than a picked Uri.
        if (req == REQ_CROP) {
            if (res == RESULT_OK && ImageCropActivity.lastBytes != null) {
                applyCrop(ImageCropActivity.lastBytes);
            }
            ImageCropActivity.lastBytes = null;
            return;
        }
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        applyPickedPhoto(req, data.getData());
    }

    /** Send a picked photo to whatever asked for it. */
    private void applyPickedPhoto(int req, Uri uri) {
        if (req == REQ_AVATAR) {
            startCrop(uri, "circle", 1f, 512, CROP_BOT_AVATAR);
        } else if (req == REQ_USER_AVATAR) {
            startCrop(uri, "circle", 1f, 512, CROP_USER_AVATAR);
        } else if (req == REQ_CONV_BOT_AVATAR) {
            startCrop(uri, "circle", 1f, 512, CROP_CONV_BOT_AVATAR);
        } else if (req == REQ_DRAWER_COVER) {
            // Crop to the band's exact shape (82% of the screen wide, 160dp
            // plus the status bar tall) so nothing is sliced on the way in.
            startCrop(uri, "rect", Ui.drawerCoverAspect(this), 1440,
                    CROP_DRAWER_COVER);
        } else if (req == REQ_STAGE_BG) {
            // Same idea for her stage: the crop box is the stage's ratio, so
            // the photo lands whole instead of being cropped a second time.
            startCrop(uri, "rect", Ui.stageAspect(this), 1440, CROP_STAGE_BG);
        } else if (req == REQ_DIARY_BG) {
            // A wide card: crop to the same ratio the diary plates use, so
            // the chosen photo is not sliced a second time when drawn.
            startCrop(uri, "rect", DiarySkin.aspect(), 1440, CROP_DIARY_BG);
        } else if (req == REQ_ASSET) {
            toast("形象文件暂不支持");
        } else if (req == REQ_BACKGROUND) {
            try {
                byte[] jpeg = compressWallpaper(uri);
                if (jpeg == null) { toast("这张图片读不出来"); return; }
                Glass.save(this, jpeg);
                Store.setWallpaperOn(this, true);
                if (pickedTint != null && pickedTint[0] != 0) {
                    Store.setTint(this, pickedTint[0], pickedTint[1],
                            pickedTint[2]);
                } else {
                    Store.clearTint(this);
                }
                toast("背景换好啦，全局都生效");
                syncSettingsState();
                recreate();
            } catch (Exception e) {
                toast("背景保存失败，换一张试试");
            }
        }
    }

    // ------------------------------------------------------------- cropping
    /** Hand a picked photo to the crop screen with a known destination. */
    private void startCrop(Uri uri, String shape, float aspect, int out,
                           int purpose) {
        pendingCrop = purpose;
        try {
            Intent i = new Intent(this, ImageCropActivity.class);
            i.putExtra(ImageCropActivity.EXTRA_URI, uri);
            i.putExtra(ImageCropActivity.EXTRA_SHAPE, shape);
            i.putExtra(ImageCropActivity.EXTRA_ASPECT, aspect);
            i.putExtra(ImageCropActivity.EXTRA_OUT, out);
            startActivityForResult(i, REQ_CROP);
        } catch (Exception e) {
            pendingCrop = 0;
            toast("打不开裁切界面");
        }
    }

    private void bumpAvatarVersion() {
        android.content.SharedPreferences p = Store.p(this);
        long v = Math.max(System.currentTimeMillis(),
                p.getLong("avatar_ver", 0L) + 1);
        p.edit().putLong("avatar_ver", v).apply();
        syncHeaderAvatar();
    }

    /** Replace the top-bar user face when any avatar was changed. */
    private void syncHeaderAvatar() {
        long v = Store.p(this).getLong("avatar_ver", 0L);
        if (headerAvatar != null && v == headerAvatarVer) return;
        headerAvatarVer = v;
        if (headerAvatar == null
                || !(headerAvatar.getParent() instanceof android.view.ViewGroup))
            return;
        android.view.ViewGroup parent =
                (android.view.ViewGroup) headerAvatar.getParent();
        int idx = parent.indexOfChild(headerAvatar);
        View fresh = Avatar.makeUser(this, theme, 38);
        LinearLayout.LayoutParams av =
                (LinearLayout.LayoutParams) fresh.getLayoutParams();
        av.rightMargin = dp(11);
        fresh.setLayoutParams(av);
        fresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openProfile(); }
        });
        parent.removeViewAt(idx);
        parent.addView(fresh, idx);
        headerAvatar = fresh;
    }

    /** Store the cropped bytes in whichever slot asked for them. */
    private void applyCrop(byte[] jpeg) {
        try {
            if (pendingCrop == CROP_BOT_AVATAR) {
                Store.setAvatarPath(this, Avatar.saveLocal(this, jpeg));
                Avatar.invalidate();
                bumpAvatarVersion();
                toast("头像换好啦");
            } else if (pendingCrop == CROP_USER_AVATAR) {
                Store.setUserAvatarPath(this, Avatar.saveLocalUser(this, jpeg));
                Avatar.invalidate();
                bumpAvatarVersion();
                toast("你的头像换好啦");
            } else if (pendingCrop == CROP_CONV_BOT_AVATAR) {
                if (pendingBotAvatarConv.length() > 0) {
                    String avatarPath = Avatar.saveLocalFor(this,
                            pendingBotAvatarConv, jpeg);
                    Store.setBotAvatarPath(this, pendingBotAvatarConv,
                            avatarPath);
                    try {
                        JSONObject card = PersonaCard.byConv(this,
                                pendingBotAvatarConv);
                        if (card != null) {
                            card.put("avatar", avatarPath);
                            PersonaCard.save(this, card);
                        }
                    } catch (Exception ignored) {}
                    Avatar.invalidate();
                    bumpAvatarVersion();
                    toast("她的头像换好啦");
                }
                pendingBotAvatarConv = "";
            } else if (pendingCrop == CROP_DRAWER_COVER) {
                Store.setDrawerCoverPath(this, Avatar.saveDrawerCover(this, jpeg));
                toast("抽屉封面换好啦");
            } else if (pendingCrop == CROP_STAGE_BG) {
                Store.setStageBgPath(this, Avatar.saveStageBg(this, jpeg));
                toast("舞台背景换好啦");
            } else if (pendingCrop == CROP_DIARY_BG) {
                if (DiarySkin.savePhoto(this, jpeg)) {
                    toast("日记卡片背景换好啦");
                } else {
                    toast("背景保存失败，换一张试试");
                }
            }
            pendingCrop = 0;
            syncSettingsState();
            recreate();
        } catch (Exception e) {
            pendingCrop = 0;
            toast("图片保存失败，换一张试试");
        }
    }

    private byte[] compressAvatar(Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) return null;
        BitmapFactory.decodeStream(in, null, bounds);
        in.close();

        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / sample > 640) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        InputStream in2 = getContentResolver().openInputStream(uri);
        if (in2 == null) return null;
        Bitmap src = BitmapFactory.decodeStream(in2, null, opts);
        in2.close();
        if (src == null) return null;

        int size = 256;
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        float scale = Math.max((float) size / src.getWidth(),
                               (float) size / src.getHeight());
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        m.postTranslate((size - src.getWidth() * scale) / 2f,
                        (size - src.getHeight() * scale) / 2f);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        c.drawBitmap(src, m, paint);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        out.compress(Bitmap.CompressFormat.JPEG, 88, bos);
        byte[] result = bos.toByteArray();
        src.recycle();
        out.recycle();
        return result;
    }

    /** Wallpaper is stored at a sane size; its average colour becomes the theme. */
    private byte[] compressWallpaper(Uri uri) throws Exception {
        pickedTint = null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) return null;
        BitmapFactory.decodeStream(in, null, bounds);
        in.close();

        int w = Math.max(1, bounds.outWidth);
        int h = Math.max(1, bounds.outHeight);
        int sample = 1;
        while (w / sample > 1600 || h / sample > 1600) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        InputStream in2 = getContentResolver().openInputStream(uri);
        if (in2 == null) return null;
        Bitmap bmp = BitmapFactory.decodeStream(in2, null, opts);
        in2.close();
        if (bmp == null) return null;

        Bitmap small = Bitmap.createScaledBitmap(bmp, 48, 48, true);
        pickedTint = Glass.tintFrom(small);
        if (small != bmp) small.recycle();

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, 86, bos);
        byte[] out = bos.toByteArray();
        bmp.recycle();
        return out;
    }

    private byte[] readBytes(Uri uri, int max) throws Exception {
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) return null;
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (bos.size() + n > max) { in.close(); return null; }
            bos.write(buf, 0, n);
        }
        in.close();
        return bos.toByteArray();
    }

    private String guessName(Uri uri) {
        String name = uri.getLastPathSegment();
        if (name == null || name.length() == 0) return "model.zip";
        name = name.replaceAll("[^A-Za-z0-9._\\-]", "_");
        return name.length() > 80 ? name.substring(name.length() - 80) : name;
    }

    private int dp(int v) { return Ui.dp(this, v); }
}
