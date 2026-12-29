package com.weavestars.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * A group chat that uses the ordinary conversation screen's glass bubbles,
 * avatars, frosted header/footer and composer. Only the routing is different:
 * one user line goes to the gateway, which lets at most two characters answer.
 */
public class GroupChatActivity extends Activity {

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final long TIME_GAP = 10 * 60 * 1000L;
    private static final int AVATAR_DP = 38;

    private Theme t;
    private String gid, gname;
    private JSONArray members;
    private LinearLayout thread;
    private ScrollView scroll;
    private EditText input;
    private boolean sending;
    private int lastSeq;
    private long lastTs;
    private int screenWidth;
    private int statusInset;
    private TextView titleView;
    private TextView subView;
    private LinearLayout emojiPanel;
    private PopupWindow mentionPopup;
    private int mentionStart = -1;
    private LinearLayout rootView;
    private View composerView;
    private int kbPadded = 0;
    private int kbHeight = 0;
    private boolean imeInsetsMode = false;
    private boolean imeScrollPending = false;
    /** Pre-draw pin: keep the newest row in view while layout settles. */
    private boolean pinNewest = false;
    private long pinUntil = 0L;
    private android.view.ViewTreeObserver.OnPreDrawListener bottomGuard;
    private boolean bottomGuardAttached = false;
    private boolean heightGuardAttached = false;
    /** Set when the reader scrolls up into history; a poll redraw must not
     *  yank them back to the newest bubble until they return to the bottom. */
    private boolean userScrolled = false;

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!isFinishing() && !LocalBrain.enabled(GroupChatActivity.this)) refresh();
            H.postDelayed(this, 2500);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        t = Theme.get(this);
        imeInsetsMode = android.os.Build.VERSION.SDK_INT >= 30;
        // Match ChatActivity exactly: the keyboard is delivered as a window
        // inset and the composer is lifted by root padding. Without this the
        // window uses the default ADJUST_PAN, so the whole screen slides up
        // under the keys AND the inset handler pads it again — the body no
        // longer follows the input field and jumps when the room opens.
        getWindow().setSoftInputMode(
                (imeInsetsMode
                        ? android.view.WindowManager.LayoutParams
                                .SOFT_INPUT_ADJUST_NOTHING
                        : android.view.WindowManager.LayoutParams
                                .SOFT_INPUT_ADJUST_RESIZE)
                        | android.view.WindowManager.LayoutParams
                                .SOFT_INPUT_STATE_UNCHANGED);
        statusInset = Ui.immersive(this);
        screenWidth = getResources().getDisplayMetrics().widthPixels;
        gid = getIntent().getStringExtra("gid");
        JSONObject g = Store.group(this, gid);
        gname = g == null ? "群聊" : g.optString("name", "群聊");
        // Opening the room consumes its unread badge and system reminder.
        Store.clearGroupUnread(this, gid);
        Notifier.clearGroup(this, gid);
        members = g == null ? new JSONArray() : g.optJSONArray("members");
        if (members == null) members = new JSONArray();
        JSONArray cached = Store.groupMessages(this, gid);
        for (int i = 0; i < cached.length(); i++) {
            JSONObject row = cached.optJSONObject(i);
            if (row != null && row.optInt("seq") > lastSeq) {
                lastSeq = row.optInt("seq");
            }
        }
        buildUi();
        redraw();
        refresh();
        H.postDelayed(poll, 2500);
    }

    private void buildUi() {
        // Same shell as ChatActivity: the column scrolls under a live-blurred
        // floating bar and the composer sits on the frosted footer.
        LinearLayout root = new LinearLayout(this);
        rootView = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(t.pageBg);

        final View header = buildHeader();

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setSaveEnabled(false);
        attachScrollGuard();
        thread = new LinearLayout(this);
        thread.setOrientation(LinearLayout.VERTICAL);
        thread.setPadding(dp(12), dp(10), dp(12), dp(12));
        thread.setSaveEnabled(false);
        scroll.addView(thread, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout listBox = new FrameLayout(this);
        listBox.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(listBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final View composer = buildComposer();
        composerView = composer;
        final FrameLayout shell = new FrameLayout(this);
        shell.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        final int tail = 0;
        final FrostHeader frost = new FrostHeader(this, t, listBox);
        final FrostFooter footer = new FrostFooter(this, t, listBox);
        shell.addView(frost, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64) + tail,
                Gravity.TOP));
        shell.addView(header, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        final FrameLayout bottomSlot = new FrameLayout(this);
        bottomSlot.addView(footer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64) + tail));
        bottomSlot.addView(composer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        root.addView(bottomSlot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        header.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t0, int r,
                                                 int b, int ol, int ot,
                                                 int or, int ob) {
                int h = v.getHeight();
                if (h <= 0) return;
                frost.setBarHeight(h);
                FrameLayout.LayoutParams lp =
                        (FrameLayout.LayoutParams) frost.getLayoutParams();
                if (lp.height != h + tail) {
                    lp.height = h + tail;
                    frost.setLayoutParams(lp);
                }
                if (thread != null) {
                    thread.setPadding(dp(12), h + dp(4), dp(12), dp(2));
                }
            }
        });
        composer.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t0, int r,
                                                 int b, int ol, int ot,
                                                 int or, int ob) {
                int h = v.getHeight();
                if (h <= 0) return;
                footer.setBarHeight(h);
                FrameLayout.LayoutParams lp =
                        (FrameLayout.LayoutParams) footer.getLayoutParams();
                if (lp.height != h + tail) {
                    lp.height = h + tail;
                    footer.setLayoutParams(lp);
                }
            }
        });
        shell.getViewTreeObserver().addOnScrollChangedListener(
                new android.view.ViewTreeObserver.OnScrollChangedListener() {
                    @Override public void onScrollChanged() {
                        frost.onContentMoved();
                        footer.onContentMoved();
                    }
                });
        setContentView(Glass.wrap(this, shell, t));
        View content = getWindow().getDecorView().findViewById(android.R.id.content);
        View screen = (content instanceof android.view.ViewGroup
                && ((android.view.ViewGroup) content).getChildCount() > 0)
                ? ((android.view.ViewGroup) content).getChildAt(0) : shell;
        frost.setSource(screen);
        frost.setSkipViews(frost, header, footer);
        footer.setSource(screen);
        footer.setSkipViews(footer, frost, header, composer);
        Ui.trackNav(this, composer, 0, false);
        if (imeInsetsMode) trackImeInsets(root);
        input.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus) scheduleScroll();
            }
        });
    }

    /** Keep the composer above the keys and the newest line in view. */
    private void trackImeInsets(final View root) {
        root.setOnApplyWindowInsetsListener(
                new View.OnApplyWindowInsetsListener() {
            @Override public android.view.WindowInsets onApplyWindowInsets(
                    View v, android.view.WindowInsets insets) {
                int ime = 0;
                try {
                    ime = insets.getInsets(
                            android.view.WindowInsets.Type.ime()).bottom;
                } catch (Throwable ignored) {
                }
                if (ime > dp(120) && ime < dp(700)) kbHeight = ime;
                if (composerView != null && ime > dp(120)
                        && (emojiPanel == null
                            || emojiPanel.getVisibility() != View.VISIBLE)) {
                    int pb = composerView.getPaddingBottom();
                    if (pb != 0) {
                        composerView.setPadding(
                                composerView.getPaddingLeft(),
                                composerView.getPaddingTop(),
                                composerView.getPaddingRight(), 0);
                    }
                }
                int wanted = (emojiPanel != null
                        && emojiPanel.getVisibility() == View.VISIBLE) ? 0 : ime;
                if (wanted != kbPadded) {
                    kbPadded = wanted;
                    root.setPadding(root.getPaddingLeft(),
                            root.getPaddingTop(),
                            root.getPaddingRight(), wanted);
                    scheduleScroll();
                }
                // The root grows/shrinks as the keys move. Without a height
                // guard the body keeps the pre-keyboard scroll offset and the
                // newest line hides behind the input field.
                if (wanted > dp(120) && !userScrolled) pinNewest = true;
                return insets;
            }
        });
        root.requestApplyInsets();
    }

    private void scheduleScroll() {
        if (imeScrollPending || rootView == null) return;
        imeScrollPending = true;
        rootView.postDelayed(new Runnable() {
            @Override public void run() {
                imeScrollPending = false;
                if (scroll != null && !userScrolled) scrollToBottom();
            }
        }, 90);
    }

    /** Jump to the newest row in the frame that is about to be drawn. */
    private void scrollToBottom() {
        if (scroll == null || thread == null) return;
        if (!userScrolled) armBottomGuard();
        jumpToBottom(0);
    }

    private void armBottomGuard() {
        if (scroll == null) return;
        pinNewest = true;
        pinUntil = System.currentTimeMillis() + 6000L;
        attachHeightGuard();
        if (bottomGuardAttached) return;
        bottomGuard = new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (scroll == null || thread == null) return true;
                if (!pinNewest) return true;
                if (userScrolled || System.currentTimeMillis() > pinUntil) {
                    pinNewest = false;
                    return true;
                }
                int visible = scroll.getHeight() - scroll.getPaddingTop()
                        - scroll.getPaddingBottom();
                if (visible <= 0) return true;
                int target = thread.getHeight() - visible;
                if (target < 0) target = 0;
                if (Math.abs(scroll.getScrollY() - target) > 1)
                    scroll.scrollTo(0, target);
                return true;
            }
        };
        scroll.getViewTreeObserver().addOnPreDrawListener(bottomGuard);
        bottomGuardAttached = true;
    }

    /** Catch a bubble that finishes measuring after the opening pin expired. */
    private void attachHeightGuard() {
        if (heightGuardAttached || thread == null) return;
        thread.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int top,
                    int r, int b, int ol, int ot, int oright, int ob) {
                if (userScrolled || scroll == null) return;
                int h = b - top;
                if (h == ob - ot) return;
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

    private boolean isAtBottom() {
        if (scroll == null || thread == null) return true;
        int visible = scroll.getHeight() - scroll.getPaddingTop()
                - scroll.getPaddingBottom();
        return scroll.getScrollY() + visible >= thread.getHeight() - dp(12);
    }

    /** Put the keyboard away when the reader starts dragging the history. */
    private void putKeyboardAway() {
        if (input == null) return;
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        if (input.hasFocus()) input.clearFocus();
    }

    private void dismissInputs() {
        if (emojiPanel != null && emojiPanel.getVisibility() == View.VISIBLE) {
            emojiPanel.setVisibility(View.GONE);
            return;
        }
        if (kbPadded > dp(120)) putKeyboardAway();
    }

    /** Retry until the ScrollView has a real height before jumping. */
    private void jumpToBottom(final int attempt) {
        if (scroll == null || thread == null) return;
        scroll.post(new Runnable() {
            @Override public void run() {
                if (scroll == null || thread == null) return;
                int visible = scroll.getHeight() - scroll.getPaddingTop()
                        - scroll.getPaddingBottom();
                if (visible <= 0) {
                    if (attempt < 20) scroll.postDelayed(new Runnable() {
                        @Override public void run() { jumpToBottom(attempt + 1); }
                    }, 16);
                    return;
                }
                int target = thread.getHeight() - visible;
                if (target > 0) scroll.scrollTo(0, target);
            }
        });
    }

    private View buildHeader() {
        SkipLayout header = new SkipLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.TRANSPARENT);
        header.setPadding(dp(6), dp(12) + statusInset, dp(10), dp(12));
        header.setElevation(0f);
        int ink = t.isDark ? 0xFFEDEAF9 : 0xFF2A2440;

        TextView back = new TextView(this);
        back.setText("\u2039");
        back.setTextColor(ink);
        back.setTextSize(28);
        back.setGravity(Gravity.CENTER);
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(38)));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        header.addView(back);

        View groupAvatar = groupAvatarView(AVATAR_DP);
        header.addView(groupAvatar, new LinearLayout.LayoutParams(
                dp(AVATAR_DP), dp(AVATAR_DP)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(9), 0, 0, 0);
        titleView = Ui.text(this, gname + "（" + memberCount() + "）",
                16, ink, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(titleView);
        subView = Ui.text(this, "点右上角看群资料", 11,
                t.isDark ? 0xFFB9C4DE : 0xFF6F6A93, false);
        titles.addView(subView);
        header.addView(titles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView menu = new TextView(this);
        menu.setText("\u2630");
        menu.setTextColor(ink);
        menu.setTextSize(21);
        menu.setGravity(Gravity.CENTER);
        menu.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        menu.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                GroupInfoDialog.show(GroupChatActivity.this, t, gid,
                        new GroupInfoDialog.Saved() {
                            @Override public void onSaved(JSONObject group) {
                                if (group == null) { finish(); return; }
                                recreate();
                            }
                        });
            }
        });
        header.addView(menu);
        return header;
    }

    /** Group photo when there is one, a themed glyph when there is not. */
    private View groupAvatarView(int sizeDp) {
        String path = Store.groupAvatarPath(this, gid);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        android.graphics.Bitmap bm = Avatar.circular(path, dp(sizeDp));
        if (bm != null) {
            iv.setImageBitmap(bm);
            return iv;
        }
        TextView glyph = Ui.avatar(this, "群", t.primary, sizeDp,
                Math.max(10, sizeDp / 3));
        glyph.setTextColor(Color.WHITE);
        return glyph;
    }

    /** Same single-owner touch listener as ChatActivity: any real vertical
     *  drag (up OR down) hands the list to the reader and disarms the bottom
     *  pin immediately, so browsing history never snaps back to the newest
     *  row. Returning to the bottom re-arms auto-follow. */
    private void attachScrollGuard() {
        scroll.setOnTouchListener(new View.OnTouchListener() {
            private float downY, downX;
            private boolean dragging;
            private boolean moved;
            @Override public boolean onTouch(View v, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        downY = e.getY();
                        downX = e.getX();
                        dragging = false;
                        moved = false;
                        break;
                    case android.view.MotionEvent.ACTION_MOVE:
                        float dy = Math.abs(e.getY() - downY);
                        if (Math.abs(e.getX() - downX) > dp(10)) moved = true;
                        if (dy > dp(10)) {
                            moved = true;
                            userScrolled = true;
                            pinNewest = false;   // the reader took over
                        }
                        if (!dragging && dy > dp(14)) {
                            dragging = true;
                            putKeyboardAway();
                        }
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                        if (!moved && !dragging) dismissInputs();
                        dragging = false;
                        moved = false;
                        if (isAtBottom()) userScrolled = false;
                        break;
                    case android.view.MotionEvent.ACTION_CANCEL:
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
    }

    /** Typing "@" opens a member picker: roles plus an @全体成员 entry. */
    private void showMentionPopup() {
        dismissMentionPopup();
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setBackground(Ui.card(this, t.inputBg, t.border, dp(12)));
        list.setPadding(dp(6), dp(6), dp(6), dp(6));

        for (int i = 0; i < members.length(); i++) {
            final String who = members.optString(i);
            final String name = Store.groupRoleName(who);
            list.addView(mentionItem(who, name));
        }
        list.addView(mentionItem("all", "全体成员"));

        mentionPopup = new PopupWindow(list,
                dp(190), LinearLayout.LayoutParams.WRAP_CONTENT, false);
        mentionPopup.setOutsideTouchable(true);
        mentionPopup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                Color.TRANSPARENT));
        int[] loc = new int[2];
        input.getLocationOnScreen(loc);
        int h = Math.min(dp(250), dp(46) * (members.length() + 1) + dp(16));
        mentionPopup.showAtLocation(input, Gravity.TOP | Gravity.START,
                Math.max(dp(8), loc[0] - dp(4)),
                Math.max(dp(8), loc[1] - h - dp(6)));
    }

    private View mentionItem(final String who, final String label) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        if ("all".equals(who)) {
            View av = Ui.avatar(this, "全", t.primary, 28, 10);
            row.addView(av, new LinearLayout.LayoutParams(dp(28), dp(28)));
        } else {
            row.addView(roleAvatar(who),
                    new LinearLayout.LayoutParams(dp(28), dp(28)));
        }
        TextView tv = Ui.text(this, label, 14, t.text, false);
        tv.setPadding(dp(10), 0, 0, 0);
        row.addView(tv);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String token = "all".equals(who) ? "@全体成员 "
                        : ("@" + label + " ");
                Editable e = input.getText();
                // Tap can move the cursor before this runs. Anchor on the
                // remembered '@' offset, not getSelectionStart(), or the
                // original '@' survives and we end up with two of them.
                int start = mentionStart;
                if (start < 0 || start >= e.length() || e.charAt(start) != '@') {
                    start = -1;
                    int cur = input.getSelectionStart();
                    for (int i = Math.max(0, cur - 1); i >= 0; i--) {
                        if (e.charAt(i) == '@') { start = i; break; }
                    }
                }
                if (start < 0) start = e.length();
                int end = start + 1;
                while (end < e.length() && !Character.isWhitespace(e.charAt(end))
                        && e.charAt(end) != '@') end++;
                e.replace(start, end, token);
                input.setSelection(start + token.length());
                dismissMentionPopup();
                input.requestFocus();
            }
        });
        return row;
    }

    private void dismissMentionPopup() {
        if (mentionPopup != null) {
            try { mentionPopup.dismiss(); } catch (Exception ignored) {}
            mentionPopup = null;
        }
        mentionStart = -1;
    }

    /** The private chat composer, minus the media pipeline the group cannot use yet. */
    private View buildComposer() {
        SkipLayout wrap = new SkipLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackgroundColor(Color.TRANSPARENT);
        wrap.setElevation(dp(8));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(4), dp(10), dp(4));

        FrameLayout field = new FrameLayout(this);
        field.setBackground(Ui.card(this, t.inputBg, t.border, dp(11)));
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        field.setLayoutParams(fp);

        input = new EditText(this);
        input.setHint("说点什么…");
        input.setHintTextColor(t.subText);
        input.setTextColor(t.text);
        input.setTextSize(15);
        input.setMaxLines(5);
        input.setMinHeight(dp(34));
        input.setGravity(Gravity.CENTER_VERTICAL);
        input.setBackground(null);
        input.setPadding(dp(12), dp(5), dp(42), dp(5));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a,
                    int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int start,
                    int before, int count) {
                if (count > 0 && start >= 0 && start < s.length()
                        && s.charAt(start) == '@') {
                    mentionStart = start;
                    showMentionPopup();
                } else if (mentionPopup != null && s.length() <= mentionStart) {
                    dismissMentionPopup();
                }
            }
            @Override public void afterTextChanged(Editable e) {}
        });
        field.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        ImageView mic = new ImageView(this);
        mic.setImageDrawable(Icons.of(this, Icons.MIC, t.primary));
        mic.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(
                dp(36), dp(36), Gravity.END | Gravity.CENTER_VERTICAL);
        mp.rightMargin = dp(2);
        mic.setLayoutParams(mp);
        mic.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Toast.makeText(GroupChatActivity.this,
                        "群聊语音还没接上，先打字吧", Toast.LENGTH_SHORT).show();
            }
        });
        field.addView(mic);
        row.addView(field, fp);

        TextView send = new TextView(this);
        send.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        LinearLayout.LayoutParams sp =
                (LinearLayout.LayoutParams) send.getLayoutParams();
        sp.leftMargin = dp(8);
        send.setBackground(Ui.softGradient(
                new int[] { t.accent, t.primary }, dp(10)));
        send.setGravity(Gravity.CENTER);
        send.setText("发送");
        send.setTextColor(Color.WHITE);
        send.setTextSize(13);
        send.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        send.setPadding(dp(16), 0, dp(16), 0);
        send.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { send(); }
        });
        row.addView(send);
        wrap.addView(row);

        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(dp(11), 0, dp(11), 0);
        tools.addView(toolButton("tools/emoji.png", Icons.TOOL_EMOJI,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { toggleEmoji(); }
                }));
        tools.addView(toolButton("tools/photo.png", Icons.TOOL_PHOTO,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Toast.makeText(GroupChatActivity.this,
                                "群聊发图还在路上，先发文字吧",
                                Toast.LENGTH_SHORT).show();
                    }
                }));
        tools.addView(toolButton("tools/cmd.png", Icons.TOOL_CMD,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Toast.makeText(GroupChatActivity.this,
                                "群聊暂不支持指令", Toast.LENGTH_SHORT).show();
                    }
                }));
        tools.addView(toolButton("tools/file.png", Icons.TOOL_FILE,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Toast.makeText(GroupChatActivity.this,
                                "群聊发文件还在路上，先发文字吧",
                                Toast.LENGTH_SHORT).show();
                    }
                }));
        wrap.addView(tools);

        emojiPanel = buildEmojiPanel();
        emojiPanel.setVisibility(View.GONE);
        wrap.addView(emojiPanel);
        return wrap;
    }

    private View toolButton(String asset, int fallback, View.OnClickListener l) {
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(8), dp(4), dp(8), dp(4));
        ImageView iv = new ImageView(this);
        int s = dp(27);
        iv.setLayoutParams(new FrameLayout.LayoutParams(s, s, Gravity.CENTER));
        android.graphics.Bitmap art = null;
        try {
            art = android.graphics.BitmapFactory.decodeStream(
                    getAssets().open(asset));
        } catch (Exception ignored) {}
        if (art != null) {
            iv.setImageBitmap(art);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        } else {
            iv.setImageDrawable(Icons.of(this, fallback,
                    Ui.withAlpha(t.text, 0xCC)));
        }
        box.addView(iv);
        box.setOnClickListener(l);
        Ui.press(box);
        box.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), 1f));
        return box;
    }

    private static final String[] EMOJI = {
        "😀", "😂", "🥰", "😊", "😴", "😭", "😡",
        "🤔", "😳", "🙃", "😎", "🤗", "🥳", "😇",
        "🤩", "😌", "😔", "😤", "🤯", "🥺", "😅",
        "🙈", "🙉", "🙊", "👀", "👍", "👎", "👏",
        "🙏", "💪", "🤝", "❤️", "💔", "✨", "🎉",
        "🌸", "🌙", "☀️", "🍀", "🔥", "💧", "🍰"
    };

    private void toggleEmoji() {
        if (emojiPanel == null) return;
        boolean show = emojiPanel.getVisibility() != View.VISIBLE;
        emojiPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager)
                    getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        } else {
            input.requestFocus();
        }
    }

    private LinearLayout buildEmojiPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(t.cardBg);
        panel.setPadding(dp(10), dp(6), dp(10), dp(12));
        panel.addView(Ui.divider(this, t.border, 1));
        ScrollView grid = new ScrollView(this);
        grid.setVerticalScrollBarEnabled(false);
        grid.setFillViewport(true);
        LinearLayout gridBox = new LinearLayout(this);
        gridBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout line = null;
        for (int i = 0; i < EMOJI.length; i++) {
            if (i % 7 == 0) {
                line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setPadding(0, dp(5), 0, 0);
                gridBox.addView(line);
            }
            final String e = EMOJI[i];
            TextView tv = new TextView(this);
            tv.setText(e);
            tv.setTextSize(22);
            tv.setGravity(Gravity.CENTER);
            tv.setLayoutParams(new LinearLayout.LayoutParams(
                    0, dp(38), 1f));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int pos = input.getSelectionStart();
                    if (pos < 0 || pos > input.length()) pos = input.length();
                    input.getText().insert(pos, e);
                    input.setSelection(pos + e.length());
                }
            });
            line.addView(tv);
        }
        grid.addView(gridBox, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(grid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout ops = new LinearLayout(this);
        ops.setOrientation(LinearLayout.HORIZONTAL);
        ops.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        ops.setPadding(0, dp(8), 0, 0);
        TextView del = Ui.pill(this, "⌫ 删除", t.inputBg, t.text, 12, 7);
        del.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int pos = input.getSelectionStart();
                if (pos > 0) input.getText().delete(pos - 1, pos);
            }
        });
        ops.addView(del);
        TextView close = Ui.pill(this, "收起", t.inputBg, t.primary, 12, 7);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(8);
        close.setLayoutParams(clp);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleEmoji(); }
        });
        ops.addView(close);
        panel.addView(ops);
        return panel;
    }

    @Override protected void onDestroy() {
        H.removeCallbacks(poll);
        super.onDestroy();
    }

    @Override public void finish() {
        super.finish();
        overridePendingTransition(R.anim.chat_close_in, R.anim.chat_close_out);
    }

    /** The owner is a member too — the four roles are not the whole room. */
    private int memberCount() {
        return members.length() + 1;
    }

    private String memberNames() {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < members.length(); i++) {
            if (i > 0) s.append("、");
            s.append(Store.groupRoleName(members.optString(i)));
        }
        return s.toString();
    }

    private void send() {
        final String text = input.getText().toString().trim();
        if (text.length() == 0 || sending) return;
        sending = true;
        userScrolled = false;  // sending always returns the reader to latest
        input.setText("");
        // Optimistic draw: paint the owner's bubble NOW instead of waiting for
        // the network round-trip. The gateway returns in ~2ms but the radio
        // still made a visible "stutter" between tap and bubble appearing.
        JSONObject optimistic = new JSONObject();
        try {
            optimistic.put("seq", -1);
            optimistic.put("who", "me");
            optimistic.put("text", text);
            optimistic.put("ts", System.currentTimeMillis() / 1000L);
            optimistic.put("pending", true);
        } catch (Exception ignored) {}
        JSONArray cache = Store.groupMessages(this, gid);
        cache.put(optimistic);
        Store.saveGroupMessages(this, gid, cache);
        // Keep the list pinned while the local brain generates up to four
        // in-character replies; otherwise the keyboard / redraw can shove the
        // just-sent bubble out of view and it looks like nothing was sent.
        pinNewest = true;
        pinUntil = System.currentTimeMillis() + 15000L;
        redraw();
        JSONObject body = new JSONObject();
        try {
            body.put("gid", gid);
            body.put("text", text);
            // If the server lost the group (e.g. a test room was cleaned),
            // these let it re-create the same room instead of 400-ing.
            body.put("name", gname);
            body.put("members", members);
        } catch (Exception ignored) {}
        ChatClient.postJson(Store.url(this), Store.key(this), "/group/send",
                body, new ChatClient.JsonCallback() {
                    @Override public void onDone(final JSONObject data) {
                        JSONArray rows = data.optJSONArray("messages");
                        if (rows == null && data.optJSONObject("data") != null) {
                            rows = data.optJSONObject("data").optJSONArray("messages");
                        }
                        dropPending();
                        if (rows != null) merge(rows, false);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                sending = false;
                                redraw();
                                refresh();
                                scheduleQuickPoll();
                            }
                        });
                    }
                    @Override public void onError(final String m) {
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                sending = false;
                                dropPending();
                                redraw();
                                input.setText(text);
                                Toast.makeText(GroupChatActivity.this,
                                        "没发出去：" + m, Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                });
    }

    /** Remove the optimistic bubble once the server has accepted the line. */
    private void dropPending() {
        JSONArray old = Store.groupMessages(this, gid);
        JSONArray kept = new JSONArray();
        for (int i = 0; i < old.length(); i++) {
            JSONObject row = old.optJSONObject(i);
            if (row != null && row.optBoolean("pending", false)) continue;
            kept.put(row);
        }
        Store.saveGroupMessages(this, gid, kept);
    }

    /** Right after a send, poll a few times fast so replies show without a
     *  visible 2.5s dead pause, then let the normal cadence take over. */
    private void scheduleQuickPoll() {
        // Local /group/send returns every reply in its own response; polling
        // only caused full-list rebuilds and scroll jumps.
        if (LocalBrain.enabled(this)) return;
        H.postDelayed(new Runnable() {
            @Override public void run() { if (!isFinishing()) refresh(); }
        }, 900);
        H.postDelayed(new Runnable() {
            @Override public void run() { if (!isFinishing()) refresh(); }
        }, 2200);
    }

    private void refresh() {
        if (LocalBrain.enabled(this)) return;
        // Always pull the full server history. An incremental "since=lastSeq"
        // silently drops messages whenever the phone's cached seq is AHEAD of
        // the server's (e.g. the server lost a test room and re-created it):
        // the new rows have a lower seq and never pass the filter, so the
        // room looks empty even though the server has the conversation.
        // merge() de-dupes by seq, so a full pull stays cheap and safe.
        ChatClient.fetchJson(Store.url(this), Store.key(this),
                "/group/messages?gid=" + gid + "&since=0",
                new ChatClient.JsonCallback() {
                    @Override public void onDone(final JSONObject data) {
                        JSONArray rows = data.optJSONArray("messages");
                        if (rows == null && data.optJSONObject("data") != null) {
                            rows = data.optJSONObject("data").optJSONArray("messages");
                        }
                        if (rows != null) {
                            // A positive reply means the server has the room.
                            // Replace stale local rows; never clear the cache
                            // on an empty server (transient outage / new room).
                            // Only redraw when the cache actually changed.
                            // A no-op refresh on entry used to rebuild the
                            // thread (removeAllViews -> scrollY 0 -> scroll
                            // back down), so the whole list bounced once.
                            String before = Store.groupMessages(
                                    GroupChatActivity.this, gid).toString();
                            merge(rows, rows.length() > 0);
                            String after = Store.groupMessages(
                                    GroupChatActivity.this, gid).toString();
                            if (!before.equals(after)) {
                                runOnUiThread(new Runnable() {
                                    @Override public void run() { redraw(); }
                                });
                            }
                        }
                    }
                    @Override public void onError(String m) {}
                });
    }

    /**
     * Fold rows into the local cache. `replace` is for a full server pull:
     * the server is authoritative, so stale test rows left on the phone (the
     * 1970-dated bubbles from a cleaned room) must not survive. A send result
     * only carries the new lines, so it appends instead.
     */
    private void merge(JSONArray rows, boolean replace) {
        JSONArray old = replace ? new JSONArray() : Store.groupMessages(this, gid);
        if (replace) {
            // A poll racing the send must not erase the optimistic bubble.
            JSONArray cur = Store.groupMessages(this, gid);
            for (int i = 0; i < cur.length(); i++) {
                JSONObject row = cur.optJSONObject(i);
                if (row != null && row.optBoolean("pending", false)) old.put(row);
            }
        }
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            int seq = row.optInt("seq");
            boolean exists = false;
            for (int j = 0; j < old.length(); j++) {
                JSONObject prior = old.optJSONObject(j);
                if (prior != null && prior.optInt("seq") == seq) {
                    exists = true;
                    break;
                }
            }
            if (!exists) old.put(row);
            if (seq > lastSeq) lastSeq = seq;
        }
        Store.saveGroupMessages(this, gid, old);
    }

    private void redraw() {
        thread.removeAllViews();
        lastTs = 0;
        JSONArray rows = Store.groupMessages(this, gid);
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            // Gateway stores group timestamps in SECONDS; Date/TIME_GAP here
            // are milliseconds. Normalise once so bubbles show real 2026
            // dates instead of 1970 and the 10-minute gap still works.
            long ts = row.optLong("t", 0L);
            if (ts <= 0) ts = row.optLong("ts", 0L);
            if (ts > 0 && ts < 100000000000L) ts *= 1000L;
            if (ts <= 0) ts = System.currentTimeMillis();
            if (lastTs == 0 || ts - lastTs >= TIME_GAP) {
                thread.addView(dayDivider(ts));
            }
            lastTs = ts;
            thread.addView(bubble(row));
        }
        if (!userScrolled) scrollToBottom();
    }

    private View dayDivider(long ts) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.CENTER);
        wrap.setPadding(0, dp(16), 0, dp(12));
        wrap.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        String label;
        try {
            label = new SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.getDefault())
                    .format(new Date(ts));
        } catch (Exception e) {
            label = "";
        }
        TextView tv = Ui.text(this, label, 11, t.subText, false);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(Ui.round(t.inputBg, dp(9)));
        tv.setPadding(dp(11), dp(5), dp(11), dp(5));
        wrap.addView(tv);
        return wrap;
    }

    /** Same glass bubble factory the private chats use. */
    private View bubble(final JSONObject row) {
        final String who = row.optString("who");
        final boolean mine = "me".equals(who);
        final String name = mine ? Store.userNickname(this)
                : Store.groupRoleName(who);
        String text = row.optString("text");

        LinearLayout rowView = new LinearLayout(this);
        rowView.setOrientation(LinearLayout.HORIZONTAL);
        rowView.setGravity(Gravity.TOP | (mine ? Gravity.END : Gravity.START));
        rowView.setPadding(0, dp(5), 0, dp(5));
        rowView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(mine ? Gravity.END : Gravity.START);
        if (!mine) {
            TextView nick = Ui.text(this, name, 11, t.subText, false);
            nick.setPadding(dp(6), 0, 0, dp(3));
            col.addView(nick);
        }

        int bubbleSize = 13 + Store.fontSize(this) * 2;
        GlassBubbleView bubble = ChatMessageFactory.bubble(
                this, t, mine, text, bubbleSize, screenWidth - dp(86));
        bubble.setTextColor(BubbleStyle.textColor(this, t, mine));
        bubble.setTextIsSelectable(false);
        col.addView(bubble);

        final View av = roleAvatar(who);
        if (!mine) {
            // Long-press a character's avatar to @ her in the composer —
            // the group-chat way of calling on someone to answer.
            final String mention = "@" + name + " ";
            av.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    Editable e = input.getText();
                    int pos = input.getSelectionStart();
                    if (pos < 0 || pos > e.length()) pos = e.length();
                    e.insert(pos, mention);
                    input.setSelection(pos + mention.length());
                    input.requestFocus();
                    Toast.makeText(GroupChatActivity.this,
                            "已 @" + name, Toast.LENGTH_SHORT).show();
                    return true;
                }
            });
        }
        LinearLayout.LayoutParams ap =
                (LinearLayout.LayoutParams) av.getLayoutParams();
        if (mine) ap.leftMargin = dp(8); else ap.rightMargin = dp(8);
        av.setLayoutParams(ap);

        if (mine) { rowView.addView(col); rowView.addView(av); }
        else { rowView.addView(av); rowView.addView(col); }
        return rowView;
    }

    /** Read the real avatar of each role, not a coloured first-letter tile. */
    private View roleAvatar(String who) {
        if ("me".equals(who)) return Avatar.makeUser(this, t, AVATAR_DP);
        String conv = Store.convForKind(this, who);
        String glyph = Avatar.glyphOf(Store.groupRoleName(who), "星");
        return Avatar.makeFor(this, t, AVATAR_DP, glyph, t.primary, conv);
    }

    private int dp(int v) { return Ui.dp(this, v); }
}
