package com.craftstudio.cslauncher.media;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationManagerCompat;
import androidx.preference.PreferenceManager;

import java.io.File;

/**
 * Runs inside the main app process ({@code :launcher}) — the exact same process where Android
 * binds {@code dev.cs.launcher.CSMediaListener} — so {@code CSMediaListener.Session} always
 * sees the live connected listener while Minecraft runs in the {@code :game} process.
 *
 * <p>Strictly opt-in: never starts unless {@link #PREF_ENABLED} is {@code true}, the device
 * runs Android 8.0+ (API 26+), and Android Notification Access has been granted by the user.
 */
public class CsMediaBridgeService extends Service {
    private static final String TAG = "CsMediaBridge";
    public static final String PREF_ENABLED = "externalMediaBridge";
    public static final String ACTION_START = "com.craftstudio.cslauncher.media.START";
    public static final String ACTION_STOP = "com.craftstudio.cslauncher.media.STOP";
    public static final String EXTRA_SESSION_DIR = "sessionDir";

    private Object mSession;
    private String mCurrentDir;

    public static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O;
    }

    public static boolean hasNotificationAccess(Context context) {
        if (!isSupported() || context == null) return false;
        try {
            return NotificationManagerCompat.getEnabledListenerPackages(context)
                    .contains(context.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    public static void openNotificationAccessSettings(Context context) {
        if (context == null) return;
        try {
            context.startActivity(
                    new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            Log.w(TAG, "Could not open notification listener settings: " + t.getMessage());
        }
    }

    public static void start(Context context, File sessionDir) {
        if (!isSupported() || context == null || sessionDir == null) return;
        try {
            Intent i = new Intent(context, CsMediaBridgeService.class)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_SESSION_DIR, sessionDir.getAbsolutePath());
            context.startService(i);
        } catch (Throwable t) {
            Log.w(TAG, "Could not start media bridge: " + t.getMessage());
        }
    }

    public static void stop(Context context) {
        if (context == null) return;
        try {
            context.startService(
                    new Intent(context, CsMediaBridgeService.class).setAction(ACTION_STOP));
        } catch (Throwable t) {
            Log.w(TAG, "Could not stop media bridge: " + t.getMessage());
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            closeSession();
            stopSelf();
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            closeSession();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action)) {
            if (!isSupported()) {
                closeSession();
                stopSelf();
                return START_NOT_STICKY;
            }
            String path = intent.getStringExtra(EXTRA_SESSION_DIR);
            if (path == null || path.trim().isEmpty()) {
                closeSession();
                stopSelf();
                return START_NOT_STICKY;
            }
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
            boolean optedIn = prefs.getBoolean(PREF_ENABLED, false);
            boolean hasAccess = hasNotificationAccess(this);
            if (!optedIn || !hasAccess) {
                Log.i(TAG, "Media bridge skipped (optedIn=" + optedIn + ", access=" + hasAccess + ")");
                closeSession();
                stopSelf();
                return START_NOT_STICKY;
            }
            if (path.equals(mCurrentDir) && mSession != null) {
                return START_NOT_STICKY;
            }
            closeSession();
            startApi26Session(path);
        }
        return START_NOT_STICKY;
    }

    private void startApi26Session(String path) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            NotificationListenerService.requestRebind(
                    new ComponentName(this, dev.cs.launcher.CSMediaListener.class));
        } catch (Throwable ignored) {}
        File dir = new File(path);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        try {
            mSession = new dev.cs.launcher.CSMediaListener.Session(dir);
            mCurrentDir = path;
            Log.i(TAG, "CSMediaListener.Session started for " + path);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to start CSMediaListener.Session: " + t.getMessage());
            closeSession();
            stopSelf();
        }
    }

    private void closeSession() {
        if (mSession != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                ((dev.cs.launcher.CSMediaListener.Session) mSession).close();
            } catch (Throwable ignored) {}
        }
        mSession = null;
        mCurrentDir = null;
    }

    @Override
    public void onDestroy() {
        closeSession();
        super.onDestroy();
    }
}
