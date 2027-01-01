package com.weavestars.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.StrictMode;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextUtils;
import android.text.Spanned;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

/** WeChat-style conversation: + panel, thinking timer, no internal noise. */
public class ChatActivity extends Activity implements ChatBus.Listener {

    private static final int REQ_PICK = 1001;
    private static final int REQ_AVATAR = 1002;
    private static final int REQ_BOT_CROP = 1003;
    private static final int REQ_PERM_STORAGE = 1004;
    private static final int REQ_MY_CROP = 1005;
    private static final int REQ_RECORD_AUDIO = 1006;
    /** Upper bound for a multi-photo pick in the conversation composer. */
    private static final int MAX_PICK_IMAGES = 9;

    // ------------------------------------------------------- voice + files
    private MediaRecorder recorder;
    private MediaPlayer player;
    private String recordingName;
    private long recordingSince;
    private boolean recording = false;
    private boolean voiceWillCancel = false;
    private float voiceDownY = 0f;
    private long voiceDownAt = 0L;
    /** A short tap leaves the recorder running; the next tap ends and sends. */
    private boolean tapRecording = false;
    /** The tap that ends a tap-recording must not start a new one on UP. */
    private boolean swallowNextUp = false;
    private static boolean recordPermAsked = false;
    private View voiceHud;
    private TextView voiceHudText;
    private final Handler voiceHandler = new Handler(Looper.getMainLooper());
    private final Runnable voiceTick = new Runnable() {
        @Override public void run() {
            if (!recording) return;
            long el = System.currentTimeMillis() - recordingSince;
            if (el >= 60000L) { finishRecording(true); return; }
            long s = el / 1000;
            if (voiceWillCancel) {
                voiceHudText.setText("松开取消");
            } else if (tapRecording) {
                voiceHudText.setText("正在录音  " + s + "″ · 再点一下转文字");
            } else {
                voiceHudText.setText("松开转文字 · 上滑取消   " + s + "″");
            }
            voiceHandler.postDelayed(this, 250);
        }
    };
    private ImageView playingIcon;
    private LinearLayout playingWave;
    private TextView playingClock;
    /** Colour of the bubble being played, so pause/wave match its own theme
     *  instead of being forced to the outfit's white "mine" text colour. */
    private int playingFg = 0;
    /** Artwork to restore when this bubble finishes: play or waveform+play. */

    /** Light artwork on a dark bubble, deep artwork on a pale bubble. */
    /** BreezeBlue replies play separately from the local voice-note player. */
    private MediaPlayer ttsPlayer;
    private String ttsPlayingKey = "";

    /** True only while a whole conversation is being repainted. History rows
     *  must not each start an entrance animation: a hundred simultaneous
     *  animations was the stutter seen when returning to a long chat. */
    private boolean bulkLoading = false;
    /** True between the first screen and the deferred older rows. While this
     *  is set, nothing else may move the scroll position: the anchor pass
     *  owns it. */
    private boolean historyPending = false;
    /** Invalidates the deferred older-rows pass when the list is rebuilt. */
    private int historyGeneration = 0;
    /**
     * Set only by a real finger drag on the list. Until the reader has moved
     * the list themselves, every launch / resume / focus / history-insert
     * pass must put the newest message back in view. This is what stops an
     * old saved scrollY (or a focusable bubble) from parking a freshly opened
     * conversation somewhere in its history.
     */
    private boolean userScrolled = false;
    /**
     * While this is true the conversation is still "opening": every single
     * frame must end on the newest row, no matter what moved the list in
     * between (deferred older rows, a late image measurement, the system
     * giving focus to a bubble, a keyboard relayout). A pre-draw guard is
     * the only place that sees all of those at once. It steps aside the
     * moment the reader drags the list themselves.
     */
    private boolean pinNewest = false;
    private long pinUntil = 0L;
    private ViewTreeObserver.OnPreDrawListener bottomGuard;
    private boolean bottomGuardAttached = false;
    private boolean heightGuardAttached = false;

    private Theme t;
    private String convId;
    private String convTitle;

    /** Header avatar and message avatars are deliberately the same size. */
    private static final int AVATAR_DP = 34;

    private LinearLayout msgList;
    private LinearLayout rootView;
    private ScrollView scroll;
    private View emptyView;
    private EditText input;
    private TextView sendBtn;
    private LinearLayout emojiPanel;
    private boolean emojiOpen = false;
    private TextView selectedBubble;
    private View moreMenuBtn;
    private TextView headerSub;
    private TextView headerTitle;
    /** 她此刻的心情（委屈/开心…），点一下看今天整条心情曲线。 */
    private TextView headerMood;
    private String moodLabel = "";
    private String moodWhy = "";
    private String moodLight = "ok";
    private String moodLabelShown = "";
    /** Tracked so a pending /mood/diary callback can never outlive the screen. */
    private Dialog moodSheet;
    private LinearLayout previewBar;
    private LinearLayout previewStrip;
    private TextView previewHint;
    private int screenWidth;
    private int statusInset;
    /** True for the independent Telegram 角色 conversation. */
    private boolean tgConv = false;
    private boolean geminiConv = false;
    private boolean xiaoqianConv = false;

    private final java.util.ArrayList<String> pendingImages =
            new java.util.ArrayList<String>();
    /** Caption attached to video keyframes (image name -> explanation). */
    private final java.util.HashMap<String, String> imageCaptions =
            new java.util.HashMap<String, String>();
    private boolean sending = false;
    /** A poke is one AI round; ignore a second double-tap until it lands. */
    private boolean poking = false;
    private String lastText = "";

    /**
     * Turns the user tapped "send" on while she was still answering. Kept as
     * raw text/photo/quote and only painted + filed when its turn comes, so
     * there is always exactly one "typing" bubble and one reply pairing at a
     * time — the reason this app is serial in the first place.
     */
    private static class QueuedTurn {
        final String text, image, quote;
        /** Already drawn + filed locally by the composer; don't paint twice. */
        final boolean painted;
        QueuedTurn(String text, String image, String quote) {
            this(text, image, quote, false);
        }
        QueuedTurn(String text, String image, String quote, boolean painted) {
            this.text = text; this.image = image; this.quote = quote;
            this.painted = painted;
        }
    }
    private final java.util.ArrayDeque<QueuedTurn> sendQueue =
            new java.util.ArrayDeque<QueuedTurn>();

    /**
     * Lines the user tapped send on, painted locally but not yet sent. After a
     * short idle they go out as ONE request, so she answers the thought rather
     * than firing back on every fragment. The send button stays live while
     * composing — that's the whole point: you can type two or three lines.
     */
    private final java.util.ArrayList<String> composeBuf =
            new java.util.ArrayList<String>();
    private String composeQuote = null;
    private static final long COMPOSE_IDLE_MS = 4000L;
    /** How many times we held the flush because she was still typing. */
    private int composeDeferCount = 0;
    private static final int COMPOSE_MAX_DEFER = 8;
    private final Handler composeHandler = new Handler(Looper.getMainLooper());
    private final Runnable composeFlush = new Runnable() {
        @Override public void run() { flushCompose(); }
    };

    private LinearLayout botRow;
    private LinearLayout lastAddedRow;
    private LinearLayout myRow;
    private long sentTs;
    private String sentImage;
    private boolean failed;
    private TextView currentBot;
    /** Newest message time drawn, used to thin out the dividers. */
    private long lastTs;
    /** WeChat's rule: a divider only when the chat pauses this long. */
    private static final long TIME_GAP = 10 * 60 * 1000L;
    /** The line being answered, shown above the composer until it is sent. */
    private String pendingQuote;
    private LinearLayout quoteBar;
    private TextView quoteText;
    /**
     * Identity of the last stored message that is already on screen.
     * <p>It used to be a plain count of painted rows. That breaks once a long
     * conversation reaches {@code Store.MAX_MESSAGES}: the store drops the
     * oldest row on every append, so the array length stops growing and
     * "length <= painted" reads as "nothing new" forever — her reply then
     * never reaches the screen until the chat is reopened. Matching the last
     * painted row's identity instead survives any trimming or shifting.
     */
    private String drawnKey = "";
    /**
     * While the deferred history pass runs, older bubbles are built inside
     * this box and the box is hung above the first screenful in one go.
     * <p>Interleaving each row and each clock divider straight into the list
     * meant the dividers could land at the tail while the bubbles landed at
     * the head — which is exactly the "pile of stray dates at the bottom"
     * that showed up in a long conversation.
     */
    private LinearLayout historyBox;
    /** Bubbles built before the window is shown; one screenful, no more. */
    private static final int FIRST_SCREEN = 16;
    private long sendStart;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (Theme.index(this) == Theme.ANIME) setTheme(R.style.AnimeTheme);
        super.onCreate(savedInstanceState);
        Store.ensureDefaults(this);
        Ui.setGlass(Glass.has(this));
        t = Theme.get(this);
        // Immersive: the header glass runs up behind the status bar.
        statusInset = Ui.immersive(this);
        // Android 11+ reports the IME as a window inset even when the window
        // is not resized, so the composer can be lifted by exactly the
        // keyboard's height without the window ever changing size. That is
        // what makes the keyboard ↔ emoji swap invisible: the pad and the
        // padding trade the same number of pixels in the same frame, and no
        // layout above them ever happens.
        // Older releases cannot report it that way, so they keep the resizing
        // window (occasionally one frame of movement, but always usable).
        imeInsetsMode = android.os.Build.VERSION.SDK_INT >= 30;
        // STATE_ALWAYS_HIDDEN made the IMM refuse a SHOW_IMPLICIT request on a
        // real tap: the field got focus but the keyboard stayed down until the
        // 700ms verifyImeArrived() watchdog re-cut the window mode — that was
        // the "tap input → keyboard appears a beat late" delay. UNCHANGED lets
        // an explicit show go straight through; we still never request focus
        // on entry, so opening a conversation stays keyboard-free.
        getWindow().setSoftInputMode(
                (imeInsetsMode
                        ? WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                        : WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED);
        screenWidth = getResources().getDisplayMetrics().widthPixels;
        // A sent file lives in our own filesDir and is handed to the system's
        // viewer. Android 7+ otherwise throws FileUriExposedException on a
        // file:// Uri, even when the other app only reads it.
        try {
            StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder().build());
        } catch (Exception ignored) {}
        // The window itself carries the page colour. During the slide-in the
        // system draws this background before our first frame exists, so the
        // incoming screen is never a white (or black) rectangle.
        try {
            getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(t.pageBg));
        } catch (Exception ignored) {
        }

        convId = getIntent().getStringExtra("conv_id");
        if (convId == null || convId.length() == 0) {
            // Opened without a target (relaunched from Recents, a shortcut, or
            // a notification): continue the last conversation instead of
            // minting a new id, which would open a brand-new 织星本地 session.
            org.json.JSONArray existing = Store.conversations(this);
            org.json.JSONObject first = null;
            for (int i = 0; i < existing.length(); i++) {
                org.json.JSONObject o = existing.optJSONObject(i);
                if (o == null) continue;
                // The Telegram 角色 is inserted at the head of the list;
                // a notification or a Recents launch must still open the
                // phone's own conversation.
                String k = o.optString("kind", "");
                if (Store.TG_KIND.equals(k) || Store.GEMINI_KIND.equals(k)
                        || Store.XIAOQIAN_KIND.equals(k)) continue;
                first = o;
                break;
            }
            if (first != null) convId = first.optString("id", "");
            if (convId == null || convId.length() == 0) {
                convId = Store.createDefaultConversation(this);
            }
        }
        JSONObject conv = Store.conversation(this, convId);
        convTitle = conv == null ? "新的对话" : conv.optString("title", "新的对话");
        tgConv = Store.isTelegramConversation(this, convId);
        geminiConv = Store.isGeminiConversation(this, convId);
        xiaoqianConv = Store.isXiaoqianConversation(this, convId);
        // The blank-session "我是蓝汐呀" turns are not part of her Telegram
        // memory; the gateway rebuilds the real context on the next message.
        if (tgConv) Store.purgeTgSeed(this, convId);

        buildUi();
        // Ask for the microphone once on entry, not in the middle of a hold.
        // A system permission dialog appearing under a pressed finger steals
        // the gesture (ACTION_CANCEL), which looked exactly like "holding the
        // mic does nothing". One static guard keeps it from nagging on every
        // screen rotation / re-entry in the same process.
        if (!recordPermAsked && checkSelfPermission(
                Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            recordPermAsked = true;
            try {
                requestPermissions(
                        new String[] { Manifest.permission.RECORD_AUDIO },
                        REQ_RECORD_AUDIO);
            } catch (Exception ignored) {}
        }
        restoreHistory();
        ChatBus.listen(this);
        // A reply may still be on its way from before this screen existed.
        if (ChatBus.busy(convId)) resumePending();
    }

    /**
     * Recompute window insets after a dialog (our gallery) closes. Without
     * this the composer keeps the height it had while the dialog window was
     * on top, and the keyboard ends up covering the tool strip.
     */
    private void refreshInsets() {
        if (rootView == null) return;
        if (imeInsetsMode) {
            // Nothing accumulated to throw away: the inset is authoritative.
            setPad(emojiOpen ? 0 : lastIme);
            return;
        }
        // Throw the accumulated compensation away and let the layout listener
        // measure the real keyboard height again from zero.
        kbPadded = 0;
        kbFreeBottom = 0;
        rootView.post(new Runnable() {
            @Override public void run() {
                try {
                    rootView.setPadding(rootView.getPaddingLeft(),
                            rootView.getPaddingTop(),
                            rootView.getPaddingRight(), 0);
                    rootView.requestApplyInsets();
                    rootView.requestLayout();
                } catch (Exception ignored) {
                }
            }
        });
    }

    /**
     * A notification tapped while this conversation is already on screen.
     * With CLEAR_TOP the system may hand the intent to the live instance
     * instead of building a new one; without this the screen kept the scroll
     * position it had when it was last left, so the new reply was above the
     * viewport and the tap looked like it opened the old stretch.
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent == null) return;
        String next = intent.getStringExtra("conv_id");
        setIntent(intent);
        if (next != null && next.length() > 0 && !next.equals(convId)) {
            // A different conversation: hand it to a fresh screen.
            finish();
            startActivity(intent);
            overridePendingTransition(0, 0);
            return;
        }
        syncFromStore();
        // A relaunch must also land on the newest row, not on whatever
        // stretch the screen had kept before it went away.
        userScrolled = false;
        scrollToBottom();
    }

    /** Settings can flip day/night while stacked above this screen. */
    private void refreshGlassBubbles(boolean dark) {
        if (msgList != null) refreshGlassTree(msgList, dark);
    }

    private void refreshGlassTree(View v, boolean dark) {
        if (v instanceof GlassBubbleView) {
            ((GlassBubbleView) v).setDarkMode(dark);
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++)
                refreshGlassTree(g.getChildAt(i), dark);
        }
        Drawable bg = v.getBackground();
        if (bg instanceof GlassBubbleDrawable)
            ((GlassBubbleDrawable) bg).setDarkMode(dark);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Theme nowTheme = Theme.get(this);
        if (t != null && nowTheme.isDark != t.isDark) {
            t = nowTheme;
            refreshGlassBubbles(t.isDark);
        }
        // 编辑资料改完回来：把资料卡重新弹出来，让人接着看结果，
        // 而不是停在对话上自己找。
        if (sReopenProfile) {
            sReopenProfile = false;
            if (sReopenMine) {
                sReopenMine = false;
                showMyProfileMenu();
            } else {
                showProfileMenu();
            }
        }
        refreshMood();
        // While this screen is in front the reply belongs to the UI, not to a
        // notification: mark the conversation read and drop its reminder.
        ChatBus.setForeground(convId);
        Store.clearUnread(this, convId);
        Notifier.clear(this, convId);
        JSONObject conv = Store.conversation(this, convId);
        if (conv != null) {
            convTitle = conv.optString("title", convTitle);
            headerTitle.setText(convTitle);
        }
        // A screen that is being re-entered is a NEW visit: the browsing
        // position the reader had before leaving it (Home, another app, the
        // message list, a settings screen) must not survive. Leaving this
        // flag set was the reason a tap on 角色 parked the list at the end
        // of the previous round of the conversation.
        userScrolled = false;
        // Anything that arrived while this screen was away gets painted here.
        syncFromStore();
        // Re-assert the newest row. A focusable bubble (or a late view-state
        // restore) can move the list after onCreate's scroll-to-bottom ran;
        // the first visible frame must still show the latest message.
        scrollToBottom();
        // Warm up the IME connection for this window. The very first tap on
        // the field used to pay a one-time startInput cost (a visible beat
        // before the keyboard rose); every later tap was instant because the
        // connection was already bound. Focusing here builds that binding
        // while the screen settles — STATE_UNCHANGED keeps the keys down.
        if (input != null && !input.hasFocus()) {
            input.post(new Runnable() {
                @Override public void run() {
                    if (!isFinishing() && input != null && !input.hasFocus()) {
                        input.requestFocus();
                    }
                }
            });
        }
    }

    /**
     * Last line of defence for the "opens on the previous stretch" bug.
     * View state is restored and focus is assigned after onCreate, so any
     * scroll position established there can be overwritten later. This runs
     * when the window is actually about to be seen by the user.
     */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !userScrolled) scrollToBottom();
    }

    @Override
    protected void onPause() {
        // Leaving the screen: the request keeps running in ChatBus, and its
        // answer becomes an unread notification instead of a silent save.
        ChatBus.setForeground(null);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        // A bar left on screen would outlive the window it is anchored to.
        BubbleMenu.dismissActive();
        BubbleColumnMenu.dismissNow();
        // The mood sheet is opened from an async /mood/diary callback. If the
        // user left before it came back, dismissing here avoids a leaked
        // window (and a BadTokenException on the next show).
        if (moodSheet != null) {
            try { if (moodSheet.isShowing()) moodSheet.dismiss(); }
            catch (Exception ignored) {}
            moodSheet = null;
        }
        ChatBus.unlisten(this);
        // Lines typed but not yet flushed: send them now with the app context
        // so "I said something, she never answered" never happens on exit.
        composeHandler.removeCallbacks(composeFlush);
        if (!composeBuf.isEmpty()) {
            StringBuilder merged = new StringBuilder();
            for (int i = 0; i < composeBuf.size(); i++) {
                if (i > 0) merged.append("\n");
                merged.append(composeBuf.get(i));
            }
            composeBuf.clear();
            composeQuote = null;
            ChatBus.send(getApplicationContext(), convId, merged.toString(), null);
        }
        voiceHandler.removeCallbacks(voiceTick);
        if (recording) {
            recording = false;
            tapRecording = false;
            // stop() and release() are separate on purpose: a stop() that
            // throws on a too-short take must not keep the recorder alive.
            try { if (recorder != null) recorder.stop(); }
            catch (Exception ignored) {}
            try { if (recorder != null) recorder.release(); }
            catch (Exception ignored) {}
            recorder = null;
        }
        stopPlayback();
        stopTts();
        if (bottomGuardAttached && bottomGuard != null && scroll != null) {
            try {
                scroll.getViewTreeObserver()
                        .removeOnPreDrawListener(bottomGuard);
            } catch (Exception ignored) {}
            bottomGuardAttached = false;
        }
        super.onDestroy();
    }

    /** Leaving a chat is handled by the return transition set in onCreate. */
    @Override
    public void finish() {
        super.finish();
        // Window animation, not an activity transition: it starts the moment
        // the window moves, without waiting for this screen to finish drawing,
        // which is exactly the difference between "smooth" and "pauses, then
        // jumps". The list behind does not fade — see chat_close_in.xml.
        overridePendingTransition(R.anim.chat_close_in, R.anim.chat_close_out);
    }

    /**
     * The long-press bar is not focusable, so BACK never reaches it by itself:
     * close it here first, the way WeChat does, before leaving the screen.
     */
    /** Tap away from a selected bubble clears the platform's selection handles. */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_DOWN && selectedBubble != null) {
            int[] at = new int[2];
            selectedBubble.getLocationOnScreen(at);
            int pad = dp(36);
            float x = ev.getRawX(), y = ev.getRawY();
            if (x < at[0] - pad || x > at[0] + selectedBubble.getWidth() + pad
                    || y < at[1] - pad || y > at[1] + selectedBubble.getHeight() + pad) {
                clearTextSelection();
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public void onBackPressed() {
        if (clearTextSelection()) return;
        if (BubbleColumnMenu.dismissActive()) return;
        if (BubbleMenu.dismissActive()) return;
        // BACK while the emoji pad is up belongs to the pad, not to the
        // activity: it slides away and the conversation stays on screen.
        if (emojiOpen) { slideEmojiOut(); return; }
        super.onBackPressed();
    }

    // ---------------------------------------------------------------- layout
    private void buildUi() {
        rootView = new LinearLayout(this);
        LinearLayout root = rootView;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(t.pageBg);
        // The bar is no longer the first row of this column: it floats over
        // the list (see the shell below) so messages travel up underneath it
        // and melt into its live blur.
        final View header = buildHeader();

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        msgList = new LinearLayout(this);
        msgList.setOrientation(LinearLayout.VERTICAL);
        msgList.setPadding(dp(12), dp(10), dp(12), dp(12));
        scroll.addView(msgList, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        // A ScrollView persists and restores its scrollY across an Activity
        // recreation. That is how a reopened chat inherited the stretch the
        // reader had left it on and opened "at the previous conversation's
        // records" instead of the newest message. This screen always starts
        // at the bottom, so its scroll state must never be persisted.
        scroll.setSaveEnabled(false);
        msgList.setSaveEnabled(false);
        // ONE listener owns both gesture jobs. There used to be two separate
        // setOnTouchListener() calls: the second silently replaced the first,
        // so userScrolled never changed and the reader's own browsing was
        // constantly yanked back to the bottom.
        scroll.setOnTouchListener(new View.OnTouchListener() {
            private float downY, downX;
            private boolean dragging;
            private boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downY = e.getY();
                        downX = e.getX();
                        dragging = false;
                        moved = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float dy = Math.abs(e.getY() - downY);
                        if (Math.abs(e.getX() - downX) > dp(10)) moved = true;
                        if (dy > dp(10)) {
                            moved = true;
                            userScrolled = true;
                            pinNewest = false;   // the reader took over
                        }
                        // Dragging the history puts the keyboard away, the
                        // way every chat app does; a tap still goes through.
                        if (!dragging && dy > dp(14)) {
                            dragging = true;
                            putKeyboardAway();
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                        // A plain tap on the history means "put the keyboard
                        // and the pad away" — while still letting the bubble
                        // under the finger receive its own click.
                        if (!moved && !dragging) dismissInputs();
                        dragging = false;
                        moved = false;
                        // Scrolling back to the newest row re-arms auto-follow.
                        if (isAtBottom()) userScrolled = false;
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        dragging = false;
                        moved = false;
                        if (isAtBottom()) userScrolled = false;
                        break;
                    default:
                        break;
                }
                return false;   // never swallow the list's own scroll gesture
            }
        });
        // Same soft edge as the tabs' shell used to be: the floating bar's
        // frost now does that job, so there is no extra fade here.
        FrameLayout listBox = new FrameLayout(this);
        listBox.addView(scroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        voiceHud = buildVoiceHud();
        listBox.addView(voiceHud, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        root.addView(listBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        View composer = buildComposer();
        composerView = composer;

        // Shell: the column underneath, then the live-blurred frost, then the
        // bar itself (its own background is transparent now).
        FrameLayout shell = new FrameLayout(this);
        shell.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        final FrostHeader frost = new FrostHeader(this, t, listBox);
        final FrostFooter footer = new FrostFooter(this, t, listBox);
        frostFooter = footer;
        final int tail = 0;
        shell.addView(frost, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(64) + tail,
                Gravity.TOP));
        shell.addView(header, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        // Bottom slot: the blur fills the whole strip (a short tail above,
        // then the composer's own height) and the composer paints on top of
        // it. That way the blur runs under the input field instead of being
        // a separate band that ends at a hard edge.
        final FrameLayout bottomSlot = new FrameLayout(this);
        bottomSlot.addView(footer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(64) + tail));
        bottomSlot.addView(composer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        root.addView(bottomSlot, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        composer.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t0, int r,
                                                 int b, int ol, int ot,
                                                 int or, int ob) {
                int h = v.getHeight();
                if (h <= 0) return;
                // barPx = composer height; the extra tail is the short blur
                // strip above it. Setting both to h+tail left no blur at all.
                footer.setBarHeight(h);
                FrameLayout.LayoutParams lp =
                        (FrameLayout.LayoutParams) footer.getLayoutParams();
                if (lp.height != h + tail) {
                    lp.height = h + tail;
                    footer.setLayoutParams(lp);
                }
            }
        });
        // The bar's real height (it carries the status-bar inset) decides how
        // much room the first message needs, and how tall the frost's opaque
        // part is.
        header.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t0, int r,
                                                 int b, int ol, int ot,
                                                 int or, int ob) {
                int h = v.getHeight();
                if (h <= 0) return;
                frost.setBarHeight(h);
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams)
                        frost.getLayoutParams();
                if (lp.height != h + tail) {
                    lp.height = h + tail;
                    frost.setLayoutParams(lp);
                }
                if (msgList != null) {
                    msgList.setPadding(dp(12), h + dp(4), dp(12), dp(2));
                }
            }
        });
        // Nothing tells the frost that the list moved (it is a sibling), so
        // every scroll in the tree re-samples it.
        shell.getViewTreeObserver().addOnScrollChangedListener(
                new android.view.ViewTreeObserver.OnScrollChangedListener() {
                    @Override public void onScrollChanged() {
                        clearTextSelection();
                        frost.onContentMoved();
                        footer.onContentMoved();
                    }
                });
        // Drag-to-hide-keyboard lives in the single listener above now.
        setContentView(Glass.wrap(this, shell, t));
        // Sample the finished screen (wallpaper layer included), not just the
        // list: the two are not the same pixels. The bar and the frost sit out
        // the capture so the blur never samples itself.
        View content = getWindow().getDecorView().findViewById(android.R.id.content);
        View screen = (content instanceof android.view.ViewGroup
                && ((android.view.ViewGroup) content).getChildCount() > 0)
                ? ((android.view.ViewGroup) content).getChildAt(0) : shell;
        frost.setSource(screen);
        frost.setSkipViews(frost, header, footer);
        footer.setSource(screen);
        // The composer is a SkipLayout, so it stays out of the sample even
        // though it is painted above the footer.
        footer.setSkipViews(footer, frost, header, composer);
        // The composer sits above the gesture handle instead of behind it.
        // trackNav owns the bottom padding, so the 2dp breather goes through it.
        // No extra breather under the strip: the keyboard already provides
        // the visual gap, and 2dp on top of the strip's own padding made the
        // bottom gap larger than the one above the glyphs.
        Ui.trackNav(this, composer, 0, false);
        if (imeInsetsMode) trackImeInsets(root);
        else followKeyboard(root, composer);
        // Own the scroll position for the whole opening sequence.
        armBottomGuard();
        // Deliberately no focus request: entering a conversation should not
        // throw the keyboard over it. The field shows its hint, and a tap on
        // it is what asks to type — which is also what QQ and WeChat do.
    }

    /**
     * The bubbles must ride up with the keyboard. Two things happen here:
     * <p>1. Some ROMs (MIUI especially) keep a layout-flag window at full
     * height and ignore adjustResize, so whatever the IME covers is paid for
     * with bottom padding — measured against the composer itself, so a window
     * that <em>did</em> resize is never padded twice.
     * <p>2. Every time the usable height changes, the newest message is pulled
     * back into view instead of being hidden behind the keys.
     */
    /**
     * Keyboard compensation state. These are fields rather than locals in the
     * layout listener so that {@link #refreshInsets()} can throw the
     * accumulated padding away after a dialog (the gallery) closes — with a
     * stale value the keyboard ended up covering the tool strip.
     */
    private int kbFreeBottom = 0;
    private int kbPadded = 0;
    /** True on Android 11+, where the IME can be tracked as an inset. */
    private boolean imeInsetsMode = false;
    /** Last reported IME height, 0 when the keyboard is away. */
    private int lastIme = 0;
    /** The composer row, kept for the fallback path below. */
    private View composerView;
    /** Live-blurred bottom backdrop, mirrored from FrostHeader. */
    private FrostFooter frostFooter;
    /** One scroll request is queued while the IME is still animating. */
    private boolean imeScrollPending = false;

    /**
     * Android 11+ path: the window never resizes, the IME inset lifts the
     * composer. Only one thing ever moves, so swapping the keyboard for the
     * pad (and back) cannot make the list float up and settle again.
     */
    private void trackImeInsets(final View root) {
        root.setOnApplyWindowInsetsListener(
                new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v,
                                                               WindowInsets insets) {
                int ime = 0;
                try {
                    ime = insets.getInsets(
                            android.view.WindowInsets.Type.ime()).bottom;
                } catch (Throwable ignored) {
                }
                onImeInset(ime);
                return insets;
            }
        });
        root.requestApplyInsets();
    }

    private void onImeInset(int ime) {
        lastIme = ime;
        if (ime > dp(120) && ime < dp(700)) kbHeight = ime;
        // The tool strip must sit right on top of the keys, not a nav-bar
        // height above them. Ui.trackNav() gives the composer a bottom
        // padding for the transparent nav bar and relies on the decor's
        // legacy inset to zero it once the keyboard comes up. Some ROMs
        // don't report the IME through that legacy inset, so on the FIRST
        // keyboard open the composer keeps its nav-bar padding and a large
        // gap appears between the icons and the keys. Toggling the emoji pad
        // hides/shows the IME and happens to re-fire that inset, which is why
        // the gap "fixes itself" after a switch. Clear it here from the IME
        // inset we do trust, so the very first open matches every later one.
        if (composerView != null && ime > dp(120) && !emojiOpen) {
            int pb = composerView.getPaddingBottom();
            if (pb != 0) {
                composerView.setPadding(composerView.getPaddingLeft(),
                        composerView.getPaddingTop(),
                        composerView.getPaddingRight(), 0);
            }
        }
        // While the pad is up it occupies exactly that space itself.
        int wanted = emojiOpen ? 0 : ime;
        if (wanted != kbPadded) {
            setPad(wanted);
            // The IME reports its height frame by frame while it animates;
            // one scroll after it settles is enough, and avoids stacking a
            // retry chain for every intermediate height.
            if (!imeScrollPending && rootView != null) {
                imeScrollPending = true;
                rootView.postDelayed(new Runnable() {
                    @Override public void run() {
                        imeScrollPending = false;
                        scrollToBottom();
                    }
                }, 70);
            }
        }
    }
    private int kbLastHeight = -1;
    private boolean kbLastKeyboard = false;
    /** Measured height of the on-screen IME; the emoji pad copies it. */
    private int kbHeight = 0;

    /**
     * Safety net for the inset path: if a ROM stays silent about the IME for
     * well over half a second while the field has focus, the composer would
     * sit under the keys. Falling back to a resizing window at that point is
     * far better than an unusable input field.
     */
    private void verifyImeArrived() {
        if (!imeInsetsMode || input == null) return;
        input.postDelayed(new Runnable() {
            @Override public void run() {
                if (isFinishing() || !imeInsetsMode) return;
                if (lastIme > 0 || !input.hasFocus()) return;
                imeInsetsMode = false;
                kbPadded = 0;
                try {
                    getWindow().setSoftInputMode(
                            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                                    | WindowManager.LayoutParams
                                    .SOFT_INPUT_STATE_UNCHANGED);
                } catch (Exception ignored) {
                }
                if (rootView != null) {
                    rootView.setPadding(rootView.getPaddingLeft(),
                            rootView.getPaddingTop(),
                            rootView.getPaddingRight(), 0);
                    if (composerView != null) {
                        followKeyboard(rootView, composerView);
                    }
                }
            }
        }, 700);
    }

    private void followKeyboard(final View root, final View composer) {
        root.getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                if (isFinishing() || root.getWidth() == 0) return;
                Rect frame = new Rect();
                root.getWindowVisibleDisplayFrame(frame);
                if (kbFreeBottom == 0) {
                    // Anchor on the screen height: the very first layout may
                    // already be pushed up by an auto-opened keyboard.
                    kbFreeBottom = Math.max(frame.bottom,
                            getResources().getDisplayMetrics().heightPixels);
                }
                if (frame.bottom > kbFreeBottom) kbFreeBottom = frame.bottom;
                boolean keyboard = kbFreeBottom - frame.bottom > dp(120);
                if (keyboard) {
                    // Remember how tall the IME really is: the pad is given
                    // exactly this height so swapping keyboard ↔ emoji does
                    // not change the bottom strip's size by even one pixel.
                    int kh = kbFreeBottom - frame.bottom;
                    if (kh > dp(150) && kh < dp(620)) kbHeight = kh;
                }
                int wanted = 0;
                if (keyboard) {
                    int[] loc = new int[2];
                    composer.getLocationOnScreen(loc);
                    int cover = loc[1] + composer.getHeight() - frame.bottom;
                    // Only ever grow while the keyboard is up: shrinking again
                    // would start an endless measure loop.
                    wanted = cover > dp(40) ? kbPadded + cover : kbPadded;
                }
                if (wanted != kbPadded) {
                    kbPadded = wanted;
                    root.setPadding(root.getPaddingLeft(), root.getPaddingTop(),
                            root.getPaddingRight(), kbPadded);
                    return;
                }
                int h = root.getHeight();
                if (h != kbLastHeight || keyboard != kbLastKeyboard) {
                    kbLastHeight = h;
                    kbLastKeyboard = keyboard;
                    scrollToBottom();
                }
            }
        });
    }

    /** Focus the field and (optionally) pop the keyboard right away. */
    private void focusInput(boolean showKeyboard) {
        if (input == null) return;
        input.requestFocus();
        if (!showKeyboard) return;
        // Show in this same frame. A delayed SHOW_IMPLICIT used to lose the
        // race with the window's ALWAYS_HIDDEN state and only land after the
        // watchdog; flags=0 is a plain explicit request from a real tap.
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(input, 0);
        verifyImeArrived();
    }

    private View buildHeader() {
        SkipLayout header = new SkipLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.TRANSPARENT);
        header.setPadding(dp(6), dp(12) + statusInset, dp(10), dp(12));
        // No elevation: the bar floats on a live-blurred frost layer now.
        header.setElevation(0f);

        int ink = t.isDark ? 0xFFEDEAF9 : 0xFF2A2440;
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextColor(ink);
        back.setTextSize(28);
        back.setGravity(Gravity.CENTER);
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(38)));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        header.addView(back);

        header.addView(herAvatar(AVATAR_DP, t.isDark ? 0x33FFFFFF : 0x552A2440));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(9), 0, 0, 0);
        // Name and mood sit on one line: the mood is a small pill right beside
        // her name, and tapping it opens the day's curve.
        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        headerTitle = Ui.text(this, convTitle, 16, ink, true);
        headerTitle.setSingleLine(true);
        nameRow.addView(headerTitle);
        headerMood = Ui.text(this, "", 10, ink, false);
        headerMood.setVisibility(View.GONE);
        headerMood.setPadding(dp(7), dp(2), dp(7), dp(2));
        headerMood.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showMoodSheet(); }
        });
        LinearLayout.LayoutParams moodLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        moodLp.leftMargin = dp(7);
        nameRow.addView(headerMood, moodLp);
        titles.addView(nameRow);
        headerSub = Ui.text(this, "", 11,
                t.isDark ? 0xFFB9C4DE : 0xFF6F6A93, false);
        setOnline("在线 · 已连接");
        titles.addView(headerSub);
        header.addView(titles, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // 右上角改成三横杠菜单按钮，点开还是原来那组操作。心情胶囊保留在
        // 名字旁边，不动。
        TextView menu = new TextView(this);
        menu.setText("\u2630");   // ☰
        menu.setTextColor(ink);
        menu.setTextSize(21);
        menu.setGravity(Gravity.CENTER);
        menu.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        menu.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showMoreMenu(); }
        });
        moreMenuBtn = menu;
        header.addView(menu);
        return header;
    }

    /** Repaint after a prepend: the drawn index no longer lines up. */
    private void rebuildMessages() { rebuildMessages(0); }

    private void rebuildMessages(final int attempt) {
        if (msgList == null) return;
        // A reply in flight owns views inside msgList. Wait for it to land
        // rather than detaching its typing bubble mid-stream.
        if (sending && attempt < 15) {
            scroll.postDelayed(new Runnable() {
                @Override public void run() { rebuildMessages(attempt + 1); }
            }, 800);
            return;
        }
        repaintAll();
    }

    /** Back to the plain subtitle once 用时 has been read. */
    private final Runnable restoreOnline = new Runnable() {
        @Override public void run() {
            if (!sending) setOnline("在线 · 已连接");
        }
    };

    /** Dynamic identity key bound to this conversation. */
    private String moodWho() {
        return PersonaCard.whoFor(this, convId);
    }

    /** Pull how this conversation's role feels right now. */
    private void refreshMood() {
        if (headerMood == null) return;
        ChatClient.fetchJson(Store.url(this), Store.key(this),
                "/mood?who=" + moodWho(),
                new ChatClient.JsonCallback() {
            @Override public void onDone(JSONObject data) {
                if (data == null || isFinishing() || isDestroyed()) return;
                final String label = data.optString("label", "");
                final String why = data.optString("why", "");
                final String light = data.optString("light", "ok");
                final double v = data.optDouble("v", 0);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        paintMood(label, why, light, v);
                    }
                });
            }
            @Override public void onError(String m) { /* 顶栏不显示就好 */ }
        });
    }

    private void paintMood(String label, String why, String light, double v) {
        if (headerMood == null || isFinishing() || isDestroyed()) return;
        moodLabel = label;
        moodWhy = why;
        moodLight = light;
        if (label.length() == 0) {
            headerMood.setVisibility(View.GONE);
            return;
        }
        // The bar is a pale theme surface now, so the old pastel-on-white
        // mood colours vanished into it. Keep the mood's hue but anchor it
        // to a readable dark tone, and tint the pill with the theme instead
        // of translucent white.
        int color = "good".equals(light) ? (t.isDark ? 0xFF82E0A6 : 0xFF1F9254)
                : "low".equals(light) ? (t.isDark ? 0xFFFFB4A2 : 0xFFB4563F)
                : t.text;
        boolean changed = !label.equals(moodLabelShown);
        moodLabelShown = label;
        headerMood.setText("◦ " + label);
        headerMood.setTextColor(color);
        headerMood.setBackground(Ui.round(Ui.withAlpha(t.primary, 0x14), dp(9)));
        if (headerMood.getVisibility() != View.VISIBLE || changed) {
            headerMood.setAlpha(0f);
            headerMood.setScaleX(0.86f);
            headerMood.setScaleY(0.86f);
            headerMood.setVisibility(View.VISIBLE);
            headerMood.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(220)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
    }

    /** Tap on the mood pill: her day, hour by hour. */
    private void showMoodSheet() {
        if (isFinishing() || isDestroyed()) return;
        ChatClient.fetchJson(Store.url(this), Store.key(this),
                "/mood/diary?who=" + moodWho(), new ChatClient.JsonCallback() {
            @Override public void onDone(final JSONObject data) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        // The request can land after BACK / a navigation away.
                        // Never build a Dialog on a dead activity: that was
                        // the BadTokenException at buildMoodSheet:1233.
                        if (isFinishing() || isDestroyed()) return;
                        buildMoodSheet(data);
                    }
                });
            }
            @Override public void onError(String m) {
                if (!isFinishing() && !isDestroyed()) toast("心情还没读到：" + m);
            }
        });
    }

    private void buildMoodSheet(JSONObject data) {
        if (isFinishing() || isDestroyed()) return;
        Dialog d = new Dialog(this);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.card(this, t.cardBg, t.border, dp(18)));
        box.setPadding(dp(18), dp(16), dp(18), dp(16));

        TextView title = Ui.text(this, "她今天的心情", 15, t.text, true);
        box.addView(title);

        JSONObject now = data == null ? null : data.optJSONObject("mood");
        String nowLabel = now == null ? moodLabel : now.optString("label", "");
        String nowWhy = now == null ? moodWhy : now.optString("why", "");
        String nowLight = now == null ? moodLight : now.optString("light", "ok");
        if (nowLabel.length() > 0) {
            TextView cur = Ui.text(this, "现在：" + nowLabel
                    + (nowWhy.length() > 0 ? "（" + nowWhy + "）" : ""),
                    12, "low".equals(nowLight) ? 0xFFE0765E
                       : "good".equals(nowLight) ? 0xFF2FBF71 : t.subText, false);
            cur.setPadding(0, dp(6), 0, dp(2));
            box.addView(cur);
        }

        ScrollView sv = new ScrollView(this);
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        sv.addView(rows);
        JSONArray arr = data == null ? null : data.optJSONArray("rows");
        int n = arr == null ? 0 : arr.length();
        if (n == 0) {
            TextView empty = Ui.text(this, "今天还没什么起伏，她安安静静地待着。",
                    12, t.subText, false);
            empty.setPadding(0, dp(10), 0, dp(6));
            rows.addView(empty);
        } else {
            for (int i = Math.max(0, n - 12); i < n; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String clock = o.optString("clock", "");
                String label = o.optString("mood", "");
                String why = o.optString("why", "");
                double v = o.optDouble("v", 0);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(5), 0, dp(5));
                View dot = new View(this);
                dot.setBackground(Ui.round(v >= 0.35 ? 0xFF2FBF71
                        : v <= -0.25 ? 0xFFE0765E : 0xFF8FB6E8, dp(4)));
                row.addView(dot, new LinearLayout.LayoutParams(dp(8), dp(8)));
                TextView tv = Ui.text(this, clock + "　" + label
                        + (why.length() > 0 ? " · " + why : ""),
                        12, t.text, false);
                tv.setPadding(dp(9), 0, 0, 0);
                row.addView(tv);
                rows.addView(row);
            }
        }
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        slp.topMargin = dp(6);
        box.addView(sv, slp);

        TextView close = Ui.text(this, "知道了", 13, t.primary, true);
        close.setGravity(Gravity.CENTER);
        close.setPadding(0, dp(10), 0, dp(4));
        Ui.press(close);
        final Dialog dlg = d;
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeMoodSheet(dlg, box); }
        });
        box.addView(close);

        // Full-screen shell: it gives the sheet a dim backdrop and an outside
        // tap that plays the same exit animation as the button.
        FrameLayout shell = new FrameLayout(this);
        shell.setBackgroundColor(0x55000000);
        shell.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeMoodSheet(dlg, box); }
        });
        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { /* 吞掉，别穿透关闭 */ }
        });
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                Math.round(getResources().getDisplayMetrics().widthPixels * 0.86f),
                FrameLayout.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.CENTER;
        int side = dp(14);
        blp.setMargins(side, side, side, side);
        shell.addView(box, blp);

        d.setContentView(shell);
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(0x00000000));
            d.getWindow().setLayout(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        }
        // The activity can still be torn down between the guard above and
        // show(). Catch the stale token instead of taking down the app.
        try {
            d.show();
            moodSheet = d;
        } catch (WindowManager.BadTokenException | IllegalStateException e) {
            try { d.dismiss(); } catch (Exception ignored) {}
            return;
        }

        // Slide up + fade in.
        box.setAlpha(0f);
        box.setTranslationY(dp(18));
        box.setScaleX(0.97f);
        box.setScaleY(0.97f);
        box.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(220)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    /** Same motion on the way out, then dismiss. */
    private void closeMoodSheet(Dialog d, View box) {
        if (d == null || !d.isShowing()) return;
        if (isFinishing() || isDestroyed()) {
            try { d.dismiss(); } catch (Exception ignored) {}
            if (moodSheet == d) moodSheet = null;
            return;
        }
        box.animate().alpha(0f).translationY(dp(12))
                .setDuration(170)
                .setInterpolator(new android.view.animation.AccelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        try { d.dismiss(); } catch (Exception ignored) {}
                        if (moodSheet == d) moodSheet = null;
                    }
                }).start();
    }

    private void setOnline(String text) {
        SpannableString s = new SpannableString("●  " + text);
        s.setSpan(new ForegroundColorSpan(0xFF6BE3A2), 0, 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        headerSub.setText(s);
    }

    private View buildComposer() {
        // SkipLayout so the footer's blur capture can leave the composer out
        // of the sample (otherwise it would blur its own input field).
        SkipLayout wrap = new SkipLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        // Transparent: the FrostFooter behind this slot supplies the surface.
        // The old solid cardBg + divider are now the footer's tint + hairline.
        wrap.setBackgroundColor(Color.TRANSPARENT);
        wrap.setElevation(dp(8));

        previewBar = new LinearLayout(this);
        previewBar.setOrientation(LinearLayout.HORIZONTAL);
        previewBar.setGravity(Gravity.CENTER_VERTICAL);
        previewBar.setPadding(dp(12), dp(8), dp(12), dp(2));
        previewBar.setVisibility(View.GONE);

        // Horizontally scrollable strip: one 56dp thumbnail per picked photo.
        final android.widget.HorizontalScrollView stripScroll =
                new android.widget.HorizontalScrollView(this);
        stripScroll.setHorizontalScrollBarEnabled(false);
        previewStrip = new LinearLayout(this);
        previewStrip.setOrientation(LinearLayout.HORIZONTAL);
        previewStrip.setGravity(Gravity.CENTER_VERTICAL);
        stripScroll.addView(previewStrip,
                new android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                        dp(56)));
        previewBar.addView(stripScroll, new LinearLayout.LayoutParams(
                0, dp(56), 1f));

        previewHint = Ui.text(this, "", 11, t.subText, false);
        previewHint.setPadding(dp(8), 0, dp(6), 0);
        previewBar.addView(previewHint, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView remove = Ui.pill(this, "移除", t.inputBg, t.primary, 10, 6);
        remove.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { clearPreview(); }
        });
        previewBar.addView(remove);
        wrap.addView(previewBar);

        // 回复: the quoted line sits between the photo strip and the field, on a
        // themed rule, so it is obvious which line the next message answers.
        quoteBar = new LinearLayout(this);
        quoteBar.setOrientation(LinearLayout.HORIZONTAL);
        quoteBar.setGravity(Gravity.CENTER_VERTICAL);
        quoteBar.setPadding(dp(12), dp(6), dp(10), dp(4));
        quoteBar.setVisibility(View.GONE);

        View rule = new View(this);
        rule.setBackground(Ui.round(t.primary, dp(2)));
        quoteBar.addView(rule, new LinearLayout.LayoutParams(dp(3), dp(30)));

        quoteText = Ui.text(this, "", 11, t.subText, false);
        quoteText.setMaxLines(1);
        quoteText.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        qlp.leftMargin = dp(9);
        quoteBar.addView(quoteText, qlp);

        TextView quoteCancel = Ui.pill(this, "取消", t.inputBg, t.subText, 10, 5);
        quoteCancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { clearQuote(); }
        });
        quoteBar.addView(quoteCancel);
        wrap.addView(quoteBar);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        // The sketch plate reserves ~5dp for its ink stroke and ~5dp more
        // for the coloured foot. Real padding keeps the field from reading
        // as a squashed slit on 动漫手绘.
        row.setPadding(dp(10), dp(4), dp(10), dp(4));

        // The mic now lives INSIDE the rounded field at its right edge, the
        // way QQ/WeChat do it. The old separate pink pill squeezed the text
        // area and read as a third button next to 发送.
        FrameLayout field = new FrameLayout(this);
        field.setBackground(Ui.card(this, t.inputBg, t.border, dp(11)));
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        field.setLayoutParams(fp);

        input = new EditText(this);
        input.setHint("说点什么…");
        input.setHintTextColor(t.subText);
        input.setTextSize(15);
        input.setTextColor(t.text);
        input.setMaxLines(5);
        input.setMinHeight(dp(34));
        input.setGravity(Gravity.CENTER_VERTICAL);
        input.setBackground(null);
        // Reserve the last 42dp for the mic so long text never runs under it.
        input.setPadding(dp(12), dp(5), dp(42), dp(5));
        // Tapping the field while the pad is up puts the pad away and brings
        // the keyboard back — the tap is a request to type, not to look at
        // emoji. Without this the pad stayed and the field just blinked.
        input.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeEmojiAndType(); }
        });
        field.addView(input, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        // A half-typed line survives leaving the screen. Save on every edit
        // and restore here, so backing out mid-sentence never loses words.
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a,
                                                    int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a,
                                                int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                Store.setDraft(ChatActivity.this, convId, s.toString());
            }
        });
        String saved = Store.draft(this, convId);
        if (saved.length() > 0) input.setText(saved);

        ImageView voiceBtn = new ImageView(this);
        // Vector-drawn microphone, matching the four drawn tool glyphs below.
        voiceBtn.setImageDrawable(Icons.of(this, Icons.MIC,
                Ui.withAlpha(t.text, 0xCC)));
        voiceBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
        voiceBtn.setPadding(dp(2), dp(2), dp(2), dp(2));
        FrameLayout.LayoutParams vp = new FrameLayout.LayoutParams(
                dp(36), dp(36), Gravity.END | Gravity.CENTER_VERTICAL);
        vp.rightMargin = dp(2);
        voiceBtn.setLayoutParams(vp);
        voiceBtn.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                return onVoiceTouch(v, e);
            }
        });
        field.addView(voiceBtn);
        row.addView(field, fp);

        sendBtn = new TextView(this);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
        sp.leftMargin = dp(8);
        sendBtn.setLayoutParams(sp);
        sendBtn.setBackground(Ui.softGradient(
                new int[] { t.accent, t.primary }, dp(10)));
        sendBtn.setGravity(Gravity.CENTER);
        sendBtn.setText("发送");
        sendBtn.setTextColor(Color.WHITE);
        sendBtn.setTextSize(13);
        sendBtn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        sendBtn.setPadding(dp(16), 0, dp(16), 0);
        sendBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doSend(); }
        });
        row.addView(sendBtn);
        wrap.addView(row);

        // QQ/WeChat style: four equal, text-free, single-colour glyphs in a
        // strip of their own. Thin 1.7dp strokes instead of the old scaled-up
        // blobs, and no 9sp captions crowding the bottom of the composer.
        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        // No bottom padding at all now: the keyboard's own edge is the gap.
        // This is the strip's distance to the keyboard, and it is the one the
        // user kept seeing as too large.
        tools.setPadding(dp(11), 0, dp(11), 0);

        tools.addView(toolButton(Icons.TOOL_EMOJI,
                new View.OnClickListener() {
            @Override public void onClick(View v) { toggleEmoji(); }
        }));
        tools.addView(toolButton(Icons.TOOL_PHOTO,
                new View.OnClickListener() {
            @Override public void onClick(View v) { pickImage(); }
        }));
        tools.addView(toolButton(Icons.TOOL_CMD,
                new View.OnClickListener() {
            @Override public void onClick(View v) { showCommands(); }
        }));
        tools.addView(toolButton(Icons.TOOL_FILE,
                new View.OnClickListener() {
            @Override public void onClick(View v) { pickFile(); }
        }));
        wrap.addView(tools);

        emojiPanel = buildEmojiPanel();
        emojiPanel.setVisibility(View.GONE);
        wrap.addView(emojiPanel);

        // No hint line under the composer: trackNav's nav-bar inset is the
        // breathing room, anything more just eats into the message list.
        return wrap;
    }

    // ------------------------------------------------------------- emoji pad
    private static final String[] EMOJI = {
        "😀", "😂", "🥰", "😊", "😴", "😭", "😡",
        "🤔", "😳", "🙃", "😎", "🤗", "🥳", "😇",
        "🤩", "😌", "😔", "😤", "🤯", "🥺", "😅",
        "🙈", "🙉", "🙊", "👀", "👍", "👎", "👏",
        "🙏", "💪", "🤝", "❤️", "💔", "✨", "🎉",
        "🌸", "🌙", "☀️", "🍀", "🔥", "💧", "🍰"
    };

    private LinearLayout emojiGridBox;
    private boolean emojiStickerTab;
    private TextView tabEmojiView, tabStickerView;

    private LinearLayout buildEmojiPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(t.cardBg);
        panel.setPadding(dp(10), dp(6), dp(10), dp(12));
        panel.addView(Ui.divider(this, t.border, 1));

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(0, dp(6), 0, dp(2));
        tabEmojiView = Ui.pill(this, "字符表情", Ui.withAlpha(t.primary, 0x24),
                t.primary, 9, 5);
        tabStickerView = Ui.pill(this, "表情包", Ui.withAlpha(t.subText, 0x14),
                t.subText, 9, 5);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.rightMargin = dp(6);
        tabEmojiView.setLayoutParams(tp);
        tabStickerView.setLayoutParams(tp);
        tabEmojiView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setEmojiTab(false); }
        });
        tabStickerView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setEmojiTab(true); }
        });
        tabs.addView(tabEmojiView);
        tabs.addView(tabStickerView);
        panel.addView(tabs);

        // The grid lives in a scroller that takes whatever height is left.
        // Paired with a fixed pad height (the IME's), the bottom strip keeps
        // the exact same size when the keyboard is replaced by the pad, so
        // the chat area above never has to re-layout.
        android.widget.ScrollView grid = new android.widget.ScrollView(this);
        grid.setVerticalScrollBarEnabled(false);
        grid.setFillViewport(true);
        emojiGridBox = new LinearLayout(this);
        emojiGridBox.setOrientation(LinearLayout.VERTICAL);
        fillEmojiGrid();
        grid.addView(emojiGridBox, new android.widget.ScrollView.LayoutParams(
                android.widget.ScrollView.LayoutParams.MATCH_PARENT,
                android.widget.ScrollView.LayoutParams.WRAP_CONTENT));
        panel.addView(grid, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        tools.setPadding(0, dp(8), 0, 0);
        TextView del = Ui.pill(this, "⌫ 删除", t.inputBg, t.text, 12, 7);
        del.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { backspace(); }
        });
        tools.addView(del);
        TextView close = Ui.pill(this, "收起", t.inputBg, t.primary, 12, 7);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(8);
        close.setLayoutParams(clp);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleEmoji(); }
        });
        tools.addView(close);
        panel.addView(tools);
        return panel;
    }

    private void setEmojiTab(boolean stickers) {
        emojiStickerTab = stickers;
        tabEmojiView.setBackground(Ui.round(stickers
                ? Ui.withAlpha(t.subText, 0x14) : Ui.withAlpha(t.primary, 0x24), dp(20)));
        tabEmojiView.setTextColor(stickers ? t.subText : t.primary);
        tabStickerView.setBackground(Ui.round(stickers
                ? Ui.withAlpha(t.primary, 0x24) : Ui.withAlpha(t.subText, 0x14), dp(20)));
        tabStickerView.setTextColor(stickers ? t.primary : t.subText);
        if (stickers) fillStickerGrid(); else fillEmojiGrid();
    }

    private void fillEmojiGrid() {
        emojiGridBox.removeAllViews();
        LinearLayout line = null;
        for (int i = 0; i < EMOJI.length; i++) {
            if (i % 7 == 0) {
                line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setPadding(0, dp(5), 0, 0);
                emojiGridBox.addView(line);
            }
            final String e = EMOJI[i];
            TextView tv = new TextView(this);
            tv.setText(e);
            tv.setTextSize(22);
            tv.setGravity(Gravity.CENTER);
            tv.setLayoutParams(new LinearLayout.LayoutParams(0, dp(38), 1f));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { insertEmoji(e); }
            });
            line.addView(tv);
        }
    }

    private void fillStickerGrid() {
        emojiGridBox.removeAllViews();
        org.json.JSONArray all = StickerStore.all(this);
        if (all.length() == 0) {
            emojiGridBox.addView(Ui.text(this,
                    "还没导入表情包，去 织星bot › 插件 › 表情包插件 导入",
                    11, t.subText, false), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }
        LinearLayout line = null;
        int col = 0;
        for (int i = 0; i < all.length(); i++) {
            final org.json.JSONObject o = all.optJSONObject(i);
            if (o == null) continue;
            if (col % 4 == 0) {
                line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setPadding(0, dp(5), 0, 0);
                emojiGridBox.addView(line);
            }
            final ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setBackground(Ui.round(Ui.withAlpha(t.subText, 0x0A), dp(10)));
            byte[] data = StickerStore.read(this, o);
            if (data != null) {
                android.graphics.BitmapFactory.Options opt =
                        new android.graphics.BitmapFactory.Options();
                opt.inSampleSize = 2;
                android.graphics.Bitmap bmp =
                        android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, opt);
                if (bmp != null) iv.setImageBitmap(bmp);
            }
            iv.setLayoutParams(new LinearLayout.LayoutParams(0, dp(62), 1f));
            iv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    sendSticker(o.optString("id", ""));
                }
            });
            Ui.press(iv);
            line.addView(iv);
            col++;
        }
    }

    private void sendSticker(String id) {
        if (!LocalPlugins.stickersOn(this)) {
            toast("表情包插件已关闭，可在插件里打开");
            return;
        }
        if (StickerStore.send(this, id, convId, true)) {
            hideEmojiPadFast();
            syncFromStore();
            scrollToBottom();
        } else toast("表情包发送失败");
    }

    /** One quiet tool under the field: a single glass glyph, no caption. */
    private View toolButton(int icon, View.OnClickListener l) {
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(8), dp(4), dp(8), dp(4));

        ImageView iv = new ImageView(this);
        int s = dp(27);
        iv.setLayoutParams(new FrameLayout.LayoutParams(s, s, Gravity.CENTER));
        iv.setImageDrawable(Icons.of(this, icon,
                Ui.withAlpha(t.text, 0xCC)));
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        box.addView(iv);

        box.setOnClickListener(l);
        Ui.press(box);
        // A quarter of the strip each, and exactly the same row height as the
        // input field above it (34dp field + 4dp top/bottom = 42dp), so the
        // two rows read as one compact block like QQ's composer.
        box.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), 1f));
        return box;
    }

    // ------------------------------------------------------------- voice
    /** A small floating plate above the list while a voice note is recorded. */
    private View buildVoiceHud() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackground(Ui.round(0xE82A2F3A, dp(16)));
        box.setPadding(dp(26), dp(16), dp(26), dp(16));
        // Tap-to-record has no finger left on the mic to slide up and cancel,
        // so the plate itself is a quiet "abort" target for both gestures.
        box.setClickable(true);
        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finishRecording(false); }
        });
        ImageView mic = new ImageView(this);
        mic.setImageDrawable(Icons.of(this, Icons.MIC, Color.WHITE));
        box.addView(mic, new LinearLayout.LayoutParams(dp(30), dp(30)));
        voiceHudText = Ui.text(this, "松开发送 · 上滑取消", 12,
                Color.WHITE, false);
        voiceHudText.setPadding(0, dp(10), 0, 0);
        box.addView(voiceHudText);
        TextView cancel = Ui.text(this, "轻点这里取消", 10, 0x99FFFFFF, false);
        cancel.setPadding(0, dp(6), 0, 0);
        box.addView(cancel);
        box.setVisibility(View.GONE);
        return box;
    }

    private void paintVoiceHud() {
        if (voiceHud == null) return;
        voiceHud.setBackground(Ui.round(
                voiceWillCancel ? 0xE8A83242 : 0xE82A2F3A, dp(16)));
        if (voiceHudText == null || voiceWillCancel) return;
        long s = Math.max(0,
                (System.currentTimeMillis() - recordingSince) / 1000);
        voiceHudText.setText(tapRecording
                ? "正在录音  " + s + "″ · 再点一下发送"
                : "松开发送 · 上滑取消   " + s + "″");
    }

    /**
     * Two ways to record, both ending in a real voice bubble:
     * hold to talk (release sends, slide up cancels), or tap once to start and
     * tap again to send. A short tap used to be thrown away silently, which
     * is why "clicking the mic did nothing".
     */
    private boolean onVoiceTouch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                // A parent intercepting a slight finger drift sends
                // ACTION_CANCEL and used to drop the whole recording.
                android.view.ViewParent parent = v.getParent();
                if (parent != null)
                    parent.requestDisallowInterceptTouchEvent(true);
                voiceDownY = e.getY();
                voiceDownAt = System.currentTimeMillis();
                voiceWillCancel = false;
                if (tapRecording && recording) {
                    swallowNextUp = true;
                    finishRecording(true);
                    return true;
                }
                swallowNextUp = false;
                beginRecording();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!recording) return true;
                boolean cancel = e.getY() < voiceDownY - dp(60);
                if (cancel != voiceWillCancel) {
                    voiceWillCancel = cancel;
                    paintVoiceHud();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
                if (swallowNextUp) { swallowNextUp = false; return true; }
                if (!recording) return true;
                if (voiceWillCancel) { finishRecording(false); return true; }
                if (System.currentTimeMillis() - voiceDownAt < 600L) {
                    tapRecording = true;
                    paintVoiceHud();
                    return true;
                }
                finishRecording(true);
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (recording) finishRecording(false);
                return true;
            default:
                return true;
        }
    }

    private void beginRecording() {
        if (recording) return;
        // A voice note is local-only; an AI reply in flight must not block it.
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            toast("还没允许录音权限，到系统设置里开一下");
            return;
        }
        recordingName = "v" + System.currentTimeMillis() + ".3gp";
        File out = ChatMedia.voice(this, recordingName);
        if (out == null) { toast("录音目录没准备好"); return; }
        try {
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.THREE_GPP);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AMR_NB);
            recorder.setOutputFile(out.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            recording = true;
            recordingSince = System.currentTimeMillis();
            tapRecording = false;
            voiceWillCancel = false;
            voiceHud.setVisibility(View.VISIBLE);
            paintVoiceHud();
            voiceHandler.removeCallbacks(voiceTick);
            voiceHandler.post(voiceTick);
        } catch (Exception e) {
            try { recorder.release(); } catch (Exception ignored) {}
            recorder = null;
            recording = false;
            toast("录音没能开始：" + e.getClass().getSimpleName());
        }
    }

    private void finishRecording(boolean send) {
        tapRecording = false;
        swallowNextUp = false;
        if (!recording) return;
        recording = false;
        voiceHandler.removeCallbacks(voiceTick);
        if (voiceHud != null) voiceHud.setVisibility(View.GONE);
        long dur = System.currentTimeMillis() - recordingSince;
        String name = recordingName;
        boolean stopped = true;
        try {
            recorder.stop();
        } catch (Exception e) {
            stopped = false;
        }
        try { recorder.release(); } catch (Exception ignored) {}
        recorder = null;
        File f = ChatMedia.voice(this, name);
        if (!send) {
            if (f != null && f.exists()) f.delete();
            return;
        }
        if (dur < 350) {
            if (f != null && f.exists()) f.delete();
            toast("太短了，按住多说两句");
            return;
        }
        if (f == null || !f.exists() || f.length() == 0) {
            toast(stopped ? "录音文件是空的，再录一次试试"
                    : "录音没保存上，再录一次试试");
            return;
        }
        // ASR now happens on the gateway (faster-whisper on the RTX 2060).
        // The raw voice note is only an input: it is deleted once the text
        // has been recognised, never shown as a [VOICE] bubble.
        sendRecognized(f, name);
    }

    /** Upload the take, turn it into text, and send that text like any turn. */
    private void sendRecognized(final File f, final String name) {
        setOnline("正在识别…");
        new Thread(new Runnable() {
            @Override public void run() {
                byte[] raw = readVoiceBytes(f);
                if (raw == null || raw.length == 0) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            discardVoice(f);
                            toast("录音没读出来，再说一次吧");
                            setOnline("在线 · 已连接");
                        }
                    });
                    return;
                }
                ChatClient.postRaw(Store.url(ChatActivity.this),
                        Store.key(ChatActivity.this), "/api/v1/asr",
                        raw, "audio/3gpp", new ChatClient.JsonCallback() {
                    @Override public void onDone(JSONObject data) {
                        final String said = data == null ? ""
                                : data.optString("text", "").trim();
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (isFinishing() || isDestroyed()) {
                                    discardVoice(f);
                                    return;
                                }
                                discardVoice(f);
                                setOnline("在线 · 已连接");
                                if (said.length() == 0) {
                                    toast("没听清，再说一次吧");
                                    return;
                                }
                                sendQueue.addLast(new QueuedTurn(
                                        said, null, null));
                                if (sending || ChatBus.isBusy()) {
                                    toast("已排队 · 第 " + sendQueue.size()
                                            + " 条");
                                    setOnline("在线 · 已连接 · 排队 "
                                            + sendQueue.size() + " 条");
                                    return;
                                }
                                drainQueue();
                            }
                        });
                    }
                    @Override public void onError(String m) {
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                discardVoice(f);
                                setOnline("在线 · 已连接");
                                toast("语音识别失败：" + m);
                            }
                        });
                    }
                });
            }
        }, "xlx-asr").start();
    }

    private static byte[] readVoiceBytes(File f) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) {}
        }
    }

    private static void discardVoice(File f) {
        if (f != null && f.exists()) {
            try { f.delete(); } catch (Exception ignored) {}
        }
    }

    /** A voice note is local only: no gateway call, no reply from her. */
    private void sendVoice(String name, long dur) {
        String token = ChatMedia.voiceToken(dur, name);
        Store.appendMessage(this, convId, true, token, "", null,
                System.currentTimeMillis(), null);
        Store.touchConversation(this, convId, "[语音]");
        syncFromStore();
        scrollToBottom();
    }

    /** Write to a temp file then rename, so a tap never reads a half-written mp3. */
    private boolean saveAudioAtomic(File mp3, byte[] audio) {
        File tmp = new File(mp3.getParentFile(), mp3.getName() + ".tmp");
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(tmp);
            fos.write(audio);
            fos.close();
            fos = null;
            return tmp.renameTo(mp3);
        } catch (Exception e) {
            return false;
        } finally {
            if (fos != null) try { fos.close(); } catch (Exception ignored) {}
            if (tmp.exists()) tmp.delete();
        }
    }

    private void playVoice(final File f, final ImageView glyph,
                           final LinearLayout wave, final int fg) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    playVoice(f, glyph, wave, fg);
                }
            });
            return;
        }
        if (f == null || !f.exists()) {
            toast("这条语音的文件已经不在了");
            return;
        }
        boolean wasMine = playingWave == wave;
        stopPlayback();
        if (wasMine) return;   // same bubble tapped again = pause
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(f.getAbsolutePath());
            mp.setAudioStreamType(android.media.AudioManager.STREAM_MUSIC);
            mp.prepare();
            mp.start();
            player = mp;
            playingIcon = glyph;
            playingWave = wave;
            playingFg = fg;
            // Drawn pause glyph in the bubble's own ink — no PNG artwork.
            glyph.setImageDrawable(Icons.of(this, Icons.PAUSE, fg));
            glyph.setBackground(null);
            for (int i = 0; i < wave.getChildCount(); i++) {
                wave.getChildAt(i).setBackground(Ui.round(fg, dp(2)));
            }
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer m) {
                    stopPlayback();
                }
            });
        } catch (Exception e) {
            stopPlayback();
            toast("这条语音放不出来");
        }
    }

    /** Nine drawn waveform bars; playVoice / stopPlayback recolour them. */
    private LinearLayout voiceWave(int fg) {
        LinearLayout wave = new LinearLayout(this);
        wave.setOrientation(LinearLayout.HORIZONTAL);
        wave.setGravity(Gravity.CENTER_VERTICAL);
        int[] heights = { 6, 11, 16, 9, 19, 13, 8, 15, 7 };
        for (int i = 0; i < heights.length; i++) {
            View bar = new View(this);
            bar.setBackground(Ui.round(Ui.withAlpha(fg, 0x66), dp(2)));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                    dp(2), dp(heights[i]));
            p.leftMargin = i == 0 ? 0 : dp(3);
            wave.addView(bar, p);
        }
        return wave;
    }

    private void stopPlayback() {
        if (player != null) {
            try { player.stop(); player.release(); } catch (Exception ignored) {}
            player = null;
        }
        int rest = playingFg != 0 ? playingFg
                : BubbleStyle.textColor(this, t, false);
        if (playingIcon != null) {
            playingIcon.setBackground(null);
            playingIcon.setImageDrawable(Icons.of(this, Icons.PLAY, rest));
        }
        if (playingWave != null) {
            for (int i = 0; i < playingWave.getChildCount(); i++) {
                playingWave.getChildAt(i).setBackground(Ui.round(
                        Ui.withAlpha(rest, 0x66), dp(2)));
            }
        }
        playingIcon = null;
        playingWave = null;
        playingFg = 0;
    }

    private void stopTts() {
        if (ttsPlayer != null) {
            try { ttsPlayer.stop(); ttsPlayer.release(); }
            catch (Exception ignored) {}
            ttsPlayer = null;
        }
        ttsPlayingKey = "";
    }

    /** Tap "听她说": render her exact words with BreezeBlue and play them. */
    private void speakHerText(final String words) {
        final String text = words == null ? "" : words.trim();
        if (text.length() == 0) return;
        final String key = ttsKey(text);
        if (key.equals(ttsPlayingKey) && ttsPlayer != null) {
            stopTts();
            return;
        }
        stopTts();
        File dir = new File(getFilesDir(), "tts");
        if (!dir.exists()) dir.mkdirs();
        final File mp3 = new File(dir, key + ".mp3");
        if (mp3.exists() && mp3.length() > 0) {
            playTts(mp3, key);
            return;
        }
        toast("语音正在生成中...");
        JSONObject payload = new JSONObject();
        try { payload.put("text", text).put("conv_id", convId); } catch (Exception ignored) { return; }
        ChatClient.postForBytes(Store.url(this), Store.key(this),
                "/api/v1/tts", payload, new ChatClient.BytesCallback() {
            @Override public void onDone(byte[] audio) {
                if (isFinishing() || isDestroyed()) return;
                if (!saveAudioAtomic(mp3, audio)) {
                    toast("音频没存下来");
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!isFinishing() && !isDestroyed()) playTts(mp3, key);
                    }
                });
            }
            @Override public void onError(String m) {
                if (!isFinishing() && !isDestroyed()) toast("没录出来：" + m);
            }
        });
    }

    private void playTts(final File mp3, final String key) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread(new Runnable() {
                @Override public void run() { playTts(mp3, key); }
            });
            return;
        }
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(mp3.getAbsolutePath());
            mp.setAudioStreamType(android.media.AudioManager.STREAM_MUSIC);
            mp.prepare();
            mp.start();
            ttsPlayer = mp;
            ttsPlayingKey = key;
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer m) {
                    if (key.equals(ttsPlayingKey)) stopTts();
                }
            });
        } catch (Exception e) {
            stopTts();
            toast("这段语音放不出来");
        }
    }

    /** Drop this line's cached mp3 and synthesise it again from its exact words. */
    private void regenerateVoice(final String text) {
        final String key = ttsKey(text);
        File dir = new File(getFilesDir(), "tts");
        File mp3 = new File(dir, key + ".mp3");
        if (mp3.exists() && !mp3.delete()) {
            toast("旧语音没删掉，再试一次");
            return;
        }
        stopTts();
        toast("正在重新生成语音…");
        ensureTtsFile(text, new TtsReady() {
            @Override public void onReady(File f) {
                playTts(f, key);
            }
        });
    }

    /** Fetch (or reuse the cached) BreezeBlue mp3 for one line of her words. */
    private interface TtsReady { void onReady(File f); }

    private String ttsKey(String text) {
        // Include the role, mood, voice prompt and TTS model: editing a
        // persona's voice or mood must never replay a stale cached mp3.
        String who = PersonaCard.whoFor(this, convId);
        String mood = "calm", voice = "";
        try {
            mood = LocalData.moodGet(this, who).optString("mood", "calm");
            JSONObject card = PersonaCard.byConv(this, convId);
            if (card != null) voice = card.optString("voice_prompt", "").trim();
        } catch (Exception ignored) {}
        // Include convId so the same sentence in two conversations never
        // shares a cached mp3 generated under a different room's context.
        String seed = convId + "|" + text + "|" + who + "|" + mood + "|" + voice
                + "|" + LocalVoice.ttsModel(this)
                + "|" + VoiceProtocol.resolve(this)
                + "|" + LocalVoice.ttsVoice(this, who);
        return UUID.nameUUIDFromBytes(
                seed.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                .toString();
    }

    private void ensureTtsFile(final String text, final TtsReady cb) {
        final String key = ttsKey(text);
        File dir = new File(getFilesDir(), "tts");
        if (!dir.exists()) dir.mkdirs();
        final File mp3 = new File(dir, key + ".mp3");
        if (mp3.exists() && mp3.length() > 0) {
            cb.onReady(mp3);
            return;
        }
        JSONObject payload = new JSONObject();
        try { payload.put("text", text).put("conv_id", convId); } catch (Exception ignored) { return; }
        ChatClient.postForBytes(Store.url(this), Store.key(this),
                "/api/v1/tts", payload, new ChatClient.BytesCallback() {
            @Override public void onDone(byte[] audio) {
                if (isFinishing() || isDestroyed()) return;
                if (!saveAudioAtomic(mp3, audio)) {
                    toast("音频没存下来");
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!isFinishing() && !isDestroyed()) cb.onReady(mp3);
                    }
                });
            }
            @Override public void onError(String m) {
                if (!isFinishing() && !isDestroyed()) toast("没录出来：" + m);
            }
        });
    }

    /**
     * Her plain-text reply is drawn as a voice bar, not a text bubble. The
     * gateway has already synthesised these exact words with BreezeBlue the
     * moment they landed (cached by text), so a tap plays straight away.
     * "转文字" reveals the original sentence in small type only on demand.
     */
    private void addHerVoiceBubble(final String words, long ts, boolean animate) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP | Gravity.START);
        row.setPadding(0, dp(5), 0, dp(5));
        row.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.START);
        col.addView(herVoiceCard(words));

        if (lastTs == 0 || ts - lastTs >= TIME_GAP)
            drawTarget().addView(dayDivider(ts));
        lastTs = ts;

        View avatar = herAvatar(AVATAR_DP, t.primary);
        LinearLayout.LayoutParams ap =
                (LinearLayout.LayoutParams) avatar.getLayoutParams();
        ap.rightMargin = dp(8);
        avatar.setLayoutParams(ap);
        row.addView(avatar);
        row.addView(col);
        drawTarget().addView(row);
        lastAddedRow = row;
        if (!bulkLoading && animate) Ui.animIn(row, this);
    }

    private View herVoiceCard(final String words) {
        // The glyph and wave carry the theme accent, not the bubble's dark
        // text colour — on a pale bubble they must read as a themed voice bar
        // both at rest and while playing (see playVoice/stopPlayback).
        final int accent = t.primary;
        final String text = words == null ? "" : words;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(BubbleStyle.bubble(this, t, false, dp(14), dp(4)));

        // One compact row: play glyph + wave + duration + "转文字". No extra
        // caption line, so the bar keeps the same height as a normal bubble.
        LinearLayout playRow = new LinearLayout(this);
        playRow.setOrientation(LinearLayout.HORIZONTAL);
        playRow.setGravity(Gravity.CENTER_VERTICAL);
        playRow.setPadding(dp(14), dp(9), dp(14), dp(9));
        // Drawn play glyph + waveform bars + duration, no PNG decorations.
        final ImageView glyph = new ImageView(this);
        glyph.setScaleType(ImageView.ScaleType.FIT_CENTER);
        glyph.setImageDrawable(Icons.of(this, Icons.PLAY, accent));
        playRow.addView(glyph, new LinearLayout.LayoutParams(dp(26), dp(26)));
        final LinearLayout wave = voiceWave(accent);
        playRow.addView(wave, new LinearLayout.LayoutParams(dp(62), dp(24)));
        long estimate = Math.max(1000L, text.length() * 230L);
        TextView clock = Ui.text(this, ChatMedia.humanDuration(estimate),
                11, accent, true);
        playRow.addView(clock);

        card.addView(playRow);
        playRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ensureTtsFile(text, new TtsReady() {
                    @Override public void onReady(File f) {
                        playVoice(f, glyph, wave, accent);
                    }
                });
            }
        });
        Ui.press(playRow);

        final TextView reveal = Ui.text(this, text, 12, t.subText, false);
        reveal.setPadding(dp(14), dp(1), dp(14), dp(9));
        reveal.setVisibility(View.GONE);
        card.addView(reveal);
        // The play row is clickable (tap = play), so it swallows a long press
        // before the card ever sees it — that's why pressing on the wave or
        // duration did nothing. Share ONE listener across both: a long press
        // anywhere (glyph, wave, duration, or the revealed text) opens the
        // same 转文字/复制 menu, while a short tap still just plays.
        View.OnLongClickListener voiceLongPress = new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                final boolean opening = reveal.getVisibility() == View.GONE;
                BubbleMenu.show(ChatActivity.this, t, card,
                        new int[] { Icons.SELECT, Icons.COPY, Icons.REFRESH },
                        new BubbleMenu.Action[] {
                            new BubbleMenu.Action() {
                                @Override public void run() {
                                    reveal.setVisibility(opening
                                            ? View.VISIBLE : View.GONE);
                                }
                            },
                            new BubbleMenu.Action() {
                                @Override public void run() {
                                    copyMessage(text);
                                }
                            },
                            new BubbleMenu.Action() {
                                @Override public void run() {
                                    regenerateVoice(text);
                                }
                            },
                        });
                return true;
            }
        };
        card.setOnLongClickListener(voiceLongPress);
        playRow.setOnLongClickListener(voiceLongPress);
        return card;
    }

    // ------------------------------------------------------------- files
    private void pickFile() {
        // A sheet is about to rise; the pad must be gone in this frame,
        // not still falling behind it.
        if (emojiOpen) hideEmojiPadFast();
        FileDialog.offer(this, t, new FileDialog.Pick() {
            @Override public void onPick(Uri uri, String name) {
                onFilePicked(uri, name);
            }
        });
    }

    private void onFilePicked(final Uri uri, final String name) {
        if (uri == null) return;
        if (sending || ChatBus.isBusy()) {
            toast("上一条还没回完");
            return;
        }
        toast("正在读取文件…");
        // A 40 MB copy on the UI thread would freeze the composer; the file
        // is copied off-thread and only the bubble is painted back on it.
        new Thread(new Runnable() {
            @Override public void run() {
                final File f;
                try {
                    f = ChatMedia.save(ChatActivity.this, uri, name);
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            toast("文件没读出来："
                                    + String.valueOf(e.getMessage()));
                        }
                    });
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() { finishFileSend(f, name); }
                });
            }
        }).start();
    }

    private void finishFileSend(File f, String name) {
        String stored = f.getName();
        long size = f.length();
        String token = ChatMedia.fileToken(size, stored, name);
        Store.appendMessage(this, convId, true, token, "", null,
                System.currentTimeMillis(), null);
        Store.touchConversation(this, convId, "[文件] " + name);
        syncFromStore();
        scrollToBottom();

        // The gateway only carries text, so the phone extracts what she can
        // read and sends that as the turn. The original bytes are uploaded
        // too (best effort) so the file really does reach the server.
        // Images go through the same attachment channel as photos from the
        // album, so she actually SEES the picture instead of a file name.
        byte[] asImage = null;
        if (ChatMedia.isImage(name) && size <= 5L * 1024 * 1024) {
            try {
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                java.io.ByteArrayOutputStream bos =
                        new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                in.close();
                asImage = bos.toByteArray();
            } catch (Exception ignored) {}
        }
        final byte[] imageBytes = asImage;
        if (imageBytes == null) uploadFileForHer(f, name);
        String body = ChatMedia.isTextual(name)
                ? ChatMedia.readText(f, 6000) : "";
        final String aiText;
        if (imageBytes != null) {
            aiText = "【我发来一张图片：" + name + "（"
                    + ChatMedia.humanSize(size) + "）】"
                    + "看看这张图，用你自己的话回我。";
        } else if (body.trim().length() > 0) {
            aiText = "【我发来一个文件：" + name + "（"
                    + ChatMedia.humanSize(size) + "）】\n"
                    + body + "\n\n"
                    + "（以上是文件内容，读完用你自己的话回我，别整段复述）";
        } else {
            aiText = "【我发来一个文件：" + name + "（"
                    + ChatMedia.humanSize(size) + "）】"
                    + "手机上没法把这个格式解析成文字，"
                    + "你先记下我发过这个文件，再回我一句。";
        }
        if (sending || ChatBus.isBusy()) {
            toast("文件已发下，等上一条回完再让她读");
            return;
        }
        sendFileToBot(aiText, imageBytes);
    }

    private void uploadFileForHer(final File f, final String name) {
        if (f.length() > 2L * 1024 * 1024) return;
        new Thread(new Runnable() {
            @Override public void run() { doUploadFileForHer(f, name); }
        }).start();
    }

    private void doUploadFileForHer(File f, String name) {
        try {
            if (f.length() > 2L * 1024 * 1024) return;
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            java.io.ByteArrayOutputStream bos =
                    new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            ChatClient.uploadBytes(Store.url(this), Store.key(this),
                    "/api/v1/file", bos.toByteArray(), name,
                    ChatMedia.mime(name), new ChatClient.UploadCallback() {
                        @Override public void onDone(String s) {}
                        @Override public void onError(String m) {}
                    });
        } catch (Exception ignored) {}
    }

    private void sendFileToBot(String aiText, byte[] imageBytes) {
        failed = false;
        lastText = "";
        sending = true;
        setSendEnabled(false);
        sendStart = System.currentTimeMillis();
        setOnline("正在读文件…");
        // No placeholder typing bubble — status line only, real reply appears
        // as its own bubble when it lands.
        currentBot = null;
        botRow = null;
        scrollToBottom();
        ChatBus.send(getApplicationContext(), convId, aiText, imageBytes);
    }

    private void openSentFile(File f, String name) {
        if (f == null || !f.exists()) {
            toast("文件已经不在了");
            return;
        }
        if (ChatMedia.isTextual(name)) { showTextFile(f, name); return; }
        if (ChatMedia.isImage(name)) { showImageFile(f); return; }
        if (ChatMedia.isVideoName(name)) { showVideoFile(f); return; }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.fromFile(f), ChatMedia.mime(name));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (Exception e) {
            toast("没有能打开这个格式的应用");
        }
    }

    private void showTextFile(File f, String name) {
        String body = ChatMedia.readText(f, 20000);
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Glass.menuGlass(this, t, Ui.dockR(this)));
        card.setPadding(dp(16), dp(14), dp(16), dp(16));
        TextView title = Ui.text(this, name, 14, t.text, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        card.addView(title);
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        TextView tv = Ui.text(this, body, 12, t.subText, false);
        tv.setTextIsSelectable(true);
        sv.addView(tv);
        card.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(320)));
        TextView close = Ui.pill(this, "关闭", t.inputBg, t.primary, 12, 7, 10);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.gravity = Gravity.END;
        cp.topMargin = dp(10);
        card.addView(close, cp);
        d.setContentView(card);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(0));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            Ui.immersiveDialog(w, this);
            Glass.blurWindow(w, this);
            w.setDimAmount(0.55f);
        }
        card.setScaleX(0.9f);
        card.setScaleY(0.9f);
        card.setAlpha(0f);
        d.show();
        // The window only exists once shown; without an explicit width the
        // card collapses to a narrow strip around the wrapping text.
        if (w != null) {
            int width = (int) (getResources().getDisplayMetrics().widthPixels
                    * 0.86f);
            w.setLayout(Math.min(width, dp(560)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        card.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(220)
                .setInterpolator(
                        new android.view.animation.OvershootInterpolator(1.1f))
                .start();
    }

    private void showImageFile(final File f) {
        try {
            android.graphics.BitmapFactory.Options o =
                    new android.graphics.BitmapFactory.Options();
            o.inSampleSize = 2;
            android.graphics.Bitmap bm =
                    android.graphics.BitmapFactory.decodeFile(
                            f.getAbsolutePath(), o);
            if (bm == null) throw new Exception("decode");
            final Dialog d = new Dialog(this,
                    android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            final FrameLayout box = new FrameLayout(this);
            box.setBackgroundColor(0xFF000000);
            View iv = new PhotoZoomView(this, bm,
                    new PhotoZoomView.OnTap() {
                @Override public void onSingleTap(float x, float y) {
                    photoCloseAnim(d, box);
                }
            });
            box.addView(iv, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            TextView save = Ui.pill(this, "保存", 0xBB333333, 0xFFFFFFFF, 13, 10);
            FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END);
            sp.topMargin = dp(12);
            sp.rightMargin = dp(14);
            save.setLayoutParams(sp);
            save.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    requestSaveImage(f, f.getName());
                }
            });
            box.addView(save);
            View.OnClickListener close = new View.OnClickListener() {
                @Override public void onClick(View v) {
                    photoCloseAnim(d, box);
                }
            };
            box.setOnClickListener(close);
            d.setContentView(box);
            showPhotoDialog(d, box);
        } catch (Exception e) {
            toast("这张图打不开");
        }
    }

    // ---------------------------------------------------------- save & video
    private Runnable pendingSave;

    private void requestSaveImage(final File f, final String name) {
        requestSave(false, f, name);
    }

    private void requestSaveVideo(final File f, final String name) {
        requestSave(true, f, name);
    }

    /** Save into the system gallery folders, asking for legacy write access if needed. */
    private void requestSave(final boolean video, final File f, final String name) {
        Runnable job = new Runnable() {
            @Override public void run() {
                if (video) MediaSave.saveVideo(ChatActivity.this, f, name);
                else MediaSave.saveImage(ChatActivity.this, f, name);
            }
        };
        if (MediaSave.needsPermission(this)) {
            pendingSave = job;
            try {
                requestPermissions(MediaSave.writePermission(), MediaSave.REQ_WRITE);
            } catch (Exception e) {
                pendingSave = null;
                toast("无法申请保存权限：" + e.getMessage());
            }
        } else {
            job.run();
        }
    }

    private void showVideoFile(File f) { showVideoPlayer(f, ""); }

    /** Play a generated [VIDEO] clip with a save button. */
    private void showVideo(String mp4Name, String coverName) {
        showVideoPlayer(ChatMedia.generated(this, mp4Name), "");
    }

    private void showVideoPlayer(final File f, String coverPath) {
        if (f == null || !f.exists()) {
            toast("视频在本机已经找不到了");
            return;
        }
        final Dialog d = new Dialog(this,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        final FrameLayout box = new FrameLayout(this);
        box.setBackgroundColor(0xFF000000);
        final android.widget.VideoView vv = new android.widget.VideoView(this);
        vv.setVideoURI(Uri.fromFile(f));
        android.widget.MediaController mc = new android.widget.MediaController(this);
        mc.setAnchorView(vv);
        vv.setMediaController(mc);
        box.addView(vv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        TextView save = Ui.pill(this, "保存", 0xBB333333, 0xFFFFFFFF, 13, 10);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        sp.topMargin = Ui.statusBarHeight(this) + dp(12);
        sp.rightMargin = dp(14);
        save.setLayoutParams(sp);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                requestSaveVideo(f, f.getName());
            }
        });
        box.addView(save);

        TextView tip = Ui.text(this, "点击空白处关闭", 11, 0xCCFFFFFF, false);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, 0, 0, dp(28));
        tip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        box.addView(tip, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });

        d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface di) {
                try { vv.stopPlayback(); } catch (Exception ignored) {}
            }
        });
        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
            w.setBackgroundDrawableResource(android.R.color.black);
            blackSystemBars(w);
        }
        d.show();
        try { vv.start(); } catch (Exception ignored) {}
    }

    // ---------------------------------------------------------- media bubbles
    /** A voice note or a file card, drawn as one ordinary chat row. */
    private void addMediaBubble(boolean mine, String token, long ts) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP | (mine ? Gravity.END : Gravity.START));
        row.setPadding(0, dp(5), 0, dp(5));
        row.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(mine ? Gravity.END : Gravity.START);
        col.addView(ChatMedia.isVoice(token) ? voiceCard(mine, token)
                : ChatMedia.isVideo(token) ? videoCard(mine, token)
                : fileCard(mine, token));
        if (lastTs == 0 || ts - lastTs >= TIME_GAP)
            drawTarget().addView(dayDivider(ts));
        lastTs = ts;
        View avatar;
        if (mine) {
            avatar = Avatar.makeUser(this, t, AVATAR_DP);
            avatar.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showMyProfileMenu(); }
            });
            Ui.press(avatar);
        } else {
            avatar = herAvatar(AVATAR_DP, t.primary);
        }
        LinearLayout.LayoutParams ap =
                (LinearLayout.LayoutParams) avatar.getLayoutParams();
        if (mine) ap.leftMargin = dp(8); else ap.rightMargin = dp(8);
        avatar.setLayoutParams(ap);
        if (mine) { row.addView(col); row.addView(avatar); }
        else { row.addView(avatar); row.addView(col); }
        drawTarget().addView(row);
        lastAddedRow = row;
        if (!bulkLoading) Ui.animIn(row, this);
    }

    /** A generated video bubble: cover, play glyph and a direct save button. */
    private View videoCard(final boolean mine, String token) {
        final String[] p = ChatMedia.videoParts(token);
        final String mp4 = p == null ? "" : p[0];
        final String cover = p == null ? "" : p[1];
        final FrameLayout card = new FrameLayout(this);
        card.setBackground(BubbleStyle.bubble(this, t, mine, dp(13), dp(4)));
        card.setPadding(dp(3), dp(3), dp(3), dp(3));
        int w = dp(190), h = dp(140);
        card.setLayoutParams(new LinearLayout.LayoutParams(w, h));

        final ImageView poster = new ImageView(this);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setBackgroundColor(Ui.withAlpha(t.subText, 0x18));
        card.addView(poster, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        if (cover.length() > 0) {
            PHOTO_EXEC.execute(new Runnable() {
                @Override public void run() {
                    final Bitmap b = loadThumb(cover);
                    if (b == null) return;
                    runOnUiThread(new Runnable() {
                        @Override public void run() { poster.setImageBitmap(b); }
                    });
                }
            });
        }
        TextView play = Ui.text(this, "▶", 22, 0xFFFFFFFF, true);
        play.setGravity(Gravity.CENTER);
        play.setBackground(Ui.round(0x99000000, dp(18)));
        play.setPadding(dp(10), dp(4), dp(10), dp(4));
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        play.setLayoutParams(plp);
        card.addView(play);

        TextView save = Ui.pill(this, "保存", 0xBB333333, 0xFFFFFFFF, 11, 7);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        slp.rightMargin = dp(7);
        slp.bottomMargin = dp(7);
        save.setLayoutParams(slp);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                File f = ChatMedia.generated(ChatActivity.this, mp4);
                if (f == null || !f.exists()) toast("视频在本机已经找不到了");
                else requestSaveVideo(f, mp4);
            }
        });
        card.addView(save);

        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showVideo(mp4, cover); }
        });
        Ui.press(card);
        return card;
    }

    private View voiceCard(final boolean mine, String token) {
        final String[] p = ChatMedia.voiceParts(token);
        long dur = 0;
        try { dur = Long.parseLong(p == null ? "0" : p[1]); }
        catch (Exception ignored) {}
        final String stored = p == null ? "" : p[0];
        final int fg = BubbleStyle.textColor(this, t, mine);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(BubbleStyle.bubble(this, t, mine, dp(14), dp(4)));
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        card.setMinimumWidth(dp(116));

        // Drawn play glyph + waveform bars + duration, no PNG decorations.
        final ImageView glyph = new ImageView(this);
        glyph.setScaleType(ImageView.ScaleType.FIT_CENTER);
        glyph.setImageDrawable(Icons.of(this, Icons.PLAY, fg));
        card.addView(glyph, new LinearLayout.LayoutParams(dp(26), dp(26)));

        final LinearLayout wave = voiceWave(fg);
        card.addView(wave, new LinearLayout.LayoutParams(dp(62), dp(24)));
        TextView clock = Ui.text(this, ChatMedia.humanDuration(dur),
                12, fg, true);
        card.addView(clock);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                playVoice(ChatMedia.voice(ChatActivity.this, stored),
                        glyph, wave, fg);
            }
        });
        Ui.press(card);
        return card;
    }

    private View fileCard(final boolean mine, String token) {
        String[] p = ChatMedia.fileParts(token);
        final String stored = p == null ? "" : p[0];
        final String name = p == null ? "文件" : p[1];
        long size = 0;
        try { size = Long.parseLong(p == null ? "0" : p[2]); }
        catch (Exception ignored) {}
        int fg = BubbleStyle.textColor(this, t, mine);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(BubbleStyle.bubble(this, t, mine, dp(14), dp(4)));
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        card.setMinimumWidth(dp(180));
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(Icons.of(this, Icons.FILE, fg));
        card.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(10), 0, dp(6), 0);
        TextView n = Ui.text(this, name, 13, fg, true);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        n.setMaxWidth(screenWidth - dp(150));
        texts.addView(n);
        TextView s = Ui.text(this, ChatMedia.humanSize(size)
                + " · 点开看", 10, Ui.withAlpha(fg, 0xB0), false);
        texts.addView(s);
        card.addView(texts, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openSentFile(ChatMedia.file(ChatActivity.this, stored), name);
            }
        });
        Ui.press(card);
        return card;
    }

    /** 指令: user-editable shortcuts. Tap to fill, pencil to edit, cross to delete. */
    private void showCommands() {
        final Dialog d = new Dialog(this,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        // The edit / add prompts open only AFTER this sheet has landed, so the
        // two dialogs never overlap. Any other exit leaves this slot empty.
        final Runnable[] afterDismiss = new Runnable[1];
        d.setOnDismissListener(
                new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(
                    android.content.DialogInterface di) {
                if (afterDismiss[0] == null) return;
                Runnable r = afterDismiss[0];
                afterDismiss[0] = null;
                // The sheet can still be falling when the screen goes away;
                // showing a dialog on a dead activity throws BadToken.
                if (isFinishing() || isDestroyed()) return;
                r.run();
            }
        });
        d.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
            @Override public boolean onKey(android.content.DialogInterface di,
                                           int code, android.view.KeyEvent ev) {
                if (code == android.view.KeyEvent.KEYCODE_BACK
                        && ev.getAction() == android.view.KeyEvent.ACTION_UP) {
                    GalleryDialog.slideOut(d);
                    return true;
                }
                return false;
            }
        });
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Glass.card(this, t, dp(16)));
        card.setPadding(dp(16), dp(14), dp(16), dp(16));
        card.addView(Ui.text(this, "快捷指令", 16, t.text, true));
        TextView sub = Ui.text(this, "点一句填进输入框，点铅笔可以改", 11,
                t.subText, false);
        sub.setPadding(0, dp(4), 0, dp(8));
        card.addView(sub);
        final LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(rows);
        card.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(250)));

        final Runnable[] render = new Runnable[1];
        render[0] = new Runnable() {
            @Override public void run() {
                rows.removeAllViews();
                final java.util.List<String> cmds =
                        Store.commands(ChatActivity.this);
                for (int i = 0; i < cmds.size(); i++) {
                    final int idx = i;
                    final String value = cmds.get(i);
                    LinearLayout line = new LinearLayout(ChatActivity.this);
                    line.setOrientation(LinearLayout.HORIZONTAL);
                    line.setGravity(Gravity.CENTER_VERTICAL);
                    line.setPadding(0, dp(6), 0, dp(6));
                    TextView label = Ui.text(ChatActivity.this, value,
                            13, t.text, false);
                    label.setSingleLine(true);
                    label.setEllipsize(TextUtils.TruncateAt.END);
                    line.addView(label, new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                    ImageView edit = new ImageView(ChatActivity.this);
                    edit.setImageDrawable(Icons.of(ChatActivity.this,
                            Icons.RENAME, t.primary));
                    edit.setPadding(dp(6), dp(6), dp(6), dp(6));
                    line.addView(edit, new LinearLayout.LayoutParams(
                            dp(32), dp(32)));
                    ImageView del = new ImageView(ChatActivity.this);
                    del.setImageDrawable(Icons.of(ChatActivity.this,
                            Icons.DELETE, t.subText));
                    del.setPadding(dp(6), dp(6), dp(6), dp(6));
                    line.addView(del, new LinearLayout.LayoutParams(
                            dp(32), dp(32)));
                    label.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            input.setText(value);
                            input.setSelection(value.length());
                            input.requestFocus();
                            GalleryDialog.slideOut(d);
                        }
                    });
                    edit.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            afterDismiss[0] = new Runnable() {
                                @Override public void run() {
                                    Dialogs.prompt(ChatActivity.this, t,
                                            "改这句指令", value, "写一句常用话",
                                            new Dialogs.Text() {
                                                @Override public void onText(
                                                        String s) {
                                                    if (s.length() == 0) return;
                                                    cmds.set(idx, s);
                                                    Store.saveCommands(
                                                            ChatActivity.this,
                                                            cmds);
                                                    showCommands();
                                                }
                                            });
                                }
                            };
                            GalleryDialog.slideOut(d);
                        }
                    });
                    del.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            cmds.remove(idx);
                            Store.saveCommands(ChatActivity.this, cmds);
                            render[0].run();
                        }
                    });
                    rows.addView(line);
                    rows.addView(Ui.divider(ChatActivity.this, t.border, 1));
                }
            }
        };
        render[0].run();

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(0, dp(10), 0, 0);
        TextView add = Ui.pill(this, "＋ 新增", t.inputBg, t.primary, 12, 7, 10);
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                afterDismiss[0] = new Runnable() {
                    @Override public void run() {
                        Dialogs.prompt(ChatActivity.this, t, "新增快捷指令", "",
                                "写一句常用话", new Dialogs.Text() {
                                    @Override public void onText(String s) {
                                        if (s.length() == 0) return;
                                        java.util.List<String> cmds =
                                                Store.commands(ChatActivity.this);
                                        cmds.add(s);
                                        Store.saveCommands(
                                                ChatActivity.this, cmds);
                                        showCommands();
                                    }
                                });
                    }
                };
                GalleryDialog.slideOut(d);
            }
        });
        foot.addView(add);
        TextView reset = Ui.pill(this, "恢复默认", t.inputBg, t.subText, 12, 7, 10);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.leftMargin = dp(8);
        reset.setLayoutParams(rp);
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.resetCommands(ChatActivity.this);
                render[0].run();
            }
        });
        foot.addView(reset);
        TextView close = Ui.pill(this, "关闭", t.inputBg, t.subText, 12, 7, 10);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(8);
        close.setLayoutParams(clp);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { GalleryDialog.slideOut(d); }
        });
        foot.addView(close);
        card.addView(foot);

        // Exactly the album / file sheet: a rounded plate resting on the
        // bottom edge, a transparent window, the shared rise-and-fall
        // animation, and the same dim behind it.
        FrameLayout shell = new FrameLayout(this);
        int edge = dp(8);
        shell.setPadding(edge, Ui.statusBarHeight(this) + edge, edge, edge);
        shell.addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));
        // 点面板外的空白就收回去，和相册、文件面板一致。
        shell.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { GalleryDialog.slideOut(d); }
        });
        // The card itself must swallow taps, or a tap on its padding would
        // bubble up to the shell and close the sheet.
        card.setClickable(true);
        d.setContentView(shell, new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(0x00000000));
            d.getWindow().setWindowAnimations(R.style.GallerySheetAnim);
            android.view.WindowManager.LayoutParams lp =
                    d.getWindow().getAttributes();
            lp.dimAmount = 0.32f;
            d.getWindow().setAttributes(lp);
            d.getWindow().addFlags(android.view.WindowManager.LayoutParams
                    .FLAG_DIM_BEHIND);
            Ui.immersiveDialog(d.getWindow(), this);
            Glass.blurWindow(d.getWindow(), this);
        }
        d.show();
    }

    private void toggleEmoji() { setEmoji(!emojiOpen); }

    /** Open or close the pad, keeping {@link #emojiOpen} the single source. */
    private void setEmoji(boolean open) {
        if (!open) { slideEmojiOut(); return; }
        if (emojiOpen) return;
        clearTextSelection();
        emojiOpen = true;
        if (emojiStickerTab) fillStickerGrid();
        // A pad that was still falling must not resume from mid-slide.
        emojiPanel.animate().cancel();
        emojiPanel.setTranslationY(0f);
        // On the inset path nothing else has to move: the pad is exactly
        // the IME's height and takes over the padding in this same pass.
        // The older path freezes the window instead (see onCreate).
        if (!imeInsetsMode) {
            setAdjustMode(
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        }
        applyEmojiHeight();
        emojiPanel.setVisibility(View.VISIBLE);
        emojiPanel.setAlpha(0f);
        emojiPanel.animate().alpha(1f).setDuration(140).withLayer().start();
        setPad(0);
        // Opening the pad changes the chat viewport: pull any messages that
        // landed while the pad was closed and pin to the newest row.
        syncFromStore();
        scrollToBottom();
        emojiPanel.post(new Runnable() {
            @Override public void run() {
                syncFromStore();
                scrollToBottom();
            }
        });
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        }
    }

    /**
     * Let the pad fall away under its own weight — the same gesture the album
     * and file sheets use — instead of blinking out (and, on BACK, instead of
     * closing the whole conversation).
     */
    private void slideEmojiOut() {
        if (emojiPanel == null || !emojiOpen) return;
        emojiOpen = false;
        emojiPanel.animate().cancel();
        emojiPanel.setAlpha(1f);
        emojiPanel.setTranslationY(0f);
        final int h = emojiPanel.getHeight();
        emojiPanel.animate()
                .translationY(h > 0 ? h : dp(300))
                .alpha(0.70f)
                .setDuration(230)
                .setInterpolator(
                        new android.view.animation.AccelerateInterpolator(1.5f))
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        emojiPanel.animate().cancel();
                        emojiPanel.setAlpha(1f);
                        emojiPanel.setTranslationY(0f);
                        emojiPanel.setVisibility(View.GONE);
                        // Hand the space back to the padding the IME was using.
                        setPad(lastIme);
                        if (!imeInsetsMode) {
                            setAdjustMode(WindowManager.LayoutParams
                                    .SOFT_INPUT_ADJUST_RESIZE);
                        }
                    }
                }).start();
    }

    /** Swap the soft-input adjust mode without stacking window updates. */
    private void setAdjustMode(int mode) {
        try {
            Window w = getWindow();
            if (w == null) return;
            WindowManager.LayoutParams lp = w.getAttributes();
            if ((lp.softInputMode & 0xF0) == mode) return;
            lp.softInputMode = mode
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED;
            w.setAttributes(lp);
        } catch (Exception ignored) {
        }
    }

    /** Bottom padding, the extra room the composer is lifted by. */
    private void setPad(int px) {
        if (rootView == null || kbPadded == px) return;
        kbPadded = px;
        rootView.setPadding(rootView.getPaddingLeft(), rootView.getPaddingTop(),
                rootView.getPaddingRight(), px);
    }

    /** Give the pad exactly the IME's height so the two can trade places. */
    private void applyEmojiHeight() {
        if (emojiPanel == null) return;
        int h = kbHeight > dp(150) ? kbHeight : dp(300);
        android.view.ViewGroup.LayoutParams lp = emojiPanel.getLayoutParams();
        if (lp == null || lp.height == h) return;
        lp.height = h;
        emojiPanel.setLayoutParams(lp);
    }

    /** Pad → keyboard, for a tap on the field while the pad is showing. */
    private void closeEmojiAndType() {
        // A tap on the field IS the request to type.
        input.requestFocus();
        if (emojiOpen) {
            // The pad's height returns to the padding in this same pass, so
            // the list is exactly as tall as it was a frame ago; the keyboard
            // then rises into the space that was already reserved for it.
            hideEmojiPad();
            setPad(kbHeight > 0 ? kbHeight : dp(300));
            if (!imeInsetsMode) {
                setAdjustMode(
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            }
        }
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
        // Explicit tap request: flags=0 shows now, no ALWAYS_HIDDEN race.
        if (imm != null) imm.showSoftInput(input, 0);
        verifyImeArrived();
    }

    /**
     * Immediate close for paths that open something else in the same frame
     * (file sheet, keyboard). A 230ms fall would overlap their own rise and
     * bring back the pad/keyboard jitter this screen spent versions fixing.
     */
    private void hideEmojiPadFast() {
        hideEmojiPad();
        setPad(lastIme);
        if (!imeInsetsMode) {
            setAdjustMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    /**
     * A tap on the chat area closes whatever is covering it: the emoji pad
     * falls away, or the keyboard drops. Only one of them is ever up.
     */
    private void dismissInputs() {
        if (emojiOpen) { slideEmojiOut(); return; }
        if (kbPadded > dp(120) || lastIme > dp(120)) putKeyboardAway();
    }

    /** Put the emoji pad away without touching the keyboard. */
    private void hideEmojiPad() {
        emojiOpen = false;
        if (emojiPanel != null) {
            emojiPanel.animate().cancel();
            emojiPanel.setAlpha(1f);
            emojiPanel.setTranslationY(0f);
            emojiPanel.setVisibility(View.GONE);
        }
    }

    /**
     * Drop the keyboard when the reader starts dragging the history. Focus
     * goes too, so the caret stops blinking in a field nobody is typing in.
     */
    private void putKeyboardAway() {
        if (input == null) return;
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        }
        if (input.hasFocus()) input.clearFocus();
    }

    private void insertEmoji(String e) {
        Editable ed = input.getText();
        int start = input.getSelectionStart();
        int end = input.getSelectionEnd();
        if (start < 0 || end < 0) {
            start = end = ed.length();
        }
        int a = Math.min(start, end);
        int b = Math.max(start, end);
        ed.replace(a, b, e);
    }

    private void backspace() {
        Editable ed = input.getText();
        int start = input.getSelectionStart();
        int end = input.getSelectionEnd();
        if (start < 0 || end < 0) {
            start = end = ed.length();
        }
        int a = Math.min(start, end);
        int b = Math.max(start, end);
        if (a == b && a > 0) a--;
        if (a > 0 && a < ed.length()
                && Character.isLowSurrogate(ed.charAt(a))
                && Character.isHighSurrogate(ed.charAt(a - 1))) {
            a--;
        }
        if (b > a) ed.delete(a, b);
    }

    // ------------------------------------------------------------ empty state
    private void showEmpty() {
        if (msgList.getChildCount() == 0) {
            emptyView = buildEmptyView();
            msgList.addView(emptyView);
        }
    }

    private void hideEmpty() {
        if (emptyView != null && emptyView.getParent() == msgList) {
            msgList.removeView(emptyView);
            emptyView = null;
        }
    }

    private View buildEmptyView() {
        LinearLayout e = new LinearLayout(this);
        e.setOrientation(LinearLayout.VERTICAL);
        e.setGravity(Gravity.CENTER_HORIZONTAL);
        e.setPadding(dp(20), dp(34), dp(20), dp(16));
        e.addView(herAvatar(62, t.primary));

        TextView greet = Ui.text(this, "开始聊天吧！", 17, t.text, true);
        greet.setGravity(Gravity.CENTER);
        greet.setPadding(0, dp(16), 0, dp(4));
        e.addView(greet);
        return e;
    }

    // --------------------------------------------------------------- messages
    private void restoreHistory() {
        // Older builds could store one turn twice; tidy it before drawing, so
        // reopening an old chat does not replay the broken record.
        Store.repairRepeats(this, convId);
        final JSONArray arr = Store.messages(this, convId);
        // Claim the whole transcript up front: this method paints every row
        // itself (newest screenful now, the rest in the deferred pass), so a
        // reply landing mid-paint must not append a second copy.
        markDrawn();
        if (arr.length() == 0) {
            showEmpty();
            return;
        }
        // Only the newest screenful is built before the window slides in.
        // A 300-turn conversation used to be inflated inside onCreate, so the
        // first frame arrived late and the slide looked like a stall; the rest
        // is filled in right after the animation, when nobody is watching the
        // frame clock.
        final int total = arr.length();
        final int first = Math.max(0, total - FIRST_SCREEN);
        for (int i = first; i < total; i++) paintHistory(arr.optJSONObject(i));
        // The very first frame must already be at the newest message. Doing
        // this in post() ran after that frame had been drawn, so the screen
        // showed the top of the conversation — an entirely different stretch
        // of text — and the following pass yanked it down. That is the blink
        // that reads like "jumped to another screen and straight back".
        pinFirstFrameToBottom();
        scrollToBottom();
        if (first == 0) return;
        historyPending = true;
        final int generation = ++historyGeneration;
        msgList.postDelayed(new Runnable() {
            @Override public void run() {
                // A full rebuild in the meantime owns the list now; do not
                // insert a second copy of the older stretch.
                if (generation != historyGeneration) return;
                if (isFinishing() || msgList == null || scroll == null) {
                    historyPending = false;
                    return;
                }
                // Measure the reader's stretch BEFORE inserting the older
                // rows. The old code compensated with the height delta of the
                // FIRST layout callback, which can be an unrelated layout
                // (a photo decoding, the IME), so the list landed somewhere
                // in the middle of the conversation and was yanked back to
                // the bottom a moment later. Short conversations never took
                // this path — which is why only the long one did it.
                final int keepY = scroll.getScrollY();
                final int oldH = msgList.getHeight();
                final boolean atBottom = isAtBottom() || keepY == 0;

                LinearLayout older = new LinearLayout(ChatActivity.this);
                older.setOrientation(LinearLayout.VERTICAL);
                older.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                // The older stretch keeps its own timeline: the gap rule is
                // measured from its own first message instead of from the
                // newest bubble already on screen, otherwise every older row
                // looks like a ten-minute pause and earns a divider.
                final long tailTs = lastTs;
                final LinearLayout tailRow = lastAddedRow;
                final TextView tailBot = currentBot;
                final LinearLayout tailMine = myRow;
                lastTs = 0;
                historyBox = older;
                try {
                    for (int i = 0; i < first; i++) paintHistory(arr.optJSONObject(i));
                } finally {
                    historyBox = null;
                    lastTs = tailTs;
                    lastAddedRow = tailRow;
                    currentBot = tailBot;
                    myRow = tailMine;
                }
                if (older.getChildCount() == 0) {
                    historyPending = false;
                    return;
                }
                msgList.addView(older, 0);
                // Pre-draw is the first moment the new height is real. Either
                // stay exactly where the reader was (anchor by the measured
                // growth) or keep the newest message in view — never both.
                msgList.getViewTreeObserver().addOnPreDrawListener(
                        new ViewTreeObserver.OnPreDrawListener() {
                    @Override public boolean onPreDraw() {
                        try {
                            msgList.getViewTreeObserver()
                                    .removeOnPreDrawListener(this);
                        } catch (Exception ignored) {}
                        if (msgList == null || scroll == null) {
                            historyPending = false;
                            return true;
                        }
                        // A freshly opened chat has not been scrolled by the
                        // reader, so it belongs on the newest row regardless
                        // of keepY. Anchoring an inherited old position here
                        // is what parked long conversations in their history.
                        if (!userScrolled || atBottom) {
                            int visible = scroll.getHeight()
                                    - scroll.getPaddingTop()
                                    - scroll.getPaddingBottom();
                            int target = msgList.getHeight() - visible;
                            if (target > 0) scroll.scrollTo(0, target);
                        } else {
                            int grew = msgList.getHeight() - oldH;
                            if (grew > 0) scroll.scrollTo(0, keepY + grew);
                        }
                        historyPending = false;
                        return true;
                    }
                });
                msgList.invalidate();
            }
        }, 320);
    }

    private void paintHistory(JSONObject o) {
        if (o == null) return;
        long ts = o.optLong("s", System.currentTimeMillis());
        if (o.optInt("f", 0) == 1) {
            drawTarget().addView(systemNotice(o.optString("t", ""), ts));
            return;
        }
        addMessage(o.optInt("m", 0) == 1,
                o.optString("t", ""), o.optString("i", ""),
                ts, false, o.optString("q", ""));
    }

    private boolean isAtBottom() {
        if (scroll == null || msgList == null) return true;
        int visible = scroll.getHeight() - scroll.getPaddingTop()
                - scroll.getPaddingBottom();
        return scroll.getScrollY() + visible >= msgList.getHeight() - dp(12);
    }

    /** A stored row's identity: stable across array shifts and trimming. */
    private static String msgKey(JSONObject o) {        if (o == null) return "";
        return o.optLong("s", 0L) + "#" + o.optInt("m", 0)
                + "#" + o.optInt("f", 0)
                + "#" + o.optString("i", "")
                + "#" + o.optString("t", "").hashCode();
    }

    /** The screen now shows everything currently in the store. */
    private void markDrawn() {
        JSONArray arr = Store.messages(this, convId);
        drawnKey = arr.length() == 0 ? ""
                : msgKey(arr.optJSONObject(arr.length() - 1));
    }

    /** Loose text comparison: whitespace and line breaks are not content. */
    private static boolean sameWords(String a, String b) {
        return flatWords(a).equals(flatWords(b));
    }

    private static String flatWords(String s) {
        if (s == null) return "";
        return s.replaceAll("\\s+", "").trim();
    }

    /** Nothing is on screen: the next paint starts from the head. */
    private void clearDrawn() {
        drawnKey = "";
    }

    /** Paint any stored message this screen has not drawn yet. */
    private void syncFromStore() {
        if (msgList == null) return;
        JSONArray arr = Store.messages(this, convId);
        int start;
        if (drawnKey.length() == 0) {
            start = 0;
        } else {
            start = -1;
            for (int i = arr.length() - 1; i >= 0; i--) {
                if (drawnKey.equals(msgKey(arr.optJSONObject(i)))) {
                    start = i + 1;
                    break;
                }
            }
        }
        if (start < 0) {
            // The last row we painted is no longer in the store — the history
            // cap trimmed it away, or the record was cleared from elsewhere.
            // The on-screen list can no longer be extended from it, so build
            // the whole thing again instead of silently drawing nothing.
            repaintAll();
            return;
        }
        if (start >= arr.length()) return;
        hideEmpty();
        for (int i = start; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            long ts = o.optLong("s", System.currentTimeMillis());
            if (o.optInt("f", 0) == 1) {
                drawTarget().addView(systemNotice(o.optString("t", ""), ts));
                continue;
            }
            addMessage(o.optInt("m", 0) == 1, o.optString("t", ""),
                    o.optString("i", ""), ts,
                    !bulkLoading, o.optString("q", ""));
        }
        // Claim exactly the array just walked, not a fresh read: the worker
        // thread may have filed one more row in the meantime, and marking it
        // painted would leave it invisible until the next sync.
        drawnKey = msgKey(arr.optJSONObject(arr.length() - 1));
        // While the deferred older-rows pass is still pending, its pre-draw
        // anchor owns the scroll position. Scrolling here would fight it and
        // produce exactly the "jumps to another stretch" flicker. A reader
        // who deliberately scrolled up keeps their place; anyone sitting at
        // the newest row follows new messages down.
        if (!historyPending && (!userScrolled || isAtBottom()))
            scrollToBottom();
    }

    /** Throw the painted rows away and build them again from the store. */
    private void repaintAll() {
        if (msgList == null) return;
        // Any deferred "older rows" pass from the opening frame is stale now.
        historyGeneration++;
        historyPending = false;
        msgList.removeAllViews();
        emptyView = null;
        clearDrawn();
        lastTs = 0;
        bulkLoading = true;
        try {
            syncFromStore();
        } finally {
            bulkLoading = false;
        }
        if (msgList.getChildCount() == 0) showEmpty();
        scrollToBottom();
    }

    /**
     * Coming back to a conversation whose answer is still in flight: show the
     * "typing" placeholder again instead of an empty screen.
     */
    private void resumePending() {
        sending = true;
        setSendEnabled(false);
        sendStart = ChatBus.startedAt();
        hideEmpty();
        // Returning mid-flight: keep the status line, but no fake bubble.
        currentBot = null;
        botRow = null;
        setOnline("正在输入…");
        scrollToBottom();
    }

    private TextView addMessage(boolean mine, String text, String image,
                                long ts, boolean animate) {
        return addMessage(mine, text, image, ts, animate, null);
    }

    private TextView addMessage(boolean mine, String text, String image,
                                long ts, boolean animate, String quote) {
        final String bubbleText = text == null ? "" : text;
        // Voice notes and file cards are stored as a short token in the same
        // text field, so the history painter restores them like any message.
        if (ChatMedia.isVoice(bubbleText) || ChatMedia.isFile(bubbleText)
                || ChatMedia.isVideo(bubbleText)) {
            addMediaBubble(mine, bubbleText, ts);
            return null;
        }
        // Her plain words are delivered as a BreezeBlue voice bar: the gateway
        // synthesises them on arrival, so the phone shows a playable bar and
        // the sentence stays tucked behind "转文字". Only hers, only prose —
        // do not turn a command echo or a photo caption into a voice note.
        if (!mine && Store.shouldVoice(this, bubbleText)) {
            addHerVoiceBubble(bubbleText, ts, animate);
            return null;
        }
        // Pictures she sends arrive as the literal text "[IMAGE]name.png" —
        // the sentence and the filename in the same string. They are pulled
        // out here and drawn as photos; the raw form stays in the store so a
        // reloaded chat renders them again.
        java.util.List<String> pics = mine
                ? java.util.Collections.<String>emptyList()
                : imageTokens(bubbleText);
        final String shown = pics.isEmpty() ? bubbleText
                : IMAGE_TOKEN.matcher(bubbleText).replaceAll("").trim();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        // TOP, not CENTER_VERTICAL: on a long message the avatar used to float
        // to the middle of the bubble. Avatars line up with the first line.
        row.setGravity(Gravity.TOP | (mine ? Gravity.END : Gravity.START));
        row.setPadding(0, dp(5), 0, dp(5));
        row.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(mine ? Gravity.END : Gravity.START);

        if (quote != null && quote.length() > 0) {
            // The answered line rides above the bubble, quieter than the reply.
            TextView q = Ui.text(this, quote, 11, t.subText, false);
            q.setMaxLines(2);
            q.setEllipsize(TextUtils.TruncateAt.END);
            q.setBackground(Ui.card(this, t.inputBg, 0, dp(7)));
            q.setPadding(dp(9), dp(11), dp(9), dp(11));
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            qlp.bottomMargin = dp(4);
            q.setLayoutParams(qlp);
            col.addView(q);
        }

        // QQ-style: photos and words ride in ONE bubble. The picture is the
        // upper part of the bubble and the sentence follows right under it —
        // a caption and its photo belong together, and a photo-only message
        // gets the same bubble frame instead of a naked image block.
        boolean hasOwnPhoto = image != null && image.length() > 0;
        boolean hasPhoto = hasOwnPhoto || !pics.isEmpty();
        boolean hasText = shown.length() > 0;

        PhotoBubbleLayout box = null;
        if (hasPhoto) {
            // One silhouette for photo + caption: PhotoBubbleLayout clips its
            // own background AND its children to the bubble's corner path, so
            // the picture can never poke out of the rounded frame.
            box = new PhotoBubbleLayout(this, t, mine);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(mine ? Gravity.END : Gravity.START);
            box.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            if (hasOwnPhoto) addOwnPhoto(box, image, hasText);
            for (String pic : pics) addPhotoBubble(box, pic);
            col.addView(box);
        }

        final int bubbleSize = 13 + Store.fontSize(this) * 2;
        final GlassBubbleView bubble = ChatMessageFactory.bubble(
                this, t, mine, shown, bubbleSize,
                screenWidth - dp(86));
        if (hasPhoto) {
            // The box already carries the bubble background; the words are
            // simply its last row, so the text itself stays transparent.
            bubble.setBackground(null);
            // QQ-style: 3dp inset on the container, 3dp between caption and
            // picture, so both sit inside one bubble without overlapping.
            bubble.setPadding(dp(11), dp(7), dp(11), dp(3));
            // The caption must not be wider than the picture: with a
            // screen-wide limit a long sentence stretched the bubble past the
            // 180dp photo, leaving a band of bubble colour on both sides.
            // 文字在上、图在下：宽度给足，句子不再被图片的宽度挤成窄条。
            bubble.setMaxWidth(dp(240));
            if (!hasText) bubble.setVisibility(View.GONE);
            // 直接插到索引 0：addView(child, index) 不会先把 child 从原来的
            // 父容器摘下来，所以 "addView(bubble) 再 addView(bubble, 0)"
            // 会抛 IllegalStateException: already has a parent（3.4.24 崩过）。
            box.addView(bubble, 0);
        } else {
            // The factory already gave this TextView its Canvas glass
            // background; only the corner-art safe padding is adjusted here.
            // Smaller art needs a smaller inset, otherwise a short paragraph
            // reads as narrower than the avatar beside it.
            bubble.setMaxWidth(screenWidth - dp(86));
            col.addView(bubble);
        }
        // Long press opens the action bar. The platform's own text selection
        // would swallow that gesture, so it is switched off here and turned on
        // from the bar's 选择 item instead.
        bubble.setTextIsSelectable(false);
        bubble.setTextColor(BubbleStyle.textColor(this, t, mine));
        final boolean speakable = !mine && hasText && shown.length() > 0
                && !ChatMedia.isVoice(bubbleText) && !ChatMedia.isFile(bubbleText);
        final String wordsToSpeak = shown;
        bubble.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                showBubbleMenu((TextView) v, shown, speakable, wordsToSpeak);
                return true;
            }
        });

        // WeChat-style: no clock under the bubble at all. A centred divider
        // opens each run of messages, and a new one appears only after the
        // conversation has been quiet for ten minutes. A fresh chat therefore
        // shows no empty date line — there is nothing to separate yet.
        if (lastTs == 0 || ts - lastTs >= TIME_GAP) {
            drawTarget().addView(dayDivider(ts));
        }
        lastTs = ts;

        // One avatar size for the whole screen: header and bubbles match.
        // Both faces are tappable now — hers shows her card, mine shows the
        // phone owner's own card, and each has one 编辑资料 way out.
        final View avatar;
        if (mine) {
            avatar = Avatar.makeUser(this, t, AVATAR_DP);
            avatar.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showMyProfileMenu(); }
            });
            Ui.press(avatar);
        } else {
            avatar = herAvatar(AVATAR_DP, t.primary);
        }
        LinearLayout.LayoutParams ap =
                (LinearLayout.LayoutParams) avatar.getLayoutParams();
        if (mine) ap.leftMargin = dp(8); else ap.rightMargin = dp(8);
        avatar.setLayoutParams(ap);

        if (mine) { row.addView(col); row.addView(avatar); }
        else { row.addView(avatar); row.addView(col); }

        // Normally appended to the visible list; during the deferred history
        // pass the row goes into the off-screen box that is hung above the
        // first screenful afterwards in a single insertion.
        drawTarget().addView(row);
        lastAddedRow = row;
        if (animate) Ui.animIn(row, this);
        return bubble;
    }

    /** Where the bubble being built belongs right now. */
    private LinearLayout drawTarget() {
        return historyBox != null ? historyBox : msgList;
    }

    // ------------------------------------------------------- message actions
    /**
     * WeChat's long-press bar: 复制 / 选择 / 回复 over the bubble itself.
     *
     * Deleting a message on its own is deliberately absent — the only thing a
     * one-message delete does here is make the stored conversation disagree
     * with what she remembers saying.
     */
    private void showBubbleMenu(final TextView bubble, final String text,
                                final boolean canSpeak, final String voiceWords) {
        // "听她说" lives here now, not as a stray caption under the bubble.
        // Only her plain words can be spoken — no voice/file token bubbles.
        // The bar carries artwork only: no captions under the glyphs.
        final int[] assets;
        final BubbleMenu.Action[] actions;
        if (canSpeak) {
            assets = new int[] { Icons.VOLUME_ON,
                    Icons.COPY, Icons.SELECT,
                    Icons.REPLY, Icons.DECOR };
            actions = new BubbleMenu.Action[] {
                new BubbleMenu.Action() {
                    @Override public void run() { speakHerText(voiceWords); }
                },
                new BubbleMenu.Action() {
                    @Override public void run() { copyMessage(text); }
                },
                new BubbleMenu.Action() {
                    @Override public void run() { beginSelect(bubble); }
                },
                new BubbleMenu.Action() {
                    @Override public void run() { setQuote(text); }
                },
                new BubbleMenu.Action() {
                    @Override public void run() { openBubbleDecor(); }
                },
            };
        } else {
            assets = new int[] { Icons.COPY,
                    Icons.SELECT, Icons.REPLY,
                    Icons.DECOR };
            actions = new BubbleMenu.Action[] {
                new BubbleMenu.Action() {
                    @Override public void run() { copyMessage(text); }
                },
                new BubbleMenu.Action() {
                    @Override public void run() { beginSelect(bubble); }
                },
                new BubbleMenu.Action() {
                    @Override public void run() { setQuote(text); }
                },
                new BubbleMenu.Action() {
                    @Override public void run() { openBubbleDecor(); }
                },
            };
        }
        BubbleMenu.show(this, t, bubble, assets, actions);
    }

    /** 装扮 on a long-pressed bubble: straight to 个性装扮 → 气泡装扮. */
    private void openBubbleDecor() {
        Intent i = new Intent(this, MainActivity.class);
        // No CLEAR_TOP: it would finish this conversation, and closing the
        // settings afterwards left an empty stack — the app fell to the home
        // screen. A stacked instance is fine; BACK walks out of it.
        i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra(MainActivity.EXTRA_SETTINGS_GROUP, 1);
        i.putExtra(MainActivity.EXTRA_SETTINGS_ITEM, 2);
        i.putExtra(MainActivity.EXTRA_BACK_TO_CHAT, true);
        startActivity(i);
    }

    /** Any 编辑资料 target inside the settings tree. */
    private void openSettingsTarget(int group, int item) {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra(MainActivity.EXTRA_SETTINGS_GROUP, group);
        i.putExtra(MainActivity.EXTRA_SETTINGS_ITEM, item);
        // 关掉设置后回到这个对话，而不是主页。
        i.putExtra(MainActivity.EXTRA_BACK_TO_CHAT, true);
        startActivity(i);
    }

    /** 从卡片进设置改完资料后，回来要把卡片重新弹出来。 */
    private static boolean sReopenProfile;
    /** Which card to reopen: the phone owner's, or this conversation's her. */
    private static boolean sReopenMine;

    /** 编辑资料 for her card: land on this conversation under 资料 → 其他. */
    private void openBotProfileEdit() {
        sReopenProfile = true;
        sReopenMine = false;
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra(MainActivity.EXTRA_BOT_EDIT, convId);
        i.putExtra(MainActivity.EXTRA_BACK_TO_CHAT, true);
        startActivity(i);
    }

    private void copyMessage(String text) {
        if (text == null || text.length() == 0) return;
        ClipboardManager cm = (ClipboardManager)
                getSystemService(CLIPBOARD_SERVICE);
        if (cm == null) {
            toast("复制不了");
            return;
        }
        cm.setPrimaryClip(ClipData.newPlainText("聊天内容", text));
        toast("已复制");
    }

    /**
     * Hands the bubble back to the platform so words can be picked out.
     *
     * The text has to be re-set as a {@link Spannable} first: a TextView built
     * from a plain String keeps a plain String, and {@code Selection} can only
     * live on a Spannable — which is why the old version did nothing at all
     * and the drag handles never appeared.
     */
    /** Dismiss Android's text-selection handles and floating toolbar. */
    private boolean clearTextSelection() {
        TextView b = selectedBubble;
        selectedBubble = null;
        if (b == null) return false;
        try {
            CharSequence cs = b.getText();
            if (cs instanceof Spannable) Selection.removeSelection((Spannable) cs);
        } catch (Throwable ignored) {}
        b.setTextIsSelectable(false);
        b.setFocusable(false);
        b.setFocusableInTouchMode(false);
        b.clearFocus();
        // Re-setting the text tells the platform Editor that no selection
        // remains, so its handle controller and ActionMode are torn down.
        try { b.setText(b.getText()); } catch (Throwable ignored) {}
        return true;
    }

    private void beginSelect(final TextView bubble) {
        clearTextSelection();
        selectedBubble = bubble;
        CharSequence current = bubble.getText();
        final SpannableString sp =
                new SpannableString(current == null ? "" : current.toString());
        bubble.setText(sp);
        bubble.setTextIsSelectable(true);
        bubble.setFocusableInTouchMode(true);
        bubble.requestFocus();
        // Once selected, the platform's own long-press is the better tool for
        // nudging a handle; our bar would only block it.
        bubble.setOnLongClickListener(null);
        bubble.post(new Runnable() {
            @Override public void run() {
                try {
                    Selection.setSelection(sp, 0, sp.length());
                } catch (Exception ignored) {
                }
            }
        });
    }

    private void setQuote(String text) {
        if (text == null || text.length() == 0) return;
        pendingQuote = text;
        if (quoteText != null) quoteText.setText(text);
        if (quoteBar != null) quoteBar.setVisibility(View.VISIBLE);
        // Quoting means the next thing is a reply: drop the pad and type.
        if (emojiOpen) hideEmojiPadFast();
        input.requestFocus();
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(input, 0);
    }

    private void clearQuote() {
        pendingQuote = null;
        if (quoteBar != null) quoteBar.setVisibility(View.GONE);
        if (quoteText != null) quoteText.setText("");
    }

    /** 2026年11月13日 00:15 — full date and time, the way WeChat prints it. */
    private String dayClock(long ts) {
        return new SimpleDateFormat("yyyy年M月d日 HH:mm",
                Locale.getDefault()).format(new Date(ts));
    }

    private View dayDivider(long ts) {
        // WeChat-style pill: the clock sits in a small rounded chip, and the
        // chip gets generous air above and below so it reads as a separator
        // instead of a line of stray text between two bubbles.
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.CENTER);
        wrap.setPadding(0, dp(16), 0, dp(12));
        wrap.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView tv = Ui.text(this, dayClock(ts), 11, t.subText, false);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(Ui.round(t.inputBg, dp(9)));
        tv.setPadding(dp(11), dp(5), dp(11), dp(5));
        wrap.addView(tv);
        return wrap;
    }

    /** QQ/WeChat-style centred system notice, e.g. 你戳了戳角色~ */
    private View systemNotice(String text, long ts) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.CENTER);
        wrap.setPadding(0, dp(10), 0, dp(10));
        wrap.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView tv = Ui.text(this, text, 11, t.subText, false);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(Ui.round(t.inputBg, dp(9)));
        tv.setPadding(dp(12), dp(5), dp(12), dp(5));
        wrap.addView(tv);
        return wrap;
    }

    /**
     * Scroll to the newest message without stealing the caret.
     * <p>{@code fullScroll(FOCUS_DOWN)} calls scrollAndFocus(), which asks the
     * first focusable view it finds to take focus — the bubbles are selectable,
     * so the caret jumped out of the composer after every send. A plain
     * scrollTo() moves the content and leaves the keyboard alone.
     */
    private void scrollToBottom() {
        if (!userScrolled) armBottomGuard();
        jumpToBottom(0);
    }

    /**
     * Keep the newest row pinned for the whole opening sequence.
     * A single scrollToBottom() only fixes ONE frame. Afterwards the
     * deferred older rows are inserted above the viewport, photo bubbles
     * finish measuring, the window gives focus to a bubble, and the IME
     * changes the usable height — each of those can leave the list sitting
     * at the end of the PREVIOUS round of the conversation. A pre-draw
     * guard runs after every layout and puts it back in the same frame,
     * so the reader never sees the jump. It disarms on a real finger drag
     * or after the opening has settled.
     */
    private void armBottomGuard() {
        if (scroll == null) return;
        pinNewest = true;
        pinUntil = System.currentTimeMillis() + 6000L;
        attachHeightGuard();
        if (bottomGuardAttached) return;
        bottomGuard = new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (scroll == null || msgList == null) return true;
                if (!pinNewest) return true;
                if (userScrolled || System.currentTimeMillis() > pinUntil) {
                    pinNewest = false;
                    return true;
                }
                int visible = scroll.getHeight() - scroll.getPaddingTop()
                        - scroll.getPaddingBottom();
                if (visible <= 0) return true;
                int target = msgList.getHeight() - visible;
                if (target < 0) target = 0;
                if (Math.abs(scroll.getScrollY() - target) > 1)
                    scroll.scrollTo(0, target);
                return true;
            }
        };
        scroll.getViewTreeObserver().addOnPreDrawListener(bottomGuard);
        bottomGuardAttached = true;
    }

    /**
     * Long-lived catch for a bubble that finishes measuring LATE (a photo
     * decoded from disk after the opening guard has expired). Any real
     * height change while the reader has not taken over the list puts the
     * newest row back in view; a reader who dragged the list is left alone.
     */
    private void attachHeightGuard() {
        if (heightGuardAttached || msgList == null) return;
        msgList.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int top,
                    int r, int b, int ol, int ot, int oright, int ob) {
                if (userScrolled || scroll == null) return;
                int h = b - top;
                if (h == ob - ot) return;          // position only, no growth
                final int visible = scroll.getHeight()
                        - scroll.getPaddingTop() - scroll.getPaddingBottom();
                if (visible <= 0) return;
                final int target = Math.max(0, h - visible);
                scroll.post(new Runnable() {
                    @Override public void run() {
                        if (userScrolled || scroll == null) return;
                        if (Math.abs(scroll.getScrollY() - target) > 1)
                            scroll.scrollTo(0, target);
                    }
                });
            }
        });
        heightGuardAttached = true;
    }

    /**
     * Put the list at its newest row inside the frame that is about to be
     * drawn, before anything reaches the screen. A pre-draw pass runs after
     * measure/layout, so the heights are already real.
     */
    private void pinFirstFrameToBottom() {
        if (scroll == null || msgList == null) return;
        scroll.getViewTreeObserver().addOnPreDrawListener(
                new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (scroll == null || msgList == null) return true;
                int visible = scroll.getHeight() - scroll.getPaddingTop()
                        - scroll.getPaddingBottom();
                if (visible <= 0) return true;   // not measured yet: keep waiting
                int target = msgList.getHeight() - visible;
                if (target > 0) scroll.scrollTo(0, target);
                try {
                    scroll.getViewTreeObserver()
                            .removeOnPreDrawListener(this);
                } catch (Exception ignored) {
                }
                return true;
            }
        });
    }

    /**
     * Scroll to the newest message once the list actually has a height.
     * <p>A launch straight from a notification (or from the message list)
     * builds every bubble during onCreate, and a single post() can run before
     * the ScrollView is measured — height 0 means "target 0", nothing moves,
     * and the screen shows the oldest stretch until the next layout pass
     * jerks it down. That jerk is the flicker. Retry until it can scroll.
     */
    private void jumpToBottom(final int attempt) {
        if (scroll == null) return;
        scroll.post(new Runnable() {
            @Override public void run() {
                if (msgList == null || scroll == null) return;
                int visible = scroll.getHeight() - scroll.getPaddingTop()
                        - scroll.getPaddingBottom();
                if (visible <= 0) {
                    if (attempt < 20) {
                        scroll.postDelayed(new Runnable() {
                            @Override public void run() {
                                jumpToBottom(attempt + 1);
                            }
                        }, 16);
                    }
                    return;
                }
                int target = msgList.getHeight() - visible;
                if (target > 0) scroll.scrollTo(0, target);
            }
        });
    }

    // ------------------------------------------------------------------ chat
    private void doSend() {
        final String text = input.getText().toString().trim();
        // Snapshot the strip before clearing it: every photo becomes its own
        // turn, sent one after another so each reply stays paired to one image.
        final java.util.ArrayList<String> images =
                new java.util.ArrayList<String>(pendingImages);
        if (text.length() == 0 && images.isEmpty()) return;
        if (!LocalBrain.enabled(this)
                && (Store.url(this).length() == 0 || Store.key(this).length() == 0)) {
            toast("先去设置里把连接填好");
            return;
        }
        final String quote = pendingQuote;
        // Sending must not end the typing session: keep the caret where it is.
        final boolean keepCaret = input.hasFocus();

        // The composer is handed off the moment the user taps send, whether it
        // goes out now or waits in line — otherwise a queued draft and the next
        // typed line would overwrite each other's photo/quote.
        input.setText("");
        if (keepCaret) input.requestFocus();
        clearPreview();
        clearQuote();

        // Caption and quote ride only on the first photo; the rest go out as
        // image-only turns. A text-only message is still a single turn.
        final java.util.ArrayList<QueuedTurn> turns =
                new java.util.ArrayList<QueuedTurn>();
        if (images.isEmpty()) {
            turns.add(new QueuedTurn(text, null, quote));
        } else {
            for (int i = 0; i < images.size(); i++) {
                turns.add(new QueuedTurn(i == 0 ? text : "",
                        images.get(i), i == 0 ? quote : null));
            }
        }
        // A photo arriving while lines are still composing: fire those lines
        // first (they queue behind any in-flight turn), then let the image
        // queue after them — otherwise the image jumps ahead of its caption.
        if (!images.isEmpty() && !composeBuf.isEmpty()) flushCompose();
        // Plain-text taps go into the compose buffer: paint each line now,
        // hold the request for a short idle, then send all lines at once.
        // Photos keep the old direct path (each image pairs with its reply).
        if (images.isEmpty() && turns.size() == 1
                && turns.get(0).image == null && text.length() > 0) {
            String line = turns.get(0).text;
            // A single tap containing newlines counts as several lines too.
            String[] lines = line.split("\\n");
            for (int i = 0; i < lines.length; i++) {
                String piece = lines[i].trim();
                if (piece.length() == 0) continue;
                long ts = System.currentTimeMillis() + i;
                hideEmpty();
                addMessage(true, piece, null, ts, true,
                        i == 0 ? turns.get(0).quote : null);
                myRow = lastAddedRow;
                Store.appendMessage(this, convId, true, piece, "", null, ts,
                        i == 0 ? turns.get(0).quote : null);
                Store.touchConversation(this, convId, piece);
                maybeAutoTitle(piece);
                composeBuf.add(piece);
            }
            if (turns.get(0).quote != null) composeQuote = turns.get(0).quote;
            composeDeferCount = 0;
            markDrawn();
            scrollToBottom();
            setOnline("已写 " + composeBuf.size() + " 句 · 停一下发出");
            composeHandler.removeCallbacks(composeFlush);
            composeHandler.postDelayed(composeFlush, COMPOSE_IDLE_MS);
            return;
        }
        sendQueue.addAll(turns);
        if (sending || ChatBus.isBusy()) {
            toast("已排队 · 共 " + turns.size() + " 条，回完自动发");
            setOnline("在线 · 已连接 · 排队 " + sendQueue.size() + " 条");
            return;
        }
        if (turns.size() > 1) {
            toast(turns.size() + " 张图片将逐张发出");
        }
        drainQueue();
    }

    /** Fire the composed lines as one turn. Called after the idle window. */
    private void flushCompose() {
        composeHandler.removeCallbacks(composeFlush);
        if (composeBuf.isEmpty() || isFinishing() || isDestroyed()) return;
        // If there are unsent words still in the input box, the user is
        // mid-sentence — wait for them instead of firing off what we have.
        CharSequence draft = input == null ? null : input.getText();
        boolean stillTyping = draft != null && draft.toString().trim().length() > 0;
        if (stillTyping && composeDeferCount < COMPOSE_MAX_DEFER) {
            composeDeferCount++;
            setOnline("等你打完 · 已攒 " + composeBuf.size() + " 句");
            composeHandler.postDelayed(composeFlush, COMPOSE_IDLE_MS);
            return;
        }
        StringBuilder merged = new StringBuilder();
        for (int i = 0; i < composeBuf.size(); i++) {
            if (i > 0) merged.append("\n");
            merged.append(composeBuf.get(i));
        }
        String text = merged.toString();
        String quote = composeQuote;
        composeBuf.clear();
        composeQuote = null;
        sendQueue.addLast(new QueuedTurn(text, null, quote, true));
        drainQueue();
    }

    /**
     * Paint one outgoing turn, file it, and start her reply. Only ever called
     * while nothing else is in flight — either straight from doSend() or from
     * drainQueue() once the previous reply has landed.
     */
    private void deliverTurn(String text, String image, String quote,
                             boolean painted) {
        if (!painted && failed) dropFailureNotice();
        lastText = text;
        sentImage = image;
        sentTs = System.currentTimeMillis();
        failed = false;
        hideEmpty();
        if (!painted) {
            addMessage(true, text, image, sentTs, true, quote);
            myRow = lastAddedRow;
            Store.appendMessage(this, convId, true, text, "", image, sentTs, quote);
            Store.touchConversation(this, convId,
                    text.length() > 0 ? text : "[图片]");
            maybeAutoTitle(text);
        }
        // The bubble is already on screen (painted by the composer or here)
        // and filed: claim it so the reply's sync draws no second copy.
        markDrawn();

        sending = true;
        setSendEnabled(false);
        sendStart = System.currentTimeMillis();
        setOnline(image != null ? "正在发图片…" : "正在输入…");

        // No placeholder bubble: the reply draws itself as a real message.
        currentBot = null;
        botRow = null;
        scrollToBottom();

        // The model needs to know what is being answered, otherwise a one-word
        // reply ("嗯") arrives with no idea what it refers to.
        String sent = quote == null || quote.length() == 0
                ? text : "（针对这句回复：「" + quote + "」）\n" + text;
        if (image != null && imageCaptions.containsKey(image)) {
            String cap = imageCaptions.remove(image);
            sent = sent.length() > 0 ? cap + "\n" + sent : cap;
        }
        final byte[] bytes = image == null ? null : readImageBytes(image);
        if (image != null && bytes == null) {
            showError("图片读不出来，换一张试试");
            return;
        }
        ChatBus.send(getApplicationContext(), convId, sent, bytes);
    }

    /** Start the next queued turn once the previous one is completely done. */
    private void drainQueue() {
        if (isFinishing() || isDestroyed()) return;
        if (sending || ChatBus.isBusy() || sendQueue.isEmpty()) return;
        QueuedTurn next = sendQueue.removeFirst();
        deliverTurn(next.text, next.image, next.quote, next.painted);
    }

    /**
     * Name a brand-new conversation after its first message. Once the user has
     * renamed a conversation (or it already has a real name) this does nothing
     * — a title you typed is never rewritten behind your back.
     */
    private void maybeAutoTitle(String text) {
        if (text.length() == 0) return;
        String shortTitle = text.length() > 14
                ? text.substring(0, 14) + "…" : text;
        if (Store.autoTitle(this, convId, shortTitle)) {
            convTitle = shortTitle;
            headerTitle.setText(shortTitle);
        }
    }

    // ------------------------------------------------------- ChatBus callbacks
    /** The reply is already saved; this only puts it on the screen. */
    @Override public void onReply(String cid, java.util.List<String> parts,
                                  double seconds) {
        if (!convId.equals(cid)) return;
        if (isFinishing() || isDestroyed()) return;
        sending = false;
        setSendEnabled(true);
        hideEmpty();

        // ChatBus has already filed every part into the store before this
        // callback. Draw them from there: the store is the single authority,
        // so this also covers a screen rebuild mid-flight and needs no fake
        // "typing" bubble to fill in. One bubble per part, photos included.
        syncFromStore();
        // Backstop. The transport says she answered, so the words exist even
        // if filing them was refused (duplicate guard, history saving off, a
        // record cleared meanwhile). An empty screen while a reply is in hand
        // is the worst possible outcome — paint what the store is missing and
        // file it, so a reopen shows the same thing.
        if (parts != null && !parts.isEmpty()) {
            java.util.List<String> fresh = new java.util.ArrayList<String>(parts);
            JSONArray stored = Store.messages(this, convId);
            int tail = stored.length() - 1;
            while (!fresh.isEmpty() && tail >= 0) {
                JSONObject o = stored.optJSONObject(tail);
                if (o == null || o.optInt("m", 0) != 0) break;
                if (!sameWords(o.optString("t", ""),
                        fresh.get(fresh.size() - 1))) break;
                fresh.remove(fresh.size() - 1);
                tail--;
            }
            for (int i = 0; i < fresh.size(); i++) {
                String p = fresh.get(i);
                long ts = System.currentTimeMillis();
                addMessage(false, p, null, ts, true);
                Store.appendMessage(this, convId, false, p, "", null, ts);
            }
        }
        currentBot = null;
        botRow = null;
        markDrawn();
        // 用时 used to hang under the bubble clock. With the divider there is
        // no per-bubble clock any more, so it rides in the subtitle for a few
        // seconds instead of being dropped.
        if (seconds > 0) {
            setOnline("在线 · 已连接 · 用时 "
                    + String.format(Locale.getDefault(), "%.1f", seconds) + " 秒");
            headerSub.postDelayed(restoreOnline, 4200);
        } else {
            setOnline("在线 · 已连接");
        }
        scrollToBottom();
        // Mood can change during the turn (tool / tag / drift): refresh the
        // pill right away instead of waiting for the next onResume().
        refreshMood();
        // Queue advancement is driven by onTurnDone(), which reaches every
        // live screen — not just this one. Keeping it here would strand the
        // queue of a conversation whose reply landed while another screen
        // held the single listener slot.
    }

    @Override public void onFail(String cid, String message) {
        if (!convId.equals(cid)) return;
        if (isFinishing() || isDestroyed()) return;
        showError(message);
    }

    /** A cron / proactive message was filed while this chat was open. */
    @Override public void onInbox(String cid) {
        if (!convId.equals(cid) || isFinishing() || isDestroyed()) return;
        syncFromStore();
        refreshMood();
    }

    /**
     * The global transport just went idle. Advance this screen's own queue,
     * no matter WHICH conversation's reply finished. Each ChatActivity owns
     * its queue; only a broadcast like this reaches a screen parked in the
     * back stack, so its queued turns can finally go out.
     */
    @Override public void onTurnDone() { drainQueue(); }

    private void showError(String m) {
        failed = true;
        markFailedRow();
        // No typing bubble to turn into an error card. Drop a centred notice
        // into the stream instead; tapping it recalls the failed turn.
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.CENTER);
        wrap.setPadding(0, dp(8), 0, dp(8));
        wrap.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView err = Ui.text(this,
                "没发出去：" + m + failingHost(m) + "（点此撤回）",
                11, 0xFFD0454B, false);
        err.setGravity(Gravity.CENTER);
        err.setBackground(Ui.round(t.inputBg, dp(9)));
        err.setPadding(dp(12), dp(7), dp(12), dp(7));
        err.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { recallFailed(); }
        });
        wrap.addView(err);
        msgList.addView(wrap);
        setOnline("暂时没连上");
        if (m.contains("地址")) toast("连接地址可能变了，去设置里粘贴新地址");
        // A failed turn usually means a dead address or no network. Sending
        // the queued ones now would just fail the whole line in a row, so we
        // keep the (still intact) drafts in the composer's queue notice and
        // let the user fix the link, then send again. Drop them to avoid a
        // silent backlog that fires unexpectedly later.
        if (!sendQueue.isEmpty()) {
            toast("发送失败，后面 " + sendQueue.size() + " 条已取消，请重发");
            sendQueue.clear();
        }
        finishSending();
    }

    /** Names the host that just failed, so a stale address is obvious. */
    private String failingHost(String msg) {
        String low = msg == null ? "" : msg.toLowerCase();
        boolean networkish = low.contains("connect")
                || low.contains("unknownhost")
                || low.contains("timeout")
                || low.contains("resolve")
                || low.contains("socket")
                || low.contains("eof")
                || low.contains("stream");
        if (!networkish) return "";
        String host = Store.url(this);
        try {
            host = new java.net.URL(Store.url(this)).getHost();
        } catch (Exception ignored) {
            // keep the raw value; it is better than printing nothing
        }
        return "\n（当前连接地址：" + host + "）";
    }

    /** Small red hint attached to the outgoing bubble that did not make it. */
    private void markFailedRow() {
        if (myRow == null || myRow.getChildCount() == 0) return;
        View first = myRow.getChildAt(0);
        if (!(first instanceof LinearLayout)) return;
        LinearLayout col = (LinearLayout) first;
        TextView flag = Ui.text(this, "! 发送失败 · 点此撤回",
                10, 0xFFD0454B, true);
        flag.setPadding(dp(4), dp(3), dp(4), 0);
        flag.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { recallFailed(); }
        });
        col.addView(flag);
    }

    /** Sending again: keep the old bubble as history, drop its failure chrome. */
    private void dropFailureNotice() {
        failed = false;
        if (botRow != null && botRow.getParent() == msgList) {
            msgList.removeView(botRow);
        }
        if (myRow != null && myRow.getChildCount() > 0) {
            View c0 = myRow.getChildAt(0);
            if (c0 instanceof LinearLayout) {
                LinearLayout col = (LinearLayout) c0;
                int n = col.getChildCount();
                if (n > 0) {
                    View last = col.getChildAt(n - 1);
                    if (last instanceof TextView
                            && ((TextView) last).getText().toString()
                                    .startsWith("! 发送失败")) {
                        col.removeView(last);
                    }
                }
            }
        }
        myRow = null;
        botRow = null;
    }

    /** Remove BOTH the failed outgoing bubble and its failure notice. */
    private void recallFailed() {
        if (!failed || sending) return;
        failed = false;
        if (myRow != null && myRow.getParent() == msgList) {
            msgList.removeView(myRow);
        }
        if (botRow != null && botRow.getParent() == msgList) {
            msgList.removeView(botRow);
        }
        Store.removeOutgoing(this, convId, sentTs);
        myRow = null;
        botRow = null;
        currentBot = null;
        input.setText(lastText);
        input.setSelection(lastText.length());
        if (sentImage != null && sentImage.length() > 0) {
            restorePreview(sentImage);
        }
        if (msgList.getChildCount() == 0) showEmpty();
        markDrawn();
        setOnline("在线 · 已连接");
        scrollToBottom();
        toast("失败消息已撤回，内容放回了输入框");
    }

    /** Append one 56dp thumbnail to the composer's preview strip. */
    private void addPreviewThumb(String name) {
        try {
            Bitmap bmp = loadThumb(name);
            if (bmp == null) return;
            Bitmap rounded = roundBitmap(bmp, dp(10));
            ImageView iv = new ImageView(this);
            iv.setLayoutParams(new LinearLayout.LayoutParams(dp(56), dp(56)));
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(rounded);
            if (rounded != bmp) bmp.recycle();
            previewStrip.addView(iv);
        } catch (Exception ignored) {
        }
    }

    private void refreshPreviewHint() {
        previewHint.setText(pendingImages.size() > 0
                ? (pendingImages.size() + " 张") : "");
    }

    /** A recalled failed turn puts its one photo back into the strip. */
    private void restorePreview(String name) {
        pendingImages.add(name);
        addPreviewThumb(name);
        refreshPreviewHint();
        previewBar.setVisibility(View.VISIBLE);
    }

    private void finishSending() {
        sending = false;
        setSendEnabled(true);
        scrollToBottom();
    }

    private void setSendEnabled(boolean on) {
        sendBtn.setEnabled(on);
        sendBtn.setAlpha(on ? 1f : 0.45f);
    }

    // --------------------------------------------------------------- copying
    private void showCopyMenu() {
        Dialogs.choose(this, t, "复制会话",
                new String[] { "复制整段会话", "复制最后一条回复",
                               "分享会话文字" },
                null, new Dialogs.Pick() {
                    @Override public void onPick(String what) {
                        String all = Store.transcript(ChatActivity.this, convId);
                        if ("复制整段会话".equals(what)) {
                            if (all.length() == 0) { toast("还没有消息"); return; }
                            copyText(all);
                        } else if ("复制最后一条回复".equals(what)) {
                            String last = lastBotReply();
                            if (last.length() == 0) { toast("还没有回复"); return; }
                            copyText(last);
                        } else {
                            if (all.length() == 0) { toast("还没有消息"); return; }
                            Intent i = new Intent(Intent.ACTION_SEND);
                            i.setType("text/plain");
                            i.putExtra(Intent.EXTRA_TEXT, all);
                            i.putExtra(Intent.EXTRA_SUBJECT, convTitle);
                            try {
                                startActivity(Intent.createChooser(i, "分享会话"));
                            } catch (Exception e) {
                                copyText(all);
                                toast("没有分享应用，已改为复制");
                            }
                        }
                    }
                });
    }

    private String lastBotReply() {
        JSONArray arr = Store.messages(this, convId);
        for (int i = arr.length() - 1; i >= 0; i--) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && o.optInt("m", 0) == 0) {
                return o.optString("t", "");
            }
        }
        return "";
    }

    private void copyText(String s) {
        try {
            ClipboardManager cm =
                    (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("conversation", s));
            toast("已复制到剪贴板");
        } catch (Exception e) {
            toast("复制失败");
        }
    }

    private void showMoreMenu() {
        java.util.ArrayList<Dialogs.Item> rows =
                new java.util.ArrayList<Dialogs.Item>();
        rows.add(Dialogs.Item.of("搜索本地聊天记录",
                "按关键词翻旧消息", Icons.SEARCH));
        rows.add(Dialogs.Item.of("复制 / 分享会话",
                "把这一整段聊天导出去", Icons.SHARE));
        rows.add(Dialogs.Item.danger("清空本对话记录",
                "只删本机这份，她那边不受影响", Icons.CLEAR));
        BubbleColumnMenu.show(this, t,
                moreMenuBtn != null ? moreMenuBtn : getWindow().getDecorView(),
                rows.toArray(new Dialogs.Item[0]),
                new Dialogs.Pick() {
                    @Override public void onPick(String what) {
                        if ("搜索本地聊天记录".equals(what)) showSearch();
                        else if ("复制 / 分享会话".equals(what)) showCopyMenu();
                        else if ("清空本对话记录".equals(what)) askClear();
                    }
                });
    }

    private void askRename() {
        Dialogs.prompt(this, t, "重命名对话", convTitle, "给她起个名字",
                new Dialogs.Text() {
                    @Override public void onText(String s) {
                        if (s.length() == 0) s = "新的对话";
                        Store.renameConversation(ChatActivity.this, convId, s);
                        convTitle = s;
                        headerTitle.setText(s);
                    }
                });
    }

    /**
     * Her avatar anywhere on this screen: single tap opens her card, double
     * tap pokes her. GestureDetector's onSingleTapConfirmed waits out the
     * double-tap window, so a poke never also fires the single-tap card.
     * Ui.press is intentionally NOT used here — its OnTouchListener would
     * eat the gesture. The detector doubles as the press feedback instead.
     */
    private View herAvatar(int sizeDp, int bgColor) {
        final View v = Avatar.makeFor(this, t, sizeDp, Avatar.glyphOf(Store.botName(this, convId), "星"), bgColor, convId);
        final GestureDetector gd = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override public boolean onDown(MotionEvent e) {
                        return true;
                    }
                    @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                        showProfileMenu();
                        return true;
                    }
                    @Override public boolean onDoubleTap(MotionEvent e) {
                        pokeHer(v);
                        return true;
                    }
                });
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, MotionEvent e) {
                int act = e.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) {
                    view.animate().cancel();
                    view.animate().scaleX(0.94f).scaleY(0.94f)
                            .setDuration(80).start();
                } else if (act == MotionEvent.ACTION_UP
                        || act == MotionEvent.ACTION_CANCEL) {
                    view.animate().cancel();
                    view.animate().scaleX(1f).scaleY(1f).setDuration(180)
                            .setInterpolator(
                                    new android.view.animation.OvershootInterpolator(1.3f))
                            .start();
                }
                return gd.onTouchEvent(e);
            }
        });
        return v;
    }

    /**
     * Double-tap on her face: a little local shake first (instant feedback),
     * then ask her for one spontaneous line and drop it into the chat as one
     * of her own bubbles. Generated in a scratch session on the server, so it
     * never enters the real conversation context — it is a small flourish,
     * not something she is expected to remember.
     */
    private void pokeHer(final View face) {
        // The avatar's OnTouchListener calls view.animate().cancel() on
        // ACTION_UP — that is the second tap's release, right after
        // onDoubleTap already fired. A wobble driven through view.animate()
        // gets killed there: it freezes at the first +dp frame (face stuck
        // slightly right) and the shake is invisible. Drive translationX with
        // an independent ObjectAnimator so it survives that cancel, plays the
        // whole wobble and lands back at 0.
        final float amp = dp(8);
        face.setTranslationX(0f);
        android.animation.ObjectAnimator wobble =
                android.animation.ObjectAnimator.ofFloat(face, "translationX",
                        0f, amp, -amp * 0.7f, amp * 0.4f, 0f);
        wobble.setDuration(360);
        wobble.setInterpolator(new android.view.animation.LinearInterpolator());
        wobble.start();

        // One centre notice per poke, filed with the chat so it survives a
        // restart. Flagged f=1 in the store, so it never reaches the model.
        long pokeTs = System.currentTimeMillis();
        String pokeText = "你戳了戳" + Store.botName(this, convId) + "~";
        Store.appendPoke(this, convId, pokeText, pokeTs);
        View notice = systemNotice(pokeText, pokeTs);
        msgList.addView(notice);
        markDrawn();
        scrollToBottom();

        // The shake + notice are the instant feedback and always run. Only the
        // AI round is serialised: poking stays true until her line lands, so a
        // burst of double-taps can't fire several scratch chats.
        if (poking) return;
        poking = true;

        JSONObject pokeBody = new JSONObject();
        try { pokeBody.put("who", moodWho()); } catch (Exception ignored) {}
        ChatClient.postJson(Store.url(this), Store.key(this), "/poke",
                pokeBody, new ChatClient.JsonCallback() {
                    @Override public void onDone(JSONObject data) {
                        final String text = data.optString("reply", "");
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                poking = false;
                                if (text == null || text.length() == 0) {
                                    toast("她这会儿没理你，再戳戳看");
                                    return;
                                }
                                long ts = System.currentTimeMillis();
                                addMessage(false, text, null, ts, true);
                                Store.appendMessage(ChatActivity.this, convId,
                                        false, text, "", null, ts);
                                Store.touchConversation(ChatActivity.this,
                                        convId, text);
                                try { QQBotBridge.pushByConv(ChatActivity.this,
                                        convId, text); } catch (Throwable ignored) {}
                                markDrawn();
                                scrollToBottom();
                            }
                        });
                    }
                    @Override public void onError(String message) {
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                poking = false;
                                toast("她这会儿没理你，再戳戳看");
                            }
                        });
                    }
                });
    }

    /**
     * Tap her face: a read-only card with one 编辑资料 row. Editing happens in
     * 资料 → 其他, so the avatar menu and the settings tree never disagree.
     */
    private void showProfileMenu() {
        BotProfile.show(this, t, convId,
                new Runnable() {
                    @Override public void run() { openBotProfileEdit(); }
                },
                new Runnable() {
                    @Override public void run() { pickAvatar(); }
                });
    }

    /** Tap my own face: a card of my details, with the face on top. */
    private void showMyProfileMenu() {
        final String name = Store.userNickname(this);
        String path = Store.userAvatarPath(this);
        Bitmap face = path.length() > 0 ? Avatar.circular(path, dp(66)) : null;
        String glyph = name.length() == 0 ? "我" : name.substring(0,
                name.offsetByCodePoints(0, 1));
        String sign = Store.meField(this, "signature");
        String[][] fields = {
                { "昵称", blank(name) },
                { "生日", blank(Store.meField(this, "birthday")) },
                { "地区", blank(Store.meField(this, "region")) },
                { "星座", blank(Store.meField(this, "zodiac")) },
                { "性别", blank(Store.meField(this, "gender")) },
        };
        ProfileCard.show(this, t, face, glyph, name,
                sign.length() > 0 ? sign : "暂无个性签名", fields,
                path,
                new ProfileCard.Actions() {
                    @Override public void onEdit() {
                        sReopenProfile = true;
                        sReopenMine = true;
                        openSettingsTarget(0, 0);
                    }
                });
    }

    /** The face on my own card is a button: same album, same circular crop. */
    private void pickMyAvatar() {
        GalleryDialog.offer(this, t, new GalleryDialog.Pick() {
            @Override public void onPick(Uri uri) { cropMyAvatar(uri); }
        }, null);
    }

    private void cropMyAvatar(Uri uri) {
        try {
            Intent i = new Intent(this, ImageCropActivity.class);
            i.setData(uri);
            i.putExtra(ImageCropActivity.EXTRA_URI, uri);
            i.putExtra(ImageCropActivity.EXTRA_SHAPE, "circle");
            i.putExtra(ImageCropActivity.EXTRA_ASPECT, 1f);
            i.putExtra(ImageCropActivity.EXTRA_OUT, 512);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(i, REQ_MY_CROP);
        } catch (Exception e) {
            toast("打不开裁切界面");
        }
    }

    private String blank(String s) {
        return s == null || s.length() == 0 ? "还没填" : s;
    }

    /** One identity per 角色: the name follows her into 说说 and 日记. */
    private void askBotName() {
        Dialogs.prompt(this, t, "她的名字", Store.botName(this, convId),
                "改完说说和日记里也跟着变",
                new Dialogs.Text() {
            @Override public void onText(String s) {
                if (s.length() == 0) return;
                Store.setBotName(ChatActivity.this, convId, s);
                Store.renameConversation(ChatActivity.this, convId, s);
                convTitle = s;
                headerTitle.setText(s);
                toast("名字同步好了");
            }
        });
    }

    private void pickAvatar() {
        // Same album sheet as everywhere else in the app.
        GalleryDialog.offer(this, t, new GalleryDialog.Pick() {
            @Override public void onPick(Uri uri) { cropHerAvatar(uri); }
        }, null);
    }

    /** Hand a chosen photo to the free-form crop screen before saving it. */
    private void cropHerAvatar(Uri uri) {
        try {
            Intent i = new Intent(this, ImageCropActivity.class);
            i.setData(uri);
            i.putExtra(ImageCropActivity.EXTRA_URI, uri);
            i.putExtra(ImageCropActivity.EXTRA_SHAPE, "circle");
            i.putExtra(ImageCropActivity.EXTRA_ASPECT, 1f);
            i.putExtra(ImageCropActivity.EXTRA_OUT, 512);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(i, REQ_BOT_CROP);
        } catch (Exception e) {
            toast("打不开裁切界面");
        }
    }

    private void askClear() {
        Dialogs.confirm(this, t, "清空本对话",
                "这台手机上的聊天记录会清空，对话列表保留。", "清空",
                new Runnable() {
                    @Override public void run() {
                        Store.clearMessages(ChatActivity.this, convId);
                        msgList.removeAllViews();
                        clearDrawn();
                        lastTs = 0;
                        showEmpty();
                        toast("已清空本机记录");
                    }
                });
    }

    // ---------------------------------------------------------------- images
    private void pickImage() {
        // The keyboard would otherwise stay up behind the gallery and leave
        // the composer in a half-resized state when we come back.
        hideKeyboard();
        // Same album entry point as every other photo slot in the app; it
        // asks for photo access itself when needed.
        GalleryDialog.offerMultiWithVideo(this, t, MAX_PICK_IMAGES,
                new GalleryDialog.MultiPick() {
                    @Override public void onPick(java.util.List<Uri> uris) {
                        applyPickedUris(uris);
                    }
                }, new GalleryDialog.VideoPick() {
                    @Override public void onPick(Uri uri, boolean video) {
                        applyPickedVideo(uri);
                    }
                }, new Runnable() {
                    @Override public void run() { refreshInsets(); }
                });
    }

    private boolean hasAnyPermission(String[] perms) {
        for (String p : perms) {
            if (checkSelfPermission(p)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return true;
            }
        }
        return false;
    }

    private void openGallery() {
        GalleryDialog.offerMultiWithVideo(this, t, MAX_PICK_IMAGES,
                new GalleryDialog.MultiPick() {
                    @Override public void onPick(java.util.List<Uri> uris) {
                        applyPickedUris(uris);
                    }
                }, new GalleryDialog.VideoPick() {
                    @Override public void onPick(Uri uri, boolean video) {
                        applyPickedVideo(uri);
                    }
                }, new Runnable() {
                    @Override public void run() { refreshInsets(); }
                });
    }

    private void hideKeyboard() {
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager)
                            getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null && input != null) {
                imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
            }
        } catch (Exception ignored) {
        }
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms,
                                                     int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        // The album and the file picker both ask for storage access; each
        // opens itself from here. The microphone only needs a fresh hold.
        if (req == MediaSave.REQ_WRITE) {
            Runnable r = pendingSave;
            pendingSave = null;
            if (r != null && results != null && results.length > 0
                    && results[0] == android.content.pm.PackageManager
                            .PERMISSION_GRANTED) {
                r.run();
            } else {
                toast("没有保存权限，无法存到相册");
            }
            return;
        }
        GalleryDialog.onPermissionResult(this, req, results);
        if (FileDialog.onPermissionResult(this, req, results)) return;
        if (req == REQ_RECORD_AUDIO && results != null && results.length > 0
                && results[0] == android.content.pm.PackageManager
                        .PERMISSION_GRANTED) {
            toast("录音权限已开启，按住话筒就能说");
        }
    }

    /** Legacy single-photo picker path; normal picks go through the batch. */
    private void applyPickedUri(Uri uri) {
        java.util.List<Uri> one = new java.util.ArrayList<Uri>();
        one.add(uri);
        applyPickedUris(one);
    }

    /** Compress each picked photo to its own local file and preview it. */
    private void applyPickedUris(java.util.List<Uri> uris) {
        int added = 0;
        for (Uri uri : uris) {
            try {
                byte[] jpeg = compress(uri);
                if (jpeg == null) continue;
                String name = "img_" + UUID.randomUUID().toString() + ".jpg";
                FileOutputStream fos = openFileOutput(name, MODE_PRIVATE);
                fos.write(jpeg);
                fos.close();
                pendingImages.add(name);
                addPreviewThumb(name);
                added++;
            } catch (Exception e) {
            }
        }
        if (added > 0) {
            refreshPreviewHint();
            previewBar.setVisibility(View.VISIBLE);
            refreshInsets();
            toast("已加好 " + added + " 张，写点什么或直接发送");
        } else {
            toast("图片读不出来，换一张试试");
        }
    }

    /** Extract a few keyframes from a video so a vision model can actually see it. */
    private void applyPickedVideo(final Uri uri) {
        hideKeyboard();
        toast("正在从视频里抽出画面…");
        new Thread(new Runnable() {
            @Override public void run() {
                android.media.MediaMetadataRetriever mr =
                        new android.media.MediaMetadataRetriever();
                try {
                    mr.setDataSource(ChatActivity.this, uri);
                    long durMs = 0;
                    try {
                        durMs = Long.parseLong(mr.extractMetadata(
                                android.media.MediaMetadataRetriever.METADATA_KEY_DURATION));
                    } catch (Exception ignored) {}
                    long[] at = durMs > 1500
                            ? new long[] { durMs / 5, durMs / 2, durMs * 4 / 5 }
                            : new long[] { 0, Math.max(1, durMs / 2) };
                    final java.util.ArrayList<String> names =
                            new java.util.ArrayList<String>();
                    for (long ms : at) {
                        android.graphics.Bitmap bm = mr.getFrameAtTime(
                                ms * 1000L,
                                android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                        if (bm == null) continue;
                        byte[] jpeg = compressBitmap(bm);
                        String name = "vid_" + UUID.randomUUID().toString() + ".jpg";
                        FileOutputStream fos = openFileOutput(name, MODE_PRIVATE);
                        fos.write(jpeg);
                        fos.close();
                        names.add(name);
                    }
                    final long seconds = Math.max(1, durMs / 1000);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (names.isEmpty()) {
                                toast("视频抽不出画面，换一个试试");
                                return;
                            }
                            for (int i = 0; i < names.size(); i++) {
                                pendingImages.add(names.get(i));
                                addPreviewThumb(names.get(i));
                                if (i == 0) imageCaptions.put(names.get(i),
                                        "【我发来一段 " + seconds
                                        + " 秒的视频，下面几张是从视频里抽出的画面，结合画面回我】");
                            }
                            refreshPreviewHint();
                            previewBar.setVisibility(View.VISIBLE);
                            refreshInsets();
                            toast("已抽出 " + names.size() + " 帧，写点什么或直接发送");
                        }
                    });
                } catch (Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            toast("视频读不出来：" + e.getMessage());
                        }
                    });
                } finally {
                    try { mr.release(); } catch (Exception ignored) {}
                }
            }
        }, "xlx-video-frames").start();
    }

    private static byte[] compressBitmap(android.graphics.Bitmap bm) {
        int w = bm.getWidth(), h = bm.getHeight(), max = 720;
        if (w > max || h > max) {
            double s = Math.min((double) max / w, (double) max / h);
            bm = android.graphics.Bitmap.createScaledBitmap(bm,
                    Math.max(1, (int) (w * s)), Math.max(1, (int) (h * s)), true);
        }
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 78, bos);
        return bos.toByteArray();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_BOT_CROP || req == REQ_MY_CROP) {
            byte[] jpeg = ImageCropActivity.lastBytes;
            ImageCropActivity.lastBytes = null;
            if (res == RESULT_OK && jpeg != null) {
                try {
                    if (req == REQ_MY_CROP) {
                        Store.setUserAvatarPath(this,
                                Avatar.saveLocalUser(this, jpeg));
                        toast("你的头像换好啦");
                    } else {
                        Store.setBotAvatarPath(this, convId,
                                Avatar.saveLocalFor(this, convId, jpeg));
                        toast("头像换好啦");
                    }
                    Avatar.invalidate();
                    recreate();
                } catch (Exception e) {
                    toast("图片处理失败，换一张试试");
                }
            }
            return;
        }
        if (req == REQ_AVATAR && res == RESULT_OK && data != null
                && data.getData() != null) {
            cropHerAvatar(data.getData());
            return;
        }
        if (req != REQ_PICK || res != RESULT_OK || data == null
                || data.getData() == null) return;
        applyPickedUri(data.getData());
    }

    private void clearPreview() {
        pendingImages.clear();
        imageCaptions.clear();
        previewStrip.removeAllViews();
        previewHint.setText("");
        previewBar.setVisibility(View.GONE);
    }

    private byte[] compress(Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) return null;
        BitmapFactory.decodeStream(in, null, bounds);
        in.close();

        int w = Math.max(1, bounds.outWidth);
        int h = Math.max(1, bounds.outHeight);
        int sample = 1;
        while (w / sample > 1280 || h / sample > 1280) sample *= 2;

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        InputStream in2 = getContentResolver().openInputStream(uri);
        if (in2 == null) return null;
        Bitmap bmp = BitmapFactory.decodeStream(in2, null, opts);
        in2.close();
        if (bmp == null) return null;

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, bos);
        byte[] out = bos.toByteArray();
        bmp.recycle();
        return out;
    }

    private byte[] readImageBytes(String name) {
        try {
            FileInputStream fis = openFileInput(name);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
            fis.close();
            return bos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------- 角色发来的图片
    /** How an image-generating model marks an incoming picture in the body. */
    private static final java.util.regex.Pattern IMAGE_TOKEN =
            java.util.regex.Pattern.compile(
                    "\\[IMAGE\\]\\s*(?:/media/)?([A-Za-z0-9_-]{1,64}\\.(?:png|jpe?g|gif|webp))",
                    java.util.regex.Pattern.CASE_INSENSITIVE);

    /** One in-flight download per attachment name, across all redraws. */
    private final java.util.Set<String> photoFetches =
            java.util.Collections.synchronizedSet(
                    new java.util.HashSet<String>());

    private static java.util.List<String> imageTokens(String text) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        if (text == null || text.indexOf("[IMAGE]") < 0) return out;
        java.util.regex.Matcher m = IMAGE_TOKEN.matcher(text);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    /**
     * One picture a generated-image model produced. The file is written under
     * generated/ (or the app's files directory), and {@link ChatMedia#image}
     * resolves it so {@link #loadThumb} and the full-screen preview keep
     * working exactly like a photo sent from this phone.
     */
    private void addPhotoBubble(PhotoBubbleLayout box, final String name) {
        final ImageView iv = new RoundPhotoView(this, box.photoRadii());
        int side = dp(150);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(side, side);
        iv.setLayoutParams(lp);
        iv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showImage(name); }
        });
        box.addView(iv);

        // Cached on this phone already: draw it, but decode off the main
        // thread — opening a chat must not wait for a wall of bitmaps.
        if (ChatMedia.image(this, name) != null) {
            loadPhotoAsync(iv, name, true);
            return;
        }
        // A 404 means the file is gone from the PC for good. Skipping it from
        // here on is what stops a trip to another app from flooding the
        // gateway with doomed downloads when we come back and redraw.
        if (Store.imageMissing(this, name)) return;
        if (!photoFetches.add(name)) return;
        ChatClient.fetchBytes(Store.url(this), Store.key(this),
                "/attachment/" + name, new ChatClient.BytesCallback() {
            @Override public void onDone(final byte[] data) {
                photoFetches.remove(name);
                final Bitmap bmp = decodeBytes(data);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (bmp == null) return;
                        saveLocalImage(name, data);
                        bindPhoto(iv, bmp);
                    }
                });
            }
            @Override public void onError(final String message) {
                photoFetches.remove(name);
                // Only a definite "not on the server" is permanent. A radio
                // hand-off must stay retryable on the next visit.
                if (message != null && message.startsWith("HTTP 4")) {
                    Store.markImageMissing(ChatActivity.this, name);
                }
            }
        });
    }

    /** The user's own photo, as the top row of the shared bubble. */
    private void addOwnPhoto(PhotoBubbleLayout box, final String image,
                             boolean hasText) {
        final ImageView iv = new RoundPhotoView(this, box.photoRadii());
        // The frame follows the PICTURE, in both directions. A fixed 240dp
        // frame left a band of bubble colour beside every tall photo, and the
        // old height cap made it worse: the whole picture was there, but it
        // looked stuffed into a box with odd blank margins all round.
        final int maxW = dp(240);
        final int maxH = ownPhotoMaxHeight();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                maxW, Math.round(maxW * 1.2f));
        iv.setLayoutParams(lp);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        // No separate card background: the shared bubble draws the frame and
        // leaves 3dp around this rounded photo.
        iv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showImage(image); }
        });
        box.addView(iv);

        PHOTO_EXEC.execute(new Runnable() {
            @Override public void run() {
                final Bitmap bmp = loadThumb(image);
                if (bmp == null) return;
                // Fit inside maxW × maxH with the SMALLER side shrinking:
                // the bubble hugs the picture, nothing is cropped, and no
                // stripe of bubble colour is left over.
                final int[] sz = fitPhoto(bmp.getWidth(), bmp.getHeight(),
                        maxW, maxH);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        LinearLayout.LayoutParams p =
                                (LinearLayout.LayoutParams) iv.getLayoutParams();
                        p.width = sz[0];
                        p.height = sz[1];
                        iv.setLayoutParams(p);
                        // The bubble is WRAP_CONTENT and hugs the widest child,
                        // so never force its width to the photo's: margins or a
                        // wider caption would push the picture outside the frame.
                        iv.setImageBitmap(bmp);
                    }
                });
            }
        });
    }

    /** The tallest a photo of my own may get, leaving the composer visible. */
    private int ownPhotoMaxHeight() {
        int screen = getResources().getDisplayMetrics().heightPixels;
        // The bubble hugs the picture, so the cap only decides how small a
        // very tall one gets drawn. Kept under ~40% of the screen so the
        // picture and the next message are on screen together.
        return Math.max(dp(220), Math.min(dp(340), Math.round(screen * 0.42f)));
    }

    /**
     * Scale a picture to fit inside {@code maxW × maxH} while keeping its own
     * shape, so the frame never needs to crop it.
     */
    private static int[] fitPhoto(int bw, int bh, int maxW, int maxH) {
        if (bw <= 0 || bh <= 0) return new int[]{maxW, maxH};
        float s = Math.min(maxW / (float) bw, maxH / (float) bh);
        return new int[]{Math.max(1, Math.round(bw * s)),
                         Math.max(1, Math.round(bh * s))};
    }

    /** One background worker for all photo decodes on this screen. */
    private final java.util.concurrent.ExecutorService PHOTO_EXEC =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    /** GIF stickers play as animated Drawables inside the normal photo bubble. */
    private boolean bindGifIfAny(ImageView iv, String name) {
        if (!StickerGif.isGif(name)) return false;
        File f = ChatMedia.image(this, name);
        if (f == null || !f.isFile() || f.length() > 8L * 1024 * 1024) return false;
        try {
            FileInputStream fi = new FileInputStream(f);
            byte[] raw = new byte[(int) f.length()];
            int off = 0;
            while (off < raw.length) {
                int r = fi.read(raw, off, raw.length - off);
                if (r < 0) break;
                off += r;
            }
            fi.close();
            byte[] data = java.util.Arrays.copyOf(raw, off);
            android.graphics.drawable.Drawable anim = StickerGif.make(data);
            if (anim == null) return false;
            int[] sz = fitPhoto(anim.getIntrinsicWidth(), anim.getIntrinsicHeight(),
                    dp(180), dp(180));
            ViewGroup.LayoutParams lp = iv.getLayoutParams();
            lp.width = sz[0];
            lp.height = sz[1];
            iv.setLayoutParams(lp);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setImageDrawable(anim);
            if (Build.VERSION.SDK_INT >= 28
                    && anim instanceof android.graphics.drawable.AnimatedImageDrawable)
                ((android.graphics.drawable.AnimatedImageDrawable) anim).start();
            return true;
        } catch (Exception ignored) {}
        return false;
    }

    /**
     * Decode a locally cached photo off the main thread. keepPlaceholder
     * leaves the loading frame in place when the file turns out to be gone
     * (her photos wait for a download); otherwise the empty frame is removed,
     * exactly like the old synchronous path skipped missing photos.
     */
    private void loadPhotoAsync(final ImageView iv, final String name,
                                final boolean keepPlaceholder) {
        PHOTO_EXEC.execute(new Runnable() {
            @Override public void run() {
                final Bitmap bmp = loadThumb(name);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (bindGifIfAny(iv, name)) return;
                        if (bmp != null) {
                            bindPhoto(iv, bmp);
                            return;
                        }
                        if (keepPlaceholder) return;
                        ViewGroup parent = (ViewGroup) iv.getParent();
                        if (parent != null) parent.removeView(iv);
                    }
                });
            }
        });
    }

    /**
     * One bubble holding a photo and its caption in a single glass frame.
     * <p>The bubble keeps 3dp inset on all sides and the photo rounds its own
     * corners, QQ-style: the picture never touches the outer border, and the
     * caption and the picture stay 3dp apart. Only the bubble background and
     * its outline stroke are drawn here; children are no longer clipped to
     * the outer silhouette.
     */
    private static final class PhotoBubbleLayout extends LinearLayout {
        private final Drawable bg;
        private final float[] radii;
        private final int inset;
        private final Path innerClip = new Path();

        PhotoBubbleLayout(Context c, Theme t, boolean mine) {
            super(c);
            float r = Ui.dockR(c), small = Ui.dp(c, 6);
            // One outline for background, stroke, inner clip and photo:
            // a GradientDrawable has no hidden padding, so the 3dp gap and
            // the rounded photo stay strictly inside the bubble outline.
            radii = BubbleStyle.radii(c, mine, r, small);
            int[] col = BubbleStyle.glassColors(c, t, mine);
            // 0 means "fall back to the theme palette", exactly as
            // GlassBubbleView.setOutfit() does. Reading col[0]/col[1] raw made
            // my photo bubble transparent under the theme skin and dropped its
            // outline, so the caption and picture appeared naked while plain
            // text kept a bubble. Reuse the same palette resolution here.
            BubbleTheme th = BubbleTheme.of(t.isDark, mine)
                    .withColors(col[0], col[1], col[2], 0);
            GradientDrawable gd = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[] { th.bodyTop, th.bodyBottom });
            gd.setCornerRadii(radii);
            int[] st = BubbleStyle.stroke(c, t, mine);
            int sw = st[0] > 0 ? st[0]
                    : Math.max(1, Math.round(th.strokeDp
                            * c.getResources().getDisplayMetrics().density));
            gd.setStroke(sw, th.outerStroke);
            bg = gd;
            inset = Ui.dp(c, 3);
            setBackground(null);
            setWillNotDraw(false);
            setPadding(inset, inset, inset, inset);
        }

        @Override protected void onSizeChanged(int w, int h,
                                               int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            innerClip.reset();
            if (w <= 0 || h <= 0) return;
            float cap = Math.min(w, h) / 2f;
            float[] r = new float[8];
            float[] ri = new float[8];
            for (int i = 0; i < 8; i++) {
                r[i] = Math.min(radii[i], cap);
                ri[i] = Math.min(Math.max(0f, radii[i] - inset),
                        Math.max(0f, cap - inset));
            }
            roundPath(innerClip, inset, inset, w - inset, h - inset, ri);
        }

        private static void roundPath(Path path, float l, float t,
                                      float right, float bottom, float[] r) {
            float w = right - l, h = bottom - t;
            path.moveTo(l + r[0], t);
            path.lineTo(right - r[2], t);
            path.quadTo(right, t, right, t + r[3]);
            path.lineTo(right, bottom - r[4]);
            path.quadTo(right, bottom, right - r[5], bottom);
            path.lineTo(l + r[6], bottom);
            path.quadTo(l, bottom, l, bottom - r[7]);
            path.lineTo(l, t + r[1]);
            path.quadTo(l, t, l + r[0], t);
            path.close();
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            bg.setBounds(0, 0, w, h);
            bg.draw(canvas);
            canvas.save();
            canvas.clipPath(innerClip);
            super.dispatchDraw(canvas);
            canvas.restore();
        }

        /** Four photo corner radii (TL, TR, BR, BL), inset to match this skin. */
        float[] photoRadii() {
            return new float[] {
                Math.max(0f, radii[0] - inset),
                Math.max(0f, radii[2] - inset),
                Math.max(0f, radii[4] - inset),
                Math.max(0f, radii[6] - inset)
            };
        }
    }

    /** A photo clipped to the active bubble shape's corner radii minus inset. */
    private static final class RoundPhotoView extends ImageView {
        private final float[] corner;
        private final Path clip = new Path();

        RoundPhotoView(Context c, float[] corner) {
            super(c);
            this.corner = corner;
            setScaleType(ImageView.ScaleType.FIT_CENTER);
        }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            clip.reset();
            if (w <= 0 || h <= 0) return;
            float cap = Math.min(w, h) / 2f;
            float tl = Math.min(corner[0], cap), tr = Math.min(corner[1], cap);
            float br = Math.min(corner[2], cap), bl = Math.min(corner[3], cap);
            clip.moveTo(tl, 0);
            clip.lineTo(w - tr, 0);
            clip.quadTo(w, 0, w, tr);
            clip.lineTo(w, h - br);
            clip.quadTo(w, h, w - br, h);
            clip.lineTo(bl, h);
            clip.quadTo(0, h, 0, h - bl);
            clip.lineTo(0, tl);
            clip.quadTo(0, 0, tl, 0);
            clip.close();
        }

        @Override public void draw(Canvas canvas) {
            // ImageView paints its bitmap in onDraw(), which runs BEFORE
            // dispatchDraw(): clipping only in dispatchDraw() left the photo
            // square-cornered on top of the bubble. Clip the whole draw pass.
            if (getWidth() <= 0 || getHeight() <= 0) {
                super.draw(canvas);
                return;
            }
            canvas.save();
            canvas.clipPath(clip);
            super.draw(canvas);
            canvas.restore();
        }
    }

    /** Size the frame to the photo's own shape inside the shared bubble. */
    private void bindPhoto(ImageView iv, Bitmap bmp) {
        // Same rule as my own pictures: never clamp one side on its own. A
        // tall sticker was being forced into a square frame and CENTER_CROP
        // then trimmed its top and bottom.
        int[] sz = fitPhoto(bmp.getWidth(), bmp.getHeight(), dp(180), dp(180));
        ViewGroup.LayoutParams lp = iv.getLayoutParams();
        lp.width = sz[0];
        lp.height = sz[1];
        iv.setLayoutParams(lp);
        // Let the PhotoBubbleLayout size itself: forcing the parent's width to
        // one photo's clips a wider caption or another photo in the same row.
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setImageBitmap(bmp);
    }

    private static Bitmap decodeBytes(byte[] data) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 2;
            Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, o);
            return bmp != null ? bmp
                    : BitmapFactory.decodeByteArray(data, 0, data.length);
        } catch (Throwable e) {
            return null;
        }
    }

    private void saveLocalImage(String name, byte[] data) {
        try {
            File f = new File(getFilesDir(), name);
            FileOutputStream out = new FileOutputStream(f);
            try { out.write(data); } finally { out.close(); }
        } catch (Exception ignored) {
        }
    }

    private Bitmap loadThumb(String name) {
        try {
            File f = ChatMedia.image(this, name);
            if (f == null) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 4;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        } catch (Exception e) {
            return null;
        }
    }

    /** Full-screen preview for any photo sent in this conversation. */
    private void showImage(String name) {
        final File file = ChatMedia.image(this, name);
        Bitmap bmp = loadFull(name);
        if (bmp == null) {
            toast("这张图片在本机已经找不到了");
            return;
        }
        final Dialog d = new Dialog(this,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout box = new FrameLayout(this);
        box.setBackgroundColor(0xFF000000);
        // QQ-style viewer: a softly blurred, darkened version of the photo
        // fills the background instead of a hard black band above/below it.
        Bitmap backdrop = blurBackdrop(bmp);
        if (backdrop != null) {
            android.graphics.drawable.BitmapDrawable bd =
                    new android.graphics.drawable.BitmapDrawable(
                            getResources(), backdrop);
            bd.setGravity(Gravity.CENTER);
            box.setBackground(bd);
        }

        ImageView gifView = new ImageView(this);
        gifView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        boolean gifPlaying = false;
        if (StickerGif.isGif(name) && file != null && file.isFile()
                && file.length() <= 8L * 1024 * 1024) {
            try {
                FileInputStream fi = new FileInputStream(file);
                byte[] raw = new byte[(int) file.length()];
                int off = 0;
                while (off < raw.length) {
                    int r = fi.read(raw, off, raw.length - off);
                    if (r < 0) break;
                    off += r;
                }
                fi.close();
                gifPlaying = StickerGif.show(gifView,
                        java.util.Arrays.copyOf(raw, off));
            } catch (Exception ignored) {}
        }
        // Static photos use the shared zoom viewer: double tap or pinch to
        // zoom, drag when zoomed, single tap to close. GIFs keep their player.
        final View big = gifPlaying ? gifView
                : new PhotoZoomView(this, bmp, new PhotoZoomView.OnTap() {
                    @Override public void onSingleTap(float x, float y) {
                        photoCloseAnim(d, box);
                    }
                });
        box.addView(big, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout topActions = new LinearLayout(this);
        topActions.setOrientation(LinearLayout.HORIZONTAL);
        topActions.setGravity(Gravity.CENTER_VERTICAL);
        TextView toSticker = Ui.pill(this, "存为表情包", 0xBB333333, 0xFFFFFFFF, 13, 10);
        toSticker.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                saveChatImageAsSticker(file, name, d);
            }
        });
        topActions.addView(toSticker);

        TextView save = Ui.pill(this, "保存", 0xBB333333, 0xFFFFFFFF, 13, 10);
        LinearLayout.LayoutParams sap = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        sap.leftMargin = dp(8);
        save.setLayoutParams(sap);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                requestSaveImage(file, name);
            }
        });
        topActions.addView(save);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        sp.topMargin = dp(12);
        sp.rightMargin = dp(14);
        topActions.setLayoutParams(sp);
        box.addView(topActions);

        TextView tip = Ui.text(this, "双击或双指缩放 · 单击关闭", 11, 0xCCFFFFFF, false);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, 0, 0, dp(28));
        box.addView(tip, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        View.OnClickListener close = new View.OnClickListener() {
            @Override public void onClick(View v) {
                photoCloseAnim(d, box);
            }
        };
        box.setOnClickListener(close);

        d.setContentView(box);
        showPhotoDialog(d, box);
    }

    /** Opaque black status/nav bars, pop-in and shrink-out for photo dialogs. */
    private void showPhotoDialog(final Dialog d, final FrameLayout box) {
        Window w = d.getWindow();
        if (w != null) {
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
            w.setBackgroundDrawableResource(android.R.color.black);
            w.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                    | WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                    | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            w.addFlags(WindowManager.LayoutParams
                    .FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            if (Build.VERSION.SDK_INT >= 21) {
                w.setStatusBarColor(Color.BLACK);
                w.setNavigationBarColor(Color.BLACK);
            }
            if (Build.VERSION.SDK_INT >= 29) {
                w.setNavigationBarContrastEnforced(false);
            }
            View decor = w.getDecorView();
            int vis = decor.getSystemUiVisibility();
            vis &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            vis &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            vis &= ~View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
            vis &= ~View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            vis &= ~View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
            decor.setSystemUiVisibility(vis);
        }
        d.setOnKeyListener(new DialogInterface.OnKeyListener() {
            @Override public boolean onKey(DialogInterface dialog, int keyCode,
                                           android.view.KeyEvent event) {
                if (keyCode == android.view.KeyEvent.KEYCODE_BACK
                        && event.getAction() == android.view.KeyEvent.ACTION_UP) {
                    photoCloseAnim(d, box);
                    return true;
                }
                return false;
            }
        });
        d.show();
        Window sw = d.getWindow();
        if (sw != null) {
            sw.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            if (Build.VERSION.SDK_INT >= 21) {
                sw.setStatusBarColor(Color.BLACK);
                sw.setNavigationBarColor(Color.BLACK);
            }
        }
        box.setAlpha(0f);
        box.setScaleX(0.9f);
        box.setScaleY(0.9f);
        box.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(200)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private static void photoCloseAnim(final Dialog d, final FrameLayout box) {
        if (d == null || !d.isShowing()) return;
        if (box == null) { d.dismiss(); return; }
        if (Boolean.TRUE.equals(box.getTag())) return;
        box.setTag(Boolean.TRUE);
        box.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f)
                .setDuration(160)
                .setInterpolator(
                        new android.view.animation.AccelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        box.setTag(null);
                        try { d.dismiss(); } catch (Throwable ignored) {}
                    }
                }).start();
    }

    /** Save a chat photo into the local sticker library from the full-screen viewer. */
    private void saveChatImageAsSticker(final File file, final String name,
                                        final android.app.Dialog d) {
        if (file == null || !file.isFile()) { toast("找不到原图，无法收藏"); return; }
        new Thread(new Runnable() {
            @Override public void run() {
                String msg;
                try {
                    FileInputStream fi = new FileInputStream(file);
                    byte[] raw = new byte[(int) file.length()];
                    int off = 0;
                    while (off < raw.length) {
                        int r = fi.read(raw, off, raw.length - off);
                        if (r < 0) break;
                        off += r;
                    }
                    fi.close();
                    String res = StickerStore.addBytes(ChatActivity.this, name,
                            java.util.Arrays.copyOf(raw, off), StickerStore.stem(name),
                            "聊天收藏");
                    if (res.isEmpty()) msg = "已存为表情包";
                    else if (res.startsWith("DUPLICATE:")) msg = "这个表情包已经导入过了";
                    else msg = "收藏失败：" + res;
                } catch (Exception e) {
                    msg = "收藏失败：" + e.getMessage();
                }
                final String out = msg;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        toast(out);
                        d.dismiss();
                    }
                });
            }
        }).start();
    }

    /** Full-screen photo viewer: edge-to-edge black, white status icons. */
    private void blackSystemBars(Window w) {
        Ui.immersiveDialog(w, this);
        if (w == null) return;
        View decor = w.getDecorView();
        int vis = decor.getSystemUiVisibility();
        vis &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        vis &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        decor.setSystemUiVisibility(vis);
    }

    /** Soft, darkened photo backdrop for the full-screen viewer (QQ style). */
    private Bitmap blurBackdrop(Bitmap src) {
        try {
            int w = src.getWidth(), h = src.getHeight();
            if (w <= 0 || h <= 0) return null;
            int max = Math.max(w, h);
            float s = 36f / max;
            Bitmap tiny = Bitmap.createScaledBitmap(src,
                    Math.max(1, Math.round(w * s)),
                    Math.max(1, Math.round(h * s)), true);
            float b = 720f / max;
            Bitmap blur = Bitmap.createScaledBitmap(tiny,
                    Math.max(1, Math.round(w * b)),
                    Math.max(1, Math.round(h * b)), true);
            new Canvas(blur).drawARGB(0x99, 10, 10, 16);
            return blur;
        } catch (Throwable e) {
            return null;
        }
    }

    private Bitmap loadFull(String name) {
        try {
            File f = ChatMedia.image(this, name);
            if (f == null) return null;
            BitmapFactory.Options b = new BitmapFactory.Options();
            b.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), b);
            int sample = 1;
            while (b.outWidth / sample > 1600 || b.outHeight / sample > 1600) {
                sample *= 2;
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        } catch (Exception e) {
            return null;
        }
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

    // ---------------------------------------------------------------- search
    /** Local full-text search across every conversation on this phone. */
    private void showSearch() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(6), dp(18), dp(0));

        final EditText q = new EditText(this);
        q.setHint("搜聊天记录里的字，全部对话都会找");
        q.setHintTextColor(t.subText);
        q.setTextSize(14);
        q.setTextColor(t.text);
        q.setSingleLine(true);
        q.setBackground(Ui.card(this, t.inputBg, t.border, dp(10)));
        q.setPadding(dp(12), dp(12), dp(12), dp(12));
        box.addView(q, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        final TextView count = Ui.text(this, "输入关键字开始搜索",
                11, t.subText, false);
        count.setPadding(dp(2), dp(8), 0, dp(4));
        box.addView(count);

        final LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(results, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        box.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(320)));

        final android.app.Dialog dlg = Dialogs.custom(this, t, "搜索聊天记录",
                box, "关闭");

        q.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a,
                                                    int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a,
                                                int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                renderSearch(s.toString().trim(), results, count, dlg);
            }
        });
        q.requestFocus();
        q.postDelayed(new Runnable() {
            @Override public void run() {
                android.view.inputmethod.InputMethodManager imm =
                        (android.view.inputmethod.InputMethodManager)
                                getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(q,
                            android.view.inputmethod.InputMethodManager
                                    .SHOW_IMPLICIT);
                }
            }
        }, 150);
    }

    private void renderSearch(String query, LinearLayout results,
                              TextView count, final android.app.Dialog dlg) {
        results.removeAllViews();
        if (query.length() == 0) {
            count.setText("输入关键字开始搜索");
            return;
        }
        JSONArray hits = Store.search(this, query);
        count.setText(hits.length() == 0
                ? "没有找到包含「" + query + "」的记录"
                : "找到 " + hits.length() + " 条 · 点一条跳过去");
        for (int i = 0; i < hits.length(); i++) {
            JSONObject h = hits.optJSONObject(i);
            if (h != null) results.addView(searchRow(h, query, dlg));
        }
    }

    private View searchRow(final JSONObject h, String query,
                           final android.app.Dialog dlg) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(Glass.card(this, t, dp(11)));
        row.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(7);
        row.setLayoutParams(lp);

        long ts = h.optLong("ts", 0L);
        String when = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                .format(new Date(ts == 0 ? System.currentTimeMillis() : ts));
        row.addView(Ui.text(this, h.optString("title", "对话") + " · " + when,
                10, t.primary, true));

        String who = h.optInt("mine", 0) == 1 ? "我：" : convTitle + "：";
        TextView body = Ui.text(this, who + snippet(h.optString("text", ""),
                query), 12, t.text, false);
        body.setPadding(0, dp(3), 0, 0);
        body.setMaxLines(3);
        body.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(body);

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                String cid = h.optString("cid", "");
                if (cid.equals(convId)) {
                    toast("这条就在当前对话里");
                    return;
                }
                Intent i = new Intent(ChatActivity.this, ChatActivity.class);
                i.putExtra("conv_id", cid);
                startActivity(i);
            }
        });
        return row;
    }

    private String snippet(String text, String query) {
        String one = text.replace('\n', ' ').trim();
        String lower = one.toLowerCase(Locale.getDefault());
        String needle = query.toLowerCase(Locale.getDefault());
        int at = lower.indexOf(needle);
        if (at < 0) {
            return one.length() > 60 ? one.substring(0, 60) + "…" : one;
        }
        int from = Math.max(0, at - 16);
        int to = Math.min(one.length(), at + needle.length() + 34);
        return (from > 0 ? "…" : "") + one.substring(from, to)
                + (to < one.length() ? "…" : "");
    }

    private void toast(final String s) {
        // Same guard as MainActivity: a reply callback that lands off the
        // main thread must not throw while building the Toast handler.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
        } else {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    Toast.makeText(ChatActivity.this, s,
                            Toast.LENGTH_SHORT).show();
                }
            });
        }
    }

    private int dp(int v) { return Ui.dp(this, v); }
}
