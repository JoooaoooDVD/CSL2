package com.craftstudio.cslauncher.record;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.craftstudio.cslauncher.R;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Clean in-game screen recorder for CS Launcher Plus.
 *
 * <p>Captures ONLY the dedicated Minecraft render surface ({@link SurfaceView} via
 * {@link PixelCopy} or {@link TextureView#getBitmap}) so on-screen touch controls never appear
 * in the recorded MP4. Optionally captures game/voice playback audio (via {@link MediaProjection}
 * on API 29+) and MONO microphone audio mixed into an AAC-LC track.</p>
 *
 * <p>Runs inside {@code android:process=":game"} alongside {@code GameActivity} so frame capture
 * needs no IPC.</p>
 */
public class CleanRecorderService extends Service {
    private static final String TAG = "CleanRecorder";
    private static final String CHANNEL_ID = "cs_plus_recorder";
    private static final int NOTIF_ID = 0x5C60;

    public static final String ACTION_START = "com.craftstudio.cslauncher.record.START";
    public static final String ACTION_START_VIDEO_ONLY = "com.craftstudio.cslauncher.record.START_VIDEO_ONLY";
    public static final String ACTION_PAUSE_RESUME = "com.craftstudio.cslauncher.record.PAUSE_RESUME";
    public static final String ACTION_STOP = "com.craftstudio.cslauncher.record.STOP";

    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";

    private static final int TARGET_FPS = 30;
    private static final int MAX_WIDTH = 1280;
    private static final int MAX_HEIGHT = 720;
    private static final int AUDIO_SAMPLE_RATE = 44100;
    private static final int AUDIO_CHANNELS = 2;
    private static final int AUDIO_BITRATE = 128_000;
    private static final int AUDIO_FRAMES_PER_CHUNK = 1024;

    public interface StateListener {
        void onRecordingStateChanged(boolean recording, boolean paused);
    }

    private static WeakReference<View> sTargetView = new WeakReference<>(null);
    private static WeakReference<StateListener> sListener = new WeakReference<>(null);
    private static volatile boolean sRecording = false;
    private static volatile boolean sPaused = false;

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final AtomicBoolean mStopRequested = new AtomicBoolean(false);
    private final Object mMuxerLock = new Object();

    @Nullable private MediaProjection mProjection;
    @Nullable private MediaProjection.Callback mProjectionCallback;
    @Nullable private Thread mWorkerThread;
    @Nullable private HandlerThread mPixelCopyThread;

    // Shared muxer state protected by mMuxerLock
    @Nullable private MediaMuxer mMuxer;
    private int mVideoTrack = -1;
    private int mAudioTrack = -1;
    private int mExpectedTracks = 1;
    private boolean mMuxerStarted = false;
    private long mLastVideoPtsUs = -1L;
    private long mLastAudioPtsUs = -1L;

    // Pause-aware monotonic clock
    private long mStartNs = 0L;
    private long mPausedAccumNs = 0L;
    private long mPauseStartedNs = 0L;

    @Nullable private File mPartFile;
    @Nullable private String mDisplayName;

    public static void setTargetView(@Nullable View view) {
        sTargetView = new WeakReference<>(view);
    }

    public static void setListener(@Nullable StateListener listener) {
        sListener = new WeakReference<>(listener);
    }

    public static boolean isRecording() {
        return sRecording;
    }

    public static boolean isPaused() {
        return sPaused;
    }

    public static void startWithProjection(@NonNull Context ctx, int resultCode, @NonNull Intent data) {
        Intent i = new Intent(ctx, CleanRecorderService.class);
        i.setAction(ACTION_START);
        i.putExtra(EXTRA_RESULT_CODE, resultCode);
        i.putExtra(EXTRA_RESULT_DATA, data);
        ContextCompat.startForegroundService(ctx, i);
    }

    public static void startVideoOnly(@NonNull Context ctx) {
        Intent i = new Intent(ctx, CleanRecorderService.class);
        i.setAction(ACTION_START_VIDEO_ONLY);
        ContextCompat.startForegroundService(ctx, i);
    }

    public static void stop(@NonNull Context ctx) {
        if (!sRecording) return;
        Intent i = new Intent(ctx, CleanRecorderService.class);
        i.setAction(ACTION_STOP);
        try {
            ctx.startService(i);
        } catch (Throwable t) {
            Log.w(TAG, "stop startService failed", t);
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            requestStop();
            return START_NOT_STICKY;
        }
        if (ACTION_PAUSE_RESUME.equals(action)) {
            togglePause();
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action) || ACTION_START_VIDEO_ONLY.equals(action)) {
            if (sRecording) {
                return START_NOT_STICKY;
            }
            boolean hasProj = ACTION_START.equals(action)
                    && intent != null
                    && intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) == Activity.RESULT_OK
                    && intent.getParcelableExtra(EXTRA_RESULT_DATA) != null
                    && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
            boolean hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED;

            startForegroundTyped(hasProj, hasMic);

            if (hasProj && intent != null) {
                int code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
                Intent data = intent.getParcelableExtra(EXTRA_RESULT_DATA);
                if (data != null) {
                    try {
                        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
                        if (mpm != null) {
                            mProjection = mpm.getMediaProjection(code, data);
                            if (mProjection != null) {
                                mProjectionCallback = new MediaProjection.Callback() {
                                    @Override
                                    public void onStop() {
                                        Log.i(TAG, "MediaProjection stopped by system");
                                        requestStop();
                                    }
                                };
                                mProjection.registerCallback(mProjectionCallback, mMain);
                            }
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "Failed to obtain MediaProjection, falling back to video/mic", t);
                        mProjection = null;
                    }
                }
            }

            beginRecording(hasMic);
            return START_NOT_STICKY;
        }
        return START_NOT_STICKY;
    }

    private void startForegroundTyped(boolean withProjection, boolean withMic) {
        ensureChannel();
        Notification notif = buildNotification(false);
        int type = 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (withProjection) {
                type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            }
            if (withMic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            }
            if (!withProjection && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
            }
        }
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, notif, type);
        } catch (Throwable t) {
            Log.w(TAG, "startForeground typed=" + type + " failed, retrying minimal", t);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !withProjection) {
                    ServiceCompat.startForeground(this, NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                } else {
                    startForeground(NOTIF_ID, notif);
                }
            } catch (Throwable t2) {
                Log.e(TAG, "startForeground fallback failed", t2);
            }
        }
    }

    private void beginRecording(boolean allowMic) {
        View target = sTargetView.get();
        if (target == null || target.getWidth() < 16 || target.getHeight() < 16) {
            toast(getString(R.string.rec_failed_fmt, "game surface not ready"));
            stopSelfSafely();
            return;
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            toast(getString(R.string.rec_failed_fmt, "requires Android 7.0+"));
            stopSelfSafely();
            return;
        }

        final int[] dims = computeOutputSize(target.getWidth(), target.getHeight());
        final int outW = dims[0];
        final int outH = dims[1];

        mStopRequested.set(false);
        sPaused = false;
        sRecording = true;
        mStartNs = System.nanoTime();
        mPausedAccumNs = 0L;
        mPauseStartedNs = 0L;
        mVideoTrack = -1;
        mAudioTrack = -1;
        mMuxerStarted = false;
        mLastVideoPtsUs = -1L;
        mLastAudioPtsUs = -1L;
        notifyListener();
        toast(getString(R.string.rec_started));

        mWorkerThread = new Thread(() -> runSession(outW, outH, allowMic), "cs-clean-recorder");
        mWorkerThread.start();
    }

    private void runSession(int outW, int outH, boolean allowMic) {
        MediaCodec videoCodec = null;
        Surface inputSurface = null;
        MediaCodec audioCodec = null;
        AudioRecord playbackRec = null;
        AudioRecord micRec = null;
        Thread audioThread = null;
        AtomicBoolean audioDone = new AtomicBoolean(false);
        Bitmap frameBmp = null;

        try {
            File baseDir = getExternalFilesDir(Environment.DIRECTORY_MOVIES);
            if (baseDir == null) baseDir = new File(getFilesDir(), "movies");
            //noinspection ResultOfMethodCallIgnored
            baseDir.mkdirs();
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            mDisplayName = "CSPlus_" + stamp + ".mp4";
            mPartFile = new File(baseDir, mDisplayName + ".part");

            mMuxer = new MediaMuxer(mPartFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            // Try to set up audio (game/voice playback + mono mic)
            playbackRec = tryCreatePlaybackCapture();
            micRec = allowMic ? tryCreateMicCapture() : null;
            boolean wantAudio = (playbackRec != null || micRec != null);
            if (wantAudio) {
                try {
                    audioCodec = createAacEncoder();
                    mExpectedTracks = 2;
                } catch (Throwable t) {
                    Log.w(TAG, "AAC encoder init failed, recording video only", t);
                    releaseAudioRecord(playbackRec);
                    releaseAudioRecord(micRec);
                    playbackRec = null;
                    micRec = null;
                    audioCodec = null;
                    mExpectedTracks = 1;
                }
            } else {
                mExpectedTracks = 1;
            }

            // Video encoder
            videoCodec = createAvcEncoder(outW, outH);
            inputSurface = videoCodec.createInputSurface();
            videoCodec.start();

            if (audioCodec != null) {
                audioCodec.start();
                final MediaCodec aCodec = audioCodec;
                final AudioRecord pRec = playbackRec;
                final AudioRecord mRec = micRec;
                audioThread = new Thread(() -> runAudioLoop(aCodec, pRec, mRec, audioDone), "cs-clean-rec-audio");
                audioThread.start();
            }

            mPixelCopyThread = new HandlerThread("cs-clean-pixelcopy");
            mPixelCopyThread.start();
            Handler copyHandler = new Handler(mPixelCopyThread.getLooper());

            frameBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
            Rect dstRect = new Rect(0, 0, outW, outH);
            MediaCodec.BufferInfo vInfo = new MediaCodec.BufferInfo();
            final long frameIntervalNs = 1_000_000_000L / TARGET_FPS;
            long nextFrameNs = System.nanoTime();

            while (!mStopRequested.get()) {
                drainVideo(videoCodec, vInfo, false);

                if (sPaused) {
                    sleepQuiet(40);
                    nextFrameNs = System.nanoTime();
                    continue;
                }

                View view = sTargetView.get();
                if (view != null && view.getWidth() > 0 && view.getHeight() > 0) {
                    boolean gotFrame = captureCleanFrame(view, frameBmp, copyHandler);
                    if (gotFrame) {
                        Canvas c = null;
                        try {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                c = inputSurface.lockHardwareCanvas();
                            } else {
                                c = inputSurface.lockCanvas(null);
                            }
                            if (c != null) {
                                c.drawColor(Color.BLACK);
                                c.drawBitmap(frameBmp, null, dstRect, null);
                            }
                        } catch (Throwable t) {
                            Log.w(TAG, "Canvas draw failed", t);
                        } finally {
                            if (c != null) {
                                try { inputSurface.unlockCanvasAndPost(c); } catch (Throwable ignored) {}
                            }
                        }
                    }
                }

                drainVideo(videoCodec, vInfo, false);

                nextFrameNs += frameIntervalNs;
                long sleepNs = nextFrameNs - System.nanoTime();
                if (sleepNs > 2_000_000L) {
                    sleepQuiet(sleepNs / 1_000_000L);
                } else if (sleepNs < -frameIntervalNs * 3) {
                    nextFrameNs = System.nanoTime();
                }
            }

            // Signal EOS on video encoder and drain
            try { videoCodec.signalEndOfInputStream(); } catch (Throwable ignored) {}
            drainVideo(videoCodec, vInfo, true);

            if (audioThread != null) {
                try { audioThread.join(3000); } catch (InterruptedException ignored) {}
            }
        } catch (Throwable t) {
            Log.e(TAG, "Recording session failed", t);
            final String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            toast(getString(R.string.rec_failed_fmt, msg));
            deleteQuiet(mPartFile);
            mPartFile = null;
        } finally {
            releaseAudioRecord(playbackRec);
            releaseAudioRecord(micRec);
            if (videoCodec != null) {
                try { videoCodec.stop(); } catch (Throwable ignored) {}
                try { videoCodec.release(); } catch (Throwable ignored) {}
            }
            if (inputSurface != null) {
                try { inputSurface.release(); } catch (Throwable ignored) {}
            }
            if (audioCodec != null) {
                try { audioCodec.stop(); } catch (Throwable ignored) {}
                try { audioCodec.release(); } catch (Throwable ignored) {}
            }
            if (frameBmp != null && !frameBmp.isRecycled()) {
                frameBmp.recycle();
            }
            if (mPixelCopyThread != null) {
                try { mPixelCopyThread.quitSafely(); } catch (Throwable ignored) {}
                mPixelCopyThread = null;
            }
            boolean muxerOk = false;
            synchronized (mMuxerLock) {
                if (mMuxer != null) {
                    if (mMuxerStarted) {
                        try { mMuxer.stop(); muxerOk = true; } catch (Throwable t) { Log.w(TAG, "muxer stop failed", t); }
                    }
                    try { mMuxer.release(); } catch (Throwable ignored) {}
                    mMuxer = null;
                }
                mMuxerStarted = false;
            }

            if (muxerOk && mPartFile != null && mPartFile.exists() && mPartFile.length() > 0) {
                String saved = finalizeOutput(mPartFile, mDisplayName == null ? "CSPlus_recording.mp4" : mDisplayName);
                toast(saved != null ? getString(R.string.rec_stopped_fmt, saved) : getString(R.string.rec_stopped));
            } else {
                deleteQuiet(mPartFile);
            }
            mPartFile = null;

            releaseProjection();
            sRecording = false;
            sPaused = false;
            notifyListener();
            stopSelfSafely();
        }
    }

    private boolean captureCleanFrame(@NonNull View view, @NonNull Bitmap dst, @NonNull Handler copyHandler) {
        try {
            if (view instanceof TextureView) {
                TextureView tv = (TextureView) view;
                if (!tv.isAvailable()) return false;
                Bitmap bmp = tv.getBitmap(dst);
                return bmp != null;
            }
            if (view instanceof SurfaceView && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                SurfaceView sv = (SurfaceView) view;
                if (sv.getHolder() == null || sv.getHolder().getSurface() == null || !sv.getHolder().getSurface().isValid()) {
                    return false;
                }
                final boolean[] ok = {false};
                final CountDownLatch latch = new CountDownLatch(1);
                PixelCopy.request(sv, dst, copyResult -> {
                    ok[0] = (copyResult == PixelCopy.SUCCESS);
                    latch.countDown();
                }, copyHandler);
                latch.await(220, TimeUnit.MILLISECONDS);
                return ok[0];
            }
        } catch (Throwable t) {
            Log.w(TAG, "captureCleanFrame failed", t);
        }
        return false;
    }

    private void drainVideo(@NonNull MediaCodec codec, @NonNull MediaCodec.BufferInfo info, boolean eos) {
        final long timeoutUs = eos ? 10_000L : 0L;
        int idle = 0;
        while (true) {
            int idx;
            try {
                idx = codec.dequeueOutputBuffer(info, timeoutUs);
            } catch (Throwable t) {
                break;
            }
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!eos || ++idle > 40) break;
            } else if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat fmt = codec.getOutputFormat();
                synchronized (mMuxerLock) {
                    if (mMuxer != null && mVideoTrack < 0) {
                        mVideoTrack = mMuxer.addTrack(fmt);
                        maybeStartMuxerLocked();
                    }
                }
            } else if (idx >= 0) {
                ByteBuffer buf = codec.getOutputBuffer(idx);
                if (buf != null && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    long ptsUs = monotonicNowUs();
                    synchronized (mMuxerLock) {
                        if (mMuxerStarted && mMuxer != null && mVideoTrack >= 0) {
                            if (ptsUs <= mLastVideoPtsUs) ptsUs = mLastVideoPtsUs + 1L;
                            mLastVideoPtsUs = ptsUs;
                            info.presentationTimeUs = ptsUs;
                            buf.position(info.offset);
                            buf.limit(info.offset + info.size);
                            try { mMuxer.writeSampleData(mVideoTrack, buf, info); } catch (Throwable ignored) {}
                        }
                    }
                }
                codec.releaseOutputBuffer(idx, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            } else {
                break;
            }
        }
    }

    private void runAudioLoop(
            @NonNull MediaCodec aCodec,
            @Nullable AudioRecord playbackRec,
            @Nullable AudioRecord micRec,
            @NonNull AtomicBoolean done
    ) {
        final int stereoShorts = AUDIO_FRAMES_PER_CHUNK * AUDIO_CHANNELS;
        final short[] playBuf = new short[stereoShorts];
        final short[] micBuf = new short[AUDIO_FRAMES_PER_CHUNK]; // MONO mic
        final byte[] mixBytes = new byte[stereoShorts * 2];
        MediaCodec.BufferInfo aInfo = new MediaCodec.BufferInfo();

        if (playbackRec != null) {
            try { playbackRec.startRecording(); } catch (Throwable t) { Log.w(TAG, "playback startRecording failed", t); playbackRec = null; }
        }
        if (micRec != null) {
            try { micRec.startRecording(); } catch (Throwable t) { Log.w(TAG, "mic startRecording failed", t); micRec = null; }
        }

        try {
            while (!mStopRequested.get()) {
                drainAudio(aCodec, aInfo, false);
                if (sPaused) {
                    sleepQuiet(30);
                    continue;
                }

                int playRead = 0;
                int micRead = 0;
                if (playbackRec != null) {
                    try { playRead = playbackRec.read(playBuf, 0, stereoShorts); } catch (Throwable ignored) { playRead = 0; }
                }
                if (micRec != null) {
                    try { micRead = micRec.read(micBuf, 0, AUDIO_FRAMES_PER_CHUNK); } catch (Throwable ignored) { micRead = 0; }
                }
                int frames = Math.max(playRead > 0 ? playRead / 2 : 0, Math.max(micRead, 0));
                if (frames <= 0) {
                    sleepQuiet(10);
                    continue;
                }
                if (frames > AUDIO_FRAMES_PER_CHUNK) frames = AUDIO_FRAMES_PER_CHUNK;

                ByteBuffer wrap = ByteBuffer.wrap(mixBytes).order(ByteOrder.LITTLE_ENDIAN);
                wrap.clear();
                for (int i = 0; i < frames; i++) {
                    int pL = (playRead > i * 2) ? playBuf[i * 2] : 0;
                    int pR = (playRead > i * 2 + 1) ? playBuf[i * 2 + 1] : pL;
                    int m = (micRead > i) ? micBuf[i] : 0;
                    int l = clamp16(pL + m);
                    int r = clamp16(pR + m);
                    wrap.putShort((short) l);
                    wrap.putShort((short) r);
                }

                int inIdx = aCodec.dequeueInputBuffer(5_000L);
                if (inIdx >= 0) {
                    ByteBuffer inBuf = aCodec.getInputBuffer(inIdx);
                    if (inBuf != null) {
                        inBuf.clear();
                        int nBytes = Math.min(inBuf.remaining(), frames * 4);
                        inBuf.put(mixBytes, 0, nBytes);
                        aCodec.queueInputBuffer(inIdx, 0, nBytes, monotonicNowUs(), 0);
                    }
                }
                drainAudio(aCodec, aInfo, false);
            }

            // Signal audio EOS
            int inIdx = aCodec.dequeueInputBuffer(10_000L);
            if (inIdx >= 0) {
                aCodec.queueInputBuffer(inIdx, 0, 0, monotonicNowUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            }
            drainAudio(aCodec, aInfo, true);
        } catch (Throwable t) {
            Log.w(TAG, "Audio loop ended with error", t);
        } finally {
            done.set(true);
        }
    }

    private void drainAudio(@NonNull MediaCodec codec, @NonNull MediaCodec.BufferInfo info, boolean eos) {
        final long timeoutUs = eos ? 10_000L : 0L;
        int idle = 0;
        while (true) {
            int idx;
            try {
                idx = codec.dequeueOutputBuffer(info, timeoutUs);
            } catch (Throwable t) {
                break;
            }
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!eos || ++idle > 30) break;
            } else if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat fmt = codec.getOutputFormat();
                synchronized (mMuxerLock) {
                    if (mMuxer != null && mAudioTrack < 0) {
                        mAudioTrack = mMuxer.addTrack(fmt);
                        maybeStartMuxerLocked();
                    }
                }
            } else if (idx >= 0) {
                ByteBuffer buf = codec.getOutputBuffer(idx);
                if (buf != null && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    long ptsUs = monotonicNowUs();
                    synchronized (mMuxerLock) {
                        if (mMuxerStarted && mMuxer != null && mAudioTrack >= 0) {
                            if (ptsUs <= mLastAudioPtsUs) ptsUs = mLastAudioPtsUs + 1L;
                            mLastAudioPtsUs = ptsUs;
                            info.presentationTimeUs = ptsUs;
                            buf.position(info.offset);
                            buf.limit(info.offset + info.size);
                            try { mMuxer.writeSampleData(mAudioTrack, buf, info); } catch (Throwable ignored) {}
                        }
                    }
                }
                codec.releaseOutputBuffer(idx, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            } else {
                break;
            }
        }
    }

    private void maybeStartMuxerLocked() {
        if (mMuxerStarted || mMuxer == null) return;
        int ready = (mVideoTrack >= 0 ? 1 : 0) + (mAudioTrack >= 0 ? 1 : 0);
        if (ready >= mExpectedTracks) {
            try {
                mMuxer.start();
                mMuxerStarted = true;
            } catch (Throwable t) {
                Log.e(TAG, "muxer start failed", t);
            }
        }
    }

    private MediaCodec createAvcEncoder(int width, int height) throws Exception {
        MediaFormat fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        int bitrate = Math.max(4_000_000, Math.min(8_000_000, width * height * 6));
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, TARGET_FPS);
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        MediaCodec codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        return codec;
    }

    private MediaCodec createAacEncoder() throws Exception {
        MediaFormat fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, AUDIO_SAMPLE_RATE, AUDIO_CHANNELS);
        fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE);
        fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, AUDIO_FRAMES_PER_CHUNK * AUDIO_CHANNELS * 4);
        MediaCodec codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        return codec;
    }

    @SuppressLint("MissingPermission")
    @Nullable
    private AudioRecord tryCreatePlaybackCapture() {
        if (mProjection == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null;
        AudioRecord rec = buildPlaybackRecord(true);
        if (rec == null) rec = buildPlaybackRecord(false);
        return rec;
    }

    @RequiresApi(api = Build.VERSION_CODES.Q)
    @SuppressLint("MissingPermission")
    @Nullable
    private AudioRecord buildPlaybackRecord(boolean includeVoice) {
        try {
            AudioPlaybackCaptureConfiguration.Builder cfgBuilder = new AudioPlaybackCaptureConfiguration.Builder(mProjection)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN);
            if (includeVoice) {
                cfgBuilder.addMatchingUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .addMatchingUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING);
            }
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(AUDIO_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build();
            int minBuf = Math.max(
                    AudioRecord.getMinBufferSize(AUDIO_SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT) * 2,
                    AUDIO_FRAMES_PER_CHUNK * AUDIO_CHANNELS * 4
            );
            AudioRecord rec = new AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(minBuf)
                    .setAudioPlaybackCaptureConfig(cfgBuilder.build())
                    .build();
            if (rec.getState() == AudioRecord.STATE_INITIALIZED) return rec;
            rec.release();
        } catch (Throwable t) {
            Log.w(TAG, "Playback capture init failed (includeVoice=" + includeVoice + ")", t);
        }
        return null;
    }

    @SuppressLint("MissingPermission")
    @Nullable
    private AudioRecord tryCreateMicCapture() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        int minBuf = Math.max(
                AudioRecord.getMinBufferSize(AUDIO_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2,
                AUDIO_FRAMES_PER_CHUNK * 4
        );
        int[] sources = {MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_RECOGNITION};
        for (int src : sources) {
            try {
                AudioRecord rec = new AudioRecord(
                        src,
                        AUDIO_SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf
                );
                if (rec.getState() == AudioRecord.STATE_INITIALIZED) return rec;
                rec.release();
            } catch (Throwable t) {
                Log.w(TAG, "Mic init failed for source " + src, t);
            }
        }
        return null;
    }

    @Nullable
    private String finalizeOutput(@NonNull File partFile, @NonNull String displayName) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ContentResolver cr = getContentResolver();
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Video.Media.DISPLAY_NAME, displayName);
                cv.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                cv.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/CS Launcher Plus");
                cv.put(MediaStore.Video.Media.IS_PENDING, 1);
                Uri uri = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (FileInputStream in = new FileInputStream(partFile);
                         OutputStream out = cr.openOutputStream(uri)) {
                        if (out != null) {
                            byte[] buf = new byte[64 * 1024];
                            int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                            out.flush();
                        }
                    }
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Video.Media.IS_PENDING, 0);
                    cr.update(uri, done, null, null);
                    deleteQuiet(partFile);
                    return "Movies/CS Launcher Plus/" + displayName;
                }
            } catch (Throwable t) {
                Log.w(TAG, "MediaStore publish failed, keeping app Movies copy", t);
            }
        }
        File outFile = new File(partFile.getParentFile(), displayName);
        if (partFile.renameTo(outFile)) {
            return outFile.getAbsolutePath();
        }
        return partFile.getAbsolutePath();
    }

    private void togglePause() {
        if (!sRecording) return;
        if (!sPaused) {
            sPaused = true;
            mPauseStartedNs = System.nanoTime();
        } else {
            if (mPauseStartedNs > 0L) {
                mPausedAccumNs += (System.nanoTime() - mPauseStartedNs);
                mPauseStartedNs = 0L;
            }
            sPaused = false;
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification(sPaused));
        notifyListener();
    }

    private void requestStop() {
        mStopRequested.set(true);
    }

    private long monotonicNowUs() {
        long now = System.nanoTime();
        long pausedExtra = sPaused && mPauseStartedNs > 0L ? (now - mPauseStartedNs) : 0L;
        long elapsed = now - mStartNs - mPausedAccumNs - pausedExtra;
        return Math.max(0L, elapsed / 1000L);
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.rec_notif_channel),
                    NotificationManager.IMPORTANCE_LOW
            );
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(boolean paused) {
        int piFlags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;

        Intent pauseIntent = new Intent(this, CleanRecorderService.class).setAction(ACTION_PAUSE_RESUME);
        PendingIntent pausePi = PendingIntent.getService(this, 1, pauseIntent, piFlags);

        Intent stopIntent = new Intent(this, CleanRecorderService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 2, stopIntent, piFlags);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_gm_record)
                .setContentTitle(getString(R.string.rec_notif_title))
                .setContentText(getString(paused ? R.string.rec_notif_paused : R.string.rec_notif_recording))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, getString(paused ? R.string.rec_action_resume : R.string.rec_action_pause), pausePi)
                .addAction(0, getString(R.string.rec_action_stop), stopPi)
                .build();
    }

    private void releaseProjection() {
        if (mProjection != null) {
            try {
                if (mProjectionCallback != null) mProjection.unregisterCallback(mProjectionCallback);
            } catch (Throwable ignored) {}
            try { mProjection.stop(); } catch (Throwable ignored) {}
            mProjection = null;
            mProjectionCallback = null;
        }
    }

    private void stopSelfSafely() {
        try { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE); } catch (Throwable ignored) {}
        try { stopSelf(); } catch (Throwable ignored) {}
    }

    private void notifyListener() {
        StateListener l = sListener.get();
        if (l != null) {
            final boolean rec = sRecording;
            final boolean paused = sPaused;
            mMain.post(() -> l.onRecordingStateChanged(rec, paused));
        }
    }

    private void toast(@NonNull String msg) {
        mMain.post(() -> Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_LONG).show());
    }

    private static int[] computeOutputSize(int srcW, int srcH) {
        float scale = Math.min(1f, Math.min((float) MAX_WIDTH / srcW, (float) MAX_HEIGHT / srcH));
        int w = Math.max(16, (Math.round(srcW * scale) / 16) * 16);
        int h = Math.max(16, (Math.round(srcH * scale) / 16) * 16);
        return new int[]{w, h};
    }

    private static int clamp16(int v) {
        if (v > 32767) return 32767;
        if (v < -32768) return -32768;
        return v;
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    private static void releaseAudioRecord(@Nullable AudioRecord r) {
        if (r == null) return;
        try { r.stop(); } catch (Throwable ignored) {}
        try { r.release(); } catch (Throwable ignored) {}
    }

    private static void deleteQuiet(@Nullable File f) {
        if (f != null && f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    @Override
    public void onDestroy() {
        mStopRequested.set(true);
        releaseProjection();
        super.onDestroy();
    }
}
