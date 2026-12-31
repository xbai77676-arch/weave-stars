package com.weavestars.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * System notification for a reply that landed while the conversation was not
 * on screen. Tapping it opens that exact conversation.
 */
public final class Notifier {

    private static final String CHANNEL = "weavestars_chat";

    private Notifier() {}

    public static void reply(Context c, String convId, String title, String text) {
        reply(c, convId, title, text, 1);
    }

    /**
     * {@code unread} is the conversation's running unread count, not just the
     * size of this one turn: several replies can pile up before it is opened.
     */
    public static void reply(Context c, String convId, String title, String text,
                             int unread) {
        try {
            NotificationManager nm = (NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL,
                        "织星的回复", NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("对话在后台完成时提醒你");
                ch.enableVibration(true);
                nm.createNotificationChannel(ch);
            }

            Intent i = new Intent(c, ChatActivity.class);
            i.putExtra("conv_id", convId);
            // SINGLE_TOP + CLEAR_TOP: reuse the open conversation screen (so
            // the slide-in does not replay) and let onNewIntent jump it to the
            // newest message instead of leaving it where it was left.
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(c,
                    convId.hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT);

            String body = text == null ? "" : text.trim();
            if (body.length() > 120) body = body.substring(0, 120) + "…";

            String name = roleName(c, convId, title);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, CHANNEL)
                    : new Notification.Builder(c);
            b.setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(name)
                    .setContentText(body)
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            Bitmap icon = roleIcon(c, convId, name);
            if (icon != null) b.setLargeIcon(icon);
            // The system/launcher badge should agree with the red dot in the
            // conversation list instead of always reading one.
            if (unread > 1) b.setNumber(unread);
            nm.notify(convId.hashCode(), b.build());
        } catch (Exception ignored) {
            // A missing icon or a blocked channel must never break the chat.
        }
    }

    /** A reply inside a group room: tapping opens GroupChatActivity by gid. */
    public static void groupReply(Context c, String gid, String title,
                                  String text, int unread) {
        try {
            NotificationManager nm = (NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL,
                        "织星的回复", NotificationManager.IMPORTANCE_HIGH);
                ch.enableVibration(true);
                nm.createNotificationChannel(ch);
            }
            Intent i = new Intent(c, GroupChatActivity.class);
            i.putExtra("gid", gid);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int id = ("group:" + gid).hashCode();
            PendingIntent pi = PendingIntent.getActivity(c, id, i,
                    PendingIntent.FLAG_UPDATE_CURRENT);
            String body = text == null ? "" : text.trim();
            if (body.length() > 120) body = body.substring(0, 120) + "…";
            String name = title == null || title.trim().length() == 0
                    ? "群聊消息" : title.trim();
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, CHANNEL)
                    : new Notification.Builder(c);
            b.setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(name)
                    .setContentText(body)
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setAutoCancel(true).setContentIntent(pi);
            Bitmap icon = groupIcon(c, gid, name);
            if (icon != null) b.setLargeIcon(icon);
            if (unread > 1) b.setNumber(unread);
            nm.notify(id, b.build());
        } catch (Exception ignored) {
        }
    }

    /**
     * A space (moments) interaction reply: tapping opens the space
     * messages layer on the 动态 tab, not the character conversation.
     */
    public static void momentReply(Context c, String convId, String title,
                                   String text) {
        try {
            NotificationManager nm = (NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL,
                        "织星的回复", NotificationManager.IMPORTANCE_HIGH);
                ch.enableVibration(true);
                nm.createNotificationChannel(ch);
            }
            Intent i = new Intent(c, MainActivity.class);
            i.putExtra(MainActivity.EXTRA_OPEN_REPLIES, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int id = ("moment:" + convId).hashCode();
            PendingIntent pi = PendingIntent.getActivity(c, id, i,
                    PendingIntent.FLAG_UPDATE_CURRENT);
            String body = text == null ? "" : text.trim();
            if (body.length() > 120) body = body.substring(0, 120) + "…";
            String name = roleName(c, convId, title);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, CHANNEL)
                    : new Notification.Builder(c);
            b.setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(name)
                    .setContentText(body)
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setAutoCancel(true).setContentIntent(pi);
            Bitmap icon = roleIcon(c, convId, name);
            if (icon != null) b.setLargeIcon(icon);
            nm.notify(id, b.build());
        } catch (Exception ignored) {
        }
    }

    /**
     * The character's name, not the conversation title: auto-titling names a
     * new chat after its first sentence, and some callers pass a generic
     * "角色", so the notification would otherwise never show who replied.
     */
    private static String roleName(Context c, String convId, String fallback) {
        String name = "";
        if (convId != null && convId.length() > 0) {
            try { name = Store.botName(c, convId); } catch (Throwable ignored) {}
        }
        if (name == null || name.trim().length() == 0
                || "角色".equals(name.trim()) || "新角色".equals(name.trim())) {
            String f = fallback == null ? "" : fallback.trim();
            if (f.length() > 0 && !"角色".equals(f)) name = f;
        }
        if (name == null || name.trim().length() == 0) name = "新消息";
        return name.trim();
    }

    /** conversation avatar, else the shared avatar, else a letter tile. */
    private static Bitmap roleIcon(Context c, String convId, String name) {
        String path = "";
        if (convId != null && convId.length() > 0) {
            try { path = Store.botAvatarPath(c, convId); } catch (Throwable ignored) {}
        }
        if (path == null || path.length() == 0) {
            try { path = Store.avatarPath(c); } catch (Throwable ignored) {}
        }
        return iconFor(c, path, name);
    }

    /** Group photo, else the speaking character's photo, else a letter tile. */
    private static Bitmap groupIcon(Context c, String gid, String title) {
        String path = "";
        try {
            String p = Store.groupAvatarPath(c, gid);
            if (p != null && p.length() > 0
                    && new java.io.File(p).isFile()) path = p;
        } catch (Throwable ignored) {}
        if (path.length() == 0) {
            int dot = title == null ? -1 : title.lastIndexOf(" · ");
            if (dot >= 0) path = personaAvatar(c, title.substring(dot + 3));
        }
        return iconFor(c, path, title);
    }

    private static String personaAvatar(Context c, String name) {
        if (name == null || name.length() == 0) return "";
        try {
            JSONArray arr = PersonaCard.all(c);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null || !name.equals(o.optString("name", ""))) continue;
                String path = o.optString("avatar", "");
                if (path.length() == 0) {
                    String cid = o.optString("convId", "");
                    if (cid.length() > 0) path = Store.botAvatarPath(c, cid);
                }
                return path;
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static Bitmap iconFor(Context c, String path, String name) {
        int px = Ui.dp(c, 64);
        Bitmap bmp = path == null || path.length() == 0
                ? null : Avatar.circular(path, px);
        return bmp != null ? bmp : letterIcon(c, name, px);
    }

    /** Circular first-letter avatar when no photo has been picked yet. */
    private static Bitmap letterIcon(Context c, String name, int px) {
        try {
            Bitmap out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(Theme.get(c).primary);
            cv.drawCircle(px / 2f, px / 2f, px / 2f, p);
            p.setColor(Color.WHITE);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(px * 0.48f);
            Paint.FontMetrics fm = p.getFontMetrics();
            cv.drawText(Avatar.glyphOf(name, "星"), px / 2f,
                    px / 2f - (fm.ascent + fm.descent) / 2f, p);
            return out;
        } catch (Throwable e) {
            return null;
        }
    }

    public static void clearGroup(Context c, String gid) {
        try {
            NotificationManager nm = (NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(("group:" + gid).hashCode());
        } catch (Exception ignored) {
        }
    }

    /** Opening the conversation clears its reminder. */
    public static void clear(Context c, String convId) {
        try {
            NotificationManager nm = (NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(convId.hashCode());
        } catch (Exception ignored) {
        }
    }
}
