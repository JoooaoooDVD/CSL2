package com.craftstudio.cslauncher.friends.call;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Shared Firebase Realtime Database client for CS Friends voice calling.
 * Uses the exact same RTDB URL, paths ({@code cs_call_inbox}, {@code cs_calls}), and JSON schema
 * as CS Launcher X and CS Launcher Pro so all three editions can call each other seamlessly.
 */
public final class FirebaseCallDb {
    public static final String DEFAULT_RTDB_URL = "https://craftstudio-site-2026-default-rtdb.firebaseio.com";
    public static final long INVITE_TTL_MS = 75_000L;

    public static final class CallSession {
        public String id = "";
        public String callerId = "";
        public String callerCode = "";
        public String callerName = "Caller";
        public String calleeId = "";
        public String calleeCode = "";
        public String calleeName = "Friend";
        public String status = "";
        public String endedReason = "";
        public long createdAt;
        public long updatedAt;
    }

    public static final class Signal {
        public String key = "";
        public String senderId = "";
        public String kind = "";
        public JSONObject payload = new JSONObject();
        public long ts;
    }

    public static final class CallState {
        public CallSession call;
        public List<Signal> signals = Collections.emptyList();
    }

    public static final class AudioChunk {
        public String key = "";
        public String dataB64 = "";
        public long ts;
    }

    public static final class SseEvent {
        public final String type; // put, patch, keep-alive, cancel, auth_revoked
        public final String path;
        @Nullable public final Object data; // JSONObject or String or null

        SseEvent(String type, String path, @Nullable Object data) {
            this.type = type;
            this.path = path;
            this.data = data;
        }
    }

    private final String mBaseUrl;

    public FirebaseCallDb() {
        this(DEFAULT_RTDB_URL);
    }

    public FirebaseCallDb(@NonNull String baseUrl) {
        mBaseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    private static String seg(String v) {
        try {
            return URLEncoder.encode(v == null ? "" : v.trim(), "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return v == null ? "" : v.trim();
        }
    }

    public String inboxUrl(String userId) {
        return mBaseUrl + "/cs_call_inbox/" + seg(userId) + ".json";
    }

    public String callUrl(String callId) {
        return mBaseUrl + "/cs_calls/" + seg(callId) + ".json";
    }

    public String signalsUrl(String callId) {
        return mBaseUrl + "/cs_calls/" + seg(callId) + "/signals.json";
    }

    public String peerAudioUrl(String callId, String peerId) {
        return mBaseUrl + "/cs_calls/" + seg(callId) + "/audio/" + seg(peerId) + ".json";
    }

    @Nullable
    public static SseEvent parseSseEvent(String eventName, String rawData) {
        if (eventName == null) return null;
        String ev = eventName.trim().toLowerCase(Locale.ROOT);
        if ("keep-alive".equals(ev)) return new SseEvent("keep-alive", "/", null);
        if ("cancel".equals(ev)) return new SseEvent("cancel", "/", null);
        if ("auth_revoked".equals(ev)) return new SseEvent("auth_revoked", "/", null);
        if ("put".equals(ev) || "patch".equals(ev)) {
            try {
                JSONObject obj = new JSONObject(rawData);
                String path = obj.optString("path", "/");
                Object data = obj.isNull("data") ? null : obj.opt("data");
                return new SseEvent(ev, path, data);
            } catch (Exception ignored) {
                return null;
            }
        }
        return null;
    }

    @Nullable
    public static CallSession parseCallSession(@Nullable JSONObject o, String fallbackId) {
        if (o == null) return null;
        String id = o.optString("id", fallbackId).trim();
        String callerId = o.optString("callerId", "").trim();
        String calleeId = o.optString("calleeId", "").trim();
        String status = o.optString("status", "").trim();
        if (id.isEmpty() || callerId.isEmpty() || calleeId.isEmpty() || status.isEmpty()) return null;
        CallSession s = new CallSession();
        s.id = id;
        s.callerId = callerId;
        s.callerCode = o.optString("callerCode", "");
        s.callerName = o.optString("callerName", "Caller");
        if (s.callerName.trim().isEmpty()) s.callerName = "Caller";
        s.calleeId = calleeId;
        s.calleeCode = o.optString("calleeCode", "");
        s.calleeName = o.optString("calleeName", "Friend");
        if (s.calleeName.trim().isEmpty()) s.calleeName = "Friend";
        s.status = status;
        s.endedReason = o.optString("endedReason", "");
        s.createdAt = o.optLong("createdAt", 0L);
        s.updatedAt = o.optLong("updatedAt", s.createdAt);
        return s;
    }

    @Nullable
    public static Signal parseSignal(String key, @Nullable JSONObject o) {
        if (o == null) return null;
        String senderId = o.optString("senderId", "").trim();
        String kind = o.optString("kind", "").trim().toLowerCase(Locale.ROOT);
        if (senderId.isEmpty() || kind.isEmpty()) return null;
        Signal s = new Signal();
        s.key = key;
        s.senderId = senderId;
        s.kind = kind;
        s.payload = o.optJSONObject("payload") != null ? o.optJSONObject("payload") : new JSONObject();
        s.ts = o.optLong("ts", 0L);
        return s;
    }

    @Nullable
    public static AudioChunk parseAudioChunk(String key, @Nullable JSONObject o) {
        if (o == null) return null;
        String data = o.optString("d", "");
        if (data.isEmpty()) return null;
        AudioChunk c = new AudioChunk();
        c.key = key;
        c.dataB64 = data;
        c.ts = o.optLong("ts", 0L);
        return c;
    }

    @NonNull
    public CallSession startCall(
            String callerId, String callerName, String callerCode,
            String calleeId, String calleeName, String calleeCode
    ) throws IOException {
        if (callerId == null || callerId.trim().isEmpty() || calleeId == null || calleeId.trim().isEmpty()) {
            throw new IOException("Missing friend identity for voice call");
        }
        String cleanCaller = callerId.trim();
        String cleanCallee = calleeId.trim();
        if (cleanCaller.equals(cleanCallee)) throw new IOException("Cannot call yourself");

        long now = System.currentTimeMillis();
        // Clean stale invites from same caller
        try {
            JSONObject existing = getJson(inboxUrl(cleanCallee));
            if (existing != null) {
                Iterator<String> it = existing.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    JSONObject obj = existing.optJSONObject(k);
                    if (obj == null) continue;
                    String cId = obj.optString("callerId", "");
                    String st = obj.optString("status", "");
                    long upd = obj.optLong("updatedAt", 0L);
                    if (cleanCaller.equals(cId) || !"ringing".equals(st) || (now - upd) > INVITE_TTL_MS) {
                        deleteSilent(mBaseUrl + "/cs_call_inbox/" + seg(cleanCallee) + "/" + seg(k) + ".json");
                    }
                }
            }
        } catch (Throwable ignored) {}

        String callId = UUID.randomUUID().toString();
        String cName = clip(callerName.isEmpty() ? "Player" : callerName, 32);
        String tName = clip(calleeName.isEmpty() ? "Friend" : calleeName, 32);
        try {
            JSONObject body = new JSONObject();
            body.put("id", callId);
            body.put("callerId", cleanCaller);
            body.put("callerName", cName);
            body.put("callerCode", clip(callerCode, 16));
            body.put("calleeId", cleanCallee);
            body.put("calleeName", tName);
            body.put("calleeCode", clip(calleeCode, 16));
            body.put("status", "ringing");
            body.put("endedReason", "");
            body.put("createdAt", now);
            body.put("updatedAt", now);
            String json = body.toString();
            sendJson("PUT", callUrl(callId), json);
            sendJson("PUT", mBaseUrl + "/cs_call_inbox/" + seg(cleanCallee) + "/" + seg(callId) + ".json", json);
        } catch (JSONException e) {
            throw new IOException(e.getMessage(), e);
        }

        CallSession s = new CallSession();
        s.id = callId;
        s.callerId = cleanCaller;
        s.callerName = cName;
        s.callerCode = clip(callerCode, 16);
        s.calleeId = cleanCallee;
        s.calleeName = tName;
        s.calleeCode = clip(calleeCode, 16);
        s.status = "ringing";
        s.createdAt = now;
        s.updatedAt = now;
        return s;
    }

    @Nullable
    public CallSession pollInbox(String myId) {
        if (myId == null || myId.trim().isEmpty()) return null;
        long now = System.currentTimeMillis();
        try {
            JSONObject obj = getJson(inboxUrl(myId));
            if (obj == null) return null;
            CallSession best = null;
            long bestTs = -1L;
            Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                String k = it.next();
                CallSession cs = parseCallSession(obj.optJSONObject(k), k);
                if (cs == null) continue;
                long age = now - cs.updatedAt;
                if (!"ringing".equals(cs.status) || age > INVITE_TTL_MS) {
                    deleteSilent(mBaseUrl + "/cs_call_inbox/" + seg(myId) + "/" + seg(k) + ".json");
                    continue;
                }
                if (cs.updatedAt >= bestTs) {
                    bestTs = cs.updatedAt;
                    best = cs;
                }
            }
            return best;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    public CallState readCallState(String callId) {
        if (callId == null || callId.trim().isEmpty()) return null;
        try {
            JSONObject obj = getJson(callUrl(callId));
            if (obj == null) return null;
            CallSession call = parseCallSession(obj, callId);
            if (call == null) return null;
            long now = System.currentTimeMillis();
            long ref = call.updatedAt > 0 ? call.updatedAt : call.createdAt;
            if ("ringing".equals(call.status) && ref > 0 && (now - ref) > INVITE_TTL_MS) {
                try { respondCall(callId, call.calleeId, "missed", null); } catch (Throwable ignored) {}
                call.status = "missed";
                call.endedReason = "timeout";
            }
            List<Signal> sigs = new ArrayList<>();
            JSONObject sigObj = obj.optJSONObject("signals");
            if (sigObj != null) {
                Iterator<String> it = sigObj.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    Signal sg = parseSignal(k, sigObj.optJSONObject(k));
                    if (sg != null) sigs.add(sg);
                }
                Collections.sort(sigs, (a, b) -> Long.compare(a.ts, b.ts));
            }
            CallState st = new CallState();
            st.call = call;
            st.signals = sigs;
            return st;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public String respondCall(String callId, @Nullable String calleeId, String action, @Nullable String senderId) throws IOException {
        String a = action.trim().toLowerCase(Locale.ROOT);
        String nextStatus;
        switch (a) {
            case "accept": nextStatus = "active"; break;
            case "decline": nextStatus = "declined"; break;
            case "missed": nextStatus = "missed"; break;
            case "end": nextStatus = "ended"; break;
            default: throw new IOException("Invalid call action: " + action);
        }
        long now = System.currentTimeMillis();
        try {
            JSONObject patch = new JSONObject();
            patch.put("status", nextStatus);
            patch.put("endedReason", "active".equals(nextStatus) ? "" : a);
            patch.put("updatedAt", now);
            sendJson("PATCH", callUrl(callId), patch.toString());
        } catch (JSONException e) {
            throw new IOException(e.getMessage(), e);
        }
        if (calleeId != null && !calleeId.isEmpty()) {
            deleteSilent(mBaseUrl + "/cs_call_inbox/" + seg(calleeId) + "/" + seg(callId) + ".json");
        }
        if (!"active".equals(nextStatus)) {
            if (senderId != null && !senderId.isEmpty()) {
                try {
                    JSONObject p = new JSONObject();
                    p.put("reason", a);
                    pushSignal(callId, senderId, "hangup", p);
                } catch (Throwable ignored) {}
            }
            deleteSilent(mBaseUrl + "/cs_calls/" + seg(callId) + "/audio.json");
        }
        return nextStatus;
    }

    public void pushSignal(String callId, String senderId, String kind, JSONObject payload) throws IOException {
        try {
            JSONObject body = new JSONObject();
            body.put("senderId", senderId);
            body.put("kind", kind.trim().toLowerCase(Locale.ROOT));
            body.put("payload", payload == null ? new JSONObject() : payload);
            body.put("ts", System.currentTimeMillis());
            sendJson("POST", signalsUrl(callId), body.toString());
        } catch (JSONException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    public void pushAudioChunk(String callId, String senderId, String dataB64) throws IOException {
        try {
            JSONObject body = new JSONObject();
            body.put("d", dataB64);
            body.put("ts", System.currentTimeMillis());
            sendJson("POST", peerAudioUrl(callId, senderId), body.toString());
        } catch (JSONException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    public void clearInboxEntry(String calleeId, String callId) {
        if (calleeId == null || calleeId.isEmpty() || callId == null || callId.isEmpty()) return;
        deleteSilent(mBaseUrl + "/cs_call_inbox/" + seg(calleeId) + "/" + seg(callId) + ".json");
    }

    @Nullable
    private JSONObject getJson(String urlStr) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setRequestMethod("GET");
            c.setRequestProperty("Accept", "application/json");
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) return null;
            String raw = read(c.getInputStream()).trim();
            if (raw.isEmpty() || "null".equals(raw)) return null;
            return raw.startsWith("{") ? new JSONObject(raw) : null;
        } catch (JSONException e) {
            return null;
        } finally {
            c.disconnect();
        }
    }

    private void sendJson(String method, String urlStr, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            if ("PATCH".equals(method)) {
                // HttpURLConnection rejects PATCH on older Android; Firebase RTDB supports X-HTTP-Method-Override
                c.setRequestMethod("POST");
                c.setRequestProperty("X-HTTP-Method-Override", "PATCH");
            } else {
                c.setRequestMethod(method);
            }
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Accept", "application/json");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = c.getOutputStream()) { os.write(bytes); }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String resp = read(in);
            if (code < 200 || code >= 300) {
                throw new IOException("Firebase " + method + " failed (" + code + "): " + clip(resp, 140));
            }
        } finally {
            c.disconnect();
        }
    }

    private void deleteSilent(String urlStr) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(urlStr).openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(6000);
            c.setRequestMethod("DELETE");
            c.getResponseCode();
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static String read(@Nullable InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream s = in) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int n;
            while ((n = s.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String clip(@Nullable String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
