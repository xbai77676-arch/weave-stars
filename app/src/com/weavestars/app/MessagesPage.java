package com.weavestars.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.content.DialogInterface;
import android.graphics.Color;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** QQ-style conversation list. */
public class MessagesPage implements Page {

    private final Page.Host host;
    private final Activity a;
    private final Theme t;
    private final LinearLayout root;
    private final LinearLayout list;
    private final TextView countLabel;
    private final EditText search;
    private LinearLayout groupSection;
    private LinearLayout groupList;

    public MessagesPage(Page.Host host) {
        this.host = host;
        this.a = host.activity();
        this.t = host.theme();

        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        // A softly blurred theme surface for the liquid cards to read through.
        root.setBackground(Glass.glassBackdrop(a, t));

        LinearLayout searchWrap = new LinearLayout(a);
        searchWrap.setOrientation(LinearLayout.HORIZONTAL);
        searchWrap.setGravity(Gravity.CENTER_VERTICAL);
        // The field itself is the glass: one translucent pane, so the page
        // (or the wallpaper) reads through it instead of a solid white bar.
        searchWrap.setBackground(Glass.liquid(a, t, dp(18)));
        LinearLayout.LayoutParams swlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        swlp.leftMargin = dp(14);
        swlp.rightMargin = dp(14);
        swlp.topMargin = dp(10);
        swlp.bottomMargin = dp(3);
        searchWrap.setLayoutParams(swlp);
        // Slimmer field: the glass outline keeps a little room for its stroke,
        // but the old 10/11dp vertical padding made a tall empty bar.
        searchWrap.setPadding(dp(13), dp(6), dp(13), dp(6));

        View loupe = new Magnifier(a, t.subText);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                dp(17), dp(17));
        llp.rightMargin = dp(7);
        loupe.setLayoutParams(llp);
        searchWrap.addView(loupe);

        search = new EditText(a);
        search.setHint("搜索对话");
        search.setHintTextColor(t.subText);
        search.setTextColor(t.text);
        search.setTextSize(13);
        search.setSingleLine(true);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setPadding(0, dp(7), 0, dp(7));
        // One tap used to leave a blinking caret in the field forever, even
        // after the user moved on to the conversation list. The caret now
        // belongs to the focused state, and any touch elsewhere drops it.
        search.setCursorVisible(false);
        search.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                search.setCursorVisible(hasFocus);
            }
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) {}
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) { render(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        searchWrap.addView(search, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        groupSection = new LinearLayout(a);
        groupSection.setOrientation(LinearLayout.VERTICAL);
        // Section titles keep their 18dp inset, while the cards inside line
        // up exactly with the conversation rows below (12dp list + 15dp card).
        groupSection.setPadding(dp(12), dp(8), dp(12), dp(2));
        TextView groupTitle = Ui.text(a, "群聊", 12, t.subText, true);
        groupTitle.setPadding(dp(6), 0, 0, 0);
        groupSection.addView(groupTitle);
        groupList = new LinearLayout(a);
        groupList.setOrientation(LinearLayout.VERTICAL);
        groupList.setPadding(0, dp(2), 0, dp(6));
        groupSection.addView(groupList, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout section = new LinearLayout(a);
        section.setOrientation(LinearLayout.HORIZONTAL);
        section.setGravity(Gravity.CENTER_VERTICAL);
        section.setPadding(dp(18), dp(8), dp(18), dp(6));
        TextView title = Ui.text(a, "最近对话", 12, t.subText, true);
        section.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        countLabel = Ui.text(a, "", 11, t.subText, false);
        section.addView(countLabel);

        list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        // Extra bottom room so the last row can scroll out from under the dock.
        list.setPadding(dp(12), dp(2), dp(12), dp(104));
        // The search field and the section title used to be pinned above the
        // list. They now live INSIDE the scrolling column, so the whole page
        // travels up under the floating top bar and melts into its blur.
        column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(searchWrap);
        column.addView(groupSection);
        column.addView(section);
        column.addView(list);
        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.addView(column, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        // ACTION_DOWN on the list clears the field without consuming the
        // touch, so tapping a conversation still opens it in one go.
        scroll.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent event) {
                if (event.getAction() == MotionEvent.ACTION_DOWN) {
                    clearSearchFocus();
                }
                return false;
            }
        });
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        // The header and the empty space above the list count as "elsewhere".
        section.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { clearSearchFocus(); }
        });
        root.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { clearSearchFocus(); }
        });
    }

    /** The scrolling column: search field, section title, conversation list. */
    private LinearLayout column;
    private int topInset;

    @Override public void setTopInset(int px) {
        if (px == topInset) return;
        topInset = px;
        if (column != null) {
            column.setPadding(0, px, 0, 0);
        }
    }

    private void clearSearchFocus() {
        if (!search.hasFocus()) return;
        search.clearFocus();
        search.setCursorVisible(false);
        try {
            InputMethodManager imm = (InputMethodManager)
                    a.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
            }
        } catch (Exception ignored) {
        }
    }

    @Override public View view() { return root; }
    @Override public void onShow() {
        clearSearchFocus();
        render();
        host.updateSub();
        fetchGroups();
    }

    private void fetchGroups() {
        String url = Store.url(a), key = Store.key(a);
        if (url.length() == 0 || key.length() == 0) return;
        ChatClient.fetchJson(url, key, "/groups",
                new ChatClient.JsonCallback() {
                    @Override public void onDone(JSONObject data) {
                        org.json.JSONArray arr = data.optJSONArray("groups");
                        if (arr == null && data.optJSONObject("data") != null) {
                            arr = data.optJSONObject("data").optJSONArray("groups");
                        }
                        if (arr != null) {
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject g = arr.optJSONObject(i);
                                if (g == null) continue;
                                String gid = g.optString("id");
                                JSONObject old = Store.group(a, gid);
                                int ver = g.optInt("avatar", 0);
                                int oldVer = old == null ? -1
                                        : old.optInt("avatar", -1);
                                // Unread lives only on the phone; the server
                                // object would wipe it on every /groups poll.
                                if (old != null) {
                                    try {
                                        g.put("unread", old.optInt("unread", 0));
                                    } catch (Exception ignored) {}
                                }
                                Store.putGroup(a, g);
                                // A group photo lives on the server too: pull it
                                // when the version changed or the local cache is
                                // gone, otherwise a reinstall shows a blank tile.
                                if (ver > 0 && (ver != oldVer
                                        || !new java.io.File(
                                            Store.groupAvatarPath(a, gid)).isFile())) {
                                    fetchGroupAvatar(gid);
                                }
                            }
                        }
                        a.runOnUiThread(new Runnable() {
                            @Override public void run() { render(); }
                        });
                    }
                    @Override public void onError(String m) {}
                });
    }
    /** Mirror the server's group photo into the app-private avatar slot. */
    private void fetchGroupAvatar(final String gid) {
        ChatClient.fetchBytes(Store.url(a), Store.key(a),
                "/group/avatar?gid=" + gid,
                new ChatClient.BytesCallback() {
                    @Override public void onDone(byte[] data) {
                        if (data != null && data.length > 0) {
                            Store.saveGroupAvatar(a, gid, data);
                            a.runOnUiThread(new Runnable() {
                                @Override public void run() { render(); }
                            });
                        }
                    }
                    @Override public void onError(String m) {}
                });
    }

    @Override public void onAction() { host.newMenu(); }

    /** Signature of everything a row is built from, so onShow() can skip a
     *  rebuild when nothing has actually changed. */
    private String drawnStamp = null;

    private void render() {
        String stamp = Store.conversations(a).toString() + "|"
                + Store.groups(a).toString() + "|"
                + search.getText().toString() + "|"
                + Store.avatarPath(a) + "|"
                + Store.userAvatarPath(a) + "|"
                + Store.userNicknameRaw(a) + "|"
                + Store.p(a).getLong("avatar_ver", 0L);
        if (stamp.equals(drawnStamp)) return;
        drawnStamp = stamp;
        list.removeAllViews();
        String q = search.getText().toString().trim().toLowerCase(Locale.getDefault());
        JSONArray arr = Store.conversations(a);
        List<JSONObject> items = new ArrayList<JSONObject>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            if (q.length() > 0) {
                String hay = (o.optString("title", "") + " "
                        + o.optString("last", "")).toLowerCase(Locale.getDefault());
                if (!hay.contains(q)) continue;
            }
            items.add(o);
        }
        Collections.sort(items, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject x, JSONObject y) {
                int px = x.optInt("pinned", 0), py = y.optInt("pinned", 0);
                if (px != py) return py - px;
                long tx = x.optLong("time", 0), ty = y.optLong("time", 0);
                return Long.valueOf(ty).compareTo(tx);
            }
        });

        renderGroups(q);
        countLabel.setText(items.size() + " 个");
        if (items.isEmpty()) {
            list.addView(buildEmpty(q.length() > 0));
            return;
        }
        for (JSONObject o : items) list.addView(buildRow(o));
    }

    /** Avatar with a red unread counter on its corner, QQ style. */
    private View avatarWithBadge(int unread, boolean tg, String convId) {
        FrameLayout box = new FrameLayout(a);
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(46), dp(46)));
        box.addView(Avatar.makeFor(a, t, 46, Avatar.glyphOf(Store.botName(a, convId), "星"),
                tg ? t.accent : t.primary, convId));
        addBadge(box, unread);
        return box;
    }

    /** QQ-style unread dot on the corner of any 46dp avatar tile. */
    private void addBadge(FrameLayout box, int unread) {
        if (unread <= 0) return;
        TextView badge = new TextView(a);
        badge.setText(unread > 99 ? "99+" : String.valueOf(unread));
        badge.setTextSize(9);
        badge.setTextColor(Color.WHITE);
        badge.setGravity(Gravity.CENTER);
        badge.setIncludeFontPadding(false);
        badge.setMinWidth(dp(17));
        badge.setPadding(dp(4), 0, dp(4), dp(1));
        badge.setBackground(Ui.oval(0xFFE2534D));
        badge.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, dp(17),
                Gravity.TOP | Gravity.END));
        box.addView(badge);
    }

    private void renderGroups(String q) {
        groupList.removeAllViews();
        org.json.JSONArray gs = Store.groups(a);
        for (int i = 0; i < gs.length(); i++) {
            JSONObject g = gs.optJSONObject(i);
            if (g == null) continue;
            String name = g.optString("name", "群聊");
            if (q.length() > 0 && !name.toLowerCase(Locale.getDefault())
                    .contains(q)) continue;
            groupList.addView(buildGroupRow(g));
        }
        groupSection.setVisibility(groupList.getChildCount() == 0
                ? View.GONE : View.VISIBLE);
    }

    private View buildGroupRow(final JSONObject g) {
        final String gid = g.optString("id");
        JSONObject last = g.optJSONObject("last");
        String preview = "还没有消息";
        if (last != null && last.optString("text").length() > 0) {
            String speaker = "me".equals(last.optString("who"))
                    ? "我" : Store.groupRoleName(last.optString("who"));
            // A downlink preview already carries "谁：", don't prefix twice.
            String body = last.optString("text");
            preview = (speaker.length() > 0 && !body.startsWith(speaker + "："))
                    ? speaker + "：" + body : body;
        }
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Glass.liquid(a, t, dp(22)));
        row.setPadding(dp(15), dp(11), dp(15), dp(11));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.bottomMargin = dp(8);
        row.setLayoutParams(rp);

        android.graphics.Bitmap bm = Avatar.circular(
                Store.groupAvatarPath(a, gid), dp(46));
        FrameLayout avatarBox = new FrameLayout(a);
        if (bm != null) {
            android.widget.ImageView iv = new android.widget.ImageView(a);
            iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(bm);
            avatarBox.addView(iv);
        } else {
            avatarBox.addView(Ui.avatar(a, "群", t.primary, 46, 15));
        }
        addBadge(avatarBox, g.optInt("unread", 0));
        row.addView(avatarBox, new LinearLayout.LayoutParams(dp(46), dp(46)));

        LinearLayout mid = new LinearLayout(a);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(12), 0, dp(8), 0);
        JSONArray mem = g.optJSONArray("members");
        int headcount = (mem == null ? 0 : mem.length()) + 1; // + 机主（我）
        TextView nameTv = Ui.text(a,
                g.optString("name", "群聊") + "（" + headcount + "）",
                15, t.text, true);
        mid.addView(nameTv);
        TextView pv = Ui.text(a, preview, 12, t.subText, false);
        pv.setSingleLine(true);
        pv.setEllipsize(TextUtils.TruncateAt.END);
        pv.setPadding(0, dp(4), 0, 0);
        mid.addView(pv);
        row.addView(mid, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (g.optInt("unread", 0) > 0) {
            nameTv.setTextColor(t.primary);
            pv.setTextColor(t.text);
        }
        if (last != null && last.optLong("ts", 0) > 0) {
            TextView timeTv = Ui.text(a, formatTime(last.optLong("ts")),
                    11, t.subText, false);
            timeTv.setGravity(Gravity.END);
            timeTv.setPadding(dp(6), 0, dp(2), 0);
            row.addView(timeTv);
        }
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.openGroupChat(gid); }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                showGroupMenu(g);
                return true;
            }
        });
        Ui.press(row);
        return row;
    }

    /** Long-press a group card: delete it from the phone and the gateway. */
    private void showGroupMenu(final JSONObject g) {
        final String gid = g.optString("id");
        final String name = g.optString("name", "群聊");
        java.util.ArrayList<Dialogs.Item> rows =
                new java.util.ArrayList<Dialogs.Item>();
        rows.add(Dialogs.Item.danger("删除群聊",
                "群里的聊天记录会一起清掉，恢复不了", Icons.DELETE));
        Dialogs.menu(a, t, name, null,
                rows.toArray(new Dialogs.Item[rows.size()]),
                new Dialogs.Pick() {
                    @Override public void onPick(String which) {
                        if ("删除群聊".equals(which)) askDeleteGroup(gid, name);
                    }
                });
    }

    private void askDeleteGroup(final String gid, final String name) {
        Dialogs.confirm(a, t, "删除群聊",
                "「" + name + "」和它的聊天记录会一起清掉，确定吗？",
                "删除", new Runnable() {
                    @Override public void run() {
                        JSONObject body = new JSONObject();
                        try { body.put("gid", gid); } catch (Exception ignored) {}
                        ChatClient.postJson(Store.url(a), Store.key(a),
                                "/group/delete", body,
                                new ChatClient.JsonCallback() {
                            @Override public void onDone(JSONObject data) {
                                finishGroupDelete(gid);
                            }
                            @Override public void onError(String m) {
                                // The gateway may have already been cleaned;
                                // still drop the stale card on the phone.
                                a.runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        finishGroupDelete(gid);
                                    }
                                });
                            }
                        });
                    }
                });
    }

    private void finishGroupDelete(final String gid) {
        a.runOnUiThread(new Runnable() {
            @Override public void run() {
                Store.dropGroup(a, gid);
                drawnStamp = null;
                render();
                host.toast("群聊已删除");
            }
        });
    }

    private View buildEmpty(boolean filtering) {
        LinearLayout e = new LinearLayout(a);
        e.setOrientation(LinearLayout.VERTICAL);
        e.setGravity(Gravity.CENTER_HORIZONTAL);
        e.setPadding(dp(20), dp(64), dp(20), dp(20));

        e.addView(Avatar.make(a, t, 64, "星", t.primary));
        TextView h = Ui.text(a, filtering ? "没有找到匹配的对话" : "还没有对话",
                16, t.text, true);
        h.setPadding(0, dp(16), 0, dp(4));
        e.addView(h);
        TextView s = Ui.text(a, filtering
                ? "换个关键词试试" : "点「新建」或「人格卡」创建第一个角色，再开始聊天",
                12, t.subText, false);
        s.setGravity(Gravity.CENTER);
        e.addView(s);

        if (!filtering) {
            TextView btn = Ui.pill(a, "开始第一个对话", t.primary,
                    Color.WHITE, 14, 7, 16);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(18);
            btn.setLayoutParams(lp);
            btn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { host.newConversation(); }
            });
            e.addView(btn);
        }
        return e;
    }

    private View buildRow(final JSONObject item) {
        final String id = item.optString("id", "");
        String title = item.optString("title", "新的对话");
        String last = item.optString("last", "还没有消息");
        long time = item.optLong("time", System.currentTimeMillis());
        boolean pinned = item.optInt("pinned", 0) == 1;

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        // The liquid-glass plate: clear enough to show the blurred surface,
        // with a lit rim. Its colours come from the live theme, so a palette
        // switch repaints every conversation without rebuilding the list.
        row.setBackground(Glass.liquid(a, t, dp(22)));
        // Keep the 46dp avatar well inside the drawn outline: the sketch
        // stroke and its offset foot eat into the bottom edge of the view.
        row.setPadding(dp(15), dp(11), dp(15), dp(11));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.bottomMargin = dp(8);
        row.setLayoutParams(rp);

        row.addView(avatarWithBadge(item.optInt("unread", 0),
                Store.isTelegramConversation(a, id), id));

        LinearLayout mid = new LinearLayout(a);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(12), 0, dp(8), 0);

        LinearLayout nameLine = new LinearLayout(a);
        nameLine.setOrientation(LinearLayout.HORIZONTAL);
        nameLine.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = Ui.text(a, title, 15, t.text, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        nameLine.addView(name, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (pinned) {
            TextView pin = Ui.pill(a, "置顶", t.inputBg, t.primary, 7, 2, 12);
            pin.setTextSize(10);
            nameLine.addView(pin);
        }
        mid.addView(nameLine);

        TextView preview = Ui.text(a, last, 12, t.subText, false);
        preview.setSingleLine(true);
        preview.setEllipsize(TextUtils.TruncateAt.END);
        preview.setPadding(0, dp(4), 0, 0);
        mid.addView(preview);
        if (item.optInt("unread", 0) > 0) {
            name.setTextColor(t.primary);
            preview.setTextColor(t.text);
        }
        row.addView(mid, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // No chevron: the card itself is the affordance. A time stamp alone
        // sits on the right, vertically centred with the row.
        TextView timeTv = Ui.text(a, formatTime(time), 11, t.subText, false);
        timeTv.setGravity(Gravity.END);
        timeTv.setPadding(dp(6), 0, dp(2), 0);
        row.addView(timeTv);

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.openChat(id); }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                showMenu(item);
                return true;
            }
        });
        Ui.press(row);
        return row;
    }

    private void showMenu(final JSONObject item) {
        final String id = item.optString("id", "");
        final boolean pinned = item.optInt("pinned", 0) == 1;
        java.util.ArrayList<Dialogs.Item> rows =
                new java.util.ArrayList<Dialogs.Item>();
        rows.add(Dialogs.Item.of("重命名", "给这个对话换个称呼", Icons.RENAME));
        rows.add(Dialogs.Item.of(pinned ? "取消置顶" : "置顶对话",
                pinned ? "放回列表原来的位置" : "固定在消息列表最上面",
                Icons.PIN));
        // The two 角色 are both meant to stay. Keep the Telegram one from
        // being wiped by a stray long press — its history is its personality.
        if (!Store.isTelegramConversation(a, id)
                && !Store.isGeminiConversation(a, id)
                && !Store.isXiaoqianConversation(a, id)) {
            rows.add(Dialogs.Item.danger("删除对话",
                    "聊天记录会一起删掉，恢复不了", Icons.DELETE));
        }
        Dialogs.menu(a, t, item.optString("title", "对话"), null,
                rows.toArray(new Dialogs.Item[rows.size()]),
                new Dialogs.Pick() {
                    @Override public void onPick(String which) {
                        // Route on the exact verb. This used to test
                        // which.endsWith("置顶") and let everything else fall
                        // into the delete branch — 「置顶对话」 ends in 对话,
                        // so the pin row opened the delete confirmation.
                        if ("重命名".equals(which)) {
                            askRename(item);
                        } else if ("删除对话".equals(which)) {
                            askDelete(item);
                        } else if (which.contains("置顶")) {
                            Store.pinConversation(a, id, !pinned);
                            render();
                            host.toast(pinned ? "已取消置顶" : "已置顶");
                        }
                    }
                });
    }

    private void askRename(final JSONObject item) {
        Dialogs.prompt(a, t, "给这个对话起个名字",
                item.optString("title", ""), "比如 今天想聊的事",
                new Dialogs.Text() {
                    @Override public void onText(String s) {
                        if (s.length() == 0) s = "新的对话";
                        Store.renameConversation(a, item.optString("id", ""), s);
                        render();
                    }
                });
    }

    private void askDelete(final JSONObject item) {
        Dialogs.confirm(a, t, "删除对话",
                "「" + item.optString("title", "")
                        + "」的本地聊天记录会一起清除，确定吗？",
                "删除", new Runnable() {
                    @Override public void run() {
                        String id = item.optString("id", "");
                        Store.deleteConversation(a, id);
                        render();
                        host.updateSub();
                        host.toast("对话已删除");
                    }
                });
    }

    private String formatTime(long ts) {
        // Group rows hand us SECONDS (gateway time.time()); conversation rows
        // hand us MILLISECONDS. Normalise so neither shows a 1970 stamp.
        if (ts > 0 && ts < 100000000000L) ts *= 1000L;
        if (ts <= 0) ts = System.currentTimeMillis();
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                .format(new Date());
        String day = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                .format(new Date(ts));
        if (today.equals(day)) {
            return new SimpleDateFormat("HH:mm", Locale.getDefault())
                    .format(new Date(ts));
        }
        return new SimpleDateFormat("MM/dd", Locale.getDefault())
                .format(new Date(ts));
    }

    private int dp(int v) { return Ui.dp(a, v); }

    /** A crisp magnifier instead of a glyph: symbol fonts vary by ROM. */
    private static class Magnifier extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Magnifier(Context c, int color) {
            super(c);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1.5f, Ui.dp(c, 2) * 0.8f));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(color);
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float r = Math.min(w, h) * 0.33f;
            float cx = w * 0.44f;
            float cy = h * 0.44f;
            canvas.drawCircle(cx, cy, r, p);
            float d = (float) (r * 0.7071f);
            canvas.drawLine(cx + d, cy + d, w * 0.94f, h * 0.94f, p);
        }
    }
}
