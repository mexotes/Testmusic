package com.mexo.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/* v6 - Background playback service (YouTube Music jaisa behaviour):
   gaana bajte hi ek chhoti notification aati hai jisme gaane ka naam,
   singer aur prev / play-pause / next buttons hote hain. Service ki
   wajah se app ko Recents se hataane par bhi gaana bajta rehta hai -
   player app ke process me hi rehta hai, service use zinda rakhti hai. */
public class MusicService extends Service {

    public static final String ACTION_TOGGLE = "com.mexo.music.TOGGLE";
    public static final String ACTION_NEXT = "com.mexo.music.NEXT";
    public static final String ACTION_PREV = "com.mexo.music.PREV";
    private static final String CHANNEL = "playback";
    private static final int NOTIF_ID = 42;

    public static void show(Context ctx, String title, String artist, boolean playing) {
        Intent i = new Intent(ctx, MusicService.class);
        i.putExtra("title", title);
        i.putExtra("artist", artist);
        i.putExtra("playing", playing);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    public static void hide(Context ctx) {
        ctx.stopService(new Intent(ctx, MusicService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String title = intent != null ? intent.getStringExtra("title") : null;
        String artist = intent != null ? intent.getStringExtra("artist") : null;
        boolean playing = intent == null || intent.getBooleanExtra("playing", true);
        if (title == null) title = "Mexo Music";
        if (artist == null) artist = "";

        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null
                && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW));
        }

        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setSmallIcon(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(artist)
                .setContentIntent(content)
                .setOngoing(playing)
                .addAction(android.R.drawable.ic_media_previous, "Prev", action(ACTION_PREV, 1))
                .addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        playing ? "Pause" : "Play", action(ACTION_TOGGLE, 2))
                .addAction(android.R.drawable.ic_media_next, "Next", action(ACTION_NEXT, 3));
        startForeground(NOTIF_ID, b.build());
        return START_STICKY;
    }

    private PendingIntent action(String act, int code) {
        Intent i = new Intent(this, NotifReceiver.class);
        i.setAction(act);
        return PendingIntent.getBroadcast(this, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
