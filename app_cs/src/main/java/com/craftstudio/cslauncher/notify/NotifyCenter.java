package com.craftstudio.cslauncher.notify;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.craftstudio.cslauncher.LauncherActivity;
import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.friends.FriendsNotifier;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The in-app Notification Center: one history of everything the launcher wanted the player to
 * know — admin announcements, friend events, update notices, finished downloads and crash
 * auto-fix results — with unread counts and per-category system-notification toggles.
 *
 * <p>{@link #record} only writes history (it is always safe to call from any thread).
 * {@link #recordAndNotify} additionally rings the system shade when the category is enabled.
 * The shade toggles never silence the history: the center keeps every entry either way.
 */
public final class NotifyCenter {

    public static final String CAT_ANNOUNCEMENTS = "announcements";
    public static final String CAT_FRIENDS = "friends";
    public static final String CAT_UPDATES = "updates";
    public static final String CAT_DOWNLOADS = "downloads";
    public static final String CAT_CRASH = "crash";

    /** All categories in display order (used by the settings dialog). */
    public static final String[] CATEGORIES = {
            CAT_ANNOUNCEMENTS, CAT_FRIENDS, CAT_UPDATES, CAT_DOWNLOADS, CAT_CRASH
    };

    private static final String FILE = "cs_notify";
    private static final String KEY_ENTRIES = "center_entries";
    private static final String MAX_ENTRIES = "center_max";
    private static final int ENTRY_CAP = 100;
    /** "updates" | "center" | "crash" — what a system-notification tap should open. */
    public static final String EXTRA_OPEN = "cs_notify_open";

    private NotifyCenter() {}

    // ---------------------------------------------------------------- model

    public static final class Entry {
        public final String id;
        public final String cat;
        public final String title;
        public final String body;
        /** Extra target URL (announcements); empty otherwise. */
        public final String url;
        /** "chat" | "updates" | "center" | "crash" | "" — what a tap on this entry does. */
        public final String action;
        /** Action argument (friend id for "chat"). */
        public final String arg;
        public final long time;
        public boolean read;

        Entry(String id, String cat, String title, String body, String url,
              String action, String arg, long time, boolean read) {
            this.id = id;
            this.cat = cat;
            this.title = title;
            this.body = body;
            this.url = url;
            this.action = action;
            this.arg = arg;
            this.time = time;
            this.read = read;
        }
    }

    // ---------------------------------------------------------------- storage

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Newest first. Thread-safe. */
    @NonNull
    public static synchronized List<Entry> entries(@NonNull Context c) {
        List<Entry> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(c).getString(KEY_ENTRIES, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Entry(
                        o.optString("id", ""), o.optString("cat", CAT_ANNOUNCEMENTS),
                        o.optString("title", ""), o.optString("body", ""),
                        o.optString("url", ""), o.optString("action", ""),
                        o.optString("arg", ""), o.optLong("time", 0L),
                        o.optBoolean("read", false)));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static synchronized int unread(@NonNull Context c) {
        int n = 0;
        for (Entry e : entries(c)) if (!e.read) n++;
        return n;
    }

    public static synchronized void markRead(@NonNull Context c, @NonNull String id) {
        List<Entry> list = entries(c);
        boolean changed = false;
        for (Entry e : list) if (!e.read && e.id.equals(id)) { e.read = true; changed = true; }
        if (changed) save(c, list);
    }

    public static synchronized void markAllRead(@NonNull Context c) {
        List<Entry> list = entries(c);
        boolean changed = false;
        for (Entry e : list) if (!e.read) { e.read = true; changed = true; }
        if (changed) save(c, list);
    }

    public static synchronized void clear(@NonNull Context c) {
        prefs(c).edit().remove(KEY_ENTRIES).apply();
    }

    private static void save(Context c, List<Entry> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Entry e : list) {
                if (e.id.isEmpty()) continue;
                JSONObject o = new JSONObject();
                o.put("id", e.id);
                o.put("cat", e.cat);
                o.put("title", e.title);
                o.put("body", e.body);
                o.put("url", e.url);
                o.put("action", e.action);
                o.put("arg", e.arg == null ? "" : e.arg);
                o.put("time", e.time);
                o.put("read", e.read);
                arr.put(o);
            }
        } catch (Throwable ignored) {
        }
        prefs(c).edit().putString(KEY_ENTRIES, arr.toString()).apply();
    }

    // ---------------------------------------------------------------- toggles

    /** Whether the system shade rings for this category (history recording is never gated). */
    public static boolean enabled(@NonNull Context c, @NonNull String cat) {
        return prefs(c).getBoolean("cat_on_" + cat, true);
    }

    public static void setEnabled(@NonNull Context c, @NonNull String cat, boolean on) {
        prefs(c).edit().putBoolean("cat_on_" + cat, on).apply();
    }

    // ---------------------------------------------------------------- recording

    /**
     * Writes the entry into the history (deduplicated by id, capped at {@link #ENTRY_CAP}).
     * Never rings the shade — callers that own their own notification post do this.
     *
     * @return true when the entry was new, false when it was already recorded
     */
    public static synchronized boolean record(@NonNull Context c, @NonNull String cat,
                                              @NonNull String id, @NonNull String title,
                                              @NonNull String body, @Nullable String url,
                                              @Nullable String action, @Nullable String arg) {
        if (id.isEmpty()) return false;
        Context app = c.getApplicationContext();
        List<Entry> list = entries(app);
        for (Entry e : list) if (id.equals(e.id)) return false; // already known
        list.add(0, new Entry(id, cat, title, body, url == null ? "" : url,
                action == null ? "" : action, arg == null ? "" : arg,
                System.currentTimeMillis(), false));
        while (list.size() > ENTRY_CAP) list.remove(list.size() - 1);
        save(app, list);
        return true;
    }

    /** History entry plus (once, when new) a system notification if the category toggle allows it. */
    public static void recordAndNotify(@NonNull Context c, @NonNull String cat,
                                       @NonNull String id, @NonNull String title,
                                       @NonNull String body, @Nullable String url,
                                       @Nullable String action, @Nullable String arg) {
        Context app = c.getApplicationContext();
        if (!record(app, cat, id, title, body, url, action, arg)) return;
        if (!enabled(app, cat)) return;
        postSystem(app, cat, id, title, body, url, action, arg);
    }

    // ---------------------------------------------------------------- system shade

    private static void postSystem(Context app, String cat, String id, String title, String body,
                                   String url, String action, String arg) {
        try {
            if (!NotificationManagerCompat.from(app).areNotificationsEnabled()) return;
            NotificationSync.ensureChannels(app);

            String openTarget = "center";
            if (CAT_UPDATES.equals(cat)) openTarget = "updates";
            else if (CAT_CRASH.equals(cat)) openTarget = "crash";
            else if (CAT_FRIENDS.equals(cat)) openTarget = "chat";

            Intent open = new Intent(app, LauncherActivity.class)
                    .setAction("com.craftstudio.cslauncher.CENTER_" + id)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(EXTRA_OPEN, openTarget)
                    .putExtra(NotificationSync.EXTRA_URL, url == null ? "" : url)
                    .putExtra(NotificationSync.EXTRA_KIND, cat)
                    .putExtra(NotificationSync.EXTRA_ID, id);
            if (arg != null && !arg.isEmpty()) open.putExtra(FriendsNotifier.EXTRA_CHAT, arg);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            int reqCode = NotifyConfig.NOTIFICATION_BASE_ID + (id.hashCode() & 0xFFFF);
            PendingIntent pi = PendingIntent.getActivity(app, reqCode, open, flags);

            // "View all" on every local notification jumps straight to the center
            Intent all = new Intent(app, LauncherActivity.class)
                    .setAction("com.craftstudio.cslauncher.CENTER_ALL")
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(EXTRA_OPEN, "center");
            PendingIntent allPi = PendingIntent.getActivity(app, reqCode + 1, all, flags);

            String channel = CAT_FRIENDS.equals(cat) ? FriendsNotifier.CHANNEL_ID
                    : CAT_ANNOUNCEMENTS.equals(cat) ? NotifyConfig.CHANNEL_ID
                    : NotifyConfig.CHANNEL_ACTIVITY_ID;
            int icon = R.drawable.ic_st_bell;
            if (CAT_FRIENDS.equals(cat)) icon = R.drawable.ic_friends_bell;
            else if (CAT_UPDATES.equals(cat)) icon = R.drawable.ic_cs_update;
            else if (CAT_DOWNLOADS.equals(cat)) icon = R.drawable.ic_download;
            else if (CAT_CRASH.equals(cat)) icon = R.drawable.ic_incompatible_warning;

            NotificationCompat.Builder b = new NotificationCompat.Builder(app, channel)
                    .setSmallIcon(icon)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setDefaults(Notification.DEFAULT_ALL)
                    .setCategory(CAT_FRIENDS.equals(cat) ? NotificationCompat.CATEGORY_SOCIAL
                            : CAT_UPDATES.equals(cat) ? NotificationCompat.CATEGORY_RECOMMENDATION
                            : NotificationCompat.CATEGORY_STATUS);
            b.addAction(0, app.getString(R.string.notify_center_action_all), allPi);
            NotificationManagerCompat.from(app).notify(reqCode, b.build());
        } catch (Throwable ignored) {
            // shade unavailable (permission revoked, channel disabled) — history still has it
        }
    }
}
