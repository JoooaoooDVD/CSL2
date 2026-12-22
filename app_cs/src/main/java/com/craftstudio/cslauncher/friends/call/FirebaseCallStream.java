package com.craftstudio.cslauncher.friends.call;

import android.util.Log;

import androidx.annotation.NonNull;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure-Java SSE listener for Firebase Realtime Database REST streams ({@code Accept: text/event-stream}).
 * Reconnects with exponential backoff until {@link #close()} is called.
 */
public final class FirebaseCallStream implements Closeable {
    public interface Listener {
        void onEvent(@NonNull FirebaseCallDb.SseEvent event);
    }

    private final String mTag;
    private final String mUrl;
    private final Listener mListener;
    private final AtomicBoolean mClosed = new AtomicBoolean(false);
    private volatile HttpURLConnection mConn;
    private final Thread mThread;

    public FirebaseCallStream(@NonNull String tag, @NonNull String url, @NonNull Listener listener) {
        mTag = tag;
        mUrl = url;
        mListener = listener;
        mThread = new Thread(this::runLoop, "cs-sse-" + tag);
        mThread.setDaemon(true);
        mThread.start();
    }

    private void runLoop() {
        long backoffMs = 1000L;
        while (!mClosed.get()) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(mUrl).openConnection();
                mConn = c;
                c.setConnectTimeout(10_000);
                c.setReadTimeout(0); // SSE long-lived stream
                c.setRequestProperty("Accept", "text/event-stream");
                c.setRequestProperty("Cache-Control", "no-cache");
                int code = c.getResponseCode();
                if (code < 200 || code >= 300) {
                    Log.w(mTag, "SSE HTTP " + code);
                    sleep(backoffMs);
                    backoffMs = Math.min(backoffMs * 2L, 12_000L);
                    continue;
                }
                backoffMs = 1000L;
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                    String eventName = "";
                    StringBuilder dataBuf = new StringBuilder();
                    while (!mClosed.get()) {
                        String line = reader.readLine();
                        if (line == null) break;
                        if (line.startsWith("event:")) {
                            eventName = line.substring(6).trim();
                        } else if (line.startsWith("data:")) {
                            if (dataBuf.length() > 0) dataBuf.append('\n');
                            dataBuf.append(line.substring(5).trim());
                        } else if (line.isEmpty()) {
                            if (!eventName.isEmpty()) {
                                FirebaseCallDb.SseEvent ev = FirebaseCallDb.parseSseEvent(eventName, dataBuf.toString());
                                if (ev != null) {
                                    if ("cancel".equals(ev.type) || "auth_revoked".equals(ev.type)) break;
                                    if (!"keep-alive".equals(ev.type)) {
                                        try { mListener.onEvent(ev); } catch (Throwable ignored) {}
                                    }
                                }
                            }
                            eventName = "";
                            dataBuf.setLength(0);
                        }
                    }
                }
            } catch (Throwable t) {
                if (!mClosed.get()) Log.w(mTag, "SSE error: " + t.getMessage());
            } finally {
                if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
                mConn = null;
            }
            if (!mClosed.get()) {
                sleep(backoffMs);
                backoffMs = Math.min(backoffMs * 2L, 12_000L);
            }
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    @Override
    public void close() {
        if (!mClosed.compareAndSet(false, true)) return;
        HttpURLConnection c = mConn;
        if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
        mThread.interrupt();
    }
}
