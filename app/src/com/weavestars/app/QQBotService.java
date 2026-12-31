package com.weavestars.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.Looper;
import android.os.Handler;
import android.os.PowerManager;

/**
 * Foreground keep-alive service for the local QQbot WebSocket connections.
 * Keeps the app process alive while the bot is switched on; all chat state
 * and credentials remain on the phone.
 */
public final class QQBotService extends Service {
    private static final String CHANNEL = "weavestars_qqbot";
    private static final int NOTIFY_ID = 0x5142;

    private PowerManager.WakeLock wakeLock;
    private boolean running = false;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable statusTick = new Runnable() {
        @Override public void run() {
            if (!QQBotBridge.isOn(QQBotService.this)) {
                stopSelf();
                return;
            }
            notifyStatus(QQBotBridge.status());
            main.postDelayed(this, 3000L);
        }
    };

    /** Start or stop the service to match the saved switch and bot list. */
    public static void sync(Context c) {
        boolean on = QQBotBridge.isOn(c) && QQBotBridge.bots(c).length() > 0;
        Intent i = new Intent(c, QQBotService.class);
        if (on) {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } else {
            QQBotBridge.stop();
            c.stopService(i);
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(NOTIFY_ID, notification("QQbot 启动中…"));
        if (running && QQBotBridge.isRunning()) {
            main.removeCallbacks(statusTick);
            statusTick.run();
            return START_STICKY;
        }
        running = true;
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                    "WeaveStars:qqbot");
            try { wakeLock.acquire(); } catch (Throwable ignored) {}
        }
        QQBotBridge.setListener(new QQBotBridge.Listener() {
            @Override public void onStatus(final String s) {
                main.post(new Runnable() {
                    @Override public void run() { notifyStatus(s); }
                });
            }
        });
        QQBotBridge.start(this);
        main.removeCallbacks(statusTick);
        statusTick.run();
        return START_STICKY;
    }

    private void notifyStatus(String s) {
        try {
            NotificationManager nm = (NotificationManager)
                    getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL,
                        "QQbot 运行状态", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("手机本地 QQ 机器人连接状态");
                nm.createNotificationChannel(ch);
            }
            nm.notify(NOTIFY_ID, notification(s));
        } catch (Throwable ignored) {}
    }

    private Notification notification(String s) {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return b.setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("QQbot · 本地运行")
                .setContentText(s == null ? "已启动" : s)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    @Override public void onDestroy() {
        main.removeCallbacks(statusTick);
        running = false;
        QQBotBridge.stop();
        if (wakeLock != null && wakeLock.isHeld()) {
            try { wakeLock.release(); } catch (Throwable ignored) {}
        }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
