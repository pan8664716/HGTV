// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.kernel.ijk;

import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Surface;

import com.hgtv.star.player.api.BufferProfile;
import com.hgtv.star.player.api.ContentType;
import com.hgtv.star.player.api.DecoderMode;
import com.hgtv.star.player.api.KernelError;
import com.hgtv.star.player.api.KernelErrorCode;
import com.hgtv.star.player.api.KernelHttpHeaders;
import com.hgtv.star.player.api.KernelListener;
import com.hgtv.star.player.api.KernelState;
import com.hgtv.star.player.api.KernelStreamProvider;
import com.hgtv.star.player.api.PlaybackSource;
import com.hgtv.star.player.api.PlayerApi;
import com.hgtv.star.player.api.PlayerKernel;
import com.hgtv.star.player.api.PlayerKernelConfig;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

import tv.danmaku.ijk.media.player.IMediaPlayer;
import tv.danmaku.ijk.media.player.IjkMediaMeta;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;
import tv.danmaku.ijk.media.player.MediaInfo;
import tv.danmaku.ijk.media.player.misc.IMediaDataSource;

/**
 * IJKPlayer 统一内核实现。
 *
 * <p>关键优化：</p>
 * <ul>
 *   <li>通过 {@link IMediaDataSource} 直接复用宿主的 {@link KernelStreamProvider}（512KB 分块缓存），
 *       消除加密片源本地 HTTP 代理往返与 Socket 重连延迟；</li>
 *   <li>移除内核内无 Surface 预备硬解导致的竞争逻辑，手机双 TextureView / TV 单 SurfaceView 均交由宿主统一调度；</li>
 *   <li>仅在倍速偏离 1.0x 时启用 {@code soundtouch}，避免默认倍速下暂停恢复锁死音频/视频同步时钟；</li>
 *   <li>按 {@link BufferProfile} 分档配置缓冲与快速探测参数，并上报真实编码/解码器与出画帧心跳。</li>
 * </ul>
 */
public final class IjkPlaybackKernel implements PlayerKernel {
    private static final long PROBE_SIZE_BYTES = 1024L * 1024L;
    private static final long ANALYZE_DURATION_US = 1_500_000L;
    private static final long FRAME_PROBE_INTERVAL_MS = 500L;

    private static final ExecutorService RELEASE_EXECUTOR = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread thread = new Thread(r, "hgtv-ijk-release");
            thread.setDaemon(true);
            return thread;
        }
    });

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());

    private PlayerKernelConfig config;
    private KernelListener listener;
    private IjkMediaPlayer player;
    private PlaybackSource source;
    private int state = KernelState.IDLE;
    private boolean playWhenReady;
    private boolean prepared;
    /** 当前实例已经 reset 过，下一次 prepare 不必再 reset。 */
    private boolean nativeResetDone;
    private boolean playingStarted;
    private boolean starting;
    private boolean released;
    private boolean firstFrameDispatched;
    private int firstFramePollToken;
    private int frameProbeToken;
    private long pendingSeekMs;
    private long durationMs;
    private long lastReportedPositionMs = -1L;
    private int videoWidth;
    private int videoHeight;
    private int videoRotationDegrees;
    private float speed = 1f;
    private float appliedSpeed = 1f;
    private float volume = 1f;
    private int scalingMode;
    private boolean audioFocusEnabled = true;
    private boolean wakeLockEnabled = true;
    private Surface surface;
    private PowerManager.WakeLock wakeLock;
    private AudioManager audioManager;
    private AudioManager.OnAudioFocusChangeListener focusListener;
    private boolean resumeOnFocusGain;
    private KernelError lastError;

    public IjkPlaybackKernel(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public void initialize(PlayerKernelConfig config, KernelListener listener) {
        this.config = config != null ? config : PlayerKernelConfig.builder().build();
        this.listener = listener;
        this.nativeResetDone = false;
        this.audioFocusEnabled = this.config.audioFocus();
        this.wakeLockEnabled = this.config.wakeLock();
        try {
            IjkMediaPlayer.loadLibrariesOnce(null);
        } catch (Throwable problem) {
            report(KernelErrorCode.KERNEL_INIT_FAILED, "IJK native 库加载失败", problem);
            throw new RuntimeException(problem);
        }
    }

    @Override
    public void setSurface(Surface surface) {
        Surface valid = (surface != null && surface.isValid()) ? surface : null;
        if (valid != null && this.surface == valid) {
            return;
        }
        this.surface = valid;
        if (!released && player != null) {
            try {
                player.setSurface(valid);
            } catch (Throwable problem) {
                report(KernelErrorCode.KERNEL_INTERNAL, "IJK 设置画面失败", problem);
            }
        }
    }

    @Override
    public void clearSurface() {
        this.surface = null;
        if (player != null) {
            try {
                player.setSurface(null);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public boolean isLooping() {
        IjkMediaPlayer current = player;
        return current != null && current.isLooping();
    }

    @Override
    public void setSource(PlaybackSource source) {
        // 宿主 applySource 的顺序是 stop() -> setSource() -> prepare()。
        // stop() 已经 reset 过 native 实例，这里再 reset 一次只会放大
        // Surface 窗口竞争；只有“没有先 stop”的调用才需要补一次。
        if (prepared || state != KernelState.IDLE || player == null) {
            stopInternal(false);
        }
        this.source = source;
        this.pendingSeekMs = source != null ? Math.max(0L, source.startPositionMs()) : 0L;
        this.durationMs = 0L;
        this.lastReportedPositionMs = -1L;
        this.videoWidth = 0;
        this.videoHeight = 0;
        this.videoRotationDegrees = 0;
        this.firstFrameDispatched = false;
        this.lastError = null;
        setState(KernelState.IDLE);
    }

    /** 由宿主按机型形态统一协调（手机双 TextureView 备播 / TV 单实例快速切换），不在内核内暗自预开无 Surface 实例。 */
    @Override
    public boolean supportsSeamlessNext() {
        return false;
    }

    @Override
    public void prepare() {
        if (released || source == null) {
            fail(KernelErrorCode.PLAYER_UNKNOWN, "IJK 没有片源");
            return;
        }
        if (ContentType.DASH.equals(source.contentType())) {
            fail(KernelErrorCode.PLAYER_MANIFEST_UNSUPPORTED, "IJK 不支持 DASH");
            return;
        }
        KernelStreamProvider provider = source.streamProvider();
        if (provider == null && source.uri() != null && source.uri().startsWith("hgtv://")) {
            fail(KernelErrorCode.PLAYER_UNSUPPORTED, "IJK 需要流提供者或明文 URL");
            return;
        }
        IjkMediaPlayer current = ensurePlayer();
        try {
            if (!nativeResetDone) {
                current.reset();
            }
            nativeResetDone = false;
            appliedSpeed = 1f;
            playingStarted = false;
            bindListeners(current);
            applyOptions(current, pendingSeekMs);
            if (provider != null) {
                current.setDataSource(new StreamMediaDataSource(provider));
            } else {
                Map<String, String> headers = buildHeaders(source);
                current.setDataSource(source.uri(), headers);
            }
            current.setSurface(surface);
            current.setVolume(volume, volume);
            current.setScreenOnWhilePlaying(true);
            if (wakeLockEnabled) {
                current.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK);
            }
            current.prepareAsync();
            setState(KernelState.BUFFERING);
        } catch (Throwable problem) {
            fail(KernelErrorCode.PLAYER_IO_UNSPECIFIED, "IJK 打开片源失败", problem);
        }
    }

    @Override
    public void play() {
        setPlayWhenReady(true);
    }

    @Override
    public void pause() {
        setPlayWhenReady(false);
    }

    @Override
    public void stop() {
        stopInternal(true);
    }

    @Override
    public void release() {
        if (released) {
            return;
        }
        released = true;
        stopInternal(false);
        final IjkMediaPlayer dying = player;
        player = null;
        if (dying != null) {
            // native release 必须有界同步完成：TextureView 的窗口连接随
            // native 释放才断开。异步释放时，换解码模式重建的新候选会在
            // 窗口仍被旧实例占用时 configure → nativeWindowConnect -22 →
            // 解码线程异常死循环（真机 18:36/18:45 实证：configure_surface
            // 失败 + dequeueOutputBuffer 每 1.1s 异常、本集画面冻结）。
            // 同步释放保证「先断窗、后建新」；超时上限兜底避免卡死主线程。
            java.util.concurrent.Future<?> done = RELEASE_EXECUTOR.submit(new Runnable() {
                @Override
                public void run() {
                    try {
                        dying.release();
                    } catch (Throwable ignored) {
                    }
                }
            });
            try {
                done.get(800, TimeUnit.MILLISECONDS);
            } catch (Throwable ignored) {
                // 超时则释放继续在守护线程收尾，主线程不再等待。
            }
        }
        main.removeCallbacksAndMessages(null);
        releaseWake();
        abandonAudioFocus();
        if (listener != null) {
            listener.onReleased();
        }
        listener = null;
        config = null;
        surface = null;
    }

    @Override
    public void seekTo(long positionMs) {
        long target = Math.max(0L, positionMs);
        if (prepared && player != null) {
            try {
                player.seekTo(target);
                if (state == KernelState.ENDED) {
                    setState(KernelState.READY);
                }
            } catch (Throwable problem) {
                report(KernelErrorCode.KERNEL_INTERNAL, "IJK seek 失败", problem);
            }
            // 只有真正发起 seek 才上报跳变：延迟路径（未 prepared）把 target 暂存
            // 到 pendingSeekMs，此时画面还在旧位置，立即上报会让进度条先跳到
            // 目标、IJK keyframe seek 落盘后再跳一次。延迟 seek 由 onPrepared 里
            // 的补偿 seek 与位置采样自然收敛。
            if (listener != null) {
                listener.onPositionDiscontinuity(target);
            }
        } else {
            pendingSeekMs = target;
        }
    }

    @Override
    public void setPlayWhenReady(boolean playWhenReady) {
        if (this.playWhenReady == playWhenReady) {
            if (playWhenReady && prepared && state != KernelState.ERROR && !playingStarted) {
                startPlayback();
            }
            return;
        }
        this.playWhenReady = playWhenReady;
        if (listener != null) {
            listener.onPlayWhenReadyChanged(playWhenReady);
        }
        if (playWhenReady) {
            startPlayback();
        } else {
            pausePlayback();
        }
    }

    @Override
    public boolean getPlayWhenReady() {
        return playWhenReady;
    }

    @Override
    public void setVolume(float volume) {
        this.volume = Math.max(0f, Math.min(1f, volume));
        if (player != null) {
            try {
                player.setVolume(this.volume, this.volume);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public float getVolume() {
        return volume;
    }

    @Override
    public void setSpeed(float speed) {
        if (speed <= 0f) {
            return;
        }
        float clamped = Math.max(0.25f, Math.min(4f, speed));
        if (Math.abs(this.speed - clamped) < 0.005f) {
            return;
        }
        this.speed = clamped;
        if (prepared && playWhenReady && player != null) {
            applySpeedIfNeeded(player);
        }
        if (listener != null) {
            listener.onSpeedChanged(this.speed);
        }
    }

    @Override
    public float getSpeed() {
        return speed;
    }

    @Override
    public void setAudioFocusEnabled(boolean enabled) {
        audioFocusEnabled = enabled;
        if (!enabled) {
            abandonAudioFocus();
        } else if (playWhenReady && isPlaying()) {
            requestAudioFocus();
        }
    }

    @Override
    public void setWakeLockEnabled(boolean enabled) {
        wakeLockEnabled = enabled;
        if (!enabled) {
            releaseWake();
        } else if (playWhenReady && isPlaying()) {
            acquireWake();
        }
    }

    @Override
    public void setVideoScalingMode(int mode) {
        scalingMode = mode;
    }

    @Override
    public int getPlaybackState() {
        return state;
    }

    @Override
    public boolean isPlaying() {
        if (player == null || released) {
            return false;
        }
        try {
            return player.isPlaying();
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public long getCurrentPosition() {
        if (player == null || !prepared) {
            return 0L;
        }
        try {
            return Math.max(0L, player.getCurrentPosition());
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    @Override
    public long getDuration() {
        if (durationMs > 0L) {
            return durationMs;
        }
        if (player == null || !prepared) {
            return PlayerApi.TIME_UNSET;
        }
        try {
            long live = player.getDuration();
            return live > 0L ? live : PlayerApi.TIME_UNSET;
        } catch (Throwable ignored) {
            return PlayerApi.TIME_UNSET;
        }
    }

    @Override
    public long getBufferedPosition() {
        long current = getCurrentPosition();
        if (player == null || !prepared) {
            return current;
        }
        try {
            long cached = Math.max(player.getVideoCachedDuration(), player.getAudioCachedDuration());
            long buffered = current + Math.max(0L, cached);
            long duration = getDuration();
            return duration > 0L ? Math.min(duration, buffered) : buffered;
        } catch (Throwable ignored) {
            return current;
        }
    }

    @Override
    public int getVideoWidth() {
        return videoWidth;
    }

    @Override
    public int getVideoHeight() {
        return videoHeight;
    }

    @Override
    public KernelError getLastError() {
        return lastError;
    }

    @Override
    public void setLooping(boolean looping) {
        if (player != null) {
            try {
                player.setLooping(looping);
            } catch (Throwable ignored) {
            }
        }
    }

    // ---------------------------------------------------------------- setup & listeners

    private IjkMediaPlayer ensurePlayer() {
        if (player == null) {
            player = new IjkMediaPlayer();
        }
        return player;
    }

    private void bindListeners(IjkMediaPlayer target) {
        target.setOnPreparedListener(new IMediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(IMediaPlayer mp) {
                if (mp != IjkPlaybackKernel.this.player) return;
                IjkPlaybackKernel.this.onPrepared(mp);
            }
        });
        target.setOnCompletionListener(new IMediaPlayer.OnCompletionListener() {
            @Override
            public void onCompletion(IMediaPlayer mp) {
                if (mp != IjkPlaybackKernel.this.player) return;
                playingStarted = false;
                frameProbeToken++;
                setState(KernelState.ENDED);
                if (listener != null) {
                    listener.onIsPlayingChanged(false);
                }
                releaseWake();
                abandonAudioFocus();
            }
        });
        target.setOnErrorListener(new IMediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(IMediaPlayer mp, int what, int extra) {
                if (mp != IjkPlaybackKernel.this.player) return true;
                IjkPlaybackKernel.this.onError(what, extra);
                return true;
            }
        });
        target.setOnInfoListener(new IMediaPlayer.OnInfoListener() {
            @Override
            public boolean onInfo(IMediaPlayer mp, int what, int extra) {
                if (mp != IjkPlaybackKernel.this.player) return false;
                IjkPlaybackKernel.this.onInfo(mp, what, extra);
                return false;
            }
        });
        target.setOnVideoSizeChangedListener(new IMediaPlayer.OnVideoSizeChangedListener() {
            @Override
            public void onVideoSizeChanged(IMediaPlayer mp, int width, int height, int sarNum, int sarDen) {
                if (mp != IjkPlaybackKernel.this.player) return;
                videoWidth = width;
                videoHeight = height;
                if (listener != null) {
                    listener.onVideoSizeChanged(width, height);
                }
            }
        });
        target.setOnBufferingUpdateListener(new IMediaPlayer.OnBufferingUpdateListener() {
            @Override
            public void onBufferingUpdate(IMediaPlayer mp, int percent) {
                if (mp != IjkPlaybackKernel.this.player) return;
                if (listener != null) {
                    listener.onBufferedPositionChanged(getBufferedPosition());
                }
            }
        });
        target.setOnSeekCompleteListener(new IMediaPlayer.OnSeekCompleteListener() {
            @Override
            public void onSeekComplete(IMediaPlayer mp) {
                if (mp != IjkPlaybackKernel.this.player || !prepared) return;
                if (listener != null) {
                    listener.onPositionDiscontinuity(getCurrentPosition());
                }
                if (playWhenReady) {
                    scheduleFrameProbe();
                }
            }
        });
    }

    private void applyOptions(IjkMediaPlayer target, long seekAtStartMs) {
        boolean software = config != null && config.decoderMode() == DecoderMode.SOFTWARE;
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec", software ? 0L : 1L);
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-all-videos", software ? 0L : 1L);
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-hevc", software ? 0L : 1L);
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-avc", software ? 0L : 1L);
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-auto-rotate", 1L);
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-handle-resolution-change", 1L);
        if (!software) {
            // GSY 调研 P0：硬解模式补 Codec2 解码器选择器——ijk 内建选择器在
            // API 29+ 上漏掉 c2.* 硬解，真机表现为解码器挑不到后静默纯音频（黑屏）。
            target.setOnMediaCodecSelectListener(IjkMediaCodecSelector.INSTANCE);
            // 硬解失败时 ijk 内部自动回软解；不支持该选项的旧 .so 无害忽略。
            target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-auto-fallback", 1L);
        }

        // 常规 1.0x 播放关闭 soundtouch，防止部分盒子在 pause -> start 时音频同步时钟锁死在末帧。
        boolean customSpeed = Math.abs(speed - 1f) > 0.01f;
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "soundtouch", customSpeed ? 1L : 0L);

        target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "framedrop", 1L);
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "start-on-prepared", 0L);
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "packet-buffering", 1L);
        // 精确 seek 必须开：关掉时拖动落在目标前的关键帧上（一个 GOP ≈ 2–5s），
        // 用户看到进度条「往回走几秒」再继续播。代价是从关键帧解码到目标帧
        // 的 100–300ms 延迟，远小于位置倒退带来的困惑。
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "enable-accurate-seek", 1L);
        if (seekAtStartMs > 0L) {
            target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "seek-at-start", seekAtStartMs);
        }

        int profile = config != null ? config.bufferProfile() : BufferProfile.BALANCED;
        long maxBufferBytes = resolveMaxBufferBytes(profile);
        long minFrames = resolveMinFrames(profile);
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "max-buffer-size", maxBufferBytes);
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "min-frames", minFrames);

        // 收敛 FFmpeg 探测窗口加速起播。
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "probesize", PROBE_SIZE_BYTES);
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "analyzeduration", ANALYZE_DURATION_US);
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "analyzemaxduration", ANALYZE_DURATION_US);
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "flush_packets", 1L);
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "http-detect-range-support", 1L);
        target.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "reconnect", 1L);
    }

    private static long resolveMaxBufferBytes(int profile) {
        if (profile == BufferProfile.LOW) return 6L * 1024L * 1024L;
        if (profile == BufferProfile.HIGH) return 30L * 1024L * 1024L;
        return 15L * 1024L * 1024L;
    }

    private static long resolveMinFrames(int profile) {
        if (profile == BufferProfile.LOW) return 25L;
        if (profile == BufferProfile.HIGH) return 100L;
        return 50L;
    }

    private Map<String, String> buildHeaders(PlaybackSource src) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (config != null) {
            if (config.defaultHeaders() != null) {
                headers.putAll(config.defaultHeaders());
            }
            KernelHttpHeaders provider = config.headerProvider();
            if (provider != null && src.uri() != null) {
                Map<String, String> dynamic = provider.headersFor(src.uri());
                if (dynamic != null) {
                    headers.putAll(dynamic);
                }
            }
            if (config.userAgent() != null && !config.userAgent().isEmpty() && !headers.containsKey("User-Agent")) {
                headers.put("User-Agent", config.userAgent());
            }
        }
        if (src.headers() != null) {
            headers.putAll(src.headers());
        }
        return headers;
    }

    private void onPrepared(IMediaPlayer mp) {
        if (released) {
            return;
        }
        prepared = true;
        durationMs = Math.max(0L, mp.getDuration());
        if (mp instanceof IjkMediaPlayer) {
            IjkMediaPlayer ijk = (IjkMediaPlayer) mp;
            reportMediaDiagnostics(ijk);
            try {
                int sessionId = ijk.getAudioSessionId();
                if (sessionId > 0 && listener != null) {
                    listener.onAudioSessionId(sessionId);
                }
            } catch (Throwable ignored) {
            }
        }
        if (pendingSeekMs > 0L) {
            long target = pendingSeekMs;
            pendingSeekMs = 0L;
            long actual = Math.max(0L, mp.getCurrentPosition());
            if (actual < target / 2L) {
                try {
                    mp.seekTo(target);
                } catch (Throwable ignored) {
                }
            }
        }
        setState(KernelState.READY);
        if (playWhenReady && !starting && !playingStarted) {
            // 延后一轮主线程消息调用 start()，规避部分 IJK 在 onPrepared 栈内再次触发 onPrepared 递归。
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (!released && prepared && playWhenReady) {
                        startPlayback();
                    }
                }
            });
        }
    }

    private void reportMediaDiagnostics(IjkMediaPlayer mp) {
        if (listener == null) {
            return;
        }
        boolean software = config != null && config.decoderMode() == DecoderMode.SOFTWARE;
        MediaInfo info = null;
        try {
            info = mp.getMediaInfo();
        } catch (Throwable ignored) {
        }
        String decoderName = "";
        if (info != null) {
            if (info.mVideoDecoderImpl != null && !info.mVideoDecoderImpl.isEmpty()) {
                decoderName = info.mVideoDecoderImpl;
            } else if (info.mVideoDecoder != null && !info.mVideoDecoder.isEmpty()) {
                decoderName = info.mVideoDecoder;
            }
        }
        if (decoderName.isEmpty()) {
            decoderName = software ? "FFmpeg" : "MediaCodec";
        }
        listener.onVideoDecoderInitialized(decoderName, -1L);

        IjkMediaMeta.IjkStreamMeta stream = (info != null && info.mMeta != null) ? info.mMeta.mVideoStream : null;
        if (stream != null) {
            String mime = mapCodecMime(stream.mCodecName);
            String codecs = stream.mCodecProfile != null ? stream.mCodecProfile : "";
            int w = stream.mWidth > 0 ? stream.mWidth : Math.max(0, videoWidth);
            int h = stream.mHeight > 0 ? stream.mHeight : Math.max(0, videoHeight);
            if (w > 0) videoWidth = w;
            if (h > 0) videoHeight = h;
            float fps = stream.mFpsDen > 0 ? (float) stream.mFpsNum / stream.mFpsDen : 0f;
            int bitrate = stream.mBitrate > 0L ? (int) Math.min(Integer.MAX_VALUE, stream.mBitrate) : 0;
            listener.onVideoFormat(mime, codecs, w, h, fps, bitrate, videoRotationDegrees);
        }
    }

    private static String mapCodecMime(String codecName) {
        if (codecName == null || codecName.isEmpty()) {
            return "";
        }
        String lower = codecName.toLowerCase(Locale.ROOT);
        if (lower.contains("hevc") || lower.contains("h265")) return "video/hevc";
        if (lower.contains("h264") || lower.contains("avc")) return "video/avc";
        if (lower.contains("av1")) return "video/av01";
        if (lower.contains("vp9")) return "video/x-vnd.on2.vp9";
        return "video/" + lower;
    }

    private void onInfo(IMediaPlayer mp, int what, int extra) {
        if (what == IMediaPlayer.MEDIA_INFO_BUFFERING_START) {
            if (state == KernelState.READY) {
                setState(KernelState.BUFFERING);
            }
        } else if (what == IMediaPlayer.MEDIA_INFO_BUFFERING_END) {
            if (state == KernelState.BUFFERING && prepared) {
                setState(KernelState.READY);
                if (playWhenReady && listener != null) {
                    listener.onIsPlayingChanged(isPlaying());
                }
            }
        } else if (what == IMediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
            dispatchFirstFrame();
            if (listener != null) {
                listener.onVideoFrameRendered();
            }
            scheduleFrameProbe();
        } else if (what == IMediaPlayer.MEDIA_INFO_VIDEO_SEEK_RENDERING_START) {
            if (prepared && listener != null) {
                listener.onVideoFrameRendered();
                listener.onPositionDiscontinuity(getCurrentPosition());
            }
            scheduleFrameProbe();
        } else if (what == IMediaPlayer.MEDIA_INFO_VIDEO_ROTATION_CHANGED) {
            videoRotationDegrees = extra;
            if (prepared && mp instanceof IjkMediaPlayer) {
                reportMediaDiagnostics((IjkMediaPlayer) mp);
            }
        }
    }

    private void onError(int what, int extra) {
        if (released) {
            return;
        }
        playingStarted = false;
        frameProbeToken++;
        String code;
        if (what == IMediaPlayer.MEDIA_ERROR_IO) {
            code = KernelErrorCode.NET_IO;
        } else if (what == IMediaPlayer.MEDIA_ERROR_MALFORMED) {
            code = KernelErrorCode.PLAYER_CONTAINER_MALFORMED;
        } else if (what == IMediaPlayer.MEDIA_ERROR_UNSUPPORTED) {
            code = KernelErrorCode.PLAYER_FORMAT_UNSUPPORTED;
        } else if (what == IMediaPlayer.MEDIA_ERROR_TIMED_OUT) {
            code = KernelErrorCode.PLAYER_TIMEOUT;
        } else {
            code = KernelErrorCode.PLAYER_UNKNOWN;
        }
        KernelError error = KernelError.builder(code)
                .stage("ijk")
                .message("IJK 播放错误 what=" + what + " extra=" + extra)
                .retryable(code.equals(KernelErrorCode.NET_IO) || code.equals(KernelErrorCode.PLAYER_TIMEOUT))
                .upstreamCode(what + "/" + extra)
                .build();
        lastError = error;
        if (listener != null) {
            listener.onError(error);
        }
        setState(KernelState.ERROR);
        releaseWake();
        abandonAudioFocus();
    }

    private void startPlayback() {
        if (released || player == null || !prepared || starting) {
            return;
        }
        if (playingStarted && isPlaying()) {
            return;
        }
        starting = true;
        try {
            if (state == KernelState.ENDED) {
                player.seekTo(0L);
                setState(KernelState.READY);
            }
            player.setVolume(volume, volume);
            player.start();
            applySpeedIfNeeded(player);
            playingStarted = true;
        } catch (Throwable problem) {
            playingStarted = false;
            fail(KernelErrorCode.KERNEL_INTERNAL, "IJK 开始播放失败", problem);
            return;
        } finally {
            starting = false;
        }
        acquireWake();
        requestAudioFocus();
        if (listener != null) {
            listener.onIsPlayingChanged(true);
        }
        scheduleFirstFramePoll();
        scheduleFrameProbe();
    }

    private void applySpeedIfNeeded(IjkMediaPlayer target) {
        boolean defaultSpeed = Math.abs(speed - 1f) <= 0.01f;
        if (defaultSpeed && Math.abs(appliedSpeed - 1f) <= 0.01f) {
            return;
        }
        if (Math.abs(appliedSpeed - speed) <= 0.005f) {
            return;
        }
        try {
            // 动态开启 soundtouch 以兼容从 1.0x 起播后再调倍速的场景。
            target.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "soundtouch", defaultSpeed ? 0L : 1L);
            target.setSpeed(speed);
            appliedSpeed = speed;
        } catch (Throwable problem) {
            report(KernelErrorCode.KERNEL_INTERNAL, "IJK 倍速设置失败", problem);
        }
    }

    private void scheduleFirstFramePoll() {
        if (firstFrameDispatched) {
            return;
        }
        final int token = ++firstFramePollToken;
        final long startedAt = SystemClock.elapsedRealtime();
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (released || firstFrameDispatched || token != firstFramePollToken) {
                    return;
                }
                if (!prepared || !playWhenReady) {
                    return;
                }
                long elapsed = SystemClock.elapsedRealtime() - startedAt;
                if (isPlaying() && (getCurrentPosition() >= 60L || elapsed >= 800L)) {
                    dispatchFirstFrame();
                    return;
                }
                if (elapsed < 1_000L) {
                    main.postDelayed(this, 30L);
                }
            }
        }, 30L);
    }

    /** 基于 IJK 实际渲染输出帧率与时间推进上报 `onVideoFrameRendered`，避免假心跳遮盖卡帧。 */
    private void scheduleFrameProbe() {
        if (released || !prepared || !playWhenReady) {
            return;
        }
        final int token = ++frameProbeToken;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (released || token != frameProbeToken || !prepared || !playWhenReady) {
                    return;
                }
                IjkMediaPlayer current = player;
                if (current != null && isPlaying()) {
                    float fps = 0f;
                    try {
                        fps = current.getVideoOutputFramesPerSecond();
                    } catch (Throwable ignored) {
                    }
                    long pos = getCurrentPosition();
                    boolean positionMoved = pos > lastReportedPositionMs;
                    if (fps > 0.5f && (positionMoved || fps > 1.5f)) {
                        lastReportedPositionMs = pos;
                        if (listener != null) {
                            listener.onVideoFrameRendered();
                        }
                    }
                }
                main.postDelayed(this, FRAME_PROBE_INTERVAL_MS);
            }
        }, FRAME_PROBE_INTERVAL_MS);
    }

    private void pausePlayback() {
        playingStarted = false;
        frameProbeToken++;
        if (player != null && prepared) {
            try {
                player.pause();
            } catch (Throwable ignored) {
            }
        }
        releaseWake();
        abandonAudioFocus();
        if (listener != null) {
            listener.onIsPlayingChanged(false);
        }
    }

    /** 焦点瞬断：只暂停，不放弃焦点，否则收不到 GAIN。 */
    private void pauseForFocusLoss() {
        playingStarted = false;
        playWhenReady = false;
        frameProbeToken++;
        if (player != null && prepared) {
            try {
                player.pause();
            } catch (Throwable ignored) {
            }
        }
        releaseWake();
        if (listener != null) {
            listener.onPlayWhenReadyChanged(false);
            listener.onIsPlayingChanged(false);
        }
    }

    private void stopInternal(boolean keepSource) {
        playingStarted = false;
        firstFramePollToken++;
        frameProbeToken++;
        releaseWake();
        abandonAudioFocus();
        // stop() 只重置到 IDLE，不销毁实例：下一次 prepare() 里的 reset() 会复用同一实例。
        // 销毁 + 异步 release() 与宿主 closeProxies() 存在竞态——native 线程可能还在
        // 读 KernelStreamProvider，而 proxy 已经被关掉（IjkPlaybackKernel P1-07）。
        // 这里同步 reset() 阻塞等待内部消息循环停完，返回时保证没有 native 线程在读。
        final IjkMediaPlayer current = player;
        if (current != null) {
            try {
                current.resetListeners();
            } catch (Throwable ignored) {
            }
            try {
                current.setSurface(null);
            } catch (Throwable ignored) {
            }
            try {
                current.reset();
            } catch (Throwable ignored) {
            }
        }
        nativeResetDone = true;
        prepared = false;
        appliedSpeed = 1f;
        pendingSeekMs = 0L;
        durationMs = 0L;
        lastReportedPositionMs = -1L;
        videoWidth = 0;
        videoHeight = 0;
        videoRotationDegrees = 0;
        firstFrameDispatched = false;
        if (!keepSource) {
            source = null;
        }
        setState(KernelState.IDLE);
    }

    private void dispatchFirstFrame() {
        firstFramePollToken++;
        if (firstFrameDispatched) {
            return;
        }
        firstFrameDispatched = true;
        if (listener != null) {
            listener.onFirstFrameRendered();
        }
    }

    private void setState(int next) {
        if (released || state == next) {
            return;
        }
        state = next;
        if (listener != null) {
            listener.onStateChanged(next);
        }
    }

    private void fail(String code, String message) {
        fail(code, message, null);
    }

    private void fail(String code, String message, Throwable problem) {
        KernelError error = KernelError.builder(code)
                .stage("ijk")
                .message(message)
                .cause(problem)
                .build();
        lastError = error;
        if (listener != null) {
            listener.onError(error);
        }
        setState(KernelState.ERROR);
        releaseWake();
        abandonAudioFocus();
    }

    private void report(String code, String message, Throwable problem) {
        KernelError error = KernelError.builder(code)
                .stage("ijk")
                .message(message + "：" + problem.getMessage())
                .cause(problem)
                .build();
        lastError = error;
        if (listener != null) {
            listener.onError(error);
        }
    }

    private void acquireWake() {
        if (!wakeLockEnabled || (wakeLock != null && wakeLock.isHeld())) {
            return;
        }
        try {
            PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (power == null) {
                return;
            }
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hgtv:ijk-kernel");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(4L * 60L * 60L * 1000L);
        } catch (Throwable ignored) {
        }
    }

    private void releaseWake() {
        PowerManager.WakeLock lock = wakeLock;
        wakeLock = null;
        if (lock != null) {
            try {
                if (lock.isHeld()) {
                    lock.release();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void requestAudioFocus() {
        if (!audioFocusEnabled) {
            return;
        }
        try {
            if (audioManager == null) {
                audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            }
            if (audioManager == null) {
                return;
            }
            if (focusListener == null) {
                focusListener = new AudioManager.OnAudioFocusChangeListener() {
                    @Override
                    public void onAudioFocusChange(int change) {
                        if (change == AudioManager.AUDIOFOCUS_LOSS) {
                            resumeOnFocusGain = false;
                            pauseForFocusLoss();
                            abandonAudioFocus();
                        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                            resumeOnFocusGain = playWhenReady;
                            pauseForFocusLoss();
                        } else if (change == AudioManager.AUDIOFOCUS_GAIN
                                && resumeOnFocusGain) {
                            resumeOnFocusGain = false;
                            setPlayWhenReady(true);
                        }
                    }
                };
            }
            audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN);
        } catch (Throwable ignored) {
        }
    }

    private void abandonAudioFocus() {
        if (audioManager == null || focusListener == null) {
            return;
        }
        try {
            audioManager.abandonAudioFocus(focusListener);
        } catch (Throwable ignored) {
        }
    }

    private static final class StreamMediaDataSource implements IMediaDataSource {
        private final KernelStreamProvider provider;

        StreamMediaDataSource(KernelStreamProvider provider) {
            this.provider = provider;
        }

        @Override
        public int readAt(long position, byte[] buffer, int offset, int size) throws IOException {
            if (size == 0) {
                return 0;
            }
            return provider.read(position, buffer, offset, size);
        }

        @Override
        public long getSize() throws IOException {
            return provider.length();
        }

        @Override
        public void close() throws IOException {
            // 由宿主 SessionPlaybackPlayer 统一释放 provider，确保 Seek 与内部重开保留块缓存。
        }
    }
}
