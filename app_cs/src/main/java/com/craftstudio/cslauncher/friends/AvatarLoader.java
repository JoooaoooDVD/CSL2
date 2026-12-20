package com.craftstudio.cslauncher.friends;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.authenticator.accounts.Account;
import com.craftstudio.cslauncher.authenticator.accounts.Accounts;
import com.craftstudio.cslauncher.utils.motion.Motion;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Loads crisp rounded Minecraft player heads for Global Chat, Friends, Requests and Invites.
 *
 * <p>Resolution order:
 * <ol>
 *   <li>Local signed-in account skin face when {@code isMine} is true.</li>
 *   <li>CS Launcher shared skin heads ({@link RemoteSkins#head}).</li>
 *   <li>In-memory LRU cache of previously fetched heads.</li>
 *   <li>Async fallback from {@code mc-heads.net} (then {@code minotar.net}) using a sanitized
 *       Minecraft username so players without an uploaded CS skin still show a real head.</li>
 *   <li>Default Steve icon while loading or offline.</li>
 * </ol>
 */
public final class AvatarLoader {
    private static final int MAX_CACHE_ENTRIES = 120;
    private static final long MISS_TTL_MS = 5 * 60 * 1000L;

    private static final LruCache<String, Bitmap> CACHE = new LruCache<>(MAX_CACHE_ENTRIES);
    private static final Map<String, Long> MISSES = new ConcurrentHashMap<>();
    private static final Map<String, java.util.List<java.lang.ref.WeakReference<ImageView>>> WAITERS = new ConcurrentHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "cs-avatar");
        t.setDaemon(true);
        return t;
    });

    private AvatarLoader() {}

    /** Clips an {@link ImageView} to a crisp rounded square matching modern Minecraft avatars. */
    public static void applyRounding(@NonNull ImageView iv, final float radiusPx) {
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        });
        iv.setClipToOutline(true);
    }

    /** Loads the best available player head into {@code iv} with optional fade-in. */
    public static void into(
            @NonNull ImageView iv,
            @Nullable String displayName,
            @Nullable String username,
            boolean isMine
    ) {
        final String key = bestKey(displayName, username);
        iv.setTag(R.id.fp_root, key);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);

        if (isMine) {
            Account me = Accounts.getCurrent();
            Bitmap face = me == null ? null : me.getSkinFace();
            if (face != null) {
                iv.setImageBitmap(face);
                return;
            }
        }

        // 1) CS Launcher published skin head (Supabase cs_get_skins)
        Bitmap remote = null;
        if (username != null && !username.isEmpty()) remote = RemoteSkins.head(username);
        if (remote == null && displayName != null && !displayName.isEmpty()) remote = RemoteSkins.head(displayName);
        if (remote != null) {
            iv.setImageBitmap(remote);
            return;
        }

        // 2) Memory LRU cache
        if (!key.isEmpty()) {
            Bitmap cached = CACHE.get(key);
            if (cached != null && !cached.isRecycled()) {
                iv.setImageBitmap(cached);
                return;
            }
        }

        // Placeholder immediately so lists never flicker blank
        iv.setImageResource(R.drawable.ic_default_head);

        final String query = sanitizeName(username != null && !username.isEmpty() ? username : displayName);
        if (query.isEmpty() || key.isEmpty()) return;

        Long missAt = MISSES.get(key);
        if (missAt != null && System.currentTimeMillis() - missAt < MISS_TTL_MS) return;

        java.util.List<java.lang.ref.WeakReference<ImageView>> list = WAITERS.get(key);
        if (list != null) {
            synchronized (list) {
                list.add(new java.lang.ref.WeakReference<>(iv));
            }
            return;
        }
        java.util.List<java.lang.ref.WeakReference<ImageView>> fresh = new java.util.ArrayList<>();
        fresh.add(new java.lang.ref.WeakReference<>(iv));
        java.util.List<java.lang.ref.WeakReference<ImageView>> existing = WAITERS.putIfAbsent(key, fresh);
        if (existing != null) {
            synchronized (existing) {
                existing.add(new java.lang.ref.WeakReference<>(iv));
            }
            return;
        }
        IO.execute(() -> {
            Bitmap bmp = null;
            try {
                String encoded = URLEncoder.encode(query, "UTF-8");
                bmp = download("https://mc-heads.net/avatar/" + encoded + "/64");
                if (bmp == null) {
                    bmp = download("https://minotar.net/helm/" + encoded + "/64.png");
                }
            } catch (Throwable ignored) {}
            final Bitmap finalBmp = bmp;
            final java.util.List<java.lang.ref.WeakReference<ImageView>> targets = WAITERS.remove(key);
            if (finalBmp != null) {
                CACHE.put(key, finalBmp);
                MISSES.remove(key);
                if (targets != null) {
                    MAIN.post(() -> {
                        synchronized (targets) {
                            for (java.lang.ref.WeakReference<ImageView> ref : targets) {
                                ImageView target = ref.get();
                                if (target == null) continue;
                                Object tag = target.getTag(R.id.fp_root);
                                if (key.equals(tag)) {
                                    target.setImageBitmap(finalBmp);
                                    if (Motion.content(target)) {
                                        target.setAlpha(0.3f);
                                        target.animate().alpha(1f).setDuration(180).setInterpolator(Motion.STANDARD).start();
                                    }
                                }
                            }
                        }
                    });
                }
            } else {
                MISSES.put(key, System.currentTimeMillis());
            }
        });
    }

    @Nullable
    private static Bitmap download(@NonNull String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(3500);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "CSLauncherPlus/1.7");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                int total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > 256 * 1024) return null;
                    bos.write(buf, 0, n);
                }
                byte[] bytes = bos.toByteArray();
                if (bytes.length == 0) return null;
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            }
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    @NonNull
    private static String bestKey(@Nullable String displayName, @Nullable String username) {
        String s = (username != null && !username.trim().isEmpty()) ? username : displayName;
        if (s == null) return "";
        return sanitizeName(s).toLowerCase(Locale.ROOT);
    }

    @NonNull
    public static String sanitizeName(@Nullable String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        if (t.startsWith("@")) t = t.substring(1);
        StringBuilder sb = new StringBuilder(16);
        for (int i = 0; i < t.length() && sb.length() < 16; i++) {
            char c = t.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_') {
                sb.append(c);
            } else if (c == ' ' || c == '-' || c == '.') {
                if (sb.length() > 0) break;
            }
        }
        return sb.toString();
    }
}
