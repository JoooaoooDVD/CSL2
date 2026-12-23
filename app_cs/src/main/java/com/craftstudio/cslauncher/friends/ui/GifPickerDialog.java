package com.craftstudio.cslauncher.friends.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Typeface;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.friends.AvatarLoader;
import com.craftstudio.cslauncher.utils.CSAnimationEngine;
import com.craftstudio.cslauncher.utils.LauncherBackground;
import com.craftstudio.cslauncher.utils.motion.Motion;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tenor GIF Browser &amp; animated GIF loader for CS Launcher Plus Global Chat.
 *
 * <p>Mirrors {@code cs-launcher-x}'s zero-API-key Tenor browser ({@code https://tenor.com/} &amp;
 * {@code /search/<slug>-gifs}) plus category chips, Paste HTTPS URL mode, and curated fallbacks.
 * Renders true animated GIFs via {@link ImageDecoder} + {@link AnimatedImageDrawable} on API 28+,
 * falling back cleanly to {@link BitmapFactory} on API 21–27.</p>
 */
public final class GifPickerDialog {

    public static final class GifItem {
        @NonNull public final String id;
        @NonNull public final String title;
        @NonNull public final String previewUrl;
        @NonNull public final String gifUrl;

        public GifItem(@NonNull String id, @NonNull String title,
                       @NonNull String previewUrl, @NonNull String gifUrl) {
            this.id = id;
            this.title = title;
            this.previewUrl = previewUrl;
            this.gifUrl = gifUrl;
        }
    }

    public interface OnGifSelected {
        void onSelected(@NonNull GifItem gif);
    }

    private interface QueryRunner {
        void run(@NonNull String query);
    }

    // CS Launcher Plus neutral obsidian / charcoal palette
    private static final int COL_BG          = 0xFF111115;
    private static final int COL_CARD        = 0xFF1A1A20;
    private static final int COL_STROKE      = 0xFF2E2E35;
    private static final int COL_TEXT        = 0xFFF3F5F9;
    private static final int COL_TEXT_DIM    = 0xFF9CA3AF;
    private static final int COL_TEXT_FAINT  = 0xFF676D78;
    private static final int COL_PLATINUM    = 0xFFE6E8EE;
    private static final int COL_PLAT_TEXT   = 0xFF0E0E11;

    private static final String[] CATEGORIES = new String[]{
            "Trending", "Minecraft", "GG", "Funny", "Dance", "Hype", "Love", "Memes", "Cats", "Sad"
    };

    private static final Pattern TENOR_GIF_REGEX =
            Pattern.compile("https://media1?\\.tenor\\.com/[^\"'\\\\\\s<>]+\\.gif");

    private static final List<GifItem> CURATED_FALLBACK = Arrays.asList(
            new GifItem("fb_mc_creeper", "Minecraft Creeper",
                    "https://media.tenor.com/Z9v6G5nJ6gQAAAAM/minecraft-creeper.gif",
                    "https://media.tenor.com/Z9v6G5nJ6gQAAAAC/minecraft-creeper.gif"),
            new GifItem("fb_gg", "GG Well Played",
                    "https://media.tenor.com/9fQ5v8x3pWcAAAAM/gg-good-game.gif",
                    "https://media.tenor.com/9fQ5v8x3pWcAAAAC/gg-good-game.gif"),
            new GifItem("fb_mc_dance", "Minecraft Dance",
                    "https://media.tenor.com/4xM3iM4m3lAAAAAM/minecraft-dance.gif",
                    "https://media.tenor.com/4xM3iM4m3lAAAAAC/minecraft-dance.gif"),
            new GifItem("fb_cat_vibing", "Cat Vibing",
                    "https://media.tenor.com/0EDc0v2m_SAAAAAM/cat-vibing.gif",
                    "https://media.tenor.com/0EDc0v2m_SAAAAAC/cat-vibing.gif")
    );

    // Bounded 8 MB in-memory raw-bytes cache for GIFs & thumbnails
    private static final LruCache<String, byte[]> BYTES_CACHE = new LruCache<String, byte[]>(8 * 1024 * 1024) {
        @Override protected int sizeOf(String key, byte[] value) {
            return value == null ? 0 : value.length;
        }
    };
    private static final Map<String, List<GifItem>> SEARCH_CACHE =
            Collections.synchronizedMap(new LinkedHashMap<String, List<GifItem>>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, List<GifItem>> eldest) {
                    return size() > 24;
                }
            });

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService MEDIA_IO = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "cs-gif-media");
        t.setDaemon(true);
        return t;
    });

    private GifPickerDialog() {}

    /**
     * Loads a remote HTTPS GIF/image into {@code target}, animating automatically on Android 9+.
     */
    public static void loadAnimatedInto(@NonNull ImageView target, @NonNull String url, int maxPx) {
        final String clean = url.trim();
        if (!clean.startsWith("https://") && !clean.startsWith("http://")) return;
        target.setTag(R.id.fp_root, clean);

        final byte[] cached = BYTES_CACHE.get(clean);
        if (cached != null) {
            Drawable d = decodeDrawable(cached, maxPx);
            if (d != null) {
                applyDrawable(target, d);
                return;
            }
        }

        MEDIA_IO.execute(() -> {
            byte[] bytes = fetchBytes(clean, 6 * 1024 * 1024);
            if (bytes == null || bytes.length == 0) return;
            BYTES_CACHE.put(clean, bytes);
            final Drawable d = decodeDrawable(bytes, maxPx);
            if (d == null) return;
            MAIN.post(() -> {
                Object tag = target.getTag(R.id.fp_root);
                if (!clean.equals(tag)) return;
                applyDrawable(target, d);
            });
        });
    }

    private static void applyDrawable(@NonNull ImageView target, @NonNull Drawable d) {
        target.setImageDrawable(d);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && d instanceof AnimatedImageDrawable) {
            ((AnimatedImageDrawable) d).setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
            ((AnimatedImageDrawable) d).start();
        }
    }

    @Nullable
    private static Drawable decodeDrawable(@NonNull byte[] bytes, int maxPx) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ByteBuffer buf = ByteBuffer.wrap(bytes);
                return ImageDecoder.decodeDrawable(ImageDecoder.createSource(buf), (decoder, info, src) -> {
                    int w = info.getSize().getWidth();
                    int h = info.getSize().getHeight();
                    int largest = Math.max(w, h);
                    if (maxPx > 0 && largest > maxPx) {
                        int sample = Math.max(1, Math.round((float) largest / maxPx));
                        decoder.setTargetSampleSize(sample);
                    }
                });
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            int sample = 1;
            int largest = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxPx > 0 && largest / (sample * 2) >= maxPx) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            return bm == null ? null : new android.graphics.drawable.BitmapDrawable(null, bm);
        } catch (Throwable t) {
            return null;
        }
    }

    @Nullable
    private static byte[] fetchBytes(@NonNull String urlStr, int maxBytes) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(urlStr).openConnection();
            c.setConnectTimeout(9000);
            c.setReadTimeout(12000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 CSLauncherPlus/1.7");
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) return null;
            try (InputStream in = c.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                int total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > maxBytes) return null;
                    out.write(buf, 0, n);
                }
                return out.toByteArray();
            }
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    @NonNull
    public static List<GifItem> browseTenor(@NonNull String query, int limit) {
        String q = query.trim();
        String key = q.toLowerCase(Locale.ROOT) + "#" + limit;
        List<GifItem> cached = SEARCH_CACHE.get(key);
        if (cached != null && !cached.isEmpty()) return cached;

        String slug = q.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        String pageUrl;
        try {
            pageUrl = slug.isEmpty()
                    ? "https://tenor.com/"
                    : "https://tenor.com/search/" + URLEncoder.encode(slug, "UTF-8") + "-gifs";
        } catch (Exception e) {
            pageUrl = "https://tenor.com/";
        }

        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(pageUrl).openConnection();
            c.setConnectTimeout(9000);
            c.setReadTimeout(12000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 CSLauncherPlus/1.7");
            int code = c.getResponseCode();
            if (code >= 200 && code < 300) {
                try (InputStream in = c.getInputStream();
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[8192];
                    int n;
                    int total = 0;
                    while ((n = in.read(buf)) > 0 && total < 2 * 1024 * 1024) {
                        out.write(buf, 0, n);
                        total += n;
                    }
                    String html = new String(out.toByteArray(), StandardCharsets.UTF_8);
                    List<GifItem> parsed = parseTenorHtml(html, limit);
                    if (!parsed.isEmpty()) {
                        SEARCH_CACHE.put(key, parsed);
                        return parsed;
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return q.isEmpty() ? CURATED_FALLBACK : Collections.emptyList();
    }

    @NonNull
    private static List<GifItem> parseTenorHtml(@NonNull String html, int limit) {
        LinkedHashMap<String, GifItem> byClip = new LinkedHashMap<>();
        Matcher m = TENOR_GIF_REGEX.matcher(html);
        while (m.find()) {
            String cleanUrl = m.group().trim();
            int slash = cleanUrl.lastIndexOf('/');
            if (slash <= 0) continue;
            int prevSlash = cleanUrl.lastIndexOf('/', slash - 1);
            if (prevSlash <= 0) continue;
            String token = cleanUrl.substring(prevSlash + 1, slash);
            String fileName = cleanUrl.substring(slash + 1);
            if (fileName.endsWith(".gif")) fileName = fileName.substring(0, fileName.length() - 4);
            String clipId = token.length() > 5 ? token.substring(0, token.length() - 5) : cleanUrl;
            boolean isMedium = token.endsWith("AAAAM");

            String title = fileName.replace('-', ' ').replace('_', ' ').trim();
            if (title.isEmpty()) title = "Tenor GIF";
            else title = Character.toUpperCase(title.charAt(0)) + (title.length() > 1 ? title.substring(1) : "");
            if (title.length() > 40) title = title.substring(0, 40);

            GifItem cur = byClip.get(clipId);
            if (cur == null) {
                byClip.put(clipId, new GifItem(clipId, title, cleanUrl, cleanUrl));
            } else {
                String nextPrev = isMedium ? cleanUrl : cur.previewUrl;
                String nextFull = (!isMedium && cur.gifUrl.contains("AAAAM")) ? cleanUrl : cur.gifUrl;
                byClip.put(clipId, new GifItem(clipId, cur.title, nextPrev, nextFull));
            }
            if (byClip.size() >= limit) break;
        }
        return new ArrayList<>(byClip.values());
    }

    public static void show(@NonNull Activity activity, @NonNull OnGifSelected onSelected) {
        final float dp = activity.getResources().getDisplayMetrics().density;
        final boolean glass = LauncherBackground.isGlassActive(activity);
        final ExecutorService searchIo = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "cs-gif-search");
            t.setDaemon(true);
            return t;
        });
        final boolean[] alive = {true};
        final String[] activeCat = {"Trending"};
        final List<GifItem> items = new ArrayList<>();

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(glass
                ? LauncherBackground.makeGlassDrawable(activity, 18, true)
                : box(COL_BG, COL_STROKE, 18, dp));
        int pad = Math.round(14 * dp);
        root.setPadding(pad, pad, pad, pad);

        // Header
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(activity);
        title.setText("GIFs");
        title.setTextColor(COL_TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        title.setTypeface(null, Typeface.BOLD);
        header.addView(title);

        TextView powered = new TextView(activity);
        powered.setText("TENOR");
        powered.setTextColor(COL_TEXT_DIM);
        powered.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
        powered.setTypeface(null, Typeface.BOLD);
        powered.setLetterSpacing(0.08f);
        powered.setBackground(box(0xFF23232A, COL_STROKE, 6, dp));
        powered.setPadding(Math.round(6 * dp), Math.round(2 * dp), Math.round(6 * dp), Math.round(2 * dp));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.leftMargin = Math.round(8 * dp);
        header.addView(powered, plp);

        View spacer = new View(activity);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView pasteToggle = new TextView(activity);
        pasteToggle.setText("Paste URL");
        pasteToggle.setTextColor(COL_TEXT);
        pasteToggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        pasteToggle.setTypeface(null, Typeface.BOLD);
        pasteToggle.setGravity(Gravity.CENTER);
        pasteToggle.setBackground(box(COL_CARD, COL_STROKE, 10, dp));
        pasteToggle.setPadding(Math.round(11 * dp), 0, Math.round(11 * dp), 0);
        CSAnimationEngine.attachPressFeedback(pasteToggle);
        LinearLayout.LayoutParams ptlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(32 * dp));
        ptlp.rightMargin = Math.round(8 * dp);
        header.addView(pasteToggle, ptlp);

        TextView closeBtn = new TextView(activity);
        closeBtn.setText("✕");
        closeBtn.setTextColor(COL_TEXT_DIM);
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setBackground(box(COL_CARD, COL_STROKE, 99, dp));
        CSAnimationEngine.attachPressFeedback(closeBtn);
        header.addView(closeBtn, new LinearLayout.LayoutParams(Math.round(32 * dp), Math.round(32 * dp)));
        root.addView(header);

        // Search row
        LinearLayout searchRow = new LinearLayout(activity);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srlp.topMargin = Math.round(10 * dp);
        searchRow.setLayoutParams(srlp);

        EditText searchInput = new EditText(activity);
        searchInput.setHint("Search Tenor GIFs…");
        searchInput.setSingleLine(true);
        searchInput.setTextColor(COL_TEXT);
        searchInput.setHintTextColor(COL_TEXT_FAINT);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setBackground(box(COL_CARD, COL_STROKE, 12, dp));
        searchInput.setPadding(Math.round(13 * dp), 0, Math.round(13 * dp), 0);
        searchRow.addView(searchInput, new LinearLayout.LayoutParams(0, Math.round(40 * dp), 1f));

        TextView searchBtn = new TextView(activity);
        searchBtn.setText("Search");
        searchBtn.setTextColor(COL_PLAT_TEXT);
        searchBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        searchBtn.setTypeface(null, Typeface.BOLD);
        searchBtn.setGravity(Gravity.CENTER);
        searchBtn.setBackground(box(COL_PLATINUM, 0xFFFFFFFF, 12, dp));
        searchBtn.setPadding(Math.round(14 * dp), 0, Math.round(14 * dp), 0);
        CSAnimationEngine.attachPressFeedback(searchBtn);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(40 * dp));
        sblp.leftMargin = Math.round(8 * dp);
        searchRow.addView(searchBtn, sblp);
        root.addView(searchRow);

        // Paste URL strip (hidden by default)
        LinearLayout urlBar = new LinearLayout(activity);
        urlBar.setOrientation(LinearLayout.HORIZONTAL);
        urlBar.setGravity(Gravity.CENTER_VERTICAL);
        urlBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams urlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        urlLp.topMargin = Math.round(8 * dp);
        EditText urlInput = new EditText(activity);
        urlInput.setHint("https://media.tenor.com/.../clip.gif");
        urlInput.setSingleLine(true);
        urlInput.setTextColor(COL_TEXT);
        urlInput.setHintTextColor(COL_TEXT_FAINT);
        urlInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        urlInput.setBackground(box(COL_CARD, COL_STROKE, 12, dp));
        urlInput.setPadding(Math.round(12 * dp), 0, Math.round(12 * dp), 0);
        urlBar.addView(urlInput, new LinearLayout.LayoutParams(0, Math.round(38 * dp), 1f));
        TextView sendUrlBtn = new TextView(activity);
        sendUrlBtn.setText("Send");
        sendUrlBtn.setTextColor(COL_PLAT_TEXT);
        sendUrlBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        sendUrlBtn.setTypeface(null, Typeface.BOLD);
        sendUrlBtn.setGravity(Gravity.CENTER);
        sendUrlBtn.setBackground(box(COL_PLATINUM, 0xFFFFFFFF, 12, dp));
        sendUrlBtn.setPadding(Math.round(14 * dp), 0, Math.round(14 * dp), 0);
        CSAnimationEngine.attachPressFeedback(sendUrlBtn);
        LinearLayout.LayoutParams sulp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(38 * dp));
        sulp.leftMargin = Math.round(8 * dp);
        urlBar.addView(sendUrlBtn, sulp);
        root.addView(urlBar, urlLp);

        // Category pills
        HorizontalScrollView catScroll = new HorizontalScrollView(activity);
        catScroll.setHorizontalScrollBarEnabled(false);
        catScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout.LayoutParams cslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cslp.topMargin = Math.round(9 * dp);
        cslp.bottomMargin = Math.round(9 * dp);
        LinearLayout catBar = new LinearLayout(activity);
        catBar.setOrientation(LinearLayout.HORIZONTAL);
        catScroll.addView(catBar);
        root.addView(catScroll, cslp);

        // Grid container with loading & empty states
        FrameLayout bodyFrame = new FrameLayout(activity);
        bodyFrame.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final int cellH = Math.round(94 * dp);
        GridView grid = new GridView(activity);
        int widthPx = Math.min(Math.round(activity.getResources().getDisplayMetrics().widthPixels * 0.90f),
                Math.round(700 * dp));
        int cols = widthPx >= Math.round(520 * dp) ? 4 : 3;
        grid.setNumColumns(cols);
        grid.setHorizontalSpacing(Math.round(7 * dp));
        grid.setVerticalSpacing(Math.round(7 * dp));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        bodyFrame.addView(grid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ProgressBar spinner = new ProgressBar(activity);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(COL_PLATINUM));
        bodyFrame.addView(spinner, new FrameLayout.LayoutParams(
                Math.round(32 * dp), Math.round(32 * dp), Gravity.CENTER));

        TextView emptyTv = new TextView(activity);
        emptyTv.setText("No GIFs found. Try another search or paste a URL.");
        emptyTv.setTextColor(COL_TEXT_DIM);
        emptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        emptyTv.setGravity(Gravity.CENTER);
        emptyTv.setVisibility(View.GONE);
        bodyFrame.addView(emptyTv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        root.addView(bodyFrame);

        final BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public GifItem getItem(int pos) { return items.get(pos); }
            @Override public long getItemId(int pos) { return pos; }
            @Override public View getView(int pos, View convert, ViewGroup parent) {
                FrameLayout cell;
                ImageView iv;
                TextView cap;
                if (convert instanceof FrameLayout) {
                    cell = (FrameLayout) convert;
                    iv = (ImageView) cell.getChildAt(0);
                    cap = (TextView) cell.getChildAt(1);
                } else {
                    cell = new FrameLayout(activity);
                    cell.setLayoutParams(new GridView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cellH));
                    cell.setBackground(box(COL_CARD, COL_STROKE, 10, dp));
                    iv = new ImageView(activity);
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    AvatarLoader.applyRounding(iv, 10 * dp);
                    cell.addView(iv, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                    cap = new TextView(activity);
                    cap.setTextColor(0xFFE5E7EB);
                    cap.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
                    cap.setMaxLines(1);
                    cap.setEllipsize(TextUtils.TruncateAt.END);
                    cap.setBackgroundColor(0x88000000);
                    cap.setPadding(Math.round(5 * dp), Math.round(2 * dp), Math.round(5 * dp), Math.round(2 * dp));
                    cell.addView(cap, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
                }
                GifItem g = items.get(pos);
                iv.setImageDrawable(null);
                cap.setText(g.title);
                loadAnimatedInto(iv, g.previewUrl, Math.round(260 * dp));
                return cell;
            }
        };
        grid.setAdapter(adapter);

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(root)
                .create();

        final Runnable[] renderCats = new Runnable[1];
        final QueryRunner runQuery = q -> {
            spinner.setVisibility(View.VISIBLE);
            emptyTv.setVisibility(View.GONE);
            searchIo.execute(() -> {
                List<GifItem> result = browseTenor(q, 32);
                MAIN.post(() -> {
                    if (!alive[0]) return;
                    spinner.setVisibility(View.GONE);
                    items.clear();
                    items.addAll(result);
                    adapter.notifyDataSetChanged();
                    emptyTv.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                });
            });
        };

        renderCats[0] = () -> {
            catBar.removeAllViews();
            for (final String cat : CATEGORIES) {
                boolean active = cat.equalsIgnoreCase(activeCat[0]);
                TextView chip = new TextView(activity);
                chip.setText(cat);
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                chip.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
                chip.setTextColor(active ? COL_PLAT_TEXT : COL_TEXT_DIM);
                chip.setGravity(Gravity.CENTER);
                chip.setBackground(active ? box(COL_PLATINUM, 0xFFFFFFFF, 99, dp) : box(COL_CARD, COL_STROKE, 99, dp));
                chip.setPadding(Math.round(13 * dp), Math.round(6 * dp), Math.round(13 * dp), Math.round(6 * dp));
                CSAnimationEngine.attachPressFeedback(chip);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(30 * dp));
                clp.rightMargin = Math.round(6 * dp);
                chip.setOnClickListener(v -> {
                    Motion.bounce(v);
                    activeCat[0] = cat;
                    searchInput.setText("Trending".equals(cat) ? "" : cat);
                    renderCats[0].run();
                    runQuery.run("Trending".equals(cat) ? "" : cat);
                });
                catBar.addView(chip, clp);
            }
        };
        renderCats[0].run();

        pasteToggle.setOnClickListener(v -> {
            boolean show = urlBar.getVisibility() != View.VISIBLE;
            urlBar.setVisibility(show ? View.VISIBLE : View.GONE);
            pasteToggle.setText(show ? "Hide URL" : "Paste URL");
        });

        sendUrlBtn.setOnClickListener(v -> {
            String u = urlInput.getText().toString().trim();
            if (!u.startsWith("https://")) {
                Motion.shake(urlInput);
                Toast.makeText(activity, "Enter a valid https:// GIF URL", Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            onSelected.onSelected(new GifItem("custom_" + u.hashCode(), "GIF", u, u));
        });

        Runnable doSearch = () -> {
            String q = searchInput.getText().toString().trim();
            activeCat[0] = q.isEmpty() ? "Trending" : q;
            renderCats[0].run();
            runQuery.run(q);
        };
        searchBtn.setOnClickListener(v -> { Motion.bounce(v); doSearch.run(); });
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                doSearch.run();
                return true;
            }
            return false;
        });

        grid.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= items.size()) return;
            GifItem chosen = items.get(position);
            dialog.dismiss();
            onSelected.onSelected(chosen);
        });

        closeBtn.setOnClickListener(v -> dialog.dismiss());
        dialog.setOnDismissListener(d -> {
            alive[0] = false;
            searchIo.shutdownNow();
        });
        dialog.show();
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setWindowAnimations(R.style.Animation_CS_Dialog);
            int heightPx = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.88f);
            w.setLayout(widthPx, heightPx);
        }
        CSAnimationEngine.animateDialogContentView(root);
        runQuery.run("");
    }

    private static GradientDrawable box(int fill, int stroke, float radiusDp, float dp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusDp * dp);
        gd.setStroke(Math.max(1, Math.round(dp)), stroke);
        return gd;
    }
}
