package com.craftstudio.cslauncher.friends.call;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Full-duplex 16 kHz mono IMA-ADPCM voice engine over Firebase Realtime Database SSE.
 *
 * <p>Uses the exact same 6-byte v2 header ({@code out[5] = 0x43}) and 60 ms batch size as
 * CS Launcher X &amp; Pro's ADPCM relay, so Plus ↔ Plus, Plus ↔ X, and Plus ↔ Pro all talk
 * seamlessly on both 64-bit and 32-bit Android devices with zero heavy native WebRTC dependency.</p>
 */
public final class CallAudioEngine {
    private static final String TAG = "CsCallAudio";
    private static final int SAMPLE_RATE = 16_000;
    private static final int FRAME_SAMPLES = 320; // 20 ms
    private static final int TX_BATCH_FRAMES = 3; // 60 ms (960 samples)

    private static final int[] INDEX_TABLE = {-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8};
    private static final int[] STEP_TABLE = {
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31,
            34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
            157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658,
            724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024,
            3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
            15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    };

    private static final class ImaState {
        int predictor;
        int stepIndex;
    }

    private final Context mContext;
    private final String mCallId;
    private final String mMyId;
    private final String mPeerId;
    private final FirebaseCallDb mDb;
    private final AtomicBoolean mRunning = new AtomicBoolean(false);
    private final ExecutorService mTxExec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cs-call-tx");
        t.setDaemon(true);
        return t;
    });

    private volatile boolean mMuted;
    private volatile boolean mSpeaker;
    @Nullable private AudioRecord mRecord;
    @Nullable private AudioTrack mTrack;
    @Nullable private AcousticEchoCanceler mAec;
    @Nullable private NoiseSuppressor mNs;
    @Nullable private FirebaseCallStream mRxStream;
    @Nullable private Thread mTxThread;
    private final ImaState mEncState = new ImaState();
    private final ImaState mDecState = new ImaState();

    public CallAudioEngine(@NonNull Context context, @NonNull String callId, @NonNull String myId,
                           @NonNull String peerId, @NonNull FirebaseCallDb db) {
        mContext = context.getApplicationContext();
        mCallId = callId;
        mMyId = myId;
        mPeerId = peerId;
        mDb = db;
    }

    @SuppressLint("MissingPermission")
    public void start() {
        if (!mRunning.compareAndSet(false, true)) return;
        configureAudioManager();

        final int batchSamples = FRAME_SAMPLES * TX_BATCH_FRAMES;
        try {
            int minRec = Math.max(
                    AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT),
                    batchSamples * 2
            );
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                mRecord = new AudioRecord.Builder()
                        .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                        .setAudioFormat(new AudioFormat.Builder()
                                .setSampleRate(SAMPLE_RATE)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                .build())
                        .setBufferSizeInBytes(minRec * 2)
                        .build();
            } else {
                mRecord = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minRec * 2);
            }
            if (mRecord.getState() == AudioRecord.STATE_INITIALIZED) {
                try {
                    if (AcousticEchoCanceler.isAvailable()) {
                        mAec = AcousticEchoCanceler.create(mRecord.getAudioSessionId());
                        if (mAec != null) mAec.setEnabled(true);
                    }
                    if (NoiseSuppressor.isAvailable()) {
                        mNs = NoiseSuppressor.create(mRecord.getAudioSessionId());
                        if (mNs != null) mNs.setEnabled(true);
                    }
                } catch (Throwable ignored) {}
                mRecord.startRecording();
            }
        } catch (Throwable t) {
            Log.w(TAG, "Mic init failed: " + t.getMessage());
        }

        try {
            int minPlay = Math.max(
                    AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT),
                    batchSamples * 2
            );
            AudioAttributes.Builder ab = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ab.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                mTrack = new AudioTrack.Builder()
                        .setAudioAttributes(ab.build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setSampleRate(SAMPLE_RATE)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build())
                        .setBufferSizeInBytes(minPlay * 2)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build();
            } else {
                mTrack = new AudioTrack(AudioManager.STREAM_VOICE_CALL, SAMPLE_RATE,
                        AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                        minPlay * 2, AudioTrack.MODE_STREAM);
            }
            if (mTrack.getState() == AudioTrack.STATE_INITIALIZED) {
                mTrack.play();
            }
        } catch (Throwable t) {
            Log.w(TAG, "AudioTrack init failed: " + t.getMessage());
        }

        final Set<String> seenKeys = Collections.synchronizedSet(new HashSet<>());
        final long startCutoffMs = System.currentTimeMillis() - 1500L;
        mRxStream = new FirebaseCallStream("CsCallAudioRx", mDb.peerAudioUrl(mCallId, mPeerId), ev -> {
            if (!mRunning.get() || !(ev.data instanceof JSONObject)) return;
            JSONObject obj = (JSONObject) ev.data;
            String path = ev.path == null ? "" : ev.path.replaceAll("^/+|/+$", "");
            if (path.isEmpty()) {
                List<String> keys = new ArrayList<>();
                Iterator<String> it = obj.keys();
                while (it.hasNext()) keys.add(it.next());
                Collections.sort(keys);
                for (String k : keys) {
                    consumeChunk(k, obj.optJSONObject(k), seenKeys, startCutoffMs);
                }
            } else {
                consumeChunk(path, obj, seenKeys, startCutoffMs);
            }
        });

        mTxThread = new Thread(() -> {
            short[] pcm = new short[batchSamples];
            while (mRunning.get()) {
                AudioRecord rec = mRecord;
                if (rec == null || rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    sleepQuiet(40);
                    continue;
                }
                int filled = 0;
                while (filled < pcm.length && mRunning.get()) {
                    int n = rec.read(pcm, filled, pcm.length - filled);
                    if (n <= 0) break;
                    filled += n;
                }
                if (filled > 0 && !mMuted) {
                    byte[] enc = encodeIma(pcm, filled, mEncState);
                    final String b64 = Base64.encodeToString(enc, Base64.NO_WRAP);
                    mTxExec.execute(() -> {
                        if (mRunning.get()) {
                            try { mDb.pushAudioChunk(mCallId, mMyId, b64); } catch (Throwable ignored) {}
                        }
                    });
                }
            }
        }, "cs-adpcm-tx");
        mTxThread.setDaemon(true);
        mTxThread.start();
    }

    private void consumeChunk(String key, @Nullable JSONObject obj, Set<String> seenKeys, long cutoffMs) {
        if (obj == null || !seenKeys.add(key)) return;
        FirebaseCallDb.AudioChunk chunk = FirebaseCallDb.parseAudioChunk(key, obj);
        if (chunk == null) return;
        if (chunk.ts > 0 && chunk.ts < cutoffMs) return;
        try {
            byte[] bytes = Base64.decode(chunk.dataB64, Base64.DEFAULT);
            short[] pcm = decodeIma(bytes, mDecState);
            AudioTrack tr = mTrack;
            if (pcm.length > 0 && tr != null && tr.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    tr.write(pcm, 0, pcm.length, AudioTrack.WRITE_NON_BLOCKING);
                } else {
                    tr.write(pcm, 0, pcm.length);
                }
            }
        } catch (Throwable ignored) {}
    }

    public void setMuted(boolean muted) {
        mMuted = muted;
    }

    public void setSpeaker(boolean speaker) {
        mSpeaker = speaker;
        AudioManager am = (AudioManager) mContext.getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            try {
                am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                am.setSpeakerphoneOn(speaker);
            } catch (Throwable ignored) {}
        }
    }

    private void configureAudioManager() {
        AudioManager am = (AudioManager) mContext.getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            try {
                am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                am.setSpeakerphoneOn(mSpeaker);
            } catch (Throwable ignored) {}
        }
    }

    public void stop() {
        if (!mRunning.compareAndSet(true, false)) return;
        try { if (mRxStream != null) mRxStream.close(); } catch (Throwable ignored) {}
        mRxStream = null;
        try { if (mAec != null) mAec.release(); } catch (Throwable ignored) {}
        mAec = null;
        try { if (mNs != null) mNs.release(); } catch (Throwable ignored) {}
        mNs = null;
        try { if (mRecord != null) { mRecord.stop(); mRecord.release(); } } catch (Throwable ignored) {}
        mRecord = null;
        try { if (mTrack != null) { mTrack.stop(); mTrack.release(); } } catch (Throwable ignored) {}
        mTrack = null;
        AudioManager am = (AudioManager) mContext.getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            try {
                am.setSpeakerphoneOn(false);
                am.setMode(AudioManager.MODE_NORMAL);
            } catch (Throwable ignored) {}
        }
        mTxExec.shutdownNow();
    }

    private static byte[] encodeIma(short[] samples, int len, ImaState st) {
        byte[] out = new byte[(len + 1) / 2 + 6];
        out[0] = (byte) (st.predictor & 0xFF);
        out[1] = (byte) ((st.predictor >> 8) & 0xFF);
        out[2] = (byte) st.stepIndex;
        out[3] = (byte) (len & 0xFF);
        out[4] = (byte) ((len >> 8) & 0xFF);
        out[5] = 0x43; // 'C' marker for 6-byte v2 header (matches CS Launcher X & Pro)
        int pred = st.predictor;
        int idx = st.stepIndex;
        for (int i = 0; i < len; i++) {
            int diff = samples[i] - pred;
            int sign = diff < 0 ? 8 : 0;
            if (diff < 0) diff = -diff;
            int step = STEP_TABLE[idx];
            int code = 0;
            int vpdiff = step >> 3;
            if (diff >= step) { code |= 4; diff -= step; vpdiff += step; }
            if (diff >= (step >> 1)) { code |= 2; diff -= (step >> 1); vpdiff += (step >> 1); }
            if (diff >= (step >> 2)) { code |= 1; vpdiff += (step >> 2); }
            pred = sign != 0 ? pred - vpdiff : pred + vpdiff;
            if (pred > 32767) pred = 32767;
            else if (pred < -32768) pred = -32768;
            int nib = code | sign;
            idx += INDEX_TABLE[nib];
            if (idx < 0) idx = 0;
            else if (idx > 88) idx = 88;
            int bi = 6 + (i >>> 1);
            if ((i & 1) == 0) out[bi] = (byte) (nib & 0x0F);
            else out[bi] = (byte) ((out[bi] & 0xFF) | ((nib & 0x0F) << 4));
        }
        st.predictor = pred;
        st.stepIndex = idx;
        return out;
    }

    private static short[] decodeIma(byte[] data, ImaState st) {
        if (data.length < 7) return new short[0];
        int pred = (data[0] & 0xFF) | (data[1] << 8);
        int idx = data[2] & 0xFF;
        if (idx > 88) idx = 88;
        int maxSamples = (data.length - 6) * 2;
        int rawCount = (data[3] & 0xFF) | ((data[4] & 0xFF) << 8);
        int count = (rawCount >= 1 && rawCount <= maxSamples) ? rawCount : maxSamples;
        short[] out = new short[count];
        for (int i = 0; i < count; i++) {
            int b = data[6 + (i >>> 1)] & 0xFF;
            int nib = (i & 1) == 0 ? (b & 0x0F) : ((b >>> 4) & 0x0F);
            int step = STEP_TABLE[idx];
            int vpdiff = step >> 3;
            if ((nib & 4) != 0) vpdiff += step;
            if ((nib & 2) != 0) vpdiff += step >> 1;
            if ((nib & 1) != 0) vpdiff += step >> 2;
            pred = (nib & 8) != 0 ? pred - vpdiff : pred + vpdiff;
            if (pred > 32767) pred = 32767;
            else if (pred < -32768) pred = -32768;
            idx += INDEX_TABLE[nib];
            if (idx < 0) idx = 0;
            else if (idx > 88) idx = 88;
            out[i] = (short) pred;
        }
        st.predictor = pred;
        st.stepIndex = idx;
        return out;
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }
}
