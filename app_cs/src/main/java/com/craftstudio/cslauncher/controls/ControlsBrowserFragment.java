package com.craftstudio.cslauncher.controls;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.craftstudio.cslauncher.BuildConfig;
import com.craftstudio.cslauncher.CSLauncherApplication;
import com.craftstudio.cslauncher.CustomControlsActivity;
import com.craftstudio.cslauncher.R;
import com.craftstudio.cslauncher.Tools;
import com.craftstudio.cslauncher.input.ControlPresetPicker;
import com.craftstudio.cslauncher.prefs.LauncherPreferences;
import com.craftstudio.cslauncher.utils.CSAnimationEngine;
import com.craftstudio.cslauncher.utils.LauncherBackground;
import com.craftstudio.cslauncher.utils.motion.Motion;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * CS Controls Browser for CS Launcher Plus (powered by https://control.craftstudios.site).
 * Animated frosted-glass marketplace for browsing, previewing, downloading, and activating
 * community touch control layouts directly inside CS Launcher Plus.
 */
public class ControlsBrowserFragment extends Fragment {
    public static final String TAG = "ControlsBrowserFragment";
    private static final String BASE = "https://control.craftstudios.site/api/launcher/v1";
    private static final String SITE = "https://control.craftstudios.site";
    private static final String CDN_FILES = "https://control.craftstudios.site/api/v1/cdn/files";
    private static final String[] CATEGORIES = {
            "All", "Featured", "PvP", "Clutch", "Bridging", "Bedwars",
            "Crystal", "Survival", "Speedrun", "Parkour", "Building", "Custom"
    };
    private static final int MAX_PACK_BYTES = 8 * 1024 * 1024;
    private static final LruCache<String, Bitmap> sImgCache = new LruCache<>(60);

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final List<ControlPack> mAllItems = new ArrayList<>();
    private final List<ControlPack> mVisible = new ArrayList<>();

    private RecyclerView mGrid;
    private PackAdapter mAdapter;
    private ProgressBar mLoading;
    private TextView mStatus;
    private EditText mSearch;
    private LinearLayout mChips;
    private String mActiveCategory = "All";
    private int mRequestId;

    static final class ControlPack {
        String id, slug, title, category, deviceType, shortDesc, desc, iconUrl, previewUrl, extUrl, sourceType;
        String authorUser, authorName;
        long downloads;
        double ratingAvg;
        int ratingCount;
        boolean featured;

        String heroUrl() { return previewUrl != null ? previewUrl : iconUrl; }
        String packUrl() {
            if (("link".equalsIgnoreCase(sourceType) || "both".equalsIgnoreCase(sourceType))
                    && extUrl != null && extUrl.startsWith("https://")) {
                return extUrl;
            }
            return CDN_FILES + "/" + id + ".json";
        }
        String webUrl() {
            return SITE + "/controls/" + (slug != null && !slug.isEmpty() ? slug : id);
        }
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static GradientDrawable rounded(Context ctx, int color, float rDp, int stroke) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(dp(ctx, Math.round(rDp)));
        if (stroke != 0) gd.setStroke(Math.max(1, dp(ctx, 1)), stroke);
        return gd;
    }

    private static String effectiveApiKey() {
        String custom = LauncherPreferences.DEFAULT_PREF != null
                ? LauncherPreferences.DEFAULT_PREF.getString("controlsBrowserApiKey", "")
                : "";
        if (custom != null && !custom.trim().isEmpty()) return custom.trim();
        return BuildConfig.CONTROLS_API_KEY != null ? BuildConfig.CONTROLS_API_KEY.trim() : "";
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        Context ctx = requireContext();
        boolean glass = LauncherBackground.isGlassActive(ctx);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setBackground(glass ? LauncherBackground.makeGlassDrawable(ctx, 0f, false) : rounded(ctx, 0xFF0E1118, 0, 0));
        root.setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 10));

        // Top bar
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = new TextView(ctx);
        back.setText("←");
        back.setTextColor(Color.WHITE);
        back.setTextSize(18f);
        back.setGravity(Gravity.CENTER);
        back.setBackground(rounded(ctx, 0x1FFFFFFF, 12, 0x26FFFFFF));
        CSAnimationEngine.attachPressFeedback(back);
        back.setOnClickListener(v -> Tools.removeCurrentFragment(requireActivity()));
        top.addView(back, new LinearLayout.LayoutParams(dp(ctx, 40), dp(ctx, 38)));

        TextView title = new TextView(ctx);
        title.setText(R.string.ctrl_browser_title);
        title.setTextColor(Color.WHITE);
        title.setTextSize(18f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMarginStart(dp(ctx, 12));
        top.addView(title, tlp);

        mSearch = new EditText(ctx);
        mSearch.setHint("Search controls or creators…");
        mSearch.setHintTextColor(0xFF8896B0);
        mSearch.setTextColor(Color.WHITE);
        mSearch.setSingleLine(true);
        mSearch.setTextSize(13f);
        mSearch.setPadding(dp(ctx, 14), 0, dp(ctx, 14), 0);
        mSearch.setBackground(rounded(ctx, 0x1EFFFFFF, 12, 0x24FFFFFF));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(ctx, 38), 1f);
        slp.setMarginStart(dp(ctx, 14));
        slp.setMarginEnd(dp(ctx, 10));
        top.addView(mSearch, slp);

        TextView refresh = new TextView(ctx);
        refresh.setText("↻");
        refresh.setTextColor(Color.WHITE);
        refresh.setTextSize(18f);
        refresh.setGravity(Gravity.CENTER);
        refresh.setBackground(rounded(ctx, 0x1FFFFFFF, 12, 0x26FFFFFF));
        CSAnimationEngine.attachPressFeedback(refresh);
        refresh.setOnClickListener(v -> fetchCatalog());
        top.addView(refresh, new LinearLayout.LayoutParams(dp(ctx, 40), dp(ctx, 38)));

        root.addView(top);

        // Category chips
        HorizontalScrollView chipScroll = new HorizontalScrollView(ctx);
        chipScroll.setHorizontalScrollBarEnabled(false);
        mChips = new LinearLayout(ctx);
        mChips.setOrientation(LinearLayout.HORIZONTAL);
        mChips.setPadding(0, dp(ctx, 10), 0, dp(ctx, 8));
        chipScroll.addView(mChips);
        root.addView(chipScroll);
        rebuildChips();

        // Status + loading
        mLoading = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        mLoading.setIndeterminate(true);
        mLoading.setVisibility(View.GONE);
        root.addView(mLoading, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 4)));

        mStatus = new TextView(ctx);
        mStatus.setTextColor(0xFF9AA7C0);
        mStatus.setTextSize(12f);
        mStatus.setPadding(dp(ctx, 4), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4));
        mStatus.setVisibility(View.GONE);
        root.addView(mStatus);

        // Responsive card grid
        mGrid = new RecyclerView(ctx);
        int span = ctx.getResources().getConfiguration().screenWidthDp >= 780 ? 3 : 2;
        mGrid.setLayoutManager(new GridLayoutManager(ctx, span));
        mAdapter = new PackAdapter();
        mGrid.setAdapter(mAdapter);
        root.addView(mGrid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Attribution footer
        TextView footer = new TextView(ctx);
        footer.setText("Powered by CS Controls Browser • control.craftstudios.site");
        footer.setTextColor(0xFF7D8AA5);
        footer.setTextSize(10.5f);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(ctx, 6), 0, 0);
        root.addView(footer);

        mSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { applyFilter(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        Motion.riseIn(top, 0L, 12f, 260L);
        fetchCatalog();
        return root;
    }

    private void rebuildChips() {
        if (getContext() == null || mChips == null) return;
        mChips.removeAllViews();
        Context ctx = requireContext();
        for (String cat : CATEGORIES) {
            boolean active = cat.equals(mActiveCategory);
            TextView chip = new TextView(ctx);
            chip.setText(cat);
            chip.setTextSize(12f);
            chip.setTextColor(active ? Color.WHITE : 0xFFB8C2D8);
            chip.setPadding(dp(ctx, 14), dp(ctx, 7), dp(ctx, 14), dp(ctx, 7));
            chip.setBackground(rounded(ctx, active ? 0xFF3E7BFA : 0x1AFFFFFF, 16, active ? 0 : 0x22FFFFFF));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(dp(ctx, 7));
            CSAnimationEngine.attachPressFeedback(chip);
            chip.setOnClickListener(v -> {
                mActiveCategory = cat;
                rebuildChips();
                fetchCatalog();
            });
            mChips.addView(chip, lp);
        }
    }

    private void fetchCatalog() {
        final int reqId = ++mRequestId;
        final String cat = mActiveCategory;
        final String key = effectiveApiKey();
        if (mLoading != null) mLoading.setVisibility(View.VISIBLE);
        if (mStatus != null) {
            mStatus.setVisibility(View.VISIBLE);
            mStatus.setText("Loading control packs…");
        }
        CSLauncherApplication.sExecutorService.execute(() -> {
            List<ControlPack> parsed = new ArrayList<>();
            String error = null;
            try {
                if (key.isEmpty()) throw new IllegalStateException("API key not configured");
                StringBuilder q = new StringBuilder("/controls?limit=40&offset=0");
                if ("Featured".equals(cat)) {
                    q.append("&featured=1");
                } else if (!"All".equals(cat)) {
                    q.append("&category=").append(URLEncoder.encode(cat, "UTF-8"));
                }
                HttpURLConnection c = (HttpURLConnection) new URL(BASE + q).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(10000);
                c.setRequestProperty("x-api-key", key);
                c.setRequestProperty("Accept", "application/json");
                int code = c.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new IllegalStateException("Server returned HTTP " + code);
                }
                String body = readString(c.getInputStream());
                c.disconnect();
                JSONObject root = new JSONObject(body);
                JSONArray arr = root.optJSONArray("data");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        ControlPack p = parsePack(o);
                        if (p != null) parsed.add(p);
                    }
                }
            } catch (Throwable t) {
                error = t.getMessage() != null ? t.getMessage() : "Network error";
            }
            final String err = error;
            mMain.post(() -> {
                if (!isAdded() || reqId != mRequestId) return;
                mLoading.setVisibility(View.GONE);
                if (err != null) {
                    mStatus.setVisibility(View.VISIBLE);
                    mStatus.setText("Failed to load controls: " + err);
                    return;
                }
                mAllItems.clear();
                mAllItems.addAll(parsed);
                applyFilter();
            });
        });
    }

    private void applyFilter() {
        String q = mSearch != null ? mSearch.getText().toString().trim().toLowerCase(Locale.ROOT) : "";
        mVisible.clear();
        for (ControlPack p : mAllItems) {
            if (q.isEmpty()
                    || p.title.toLowerCase(Locale.ROOT).contains(q)
                    || (p.authorName != null && p.authorName.toLowerCase(Locale.ROOT).contains(q))
                    || (p.category != null && p.category.toLowerCase(Locale.ROOT).contains(q))) {
                mVisible.add(p);
            }
        }
        mAdapter.notifyDataSetChanged();
        if (mVisible.isEmpty()) {
            mStatus.setVisibility(View.VISIBLE);
            mStatus.setText("No matching control packs found.");
        } else {
            mStatus.setVisibility(View.GONE);
        }
    }

    private static ControlPack parsePack(JSONObject o) {
        String id = o.optString("id", "").trim();
        if (id.isEmpty()) return null;
        ControlPack p = new ControlPack();
        p.id = id;
        p.slug = o.optString("slug", "");
        p.title = o.optString("title", id);
        p.category = o.optString("category", "");
        p.deviceType = o.optString("device_type", "");
        p.shortDesc = o.optString("short_description", "");
        p.desc = o.optString("description", "");
        p.downloads = o.optLong("downloads", 0);
        p.ratingAvg = o.optDouble("rating_avg", 0.0);
        p.ratingCount = o.optInt("rating_count", 0);
        p.featured = o.optBoolean("is_featured", false);
        String ic = o.optString("icon_url", "");
        String pv = o.optString("preview_url", "");
        String ex = o.optString("external_download_url", "");
        p.iconUrl = ic.startsWith("https://") ? ic : null;
        p.previewUrl = pv.startsWith("https://") ? pv : null;
        p.extUrl = ex.startsWith("https://") ? ex : null;
        p.sourceType = o.optString("download_source_type", "file");
        JSONObject author = o.optJSONObject("author");
        if (author != null) {
            p.authorUser = author.optString("username", "");
            p.authorName = author.optString("display_name", p.authorUser);
        }
        return p;
    }

    private void showPackDetail(ControlPack p) {
        if (!isAdded()) return;
        Context ctx = requireContext();
        Dialog d = new Dialog(ctx);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(ctx, 0xF5141926, 20, 0x2BFFFFFF));
        int pad = dp(ctx, 18);
        card.setPadding(pad, pad, pad, pad);

        ImageView hero = new ImageView(ctx);
        hero.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.setBackground(rounded(ctx, 0x1AFFFFFF, 12, 0));
        hero.setClipToOutline(true);
        card.addView(hero, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 130)));
        loadImage(p.heroUrl(), hero);

        TextView title = new TextView(ctx);
        title.setText(p.title);
        title.setTextColor(Color.WHITE);
        title.setTextSize(17f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(ctx, 10);
        card.addView(title, tlp);

        TextView meta = new TextView(ctx);
        meta.setText((p.authorName != null && !p.authorName.isEmpty() ? "by " + p.authorName + " • " : "")
                + (p.category.isEmpty() ? "Control" : p.category)
                + " • " + p.downloads + " downloads"
                + (p.ratingCount > 0 ? String.format(Locale.US, " • ★ %.1f", p.ratingAvg) : ""));
        meta.setTextColor(0xFF9AA7C0);
        meta.setTextSize(11.5f);
        card.addView(meta);

        ScrollView scroll = new ScrollView(ctx);
        TextView desc = new TextView(ctx);
        desc.setText(!p.desc.isEmpty() ? p.desc : p.shortDesc);
        desc.setTextColor(0xFFC5CEE0);
        desc.setTextSize(12.5f);
        desc.setPadding(0, dp(ctx, 8), 0, dp(ctx, 12));
        scroll.addView(desc);
        card.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout btns = new LinearLayout(ctx);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.END);

        Button web = new Button(ctx);
        web.setAllCaps(false);
        web.setText("Web");
        web.setTextColor(0xFFC5CEE0);
        web.setBackground(rounded(ctx, 0x1AFFFFFF, 10, 0x26FFFFFF));
        web.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(p.webUrl()))); } catch (Throwable ignored) {}
        });

        Button dlOnly = new Button(ctx);
        dlOnly.setAllCaps(false);
        dlOnly.setText("Save");
        dlOnly.setTextColor(Color.WHITE);
        dlOnly.setBackground(rounded(ctx, 0x2AFFFFFF, 10, 0x33FFFFFF));

        Button install = new Button(ctx);
        install.setAllCaps(false);
        install.setText("Install & Use");
        install.setTextColor(Color.WHITE);
        install.setBackground(rounded(ctx, 0xFF3E7BFA, 10, 0));

        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 38));
        blp.setMarginStart(dp(ctx, 8));
        btns.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 38)));
        btns.addView(dlOnly, blp);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 38));
        ilp.setMarginStart(dp(ctx, 8));
        btns.addView(install, ilp);
        card.addView(btns);

        dlOnly.setOnClickListener(v -> downloadPack(p, false, d));
        install.setOnClickListener(v -> downloadPack(p, true, d));

        d.setContentView(card);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(Math.min(dp(ctx, 480), (int) (ctx.getResources().getDisplayMetrics().widthPixels * 0.88f)),
                    Math.min(dp(ctx, 380), (int) (ctx.getResources().getDisplayMetrics().heightPixels * 0.88f)));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.65f);
        }
        d.show();
        Motion.riseIn(card, 0L, 18f, 260L);
    }

    private void downloadPack(ControlPack p, boolean setDefault, Dialog dialog) {
        Toast.makeText(requireContext(), "Downloading " + p.title + "…", Toast.LENGTH_SHORT).show();
        CSLauncherApplication.sExecutorService.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(p.packUrl()).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(12000);
                c.setRequestProperty("Accept", "application/json");
                int code = c.getResponseCode();
                if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code);
                byte[] bytes = readBytes(c.getInputStream(), MAX_PACK_BYTES);
                c.disconnect();
                if (bytes.length == 0) throw new IllegalStateException("Empty control pack");

                File dir = new File(Tools.CTRLMAP_PATH);
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                String safeName = (p.slug != null && !p.slug.isEmpty() ? p.slug : p.id)
                        .replaceAll("[^A-Za-z0-9._-]", "_") + ".json";
                File outFile = new File(dir, safeName);
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    fos.write(bytes);
                }

                // Register download counter (best effort)
                try {
                    String key = effectiveApiKey();
                    if (!key.isEmpty()) {
                        HttpURLConnection post = (HttpURLConnection) new URL(BASE + "/controls/" + p.id + "/download").openConnection();
                        post.setRequestMethod("POST");
                        post.setConnectTimeout(5000);
                        post.setReadTimeout(5000);
                        post.setRequestProperty("x-api-key", key);
                        post.getResponseCode();
                        post.disconnect();
                    }
                } catch (Throwable ignored) {}

                if (setDefault) {
                    LauncherPreferences.PREF_DEFAULTCTRL_PATH = outFile.getAbsolutePath();
                    if (LauncherPreferences.DEFAULT_PREF != null) {
                        LauncherPreferences.DEFAULT_PREF.edit()
                                .putString("defaultCtrl", outFile.getAbsolutePath())
                                .putBoolean(ControlPresetPicker.PREF_CHOSEN, true)
                                .apply();
                    }
                }
                mMain.post(() -> {
                    if (!isAdded()) return;
                    if (dialog != null && dialog.isShowing()) dialog.dismiss();
                    Toast.makeText(requireContext(),
                            setDefault ? ("Installed & active: " + p.title) : ("Saved: " + safeName),
                            Toast.LENGTH_LONG).show();
                    if (setDefault) {
                        startActivity(new Intent(requireContext(), CustomControlsActivity.class));
                    }
                });
            } catch (Throwable t) {
                mMain.post(() -> {
                    if (isAdded()) Toast.makeText(requireContext(),
                            "Download failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void loadImage(@Nullable String url, @NonNull ImageView target) {
        target.setTag(url);
        if (url == null || url.isEmpty()) {
            target.setImageDrawable(null);
            return;
        }
        Bitmap cached = sImgCache.get(url);
        if (cached != null) {
            target.setImageBitmap(cached);
            return;
        }
        target.setImageDrawable(null);
        CSLauncherApplication.sExecutorService.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(8000);
                Bitmap bmp = BitmapFactory.decodeStream(c.getInputStream());
                c.disconnect();
                if (bmp != null) {
                    sImgCache.put(url, bmp);
                    mMain.post(() -> {
                        if (url.equals(target.getTag())) {
                            target.setImageBitmap(bmp);
                            target.setAlpha(0f);
                            target.animate().alpha(1f).setDuration(180L).start();
                        }
                    });
                }
            } catch (Throwable ignored) {}
        });
    }

    private static String readString(InputStream in) throws Exception {
        byte[] bytes = readBytes(in, 4 * 1024 * 1024);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static byte[] readBytes(InputStream in, int maxBytes) throws Exception {
        try (InputStream src = in; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16 * 1024];
            int n;
            int total = 0;
            while ((n = src.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) throw new IllegalStateException("File too large");
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }

    private class PackAdapter extends RecyclerView.Adapter<PackHolder> {
        @NonNull
        @Override
        public PackHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            Context ctx = parent.getContext();
            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(rounded(ctx, 0x1F1A2133, 14, 0x26FFFFFF));
            int pad = dp(ctx, 8);
            card.setPadding(pad, pad, pad, pad);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            int m = dp(ctx, 5);
            lp.setMargins(m, m, m, m);
            card.setLayoutParams(lp);

            ImageView hero = new ImageView(ctx);
            hero.setScaleType(ImageView.ScaleType.CENTER_CROP);
            hero.setBackground(rounded(ctx, 0x1AFFFFFF, 10, 0));
            hero.setClipToOutline(true);
            card.addView(hero, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 92)));

            TextView title = new TextView(ctx);
            title.setTextColor(Color.WHITE);
            title.setTextSize(13.5f);
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            title.setMaxLines(1);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = dp(ctx, 6);
            card.addView(title, tlp);

            TextView sub = new TextView(ctx);
            sub.setTextColor(0xFF9AA7C0);
            sub.setTextSize(11f);
            sub.setMaxLines(1);
            card.addView(sub);

            CSAnimationEngine.attachPressFeedback(card);
            return new PackHolder(card, hero, title, sub);
        }

        @Override
        public void onBindViewHolder(@NonNull PackHolder h, int position) {
            ControlPack p = mVisible.get(position);
            h.title.setText((p.featured ? "★ " : "") + p.title);
            h.sub.setText((p.authorName != null && !p.authorName.isEmpty() ? "@" + p.authorName + " • " : "")
                    + p.downloads + " dl"
                    + (p.category.isEmpty() ? "" : " • " + p.category));
            loadImage(p.heroUrl(), h.hero);
            h.itemView.setOnClickListener(v -> showPackDetail(p));
            Motion.riseIn(h.itemView, Math.min(position, 8) * 35L, 12f, 240L);
        }

        @Override
        public int getItemCount() {
            return mVisible.size();
        }
    }

    private static final class PackHolder extends RecyclerView.ViewHolder {
        final ImageView hero;
        final TextView title, sub;
        PackHolder(View item, ImageView hero, TextView title, TextView sub) {
            super(item);
            this.hero = hero;
            this.title = title;
            this.sub = sub;
        }
    }
}
