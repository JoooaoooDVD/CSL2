package com.craftstudio.cslauncher.friends.call;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.craftstudio.cslauncher.friends.CsAccount;
import com.craftstudio.cslauncher.friends.FriendsClient;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Singleton voice call orchestrator for CS Launcher Plus.
 * Shares Firebase RTDB signaling and IMA-ADPCM relay with CS Launcher X &amp; Pro so players
 * across all three launchers can call each other seamlessly.
 */
public final class CallManager {
    private static final String TAG = "CsCallManager";

    public enum State { IDLE, OUTGOING, INCOMING, CONNECTING, ACTIVE, ENDED }

    public interface Listener {
        void onCallStateChanged(@NonNull CallManager mgr);
    }

    private static volatile CallManager sInstance;

    public static CallManager get(@NonNull Context context) {
        if (sInstance == null) {
            synchronized (CallManager.class) {
                if (sInstance == null) sInstance = new CallManager(context.getApplicationContext());
            }
        }
        return sInstance;
    }

    private final Context mCtx;
    private final FirebaseCallDb mDb = new FirebaseCallDb();
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mIo = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cs-call-ctrl");
        t.setDaemon(true);
        return t;
    });
    private final CopyOnWriteArrayList<Listener> mListeners = new CopyOnWriteArrayList<>();

    private volatile State mState = State.IDLE;
    @Nullable private volatile FirebaseCallDb.CallSession mSession;
    private volatile boolean mIsCaller;
    private volatile boolean mMuted;
    private volatile boolean mSpeaker;
    private volatile long mActiveSinceMs;
    @Nullable private volatile String mStatusText;

    @Nullable private FirebaseCallStream mInboxStream;
    @Nullable private FirebaseCallStream mCallStream;
    @Nullable private CallAudioEngine mAudio;
    @Nullable private String mWatchingUserId;
    private final Set<String> mSeenSignalKeys = Collections.synchronizedSet(new HashSet<>());

    private final Runnable mTimerTick = new Runnable() {
        @Override
        public void run() {
            if (mState == State.ACTIVE) {
                notifyListeners();
                mMain.postDelayed(this, 1000L);
            }
        }
    };

    private CallManager(@NonNull Context appCtx) {
        mCtx = appCtx;
    }

    public void addListener(@NonNull Listener l) { mListeners.addIfAbsent(l); }
    public void removeListener(@NonNull Listener l) { mListeners.remove(l); }

    @NonNull public State state() { return mState; }
    @Nullable public FirebaseCallDb.CallSession session() { return mSession; }
    public boolean isCaller() { return mIsCaller; }
    public boolean isMuted() { return mMuted; }
    public boolean isSpeaker() { return mSpeaker; }
    public long activeSinceMs() { return mActiveSinceMs; }
    @Nullable public String statusText() { return mStatusText; }

    @NonNull
    public String peerName() {
        FirebaseCallDb.CallSession s = mSession;
        if (s == null) return "Friend";
        return mIsCaller ? s.calleeName : s.callerName;
    }

    @NonNull
    public String peerCode() {
        FirebaseCallDb.CallSession s = mSession;
        if (s == null) return "";
        return mIsCaller ? s.calleeCode : s.callerCode;
    }

    @NonNull
    public String peerId() {
        FirebaseCallDb.CallSession s = mSession;
        if (s == null) return "";
        return mIsCaller ? s.calleeId : s.callerId;
    }

    public synchronized void ensureInboxListening() {
        String myId = CsAccount.id();
        if (myId == null || myId.isEmpty()) {
            stopInboxListening();
            return;
        }
        if (myId.equals(mWatchingUserId) && mInboxStream != null) return;
        stopInboxListening();
        mWatchingUserId = myId;
        mInboxStream = new FirebaseCallStream("CsCallInbox", mDb.inboxUrl(myId), ev -> {
            if (mState != State.IDLE) return;
            if (!(ev.data instanceof JSONObject)) return;
            JSONObject obj = (JSONObject) ev.data;
            String path = ev.path == null ? "" : ev.path.replaceAll("^/+|/+$", "");
            long now = System.currentTimeMillis();
            if (path.isEmpty()) {
                Iterator<String> it = obj.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    FirebaseCallDb.CallSession cs = FirebaseCallDb.parseCallSession(obj.optJSONObject(k), k);
                    if (isFreshIncoming(cs, myId, now)) {
                        onIncoming(cs);
                        return;
                    }
                }
            } else {
                FirebaseCallDb.CallSession cs = FirebaseCallDb.parseCallSession(obj, path);
                if (isFreshIncoming(cs, myId, now)) {
                    onIncoming(cs);
                }
            }
        });
    }

    private static boolean isFreshIncoming(@Nullable FirebaseCallDb.CallSession cs, String myId, long now) {
        return cs != null
                && "ringing".equals(cs.status)
                && myId.equals(cs.calleeId)
                && !myId.equals(cs.callerId)
                && (cs.updatedAt == 0 || (now - cs.updatedAt) <= FirebaseCallDb.INVITE_TTL_MS);
    }

    public synchronized void stopInboxListening() {
        if (mInboxStream != null) {
            try { mInboxStream.close(); } catch (Throwable ignored) {}
            mInboxStream = null;
        }
        mWatchingUserId = null;
    }

    private void onIncoming(@NonNull FirebaseCallDb.CallSession cs) {
        mMain.post(() -> {
            if (mState != State.IDLE) return;
            mSession = cs;
            mIsCaller = false;
            mMuted = false;
            mSpeaker = false;
            mState = State.INCOMING;
            mStatusText = "Incoming voice call…";
            mSeenSignalKeys.clear();
            watchCall(cs.id);
            CallService.update(mCtx, cs.callerName, "Incoming voice call…", false, false);
            notifyListeners();
        });
    }

    public void startCall(@NonNull FriendsClient.Friend friend) {
        String myId = CsAccount.id();
        if (myId == null || myId.isEmpty()) {
            toast("Sign in to CS Friends first");
            return;
        }
        if (mState != State.IDLE) {
            toast("Already in a call");
            return;
        }
        String myName = CsAccount.displayName().isEmpty() ? CsAccount.username() : CsAccount.displayName();
        String myCode = CsAccount.code() == null ? "" : CsAccount.code();
        mState = State.OUTGOING;
        mIsCaller = true;
        mMuted = false;
        mSpeaker = false;
        mStatusText = "Calling " + friend.name + "…";
        mSeenSignalKeys.clear();
        FirebaseCallDb.CallSession temp = new FirebaseCallDb.CallSession();
        temp.callerId = myId;
        temp.callerName = myName;
        temp.callerCode = myCode;
        temp.calleeId = friend.id;
        temp.calleeName = friend.name;
        temp.calleeCode = friend.code == null ? "" : friend.code;
        temp.status = "ringing";
        mSession = temp;
        CallService.update(mCtx, friend.name, "Ringing…", false, false);
        notifyListeners();

        mIo.execute(() -> {
            try {
                FirebaseCallDb.CallSession created = mDb.startCall(
                        myId, myName, myCode, friend.id, friend.name, friend.code == null ? "" : friend.code);
                mMain.post(() -> {
                    if (mState != State.OUTGOING) {
                        mIo.execute(() -> { try { mDb.respondCall(created.id, created.calleeId, "end", myId); } catch (Throwable ignored) {} });
                        return;
                    }
                    mSession = created;
                    watchCall(created.id);
                    notifyListeners();
                });
            } catch (Exception e) {
                Log.w(TAG, "startCall failed", e);
                finishLocally("Call failed: " + (e.getMessage() == null ? "network error" : e.getMessage()));
            }
        });
    }

    public void acceptCall() {
        FirebaseCallDb.CallSession s = mSession;
        String myId = CsAccount.id();
        if (s == null || myId == null || mState != State.INCOMING) return;
        mState = State.CONNECTING;
        mStatusText = "Connecting audio…";
        CallService.update(mCtx, peerName(), "Connecting…", mMuted, mSpeaker);
        notifyListeners();

        mIo.execute(() -> {
            try {
                mDb.respondCall(s.id, myId, "accept", myId);
                // Tell CS Launcher X / Pro peers to immediately switch to the shared ADPCM 16kHz relay
                JSONObject p = new JSONObject();
                p.put("mode", "adpcm16k");
                mDb.pushSignal(s.id, myId, "fallback", p);
                mMain.post(() -> beginActiveAudio(s, myId));
            } catch (Exception e) {
                finishLocally("Could not answer call");
            }
        });
    }

    public void declineCall() {
        FirebaseCallDb.CallSession s = mSession;
        String myId = CsAccount.id();
        if (s == null || myId == null) { finishLocally(null); return; }
        mIo.execute(() -> {
            try { mDb.respondCall(s.id, myId, "decline", myId); } catch (Throwable ignored) {}
        });
        finishLocally("Call declined");
    }

    public void endOrDecline() {
        if (mState == State.INCOMING) { declineCall(); return; }
        endCall();
    }

    public void endCall() {
        FirebaseCallDb.CallSession s = mSession;
        String myId = CsAccount.id();
        if (s != null && s.id != null && !s.id.isEmpty()) {
            mIo.execute(() -> {
                try { mDb.respondCall(s.id, s.calleeId, "end", myId); } catch (Throwable ignored) {}
            });
        }
        finishLocally("Call ended");
    }

    public void toggleMute() {
        mMuted = !mMuted;
        if (mAudio != null) mAudio.setMuted(mMuted);
        if (mState != State.IDLE && mState != State.ENDED) {
            CallService.update(mCtx, peerName(), mMuted ? "Muted" : "Connected", mMuted, mSpeaker);
        }
        notifyListeners();
    }

    public void toggleSpeaker() {
        mSpeaker = !mSpeaker;
        if (mAudio != null) mAudio.setSpeaker(mSpeaker);
        if (mState != State.IDLE && mState != State.ENDED) {
            CallService.update(mCtx, peerName(), mSpeaker ? "Speaker on" : "Connected", mMuted, mSpeaker);
        }
        notifyListeners();
    }

    private void watchCall(String callId) {
        stopCallStream();
        mCallStream = new FirebaseCallStream("CsCallWatch", mDb.callUrl(callId), ev -> {
            if (!(ev.data instanceof JSONObject)) return;
            JSONObject obj = (JSONObject) ev.data;
            String path = ev.path == null ? "" : ev.path.replaceAll("^/+|/+$", "");
            if (path.isEmpty()) {
                FirebaseCallDb.CallSession cs = FirebaseCallDb.parseCallSession(obj, callId);
                if (cs != null) handleSessionStatus(cs);
            } else if ("status".equals(path) && ev.data instanceof String) {
                FirebaseCallDb.CallSession cur = mSession;
                if (cur != null) {
                    cur.status = String.valueOf(ev.data);
                    handleSessionStatus(cur);
                }
            } else if (path.startsWith("signals/")) {
                String k = path.substring("signals/".length());
                if (mSeenSignalKeys.add(k)) {
                    FirebaseCallDb.Signal sg = FirebaseCallDb.parseSignal(k, obj);
                    if (sg != null && "hangup".equals(sg.kind) && !sg.senderId.equals(CsAccount.id())) {
                        finishLocally("Call ended");
                    }
                }
            }
        });
    }

    private void handleSessionStatus(@NonNull FirebaseCallDb.CallSession cs) {
        String st = cs.status;
        String myId = CsAccount.id();
        if ("declined".equals(st)) {
            finishLocally("Call declined");
        } else if ("missed".equals(st)) {
            finishLocally("No answer");
        } else if ("ended".equals(st)) {
            finishLocally("Call ended");
        } else if ("active".equals(st) && mIsCaller && mState == State.OUTGOING && myId != null) {
            mMain.post(() -> {
                if (mState != State.OUTGOING) return;
                // Signal peer to ensure ADPCM 16kHz relay mode across Plus / X / Pro
                mIo.execute(() -> {
                    try {
                        JSONObject p = new JSONObject();
                        p.put("mode", "adpcm16k");
                        mDb.pushSignal(cs.id, myId, "fallback", p);
                    } catch (Throwable ignored) {}
                });
                beginActiveAudio(cs, myId);
            });
        }
    }

    private void beginActiveAudio(@NonNull FirebaseCallDb.CallSession cs, @NonNull String myId) {
        if (mAudio != null) return;
        String otherId = myId.equals(cs.callerId) ? cs.calleeId : cs.callerId;
        mState = State.ACTIVE;
        mActiveSinceMs = System.currentTimeMillis();
        mStatusText = "Connected · Voice";
        mAudio = new CallAudioEngine(mCtx, cs.id, myId, otherId, mDb);
        mAudio.setMuted(mMuted);
        mAudio.setSpeaker(mSpeaker);
        mAudio.start();
        CallService.update(mCtx, peerName(), "Voice call connected", mMuted, mSpeaker);
        mMain.removeCallbacks(mTimerTick);
        mMain.post(mTimerTick);
        notifyListeners();
    }

    private void stopCallStream() {
        if (mCallStream != null) {
            try { mCallStream.close(); } catch (Throwable ignored) {}
            mCallStream = null;
        }
    }

    private void finishLocally(@Nullable String reason) {
        mMain.post(() -> {
            mMain.removeCallbacks(mTimerTick);
            stopCallStream();
            if (mAudio != null) {
                try { mAudio.stop(); } catch (Throwable ignored) {}
                mAudio = null;
            }
            mState = State.IDLE;
            mSession = null;
            mActiveSinceMs = 0L;
            mMuted = false;
            mSpeaker = false;
            mStatusText = null;
            CallService.stop(mCtx);
            if (reason != null && !reason.isEmpty()) toast(reason);
            notifyListeners();
        });
    }

    private void notifyListeners() {
        mMain.post(() -> {
            List<Listener> snap = new ArrayList<>(mListeners);
            for (Listener l : snap) {
                try { l.onCallStateChanged(this); } catch (Throwable ignored) {}
            }
        });
    }

    private void toast(String msg) {
        mMain.post(() -> Toast.makeText(mCtx, msg, Toast.LENGTH_SHORT).show());
    }
}
