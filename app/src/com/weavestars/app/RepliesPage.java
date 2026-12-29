package com.weavestars.app;

import android.app.Activity;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 角色对点赞/评论的回应, shown from the moments tab's top-bar 消息 button.
 *
 * Laid out like QQ 空间消息: the same gradient top bar as the moments home,
 * and each entry a 说说-style glass card carrying her reply. It owns its own
 * back arrow and refresh — it is an overlay, not a dock page, so it
 * deliberately does not implement {@link Page}.
 */
public class RepliesPage {

    /** Called once the list is on screen, with its newest reply id. */
    public interface OnRead { void onRead(String newestId); }

    private final Activity a;
    private final Theme t;
    private final Runnable onBack;
    private final OnRead onRead;
    private final FrameLayout root;
    private final LinearLayout list;
    private final TextView status;
    private PullRefreshLayout pull;
    private boolean loading;
    private SimpleDateFormat clock;
    /** Per-reply expanded chat, kept across a pull-to-refresh rebuild. */
    private final Map<String, JSONArray> threads = new HashMap<String, JSONArray>();
    /** The character who answered each reply (qq / tg / gemini). */
    private final Map<String, String> whoName = new HashMap<String, String>();
    private final Map<String, Boolean> expanded = new HashMap<String, Boolean>();

    public RepliesPage(Activity a, Theme t, Runnable onBack, OnRead onRead) {
        this.a = a;
        this.t = t;
        this.onBack = onBack;
        this.onRead = onRead;
        this.clock = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());

        root = new FrameLayout(a);
        root.setBackgroundColor(t.solidPage);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        root.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // The bar floats over the list (see the frost layer below), so the
        // whole page travels up underneath it and melts into the blur.
        final View bar = buildBar();

        status = Ui.text(a, "", 12, t.subText, false);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(12), dp(12), dp(12), dp(2));
        col.addView(status, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(12), dp(8), dp(12), dp(24));
        scroll.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        // Pull down anywhere on the list to re-fetch her replies — same
        // gesture the moments feed uses, so it feels native here too.
        pull = new PullRefreshLayout(a, scroll, t);
        pull.setOnRefresh(new PullRefreshLayout.OnRefresh() {
            @Override public void onRefresh() { load(); }
        });
        col.addView(pull, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        final FrostHeader frost = new FrostHeader(a, t, root);
        final int tail = dp(26);
        root.addView(frost, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(64) + tail,
                Gravity.TOP));
        root.addView(bar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        // The frost samples this page's whole root, which contains the frost
        // and the bar themselves: both sit the capture out.
        frost.setSkipViews(frost, bar);
        bar.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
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
                status.setPadding(dp(12), h + dp(12), dp(12), dp(2));
            }
        });
        root.getViewTreeObserver().addOnScrollChangedListener(
                new android.view.ViewTreeObserver.OnScrollChangedListener() {
                    @Override public void onScrollChanged() {
                        frost.onContentMoved();
                    }
                });
    }

    /** Same gradient bar as the moments home, with room for the status bar. */
    private View buildBar() {
        SkipLayout bar = new SkipLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.TRANSPARENT);
        // The host runs edge-to-edge: without the status-bar inset the title
        // sits under the clock/battery and looks "collided" with the bar.
        bar.setPadding(dp(12), dp(13) + Ui.statusBarHeight(a), dp(12), dp(13));
        // No elevation: the bar floats on a live-blurred frost layer now.
        bar.setElevation(0f);

        // The bar is a near-opaque theme wash (FrostHeader), so its ink must
        // follow the theme just like MainActivity's header — never hardcode
        // white text over a light surface.
        int barInk = t.isDark ? 0xFFEDEAF9 : 0xFF2A2440;
        int barSubInk = t.isDark ? 0xFFD6DFF0 : 0xFF33304F;

        TextView back = Ui.text(a, "‹", 28, barInk, false);
        back.setPadding(dp(2), 0, dp(14), 0);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onBack.run(); }
        });
        bar.addView(back);

        LinearLayout titles = new LinearLayout(a);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(Ui.text(a, "空间消息", 17, barInk, true));
        titles.addView(Ui.text(a, "不是通知，是她真的看见了", 11,
                barSubInk, false));
        bar.addView(titles, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final boolean animeBar = t.index == Theme.ANIME;
        TextView refresh = animeBar
                ? Ui.pill(a, "刷新", t.isDark ? 0xFF2C2430 : 0xFFFFF8FC,
                        barInk, 16, 11)
                : Ui.pill(a, "刷新", t.isDark ? 0x28FFFFFF : 0x142A2440,
                        barInk, 10, 6);
        if (animeBar) {
            refresh.setBackground(Glass.sketchForUi(a,
                    t.isDark ? 0xFF2C2430 : 0xFFFFF8FC, dp(19)));
        }
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { load(); }
        });
        bar.addView(refresh);
        return bar;
    }

    public View view() { return root; }

    /** Called when the layer finishes its slide-in. */
    public void onShow() { load(); }

    public void load() {
        if (loading) {
            if (pull != null) pull.finishRefresh();
            return;
        }
        loading = true;
        status.setText("正在取她说过的话…");
        String path = "/moments/replies";
        ChatClient.fetchJson(Store.url(a), Store.key(a), path,
                new ChatClient.JsonCallback() {
            @Override public void onDone(JSONObject data) {
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        loading = false;
                        render(data);
                        // The list is on screen: everything up to its newest
                        // line is read. Handing the id back lets the badge
                        // clear by identity instead of by clock.
                        JSONArray items = data == null ? null
                                : data.optJSONArray("items");
                        JSONObject first = items == null || items.length() == 0
                                ? null : items.optJSONObject(0);
                        if (first != null && onRead != null) {
                            onRead.onRead(first.optString("id", ""));
                        }
                        if (pull != null) pull.finishRefresh("刷新成功");
                    }
                });
            }
            @Override public void onError(final String m) {
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        loading = false;
                        status.setText("没取到：" + (m == null ? "再试一次" : m));
                        if (pull != null) pull.finishRefresh("刷新失败，再试一次");
                    }
                });
            }
        });
    }

    private void render(JSONObject data) {
        list.removeAllViews();
        JSONArray items = data == null ? null
                : data.optJSONArray("items");
        if (items == null || items.length() == 0) {
            status.setText("还没有回应 · 去说说里评论或点个赞试试");
            return;
        }
        status.setText("她的 " + items.length() + " 条回应");
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            list.addView(card(o));
        }
    }

    /** One 空间消息 entry: who + when, what the owner did, the post, her line. */
    private View card(JSONObject o) {
        boolean like = "like".equals(o.optString("kind", ""));

        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        // The same plate as a 说说 card, so this inbox feels part of the feed.
        c.setBackground(Glass.momentCard(a, t, dp(11)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        c.setLayoutParams(lp);
        c.setPadding(dp(12), dp(11), dp(12), dp(15));

        String when = "";
        try {
            long ts = o.optLong("time", 0L) * 1000L;
            if (ts > 0) when = clock.format(new Date(ts));
        } catch (Exception ignored) {
        }
        // Head: her avatar + name + time on the left, kind tag on the right.
        // The gateway tags each reply with who answered, so 角色's replies
        // never wear 角色's name or face.
        final String rkind = o.optString("who", "role");
        final String rconv = Store.convForKind(a, rkind);
        String rname = Store.botName(a, rconv);
        if (rname.length() == 0) rname = LocalData.whoName(rkind);
        whoName.put(o.optString("id", ""), rname);
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        View av = Avatar.makeFor(a, t, 30,
                rname.length() > 0 ? rname.substring(0, 1) : "星",
                0x33FFFFFF, rconv);
        head.addView(av);

        LinearLayout who = new LinearLayout(a);
        who.setOrientation(LinearLayout.VERTICAL);
        who.addView(Ui.text(a, rname, 13, t.text, true));
        who.addView(Ui.text(a, when, 10, t.subText, false));
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        wp.leftMargin = dp(9);
        who.setLayoutParams(wp);
        head.addView(who);

        int tagFill = like ? 0x33F06292 : 0x334A90E2;
        TextView tag = Ui.pill(a, like ? "赞" : "评论", tagFill,
                like ? 0xFFE91E63 : t.primary, 8, 4, 6);
        head.addView(tag);
        c.addView(head, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // What the owner did — the trigger for her reply.
        String mine = o.optString("mine", "");
        String action = like ? "你赞了她的说说" : "你评论：";
        if (mine.length() > 0) {
            TextView mv = Ui.text(a, action + mine, 12, t.subText, false);
            mv.setPadding(0, dp(9), 0, 0);
            c.addView(mv);
        } else if (like) {
            TextView mv = Ui.text(a, action, 12, t.subText, false);
            mv.setPadding(0, dp(9), 0, 0);
            c.addView(mv);
        }

        // Quoted post, like the grey quote block in QQ 空间消息.
        String post = o.optString("post", "");
        if (post.length() > 0) {
            TextView q = Ui.text(a, clip(post, 72), 11, t.subText, false);
            q.setBackgroundColor(Ui.withAlpha(t.cardBg, 0x99));
            q.setPadding(dp(9), dp(7), dp(9), dp(7));
            LinearLayout.LayoutParams qp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            qp.topMargin = dp(8);
            q.setLayoutParams(qp);
            c.addView(q);
        }

        // Her line — the point of the whole screen, set apart in her colour.
        TextView her = Ui.text(a, rname + "：" + o.optString("her", ""),
                14, t.primary, true);
        her.setBackgroundColor(Ui.withAlpha(t.cardBg, 0xB0));
        her.setPadding(dp(10), dp(9), dp(10), dp(9));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hp.topMargin = dp(9);
        her.setLayoutParams(hp);
        c.addView(her);

        // Continue this exchange right here: a 回复 toggle opens a small chat
        // between you and her, kept on the server under this reply's id.
        final String rid = o.optString("id", "");
        if (rid.length() > 0) {
            final LinearLayout threadBox = new LinearLayout(a);
            threadBox.setOrientation(LinearLayout.VERTICAL);
            c.addView(threadBox, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));

            final TextView toggle = Ui.text(a,
                    Boolean.TRUE.equals(expanded.get(rid)) ? "收起对话" : "回复她 ›",
                    11, t.primary, false);
            toggle.setPadding(0, dp(9), 0, dp(2));
            c.addView(toggle);
            final boolean startOpen = Boolean.TRUE.equals(expanded.get(rid));
            if (startOpen) renderThread(rid, threadBox);
            toggle.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    boolean open = !Boolean.TRUE.equals(expanded.get(rid));
                    expanded.put(rid, open);
                    toggle.setText(open ? "收起对话" : "回复她 ›");
                    if (open) {
                        threadBox.setVisibility(View.VISIBLE);
                        loadThread(rid, threadBox);
                    } else {
                        threadBox.setVisibility(View.GONE);
                    }
                }
            });
            if (!startOpen) threadBox.setVisibility(View.GONE);
        }
        return c;
    }

    /** Fetch this reply's back-and-forth, then draw it with the input row. */
    private void loadThread(final String rid, final LinearLayout box) {
        ChatClient.fetchJson(Store.url(a), Store.key(a),
                "/moments/thread?id=" + rid, new ChatClient.JsonCallback() {
            @Override public void onDone(JSONObject data) {
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        JSONArray items = data == null ? null
                                : data.optJSONArray("items");
                        threads.put(rid, items == null ? new JSONArray() : items);
                        renderThread(rid, box);
                    }
                });
            }
            @Override public void onError(final String m) {
                a.runOnUiThread(new Runnable() {
                    @Override public void run() { renderThread(rid, box); }
                });
            }
        });
    }

    /** Redraw the thread bubbles plus the composer for one reply card. */
    private void renderThread(final String rid, final LinearLayout box) {
        box.removeAllViews();
        JSONArray items = threads.get(rid);
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject row = items.optJSONObject(i);
                if (row == null) continue;
                boolean mine = row.optInt("m", 0) == 1;
                String rn = whoName.get(rid);
                if (rn == null || rn.length() == 0) rn = "角色";
                TextView line = Ui.text(a, (mine ? "我：" : rn + "：")
                        + row.optString("t", ""), 12,
                        mine ? t.subText : t.primary, false);
                line.setBackground(Ui.round(mine ? t.inputBg
                        : Ui.withAlpha(t.primary, 0x1F), dp(9)));
                line.setPadding(dp(9), dp(6), dp(9), dp(6));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.gravity = mine ? Gravity.END : Gravity.START;
                lp.topMargin = dp(5);
                line.setLayoutParams(lp);
                box.addView(line);
            }
        }
        // Composer: one line + send, posts into this thread only.
        LinearLayout composer = new LinearLayout(a);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(0, dp(8), 0, dp(2));
        final android.widget.EditText field = new android.widget.EditText(a);
        field.setHint("回复她…");
        field.setTextSize(13);
        field.setTextColor(t.text);
        field.setBackground(Ui.round(t.inputBg, dp(9)));
        field.setPadding(dp(10), dp(7), dp(10), dp(7));
        composer.addView(field, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView send = Ui.pill(a, "发送", Ui.withAlpha(t.primary, 0x33),
                t.primary, 11, 6);
        send.setPadding(dp(14), dp(8), dp(14), dp(8));
        // A pill butted straight against the field reads as one clipped box.
        // Keep a real gap so the two round ends stay distinguishable.
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        sendLp.leftMargin = dp(10);
        composer.addView(send, sendLp);
        box.addView(composer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        final LinearLayout finalBox = box;
        send.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String text = field.getText().toString().trim();
                if (text.length() == 0) return;
                field.setText("");
                postThread(rid, text, finalBox);
            }
        });
    }

    private void postThread(final String rid, String text, final LinearLayout box) {
        JSONObject body = new JSONObject();
        try {
            body.put("id", rid);
            body.put("text", text);
        } catch (Exception ignored) {
        }
        // Optimistic: show my line immediately, then replace with the server
        // thread (mine + hers) once the AI answers.
        JSONArray cur = threads.get(rid);
        if (cur == null) { cur = new JSONArray(); threads.put(rid, cur); }
        JSONObject mine = new JSONObject();
        try {
            mine.put("m", 1); mine.put("t", text);
        } catch (Exception ignored) {
        }
        cur.put(mine);
        renderThread(rid, box);
        ChatClient.postJson(Store.url(a), Store.key(a), "/moments/thread", body,
                new ChatClient.JsonCallback() {
            @Override public void onDone(JSONObject data) {
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        JSONArray items = data == null ? null
                                : data.optJSONArray("items");
                        if (items != null) threads.put(rid, items);
                        renderThread(rid, box);
                    }
                });
            }
            @Override public void onError(final String m) {
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        status.setText("回复没发出去：" + (m == null ? "再试一次" : m));
                        renderThread(rid, box);
                    }
                });
            }
        });
    }

    private static String clip(String s, int n) {
        if (s == null) return "";
        return s.length() > n ? s.substring(0, n) + "…" : s;
    }

    private int dp(int v) { return Ui.dp(a, v); }
}
