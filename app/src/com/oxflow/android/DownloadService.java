package com.oxflow.android;

import android.app.*;
import android.content.*;
import android.os.*;

/**
 * Foreground service that keeps downloads alive when the user switches
 * away or locks the screen. It only mirrors state owned by MainActivity
 * (same process) and forwards notification actions back to it; it stops
 * itself as soon as no download is active, so it never idles.
 */
public class DownloadService extends Service {
    public interface Handler { void onAction(String action, int taskId); }
    public static volatile Handler handler;
    public static final String ACT_PAUSE = "com.oxflow.android.PAUSE";
    public static final String ACT_RESUME = "com.oxflow.android.RESUME";
    public static final String ACT_CANCEL = "com.oxflow.android.CANCEL";
    static final int NOTIF_ID = 9001;
    static final String CHANNEL = "dl";

    // Latest state pushed by MainActivity (read when (re)building notif).
    static volatile String nTitle = "OxFlow", nText = "";
    static volatile int nPct = -1, nTaskId = 0;
    static volatile boolean nPaused = false, nEn = false;

    static volatile boolean running = false;
    @Override public void onCreate() { super.onCreate(); running = true; }
    @Override public void onDestroy() { running = false; super.onDestroy(); }
    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (action != null && handler != null) {
            handler.onAction(action, intent.getIntExtra("taskId", nTaskId));
        }
        Notification n = build(this);
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, n);
        }
        return START_STICKY;
    }

    static Notification build(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL, "OxFlow", NotificationManager.IMPORTANCE_LOW));
        Intent open = new Intent(ctx, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Notification.Builder nb = new Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(nTitle)
            .setContentText(nText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(ctx, 0, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        if (nPct >= 0) nb.setProgress(100, Math.min(100, nPct), false);
        else nb.setProgress(0, 0, true);
        if (nPaused) {
            nb.addAction(action(ctx, ACT_RESUME, nEn ? "Resume" : "继续", 1));
        } else {
            nb.addAction(action(ctx, ACT_PAUSE, nEn ? "Pause" : "暂停", 2));
        }
        nb.addAction(action(ctx, ACT_CANCEL, nEn ? "Cancel" : "取消", 3));
        return nb.build();
    }

    static Notification.Action action(Context ctx, String act, String label, int req) {
        Intent i = new Intent(ctx, DownloadService.class).setAction(act);
        i.putExtra("taskId", nTaskId);
        PendingIntent pi = PendingIntent.getService(ctx, req, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(
                android.R.drawable.ic_media_pause, label, pi).build();
    }

    /** Push fresh state and refresh the foreground notification. */
    static void update(Context ctx, String title, String text, int pct,
                       int taskId, boolean paused, boolean en) {
        nTitle = title; nText = text; nPct = pct;
        nTaskId = taskId; nPaused = paused; nEn = en;
        if (running) {
            // Already foreground: just refresh the notification. Calling
            // startForegroundService again from the background can be
            // refused by Android 12+ background-start restrictions.
            NotificationManager nm =
                (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE);
            nm.notify(NOTIF_ID, build(ctx));
            return;
        }
        Intent i = new Intent(ctx, DownloadService.class);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, DownloadService.class));
    }
}
