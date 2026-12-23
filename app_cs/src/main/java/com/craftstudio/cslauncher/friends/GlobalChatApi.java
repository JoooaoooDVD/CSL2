package com.craftstudio.cslauncher.friends;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared Global Chat client for CS Launcher Plus connected to the exact same {@code cs-social}
 * backend as CS Launcher X and Pro. Messages sent from Plus include {@code client_edition = "plus"}
 * (normal free tag — only rendered as a PLUS badge in CS Launcher Plus).
 */
public final class GlobalChatApi {
    public static final String SUPABASE_URL = "https://ifljnenyzmwayyveskzk.supabase.co";
    public static final String ANON_KEY =
            "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9." +
            "eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImlmbGpuZW55em13YXl5dmVza3prIiwicm9sZSI6ImFub24iLCJpYXQiOjE3ODU1MDMyMDksImV4cCI6MjEwMTA3OTIwOX0." +
            "tL1uABXXV3tt3TibLIud3aBa6F2mSx-MzZnxvI4j8wU";
    public static final String FUNCTION_URL = SUPABASE_URL + "/functions/v1/cs-social";
    public static final String CLIENT_EDITION = "plus";

    private static final String OWNER_CODE = "CS-PEFUEH";
    private static final String OWNER_ID = "02324349-b0b5-4356-980f-133c19fbb040";
    private static final Set<Long> LOCAL_PLUS_IDS = Collections.newSetFromMap(new ConcurrentHashMap<>());

    public static final class Message {
        public long id;
        public String senderId = "";
        public String senderCode = "";
        public String senderUsername = "";
        public String senderName = "";
        public String body = "";
        @Nullable public String mediaUrl;
        public String mediaKind = "";
        @Nullable public String replySender;
        @Nullable public String replySnippet;
        public String createdAt = "";
        public String clientEdition = "";
        public boolean isOwner;
        public boolean isPro;

        public boolean isPlus() {
            return "plus".equalsIgnoreCase(clientEdition) || LOCAL_PLUS_IDS.contains(id);
        }

        public boolean isGif() {
            if ("gif".equalsIgnoreCase(mediaKind)) return true;
            if (mediaUrl == null) return false;
            String u = mediaUrl.toLowerCase();
            return u.contains(".gif") || u.contains("tenor.com");
        }

        public boolean isOwnerSender() {
            return isOwner
                    || OWNER_ID.equals(senderId)
                    || OWNER_CODE.equalsIgnoreCase(senderCode);
        }
    }

    private GlobalChatApi() {}

    @NonNull
    public static List<Message> list(int limit, @Nullable String csToken) throws IOException {
        try {
            JSONObject body = new JSONObject();
            body.put("action", "global_list");
            body.put("limit", limit);
            if (csToken != null && !csToken.isEmpty()) body.put("cs_token", csToken);
            JSONObject res = invoke(body);
            JSONArray arr = res.optJSONArray("messages");
            List<Message> out = new ArrayList<>();
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Message m = parse(o);
                out.add(m);
                if (!m.senderCode.isEmpty()) {
                    FriendsClient.get().cachePlayer(m.senderCode, m.senderUsername, m.senderName);
                }
            }
            return out;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    @NonNull
    public static Message send(@NonNull String csToken, @NonNull String text, @Nullable Long replyToId) throws IOException {
        return send(csToken, text, null, null, replyToId);
    }

    @NonNull
    public static Message send(@NonNull String csToken,
                               @NonNull String text,
                               @Nullable String mediaUrl,
                               @Nullable String mediaKind,
                               @Nullable Long replyToId) throws IOException {
        try {
            JSONObject body = new JSONObject();
            body.put("action", "global_send");
            body.put("cs_token", csToken);
            body.put("body", text);
            body.put("is_pro", false);
            body.put("client_edition", CLIENT_EDITION);
            if (mediaUrl != null && !mediaUrl.trim().isEmpty()) {
                body.put("media_url", mediaUrl.trim());
                body.put("media_kind", mediaKind != null && !mediaKind.trim().isEmpty() ? mediaKind.trim() : "gif");
            }
            if (replyToId != null && replyToId > 0) body.put("reply_to_id", replyToId);
            JSONObject res = invoke(body);
            JSONObject msgObj = res.optJSONObject("message");
            if (msgObj == null) throw new IOException("Empty response from Global Chat");
            Message m = parse(msgObj);
            if (m.clientEdition.isEmpty()) m.clientEdition = CLIENT_EDITION;
            if (m.mediaUrl == null && mediaUrl != null && !mediaUrl.trim().isEmpty()) m.mediaUrl = mediaUrl.trim();
            if (m.mediaKind.isEmpty() && mediaKind != null) m.mediaKind = mediaKind.trim();
            if (m.id > 0) LOCAL_PLUS_IDS.add(m.id);
            return m;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private static Message parse(JSONObject o) {
        Message m = new Message();
        m.id = o.optLong("id", 0L);
        m.senderId = o.optString("sender_id", "");
        m.senderCode = o.optString("sender_code", "");
        m.senderUsername = o.optString("sender_username", "");
        m.senderName = o.optString("sender_name", m.senderUsername.isEmpty() ? "Player" : m.senderUsername);
        m.body = o.optString("body", "");
        m.mediaUrl = o.isNull("media_url") ? null : o.optString("media_url", null);
        if (m.mediaUrl != null && m.mediaUrl.trim().isEmpty()) m.mediaUrl = null;
        m.mediaKind = o.optString("media_kind", "");
        if (m.mediaKind.isEmpty()) m.mediaKind = o.optString("media_type", "");
        m.replySender = o.isNull("reply_sender") ? null : o.optString("reply_sender", null);
        m.replySnippet = o.isNull("reply_snippet") ? null : o.optString("reply_snippet", null);
        m.createdAt = o.optString("created_at", "");
        m.clientEdition = o.optString("client_edition", "");
        if (m.clientEdition.isEmpty()) m.clientEdition = o.optString("launcher", "");
        m.isOwner = o.optBoolean("is_owner", false);
        m.isPro = o.optBoolean("is_pro", false);
        return m;
    }

    private static JSONObject invoke(JSONObject payload) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(FUNCTION_URL).openConnection();
        try {
            c.setConnectTimeout(12000);
            c.setReadTimeout(15000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("apikey", ANON_KEY);
            c.setRequestProperty("Authorization", "Bearer " + ANON_KEY);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Accept", "application/json");
            byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = c.getOutputStream()) { os.write(bytes); }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String raw = read(in);
            JSONObject obj = raw.trim().startsWith("{") ? new JSONObject(raw) : new JSONObject();
            if (code < 200 || code >= 300) {
                String msg = obj.optString("error", "");
                if (msg.isEmpty()) msg = obj.optString("message", "");
                if (msg.isEmpty()) msg = "Global Chat error (" + code + ")";
                throw new IOException(msg);
            }
            return obj;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Bad reply from Global Chat", e);
        } finally {
            c.disconnect();
        }
    }

    private static String read(@Nullable InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream s = in) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = s.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
