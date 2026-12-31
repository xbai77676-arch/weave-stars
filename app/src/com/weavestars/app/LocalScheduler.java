package com.weavestars.app;

import android.content.Context;
import android.content.Intent;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Calendar;

/**
 * Local proactive-message scheduler for the phone-only brain.
 *
 * Enforces the proactive-message rules:
 *   - no deliveries between 00:00 and 08:00 local time
 *   - at most one opening per hour across the four roles
 *   - two unanswered openings -> 6h cooldown, then one small wave of two
 *   - any user reply resets the streak and cooldown immediately
 * The generated line is written into the role's own local conversation so
 * she remembers what she said, then surfaced as a normal app notification.
 */
public final class LocalScheduler {
    private LocalScheduler() {}

    private static final long HOUR = 3600L * 1000L;
    private static final long COOLDOWN = 6L * HOUR;

    public static void tick(Context c) { tick(c, null); }

    /** Arm the repeating local wake alarm for proactive messages and evolution. */
    public static void schedule(Context c) {
        try {
            android.app.AlarmManager am = (android.app.AlarmManager)
                    c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            final Context app = c.getApplicationContext();
            Intent i = new Intent(app, LocalAlarmReceiver.class)
                    .setAction(LocalAlarmReceiver.ACTION_TICK);
            android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(
                    app, 7, i, android.app.PendingIntent.FLAG_UPDATE_CURRENT);
            long now = android.os.SystemClock.elapsedRealtime();
            long at = now + 15L * 60L * 1000L;
            if (android.os.Build.VERSION.SDK_INT >= 23)
                am.setExactAndAllowWhileIdle(
                        android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            else
                am.setExact(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            // Some ROMs drop an exact alarm while dozing. A lightweight safety
            // alarm every 10 minutes re-arms the schedule and restores the
            // keep-alive service without running any model work.
            Intent safe = new Intent(app, LocalAlarmReceiver.class)
                    .setAction(LocalAlarmReceiver.ACTION_SAFETY);
            android.app.PendingIntent spi = android.app.PendingIntent.getBroadcast(
                    app, 8, safe, android.app.PendingIntent.FLAG_UPDATE_CURRENT);
            long atSafe = now + 10L * 60L * 1000L;
            if (android.os.Build.VERSION.SDK_INT >= 23)
                am.setAndAllowWhileIdle(
                        android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, atSafe, spi);
            else
                am.set(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, atSafe, spi);
        } catch (Exception e) {
            LocalLog.error(c, "ALARM", e);
        }
    }

    /** Tracks every async job started by a tick so the wake lock is held
     *  until the last one actually finishes, not just until the first return. */
    private static final class Tracker {
        private final java.util.concurrent.atomic.AtomicInteger inflight =
                new java.util.concurrent.atomic.AtomicInteger(1);
        private final java.util.concurrent.atomic.AtomicBoolean released =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        private final Runnable done;

        Tracker(Runnable done) { this.done = done; }

        void async(final Runnable work) {
            inflight.incrementAndGet();
            new Thread(new Runnable() {
                @Override public void run() {
                    try { work.run(); }
                    catch (Throwable ignored) {}
                    finally { finish(); }
                }
            }, "weavestars-tick").start();
        }

        void finish() {
            if (inflight.decrementAndGet() <= 0
                    && released.compareAndSet(false, true) && done != null) done.run();
        }
    }

    /** @param done optional wake-lock release callback, run after generation. */
    public static void tick(final Context c, final Runnable done) {
        final Tracker tr = new Tracker(done);
        schedule(c);
        // Auto backup is independent of the local brain switch.
        try { LocalBackup.autoTick(c); } catch (Exception e) { LocalLog.error(c, "BACKUP/AUTO", e); }
        if (!LocalBrain.enabled(c)) {
            LocalLog.record(c, "PROACTIVE", "skip: local_mode off");
            tr.finish();
            return;
        }
        tr.async(new Runnable() { @Override public void run() { evolve(c, tr); } });
        tr.async(new Runnable() { @Override public void run() { autoPublish(c, tr); } });
        if (!LocalBrain.proactiveOn(c)) {
            LocalLog.record(c, "PROACTIVE", "skip: local_proactive off");
            tr.finish();
            return;
        }
        final JSONObject rule = LocalPlugins.proactive(c);
        // One-time upgrade from the old 2-reply wave cap: with 4 roles it
        // cooled down after only 2 had spoken, so the other two never fired.
        try {
            if (!Store.p(c).getBoolean("lb_proactive_v281", false)) {
                rule.put("maxPerWave", 5);
                LocalPlugins.save(c, LocalPlugins.config(c));
                JSONObject s = LocalData.proactive(c);
                s.put("cooldown_until", 0).put("streak", 0).put("wave", 0);
                LocalData.proactivePut(c, s);
                Store.p(c).edit().putBoolean("lb_proactive_v281", true).apply();
                LocalLog.record(c, "PROACTIVE", "upgraded maxPerWave=5, cleared cooldown");
            }
        } catch (Exception e) { LocalLog.error(c, "PROACTIVE", e); }
        if (!rule.optBoolean("on", true)) {
            LocalLog.record(c, "PROACTIVE", "skip: plugin proactive off");
            tr.finish();
            return;
        }
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        int start = rule.optInt("startHour", 8);
        int end = rule.optInt("endHour", 24);
        if (hour < start || hour >= end) {
            LocalLog.record(c, "PROACTIVE", "skip: quiet hour=" + hour);
            tr.finish();
            return;
        }

        groupTick(c, rule, tr);
       

        JSONObject st = LocalData.proactive(c);
        long now = System.currentTimeMillis();
        if (now < st.optLong("cooldown_until", 0)) {
            LocalLog.record(c, "PROACTIVE", "skip: cooldown until "
                    + st.optLong("cooldown_until", 0));
            tr.finish();
            return;
        }
        long interval = Math.max(15, rule.optInt("intervalMin", 30)) * 60L * 1000L;
        long last = st.optLong("last_ts", 0);
        if (now - last < interval) {
            LocalLog.record(c, "PROACTIVE", "skip: interval " + Math.round((now - last) / 60000)
                    + "m < " + Math.round(interval / 60000) + "m");
            tr.finish();
            return;
        }

        JSONArray cards = PersonaCard.all(c);
        if (cards.length() == 0) {
            tr.finish();
            return;
        }
        final int startIdx = Math.floorMod(st.optInt("next_role", 0), cards.length());
        LocalLog.record(c, "PROACTIVE", "fire start=" + startIdx
                + " cards=" + cards.length());

        tr.async(new Runnable() {
            @Override public void run() {
                boolean delivered = false;
                    int attempts = Math.min(cards.length(), 4);
                    // 失败也顺延下一个角色，避免一次模型报错就把 next_role
                    // 永远卡在同一个角色上。
                    for (int n = 0; n < attempts && !delivered; n++) {
                        int tryIdx = (startIdx + n) % cards.length();
                        JSONObject card = cards.optJSONObject(tryIdx);
                        if (card == null) continue;
                        String who = card.optString("who", "role");
                        String name = card.optString("name", "角色");
                        String cid = resolveConv(c, card);
                        try {
                            String hint = hint(c, who);
                            String text = LocalBrain.proactive(c, who, hint);
                            if (text == null || text.length() == 0) {
                                LocalLog.record(c, "PROACTIVE",
                                        "empty text for " + who + " idx=" + tryIdx);
                                continue;
                            }
                            Store.appendMessage(c, cid, false, text, "", null);
                            // Keep the recent-conversation preview and sort
                            // time in sync: the list reads conversations[].last,
                            // not the message history, so without this the
                            // proactive line never shows up there.
                            Store.touchConversation(c, cid,
                                    proactiveSnippet(c, text));
                            try { QQBotBridge.pushByWho(c, who, text); }
                            catch (Throwable ignored) {}
                            boolean bg = !ChatBus.isForeground(cid);
                            if (bg) Store.markUnread(c, cid, 1);
                            if (bg) Notifier.reply(c, cid, name, text,
                                    Store.unread(c, cid));
                            else Notifier.reply(c, cid, name, text);
                            // 唤醒主页刷新未读角标与最近消息列表。
                            ChatBus.inboxLanded(cid);
                            LocalLog.write(c, "PROACTIVE", name, text);
                            JSONObject s = LocalData.proactive(c);
                            int streak = s.optInt("streak", 0) + 1;
                            int wave = s.optInt("wave", 0) + 1;
                            int maxWave = Math.max(
                                    Math.max(1, rule.optInt("maxPerWave", 5)),
                                    cards.length());
                            long cool = Math.max(1,
                                    rule.optInt("cooldownHours", 2)) * HOUR;
                            s.put("streak", streak).put("wave", wave)
                             .put("last_ts", System.currentTimeMillis())
                             .put("next_role", (tryIdx + 1) % cards.length());
                            if (streak >= 2 && wave >= maxWave) {
                                s.put("cooldown_until",
                                        System.currentTimeMillis() + cool);
                                s.put("wave", 0);
                            }
                            LocalData.proactivePut(c, s);
                            delivered = true;
                        } catch (Exception e) {
                            LocalLog.error(c, "PROACTIVE", e);
                        }
                    }
                    if (!delivered) {
                        try {
                            JSONObject s = LocalData.proactive(c);
                            s.put("next_role", (startIdx + 1) % cards.length());
                            LocalData.proactivePut(c, s);
                        } catch (Exception e) {
                            LocalLog.error(c, "PROACTIVE", e);
                        }
                    }
            }
        });
    }

    /** Let one role open a group room on her own, on a slower cadence than DMs. */
    private static void groupTick(final Context c, JSONObject rule,
                                  final Tracker tr) {
        if (!LocalPlugins.groupProactiveOn(c)) return;
        final JSONArray groups = Store.groups(c);
        if (groups.length() == 0) return;
        final JSONObject st = LocalData.proactive(c);
        long now = System.currentTimeMillis();
        long gap = Math.max(45L, Math.max(15, rule.optInt("intervalMin", 30)) * 2L)
                * 60L * 1000L;
        if (now - st.optLong("group_last_ts", 0) < gap) return;

        final int gi = st.optInt("group_next", 0) % groups.length();
        final JSONObject g = groups.optJSONObject(gi);
        if (g == null) return;
        final String gid = g.optString("id", "");
        if (gid.length() == 0) return;
        // Never interrupt a room that was just active or where the owner spoke last.
        JSONArray rows = Store.groupMessages(c, gid);
        if (rows.length() > 0) {
            JSONObject last = rows.optJSONObject(rows.length() - 1);
            if (last != null) {
                if ("me".equals(last.optString("who", ""))) return;
                if (now - last.optLong("t", 0) < 120000L) return;
            }
        }
        JSONArray cards = PersonaCard.all(c);
        if (cards.length() == 0) return;
        JSONArray members = g.optJSONArray("members");
        java.util.List<JSONObject> cast = new java.util.ArrayList<JSONObject>();
        for (int i = 0; i < cards.length(); i++) {
            JSONObject card = cards.optJSONObject(i);
            if (card == null) continue;
            String w = card.optString("who", "");
            if (members != null && members.length() > 0 && !members.toString().contains(w))
                continue;
            cast.add(card);
        }
        if (cast.isEmpty()) return;
        final int castSize = cast.size();
        final JSONObject card = cast.get(st.optInt("group_next_role", 0) % castSize);
        final String who = card.optString("who", "role");
        final String name = card.optString("name", LocalData.whoName(who));
        LocalLog.record(c, "GROUP_PROACTIVE", "fire gid=" + gid + " who=" + who
                + " name=" + name);
        tr.async(new Runnable() {
            @Override public void run() {
                try {
                    String text = LocalBrain.groupProactive(c, gid, who, hint(c, who));
                    if (text == null || text.length() == 0) return;
                    deliverGroup(c, gid, who, name, text);
                    try { QQBotBridge.pushByWho(c, who, text); }
                    catch (Throwable ignored) {}
                    try { QQBotBridge.pushToGroups(c, who, text); }
                    catch (Throwable ignored) {}
                    JSONObject s = LocalData.proactive(c);
                    s.put("group_last_ts", System.currentTimeMillis())
                     .put("group_next", (gi + 1) % groups.length())
                     .put("group_next_role", (s.optInt("group_next_role", 0) + 1) % castSize);
                    LocalData.proactivePut(c, s);
                } catch (Exception e) {
                    LocalLog.error(c, "GROUP_PROACTIVE", e);
                }
            }
        });
    }

    /** File one role's proactive line into a group room and notify the owner. */
    public static void deliverGroup(Context c, String gid, String who,
                                    String name, String text) {
        JSONObject g = Store.group(c, gid);
        String gname = g == null ? "群聊" : g.optString("name", "群聊");
        JSONArray cur = Store.groupMessages(c, gid);
        int seq = 1;
        for (int i = 0; i < cur.length(); i++) {
            JSONObject m = cur.optJSONObject(i);
            if (m != null) seq = Math.max(seq, m.optInt("seq", 0) + 1);
        }
        JSONObject row = new JSONObject();
        try {
            row.put("seq", seq).put("who", who).put("name", name)
               .put("text", text).put("t", System.currentTimeMillis());
        } catch (Exception ignored) { return; }
        cur.put(row);
        Store.saveGroupMessages(c, gid, cur);
        Store.refreshGroupLast(c, gid);
        Store.markGroupUnread(c, gid, 1);
        Notifier.groupReply(c, gid, gname + " · " + name, text,
                Store.groupUnread(c, gid));
        LocalLog.write(c, "GROUP_PROACTIVE", name, text);
    }

    /**
     * Daily mood settling: overnight sleepiness and morning reset, always on
     * (no separate switch). Diary and moment auto-publishing follow their own
     * plugin schedules in autoPublish().
     */
    private static void evolve(final Context c, final Tracker tr) {
        LocalMemoryGraph.decay(c);
        final String today = new java.text.SimpleDateFormat("yyyy-MM-dd",
                java.util.Locale.CHINA).format(new java.util.Date());
        JSONObject st = LocalData.proactive(c);
        int hourNow = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        // Morning reset: after sleeping it off, she is calm again instead of
        // carrying "困" for days on end.
        if (hourNow >= 7 && hourNow <= 10
                && !today.equals(st.optString("wake_day", ""))) {
            try {
                st.put("wake_day", today);
                LocalData.proactivePut(c, st);
                JSONArray cards = PersonaCard.all(c);
                for (int i = 0; i < cards.length(); i++) {
                    JSONObject card = cards.optJSONObject(i);
                    if (card == null) continue;
                    String who = card.optString("who", "role");
                    JSONObject m = LocalData.moodGet(c, who);
                    if ("sleepy".equals(m.optString("mood")))
                        LocalData.moodSet(c, who, "calm", 0.3, 0.4,
                                "睡醒了，精神回来了");
                }
            } catch (Exception ignored) {}
        }
        if (today.equals(st.optString("evolve_day", ""))) return;
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (hour < 0 || hour >= 6) return;
        try { st.put("evolve_day", today); LocalData.proactivePut(c, st); }
        catch (Exception e) { return; }
        tr.async(new Runnable() {
            @Override public void run() {
                JSONArray cards = PersonaCard.all(c);
                for (int i = 0; i < cards.length(); i++) {
                    JSONObject card = cards.optJSONObject(i);
                    if (card == null) continue;
                    String who = card.optString("who", "role");
                    try {
                        JSONObject m = LocalData.moodGet(c, who);
                        String mood = m.optString("mood", "calm");
                        long hoursSince = Math.max(0,
                                (System.currentTimeMillis() / 1000L
                                        - m.optLong("updated", 0)) / 3600L);
                        // Only get sleepy overnight when she was actually
                        // talking recently; never stamp "困" day after day on
                        // an idle role.
                        if (hoursSince <= 12
                                && !"sleepy".equals(mood)
                                && !"hurt".equals(mood) && !"sad".equals(mood)) {
                            LocalData.moodSet(c, who, "sleepy", 0.1, 0.2,
                                    "夜深了，困得眼皮打架");
                        }
                    } catch (Exception ignored) {}
                }
            }
        });
    }

    private static final Object PUB_LOCK = new Object();

    /**
     * Auto-publish diary entries and moments on each plugin's own schedule.
     * The memory plugin is the master switch; each plugin can choose a fixed
     * hour or a random hour inside a daily window, plus a daily item cap.
     * Ticks run every 15 minutes, so a per-day/hour slot key keeps each
     * scheduled hour from firing repeatedly.
     */
    private static void autoPublish(final Context c, final Tracker tr) {
        if (!LocalPlugins.memoryOn(c)) return;
        if (!LocalBrain.enabled(c)) return;
        JSONArray cards = PersonaCard.all(c);
        if (cards.length() == 0) return;
        final JSONObject ruleD = LocalPlugins.diaryAutoRule(c);
        final JSONObject ruleM = LocalPlugins.momentsAutoRule(c);
        boolean wantD = LocalPlugins.on(c, "diary") && ruleD.optBoolean("auto_on", false);
        boolean wantM = LocalPlugins.on(c, "moments") && ruleM.optBoolean("auto_on", false);
        if (!wantD && !wantM) return;
        final String today = new java.text.SimpleDateFormat("yyyy-MM-dd",
                java.util.Locale.CHINA).format(new java.util.Date());
        final int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        java.util.List<String[]> jobs = new java.util.ArrayList<String[]>();
        synchronized (PUB_LOCK) {
            try {
                JSONObject st = LocalData.proactive(c);
                if (!today.equals(st.optString("pub_day", ""))) {
                    st.put("pub_day", today).put("pub_slots", new JSONObject())
                      .put("pub_count", new JSONObject());
                }
                JSONObject slots = st.optJSONObject("pub_slots");
                JSONObject counts = st.optJSONObject("pub_count");
                if (slots == null || counts == null) return;
                for (int i = 0; i < cards.length(); i++) {
                    JSONObject card = cards.optJSONObject(i);
                    if (card == null) continue;
                    String who = card.optString("who", "role");
                    if (wantD && shouldFire(ruleD, "diary", who, today, hour, counts, slots))
                        jobs.add(new String[]{"diary", who});
                    if (wantM && shouldFire(ruleM, "moment", who, today, hour, counts, slots))
                        jobs.add(new String[]{"moment", who});
                }
                LocalData.proactivePut(c, st);
            } catch (Exception e) { LocalLog.error(c, "AUTO_PUBLISH", e); return; }
        }
        for (String[] job : jobs) fireAutoPublish(c, job[0], job[1], today, tr);
    }

    private static boolean shouldFire(JSONObject rule, String kind, String who,
            String today, int hour, JSONObject counts, JSONObject slots) {
        int target;
        if ("random".equals(rule.optString("auto_mode", "fixed"))) {
            int from = rule.optInt("auto_from", 9);
            int to = rule.optInt("auto_to", 22);
            if (to < from) to = from;
            int span = to - from + 1;
            int seed = (today + "|" + kind + "|" + who).hashCode();
            target = from + Math.abs(seed % span);
        } else {
            target = rule.optInt("auto_hour", 22);
        }
        if (hour != target) return false;
        String slot = today + "|" + hour + "|" + kind + "|" + who;
        if (slots.optBoolean(slot, false)) return false;
        int max = Math.max(1, rule.optInt("auto_max", 1));
        if (counts.optInt(today + "|" + kind + "|" + who, 0) >= max) return false;
        try { slots.put(slot, true); } catch (Exception ignored) {}
        return true;
    }

    private static void fireAutoPublish(final Context c, final String kind,
            final String who, final String today, final Tracker tr) {
        tr.async(new Runnable() {
            @Override public void run() {
                try {
                    if ("diary".equals(kind)) {
                        String entry = LocalBrain.diaryAuto(c, who);
                        LocalLog.record(c, "AUTO_PUBLISH", "diary who=" + who
                                + " result=" + (entry != null ? "ok" : "fail"));
                        if (entry == null || entry.length() == 0) {
                            releaseSlot(c, kind, who, today);
                            return;
                        }
                        LocalData.diaryAppend(c, who, entry,
                                LocalData.moodGet(c, who).optString("mood", "calm"));
                        try { QQBotBridge.pushByWho(c, who, "【日记】" + entry); }
                        catch (Throwable ignored) {}
                    } else {
                        String text = LocalBrain.momentAuto(c, who);
                        LocalLog.record(c, "AUTO_PUBLISH", "moment who=" + who
                                + " result=" + (text != null ? "ok" : "fail"));
                        if (text == null || text.length() == 0) {
                            releaseSlot(c, kind, who, today);
                            return;
                        }
                        LocalData.momentPublish(c,
                                new JSONObject().put("content", text), who);
                        try { QQBotBridge.pushByWho(c, who, "【说说】" + text); }
                        catch (Throwable ignored) {}
                    }
                    synchronized (PUB_LOCK) {
                        JSONObject st = LocalData.proactive(c);
                        JSONObject counts = st.optJSONObject("pub_count");
                        if (counts == null) counts = new JSONObject();
                        String key = today + "|" + kind + "|" + who;
                        counts.put(key, counts.optInt(key, 0) + 1);
                        st.put("pub_count", counts);
                        LocalData.proactivePut(c, st);
                    }
                } catch (Exception e) {
                    releaseSlot(c, kind, who, today);
                    LocalLog.error(c, "AUTO_PUBLISH", e);
                }
            }
        });
    }

    /** 生成失败时把时段占位退回，让下一个 15 分钟 tick 还能重试该角色。 */
    private static void releaseSlot(Context c, String kind,
                                    String who, String today) {
        try {
            JSONObject st = LocalData.proactive(c);
            JSONObject slots = st.optJSONObject("pub_slots");
            if (slots == null) return;
            int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
            slots.remove(today + "|" + hour + "|" + kind + "|" + who);
            LocalData.proactivePut(c, st);
        } catch (Exception ignored) {}
    }

    /**
     * 人格卡上的 convId 可能指向旧备份里已不存在的会话。按会话 id → 角色名 →
     * 主会话回退，保证主动消息落到真实存在的会话上，未读角标才写得进去。
     */
    /** Same preview rule as ChatBus.plainSnippet for a proactive line. */
    static String proactiveSnippet(Context c, String text) {
        if (text == null || text.length() == 0) return "";
        if (Store.shouldVoice(c, text)) return "[语音]";
        return text.replaceAll("\\s+", " ").trim();
    }

    static String resolveConv(Context c, JSONObject card) {
        String cid = card == null ? "" : card.optString("convId", "");
        JSONArray arr = Store.conversations(c);
        if (cid.length() > 0) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && cid.equals(o.optString("id", ""))) return cid;
            }
        }
        String name = card == null ? "" : card.optString("name", "");
        if (name.length() > 0 && !"角色".equals(name)) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && name.equals(o.optString("title", "")))
                    return o.optString("id", "");
            }
        }
        return Store.primaryConversationId(c);
    }

    /** Called whenever the user actually sends a message. */
    public static void resetStreak(Context c) {
        try {
            JSONObject s = LocalData.proactive(c);
            s.put("streak", 0).put("wave", 0).put("cooldown_until", 0);
            LocalData.proactivePut(c, s);
        } catch (Exception ignored) {
        }
    }

    private static String hint(Context c, String who) {
        try {
            JSONObject m = LocalData.moodGet(c, who);
            String why = m.optString("why", "");
            return why.length() > 0 ? "心里还惦记着：「" + why + "」" : "";
        } catch (Exception e) {
            return "";
        }
    }
}
