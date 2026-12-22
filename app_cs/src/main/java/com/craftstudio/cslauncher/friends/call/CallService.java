package com.craftstudio.cslauncher.friends.call;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.craftstudio.cslauncher.R;

/**
 * Lightweight foreground service keeping CS Friends voice calls alive while multitasking
 * or playing Minecraft.
 */
public class CallService extends Service {
    private static final String TAG = "CsCallService";
    private static final String CHANNEL_ID = "cs_plus_calls";
    private static final int NOTIF_ID = 0x5C70;

    public static final String ACTION_SHOW = "com.craftstudio.cslauncher.call.SHOW";
    public static final String ACTION_MUTE = "com.craftstudio.cslauncher.call.MUTE";
    public static final String ACTION_SPEAKER = "com.craftstudio.cslauncher.call.SPEAKER";
    public static final String ACTION_END = "com.craftstudio.cslauncher.call.END";
    public static final String ACTION_STOP = "com.craftstudio.cslauncher.call.STOP";

    public static final String EXTRA_PEER_NAME = "peer_name";
    public static final String EXTRA_SUBTITLE = "subtitle";
    public static final String EXTRA_MUTED = "muted";
    public static final String EXTRA_SPEAKER = "speaker";

    public static void update(@NonNull Context ctx, @NonNull String peerName, @NonNull String subtitle,
                              boolean muted, boolean speaker) {
        try {
            Intent i = new Intent(ctx, CallService.class);
            i.setAction(ACTION_SHOW);
            i.putExtra(EXTRA_PEER_NAME, peerName);
            i.putExtra(EXTRA_SUBTITLE, subtitle);
            i.putExtra(EXTRA_MUTED, muted);
            i.putExtra(EXTRA_SPEAKER, speaker);
            ContextCompat.startForegroundService(ctx, i);
        } catch (Throwable t) {
            Log.w(TAG, "CallService update failed: " + t.getMessage());
        }
    }

    public static void stop(@NonNull Context ctx) {
        try {
            ctx.startService(new Intent(ctx, CallService.class).setAction(ACTION_STOP));
        } catch (Throwable ignored) {}
    }

    @Nullable @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            try { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE); } catch (Throwable ignored) {}
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_MUTE.equals(action)) {
            CallManager.get(this).toggleMute();
            return START_NOT_STICKY;
        }
        if (ACTION_SPEAKER.equals(action)) {
            CallManager.get(this).toggleSpeaker();
            return START_NOT_STICKY;
        }
        if (ACTION_END.equals(action)) {
            CallManager.get(this).endOrDecline();
            return START_NOT_STICKY;
        }
        String peer = intent != null ? intent.getStringExtra(EXTRA_PEER_NAME) : "Friend";
        String sub = intent != null ? intent.getStringExtra(EXTRA_SUBTITLE) : "Voice call active";
        boolean muted = intent != null && intent.getBooleanExtra(EXTRA_MUTED, false);
        boolean speaker = intent != null && intent.getBooleanExtra(EXTRA_SPEAKER, false);
        ensureChannel();
        Notification n = buildNotification(peer == null ? "Friend" : peer, sub == null ? "Voice call" : sub, muted, speaker);
        int type = 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
        }
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, n, type);
        } catch (Throwable t) {
            try { startForeground(NOTIF_ID, n); } catch (Throwable ignored) {}
        }
        return START_NOT_STICKY;
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "CS Voice Calls", NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification(String peerName, String subtitle, boolean muted, boolean speaker) {
        int piFlags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent mutePi = PendingIntent.getService(this, 10, new Intent(this, CallService.class).setAction(ACTION_MUTE), piFlags);
        PendingIntent spkPi = PendingIntent.getService(this, 11, new Intent(this, CallService.class).setAction(ACTION_SPEAKER), piFlags);
        PendingIntent endPi = PendingIntent.getService(this, 12, new Intent(this, CallService.class).setAction(ACTION_END), piFlags);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_vl_lan)
                .setContentTitle("CS Call · " + peerName)
                .setContentText(subtitle)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, muted ? "Unmute" : "Mute", mutePi)
                .addAction(0, speaker ? "Earpiece" : "Speaker", spkPi)
                .addAction(0, "End", endPi)
                .build();
    }
}
