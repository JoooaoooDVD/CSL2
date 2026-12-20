package com.craftstudio.cslauncher.friends;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Short shareable links ({@code https://go.craftstudios.site/w/...}, {@code /f/...}), pure 8-digit
 * numeric Friend IDs, and verified username / numeric-ID directory lookup shared with CS Launcher X
 * and CS Launcher Pro through the exact same Supabase backend + Cloudflare Worker/KV.
 */
public final class FriendLinks {
    public static final String HOST = "go.craftstudios.site";
    public static final String BASE_URL = "https://" + HOST;
    public static final String DIR_URL = BASE_URL + "/api/dir";

    private static final Pattern NUMERIC_ID = Pattern.compile("^\\d{6,10}$");
    private static final Pattern LEGACY_CODE = Pattern.compile("^CS-[A-Z0-9_-]{3,20}$", Pattern.CASE_INSENSITIVE);
    private static final Pattern GO_FRIEND = Pattern.compile("https?://" + Pattern.quote(HOST) + "/f/([A-Za-z0-9._@-]{1,40})", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCHEME_FRIEND = Pattern.compile("cslauncher://add_friend\\?code=([A-Za-z0-9._@-]{1,40})", Pattern.CASE_INSENSITIVE);
    private static final Pattern GO_WORLD = Pattern.compile("https?://" + Pattern.quote(HOST) + "/w/([A-Za-z0-9:._-]{1,120})", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCHEME_WORLD = Pattern.compile("cslauncher://join\\?code=([A-Za-z0-9:._-]{1,120})", Pattern.CASE_INSENSITIVE);

    public static final class DirEntry {
        public final String id, num, code, username, name;
        DirEntry(String id, String num, String code, String username, String name) {
            this.id = id;
            this.num = num;
            this.code = code;
            this.username = username;
            this.name = name;
        }
    }

    private FriendLinks() {}

    /** Exact FNV-1a 32-bit 8-digit numeric Friend ID matching X, Pro, and {@code cs-go-links/worker.js}. */
    @NonNull
    public static String numericId(@Nullable String rawCode) {
        if (rawCode == null) return "";
        String clean = rawCode.trim().toUpperCase(Locale.US);
        if (clean.isEmpty()) return "";
        if (NUMERIC_ID.matcher(clean).matches()) return clean;
        long h = 2166136261L;
        for (int i = 0; i < clean.length(); i++) {
            h ^= clean.charAt(i);
            h = (h * 16777619L) & 0xFFFFFFFFL;
        }
        return String.valueOf(10_000_000L + (h % 90_000_000L));
    }

    public static boolean isNumericId(@Nullable String s) {
        return s != null && NUMERIC_ID.matcher(s.trim()).matches();
    }

    public static boolean isLegacyCode(@Nullable String s) {
        return s != null && LEGACY_CODE.matcher(s.trim()).matches();
    }

    @NonNull
    public static String worldLink(@NonNull String address) {
        return BASE_URL + "/w/" + encode(address.trim()).replace("%3A", ":").replace("+", "%20");
    }

    @NonNull
    public static String friendLink(@NonNull String idOrUsername) {
        String clean = idOrUsername.trim();
        if (clean.startsWith("@")) clean = clean.substring(1);
        return BASE_URL + "/f/" + encode(clean);
    }

    @NonNull
    public static String worldShareText(@NonNull String address, @Nullable String worldName) {
        String title = (worldName != null && !worldName.trim().isEmpty())
                ? "Join " + worldName.trim()
                : "Join my Minecraft world";
        return title + "\n" + worldLink(address);
    }

    @NonNull
    public static String friendShareText(@NonNull String rawCode, @Nullable String displayName) {
        String num = numericId(rawCode);
        if (num.isEmpty()) num = rawCode.trim();
        String who = (displayName != null && !displayName.trim().isEmpty()) ? " (" + displayName.trim() + ")" : "";
        return "Add me on CS Launcher Plus" + who + " · ID: " + num + "\n" + friendLink(num);
    }

    @NonNull
    public static String extractFriendQuery(@Nullable String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        Matcher m1 = GO_FRIEND.matcher(s);
        if (m1.find()) return stripAt(m1.group(1));
        Matcher m2 = SCHEME_FRIEND.matcher(s);
        if (m2.find()) return stripAt(m2.group(1));
        return stripAt(s);
    }

    @Nullable
    public static String extractWorldAddress(@Nullable String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        Matcher m1 = GO_WORLD.matcher(s);
        if (m1.find()) return m1.group(1);
        Matcher m2 = SCHEME_WORLD.matcher(s);
        if (m2.find()) return m2.group(1);
        return null;
    }

    public static void shareText(@NonNull Context ctx, @NonNull String title, @NonNull String text) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, text);
        ctx.startActivity(Intent.createChooser(send, title));
    }

    @Nullable
    public static String deepLinkFriendFromUri(@Nullable Uri uri) {
        if (uri == null) return null;
        String raw = uri.toString();
        Matcher m1 = GO_FRIEND.matcher(raw);
        if (m1.find()) return stripAt(m1.group(1));
        if ("cslauncher".equalsIgnoreCase(uri.getScheme())
                && "add_friend".equalsIgnoreCase(uri.getHost())) {
            String code = uri.getQueryParameter("code");
            return code == null ? null : stripAt(code);
        }
        return null;
    }

    @Nullable
    public static String deepLinkWorldFromUri(@Nullable Uri uri) {
        if (uri == null) return null;
        return extractWorldAddress(uri.toString());
    }

    @Nullable
    public static DirEntry register(@NonNull String token) {
        if (token.length() < 16) return null;
        HttpURLConnection c = null;
        try {
            JSONObject body = new JSONObject().put("token", token);
            c = (HttpURLConnection) new URL(DIR_URL).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(12000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            byte[] out = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = c.getOutputStream()) { os.write(out); }
            if (c.getResponseCode() < 200 || c.getResponseCode() >= 300) return null;
            return parseEntry(read(c.getInputStream()));
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    @Nullable
    public static DirEntry lookup(@NonNull String query) {
        String q = extractFriendQuery(query);
        if (q.isEmpty()) return null;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(DIR_URL + "?q=" + encode(q)).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(12000);
            c.setRequestMethod("GET");
            if (c.getResponseCode() < 200 || c.getResponseCode() >= 300) return null;
            return parseEntry(read(c.getInputStream()));
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    @Nullable
    private static DirEntry parseEntry(String raw) {
        try {
            JSONObject o = new JSONObject(raw);
            String code = o.optString("code", "").trim();
            if (code.isEmpty()) return null;
            String num = o.optString("num", "").trim();
            if (num.isEmpty()) num = numericId(code);
            return new DirEntry(
                    o.optString("id", ""),
                    num,
                    code,
                    o.optString("username", ""),
                    o.optString("name", "")
            );
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String stripAt(String s) {
        String t = s.trim();
        return t.startsWith("@") ? t.substring(1).trim() : t;
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static String read(@Nullable InputStream in) {
        if (in == null) return "";
        try (InputStream stream = in) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = stream.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
