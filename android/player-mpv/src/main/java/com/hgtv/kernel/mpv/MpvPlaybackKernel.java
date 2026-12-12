// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.kernel.mpv;

import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Surface;

import com.hgtv.star.player.api.BufferProfile;
import com.hgtv.star.player.api.DecoderMode;
import com.hgtv.star.player.api.KernelError;
import com.hgtv.star.player.api.KernelErrorCode;
import com.hgtv.star.player.api.KernelHttpHeaders;
import com.hgtv.star.player.api.KernelInstanceLock;
import com.hgtv.star.player.api.KernelListener;
import com.hgtv.star.player.api.KernelState;
import com.hgtv.star.player.api.PlaybackSource;
import com.hgtv.star.player.api.PlayerApi;
import com.hgtv.star.player.api.PlayerKernel;
import com.hgtv.star.player.api.PlayerKernelConfig;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import dev.jdtech.mpv.MPVLib;

/**
 * libmpv 统一内核实现。
 *
 * <p>关键优化：</p>
 * <ul>
 *   <li>实现 {@link #advanceToNext()} 配合 {@code prefetch-playlist=yes}，手动与自动连播均可在同一 VO/解码器内无缝推进；</li>
 *   <li>按 {@link BufferProfile} 分档配置前向与回看内存缓冲（{@code demuxer-max-bytes} / {@code demuxer-max-back-bytes}）及快速探测/关键帧寻址；</li>
 *   <li>冷起播确认 {@code vo-configured} 后跳过多余 {@code video-reload}，并大幅压缩 Surface 绑定与换面防抖等待；</li>
 *   <li>观察 {@code paused-for-cache} 上报真实缓冲态，补充编码/硬解诊断与 500ms 实帧输出看门狗心跳；</li>
 *   <li>完整遵循 {@code audioFocusEnabled} / {@code wakeLockEnabled} 与 {@link KernelHttpHeaders} 请求头合并。</li>
 * </ul>
 */
public final class MpvPlaybackKernel implements PlayerKernel {
    private static final String INSTANCE_KEY = "mpv";
    private static final long REBUILD_DEBOUNCE_MS = 40L;
    private static final long POST_REBUILD_LOAD_DELAY_MS = 16L;
    private static final long FRAME_PROBE_INTERVAL_MS = 500L;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());

    private PlayerKernelConfig config;
    private KernelListener listener;
    private int state = KernelState.IDLE;
    private boolean released;
    private boolean lockHeld;
    private boolean configured;
    private boolean initialized;
    private boolean prepared;
    private boolean stopped = true;
    private boolean playWhenReady;
    private boolean firstFrameDispatched;
    private boolean bufferingForCache;
    private boolean scrubbing;
    private long seekHoldTargetMs = -1L;
    private long seekHoldUntilElapsedMs = 0L;
    private String currentMediaId;
    private String nextMediaId;
    private String nextUri;
    private boolean nextQueued;
    /** header 不兼容时手动 setSource 切集，FILE_LOADED 后要补发的 transition mediaId。 */
    private String pendingManualTransitionMediaId;
    private PlaybackSource pendingNextSource;
    private String nextAppliedUri;
    private boolean currentEnded;
    private boolean awaitingLoad;
    private boolean waitingForStartFile;
    private int loadGeneration;
    private long fileLoadedAt;
    private Surface attachedSurface;
    private boolean videoOutputBound;
    private int firstFrameGeneration;
    private long firstFrameStartedAt;
    private boolean firstFramePolling;
    private int frameProbeToken;
    private double lastProbeTimePos = -1.0;
    private boolean endWatching;
    private int endWatchdogToken;
    private long lastTransitionAt;
    private double lastEndWatchPosition = -1.0;
    private PlaybackSource currentSource;
    private PlaybackSource nextSource;
    private PlaybackSource pendingSource;
    private long pendingSeekMs;
    private long durationMs;
    private float volume = 1f;
    private float speed = 1f;
    private boolean audioFocusEnabled = true;
    private boolean wakeLockEnabled = true;
    private Surface surface;
    private Surface pendingRebuildSurface;
    private int rebuildToken;
    private PowerManager.WakeLock wakeLock;
    private AudioManager audioManager;
    private AudioManager.OnAudioFocusChangeListener focusListener;
    private boolean resumeOnFocusGain;
    private KernelError lastError;

    private final MPVLib.EventObserver observer = new MPVLib.EventObserver() {
        @Override
        public void eventProperty(String property) {
        }

        @Override
        public void eventProperty(String property, long value) {
        }

        @Override
        public void eventProperty(String property, double value) {
        }

        @Override
        public void eventProperty(final String property, final boolean value) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    onMpvFlagProperty(property, value);
                }
            });
        }

        @Override
        public void eventProperty(String property, String value) {
        }

        @Override
        public void event(final int event) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    onMpvEvent(event);
                }
            });
        }
    };

    private final MPVLib.LogObserver logObserver = new MPVLib.LogObserver() {
        @Override
        public void logMessage(String prefix, int level, String text) {
            if (level <= MPVLib.MPV_LOG_LEVEL_WARN || (config != null && config.logLevel() > 0)) {
                android.util.Log.i("HGTV-MPV", prefix + "[" + level + "] " + text);
            }
        }
    };

    public MpvPlaybackKernel(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public void initialize(PlayerKernelConfig config, KernelListener listener) {
        this.config = config != null ? config : PlayerKernelConfig.builder().build();
        this.listener = listener;
        this.audioFocusEnabled = this.config.audioFocus();
        this.wakeLockEnabled = this.config.wakeLock();
        if (!KernelInstanceLock.acquire(INSTANCE_KEY)) {
            report(KernelErrorCode.KERNEL_INTERNAL, "MPV 内核只支持单实例", null);
            throw new IllegalStateException("MPV kernel already active");
        }
        lockHeld = true;
        try {
            MPVLib.create(context);
            configured = true;
            applyOptions();
            if (surface != null && surface.isValid()) {
                MPVLib.attachSurface(surface);
                attachedSurface = surface;
            }
            if (attachedSurface != null) {
                startMpv();
            }
        } catch (Throwable problem) {
            if (configured) {
                try {
                    MPVLib.destroy();
                } catch (Throwable ignored) {
                }
            }
            configured = false;
            releaseInstanceLock();
            report(KernelErrorCode.KERNEL_INIT_FAILED, "MPV 初始化失败", problem);
            throw new RuntimeException(problem);
        }
    }

    private void applyOptions() {
        MPVLib.setOptionString("config", "no");
        MPVLib.setOptionString("terminal", "no");
        MPVLib.setOptionString("input-default-bindings", "no");
        MPVLib.setOptionString("osc", "no");
        MPVLib.setOptionString("osd-level", "0");
        MPVLib.setOptionString("vo", "gpu");
        MPVLib.setOptionString("gpu-context", "android");
        boolean software = config != null && config.decoderMode() == DecoderMode.SOFTWARE;
        MPVLib.setOptionString("hwdec", software ? "no" : "mediacodec-copy");
        MPVLib.setOptionString("ao", "audiotrack");
        MPVLib.setOptionString("keep-open", "no");
        MPVLib.setOptionString("idle", "yes");
        MPVLib.setOptionString("prefetch-playlist", "yes");
        MPVLib.setOptionString("gapless-audio", "yes");
        // 默认允许精确 seek；拖动期间通过 setScrubbing(true) 临时切换关键帧预览，松手立即切回精确寻址
        MPVLib.setOptionString("hr-seek", "yes");
        MPVLib.setOptionString("cache", "yes");
        MPVLib.setOptionString("cache-pause", "yes");
        MPVLib.setOptionString("cache-pause-wait", "0.25");
        MPVLib.setOptionString("demuxer-lavf-probesize", "1048576");
        MPVLib.setOptionString("demuxer-lavf-analyzeduration", "1.5");

        int profile = config != null ? config.bufferProfile() : BufferProfile.BALANCED;
        MPVLib.setOptionString("demuxer-max-bytes", resolveMaxBytes(profile));
        MPVLib.setOptionString("demuxer-max-back-bytes", resolveBackBytes(profile));
        MPVLib.setOptionString("demuxer-readahead-secs", resolveReadaheadSecs(profile));

        boolean verbose = config != null && config.logLevel() > 0;
        MPVLib.setOptionString("msg-level", verbose ? "all=info" : "all=warn");
        if (config != null && config.userAgent() != null && !config.userAgent().isEmpty()) {
            MPVLib.setOptionString("user-agent", config.userAgent());
        }
    }

    private static String resolveMaxBytes(int profile) {
        if (profile == BufferProfile.LOW) return "12MiB";
        if (profile == BufferProfile.HIGH) return "48MiB";
        return "24MiB";
    }

    private static String resolveBackBytes(int profile) {
        if (profile == BufferProfile.LOW) return "6MiB";
        if (profile == BufferProfile.HIGH) return "20MiB";
        return "12MiB";
    }

    private static String resolveReadaheadSecs(int profile) {
        if (profile == BufferProfile.LOW) return "8";
        if (profile == BufferProfile.HIGH) return "30";
        return "15";
    }

    private void startMpv() {
        if (initialized || !configured || released) {
            return;
        }
        MPVLib.init();
        MPVLib.addObserver(observer);
        MPVLib.addLogObserver(logObserver);
        try {
            MPVLib.observeProperty("paused-for-cache", MPVLib.MPV_FORMAT_FLAG);
        } catch (Throwable ignored) {
        }
        initialized = true;
    }

    private void rebuildForSurface(Surface newSurface) {
        if (released || newSurface == null || !newSurface.isValid()) {
            return;
        }
        PlaybackSource source = currentSource;
        PlaybackSource next = nextSource;
        PlaybackSource pending = pendingSource;
        long now = SystemClock.elapsedRealtime();
        long position = (now - fileLoadedAt < 1_000L || now - lastTransitionAt < 1_500L)
                ? 0L
                : getCurrentPosition();
        boolean play = playWhenReady;
        String playingUri = null;
        try {
            playingUri = MPVLib.getPropertyString("path");
        } catch (Throwable ignored) {
        }
        try {
            if (initialized) {
                MPVLib.command(new String[]{"stop"});
                MPVLib.detachSurface();
                MPVLib.removeObserver(observer);
                MPVLib.removeLogObserver(logObserver);
            }
        } catch (Throwable ignored) {
        }
        try {
            if (configured) {
                MPVLib.destroy();
            }
        } catch (Throwable ignored) {
        }
        configured = false;
        initialized = false;
        attachedSurface = null;
        awaitingLoad = false;
        waitingForStartFile = false;
        pendingManualTransitionMediaId = null;
        prepared = false;
        bufferingForCache = false;
        endWatchdogToken++;
        frameProbeToken++;
        loadGeneration++;
        firstFrameGeneration++;
        firstFramePolling = false;
        endWatching = false;
        main.removeCallbacks(endWatch);
        try {
            MPVLib.create(context);
            configured = true;
            applyOptions();
            MPVLib.attachSurface(newSurface);
            attachedSurface = newSurface;
            this.surface = newSurface;
            startMpv();
            if (next != null && nextQueued) {
                nextSource = next;
                pendingNextSource = next;
                nextAppliedUri = null;
                nextMediaId = next.mediaId();
                nextUri = next.uri();
            }
            final Surface target = newSurface;
            final String uri = playingUri;
            final PlaybackSource src = source;
            final long seekMs = position;
            final boolean doPlay = play;
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (released || !configured) {
                        return;
                    }
                    if (MpvPlaybackKernel.this.surface != target
                            || !target.isValid()
                            || attachedSurface != target) {
                        return;
                    }
                    if (pending != null) {
                        pendingSource = null;
                        loadSource(pending);
                    } else if (uri != null && !uri.isEmpty()) {
                        pendingSeekMs = seekMs;
                        loadUri(uri);
                    } else if (src != null) {
                        pendingSeekMs = seekMs;
                        loadSource(src);
                    }
                    try {
                        MPVLib.setPropertyString("pause", doPlay ? "no" : "yes");
                    } catch (Throwable ignored) {
                    }
                }
            }, POST_REBUILD_LOAD_DELAY_MS);
        } catch (Throwable problem) {
            report(KernelErrorCode.KERNEL_INIT_FAILED, "MPV 重建画面失败", problem);
        }
    }

    private void scheduleRebuildForSurface(Surface surface) {
        pendingRebuildSurface = surface;
        final int token = ++rebuildToken;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (released || token != rebuildToken) {
                    return;
                }
                Surface target = pendingRebuildSurface;
                pendingRebuildSurface = null;
                if (target != null && target.isValid()) {
                    rebuildForSurface(target);
                }
            }
        }, REBUILD_DEBOUNCE_MS);
    }

    @Override
    public void setSurface(Surface surface) {
        if (surface != null && !surface.isValid()) {
            surface = null;
        }
        Surface previous = attachedSurface;
        this.surface = surface;
        if (!configured) {
            return;
        }
        try {
            if (surface == null) {
                clearSurface();
                return;
            } else {
                if (previous == surface) {
                    return;
                }
                if (!initialized) {
                    MPVLib.attachSurface(surface);
                    attachedSurface = surface;
                    startMpv();
                } else {
                    scheduleRebuildForSurface(surface);
                    return;
                }
                PlaybackSource pending = pendingSource;
                if (initialized && pending != null) {
                    pendingSource = null;
                    final int token = ++loadGeneration;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (released || token != loadGeneration) {
                                return;
                            }
                            if (MpvPlaybackKernel.this.surface == null
                                    || !MpvPlaybackKernel.this.surface.isValid()
                                    || MpvPlaybackKernel.this.attachedSurface
                                        != MpvPlaybackKernel.this.surface) {
                                pendingSource = pending;
                                return;
                            }
                            loadSource(pending);
                        }
                    });
                }
            }
        } catch (Throwable problem) {
            report(KernelErrorCode.KERNEL_INTERNAL, "MPV 设置画面失败", problem);
        }
    }

    @Override
    public void clearSurface() {
        if (released) {
            return;
        }
        surface = null;
        pendingRebuildSurface = null;
        rebuildToken++;
        try {
            if (initialized) {
                MPVLib.detachSurface();
            }
        } catch (Throwable problem) {
            android.util.Log.w("HGTV-MPV", "detach surface failed", problem);
        }
        attachedSurface = null;
    }

    @Override
    public void setLooping(boolean looping) {
    }

    @Override
    public boolean isLooping() {
        return false;
    }

    @Override
    public void setSource(PlaybackSource source) {
        if (!configured || source == null) {
            return;
        }
        endWatchdogToken++;
        frameProbeToken++;
        lastProbeTimePos = -1.0;
        currentSource = source;
        nextMediaId = null;
        nextUri = null;
        nextQueued = false;
        pendingNextSource = null;
        nextAppliedUri = null;
        currentEnded = false;
        bufferingForCache = false;
        currentMediaId = source.mediaId();
        stopped = false;
        prepared = false;
        awaitingLoad = true;
        waitingForStartFile = true;
        loadGeneration++;
        videoOutputBound = false;
        firstFrameDispatched = false;
        firstFrameGeneration++;
        firstFramePolling = false;
        durationMs = 0L;
        pendingSeekMs = Math.max(0L, source.startPositionMs());
        seekHoldTargetMs = pendingSeekMs > 0L ? pendingSeekMs : -1L;
        seekHoldUntilElapsedMs = pendingSeekMs > 0L ? SystemClock.elapsedRealtime() + 2_000L : 0L;
        lastError = null;
        if (surface == null || !surface.isValid() || !initialized
                || attachedSurface != surface) {
            pendingSource = source;
            setState(KernelState.BUFFERING);
            return;
        }
        loadSource(source);
    }

    private void loadSource(PlaybackSource source) {
        awaitingLoad = true;
        waitingForStartFile = true;
        videoOutputBound = false;
        final int generation = ++loadGeneration;
        try {
            MPVLib.command(new String[]{"stop"});
            // B3：stop 后无当前文件，playlist-clear 全清残留条目。连播/换源不再让
            // 内建 playlist 无限增长；新 loadfile 的下一集固定从 pos=1 起排。
            MPVLib.command(new String[]{"playlist-clear"});
            applyHeaders(source);
            MPVLib.setPropertyString("pause", playWhenReady ? "no" : "yes");
            MPVLib.command(new String[]{"loadfile", source.uri(), "replace"});
            setState(KernelState.BUFFERING);
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (released || !awaitingLoad || generation != loadGeneration) {
                        return;
                    }
                    // 无条件超时：demuxer 卡在读流（服务器 hang / TLS 半开 / CDN 不回包）
                    // 时 mpv 不会回到 idle-active，只检查 idle 会让起播永远停在 BUFFERING，
                    // 会话层恢复策略永远收不到失败事实。
                    awaitingLoad = false;
                    fail(KernelErrorCode.PLAYER_TIMEOUT, "MPV 打开片源超时", null);
                }
            }, 12_000L);
        } catch (Throwable problem) {
            awaitingLoad = false;
            waitingForStartFile = false;
            fail(KernelErrorCode.PLAYER_IO_UNSPECIFIED, "MPV 打开片源失败", problem);
        }
    }

    private void loadUri(String uri) {
        awaitingLoad = true;
        waitingForStartFile = true;
        videoOutputBound = false;
        final int generation = ++loadGeneration;
        try {
            MPVLib.command(new String[]{"stop"});
            // 同 loadSource：换面重建也先清残留 playlist。
            MPVLib.command(new String[]{"playlist-clear"});
            if (currentSource != null) {
                applyHeaders(currentSource);
            }
            MPVLib.setPropertyString("pause", playWhenReady ? "no" : "yes");
            MPVLib.command(new String[]{"loadfile", uri, "replace"});
            setState(KernelState.BUFFERING);
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (released || !awaitingLoad || generation != loadGeneration) {
                        return;
                    }
                    // 同 loadSource：无条件超时，不再依赖 idle-active。
                    awaitingLoad = false;
                    fail(KernelErrorCode.PLAYER_TIMEOUT, "MPV 打开片源超时", null);
                }
            }, 12_000L);
        } catch (Throwable problem) {
            awaitingLoad = false;
            waitingForStartFile = false;
            fail(KernelErrorCode.PLAYER_IO_UNSPECIFIED, "MPV 打开片源失败", problem);
        }
    }

    @Override
    public boolean supportsSeamlessNext() {
        return true;
    }

    @Override
    public void setNextSource(PlaybackSource source) {
        if (released || source == null) {
            return;
        }
        nextSource = source;
        nextMediaId = source.mediaId();
        nextUri = source.uri();
        nextQueued = true;
        currentEnded = false;
        // P1-09：不再提前改全局 HTTP header —— MPV 的 http-header-fields 是全局属性，
        // 当前文件如果重新连接（seek / 慢读重试）会拿到下一集的 header，读错内容。
        // 只有 header 与当前一致时才入队原生 next；不一致时留给 END_FILE 手动切集。
        if (initialized && prepared && headersCompatible(currentSource, source)) {
            if (!source.uri().equals(nextAppliedUri)) {
                appendNext(source);
            }
        } else {
            pendingNextSource = source;
        }
    }

    /** header 兼容 = 下一集没有显式 header，或者与当前集完全一致。 */
    private static boolean headersCompatible(PlaybackSource current, PlaybackSource next) {
        Map<String, String> nextHeaders = next != null ? next.headers() : null;
        if (nextHeaders == null || nextHeaders.isEmpty()) {
            return true;
        }
        Map<String, String> currentHeaders = current != null ? current.headers() : null;
        if (currentHeaders == null || currentHeaders.isEmpty()) {
            return false;
        }
        return currentHeaders.equals(nextHeaders);
    }

    private void appendNext(PlaybackSource source) {
        String uri = source.uri();
        try {
            MPVLib.command(new String[]{"loadfile", uri, "append"});
            nextAppliedUri = uri;
            pendingNextSource = null;
        } catch (Throwable problem) {
            // append 失败不能丢掉下一集：保留 pending source，END_FILE 后走手动 setSource。
            pendingNextSource = source;
            nextAppliedUri = null;
            android.util.Log.w("HGTV-MPV", "append next failed", problem);
        }
    }

    @Override
    public void clearNextSource() {
        if (nextQueued) {
            try {
                Integer count = MPVLib.getPropertyInt("playlist-count");
                if (count != null && count > 1) {
                    MPVLib.command(new String[]{"playlist-remove", String.valueOf(count - 1)});
                }
            } catch (Throwable ignored) {
            }
        }
        nextMediaId = null;
        nextUri = null;
        nextQueued = false;
        nextSource = null;
        pendingNextSource = null;
        nextAppliedUri = null;
        currentEnded = false;
    }

    /** 手动切集 / 队列快进时直接触发 mpv 内部播放列表切换，保留 VO、Surface 与 prefetch 缓冲。 */
    @Override
    public boolean advanceToNext() {
        if (released || !initialized || !prepared || !nextQueued || nextAppliedUri == null) {
            return false;
        }
        try {
            Integer count = MPVLib.getPropertyInt("playlist-count");
            int pos = playlistPosition();
            if (count != null && count > 1 && pos >= 0 && pos + 1 < count) {
                if (listener != null && playWhenReady) {
                    listener.onSeamlessTransitionStarting();
                }
                MPVLib.command(new String[]{"playlist-next"});
                return true;
            }
        } catch (Throwable problem) {
            android.util.Log.w("HGTV-MPV", "advanceToNext failed", problem);
        }
        return false;
    }

    @Override
    public void prepare() {
        if (!configured || !initialized || released) {
            return;
        }
        PlaybackSource pending = pendingSource;
        if (pending != null && surface != null && surface.isValid()
                && attachedSurface == surface) {
            pendingSource = null;
            loadSource(pending);
            return;
        }
        if (pendingSeekMs > 0L && prepared) {
            seekTo(pendingSeekMs);
            pendingSeekMs = 0L;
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
        if (!configured) {
            return;
        }
        endWatchdogToken++;
        frameProbeToken++;
        lastProbeTimePos = -1.0;
        nextMediaId = null;
        nextUri = null;
        nextQueued = false;
        pendingManualTransitionMediaId = null;
        currentSource = null;
        nextSource = null;
        pendingNextSource = null;
        nextAppliedUri = null;
        currentEnded = false;
        bufferingForCache = false;
        awaitingLoad = false;
        waitingForStartFile = false;
        loadGeneration++;
        firstFrameGeneration++;
        firstFramePolling = false;
        pendingSource = null;
        seekHoldTargetMs = -1L;
        seekHoldUntilElapsedMs = 0L;
        stopped = true;
        prepared = false;
        if (initialized) {
            try {
                MPVLib.command(new String[]{"stop"});
            } catch (Throwable ignored) {
            }
        }
        releaseWake();
        abandonAudioFocus();
        setState(KernelState.IDLE);
    }

    @Override
    public void release() {
        if (released) {
            return;
        }
        released = true;
        endWatchdogToken++;
        frameProbeToken++;
        endWatching = false;
        rebuildToken++;
        pendingRebuildSurface = null;
        main.removeCallbacksAndMessages(null);
        currentSource = null;
        nextSource = null;
        nextMediaId = null;
        nextUri = null;
        nextQueued = false;
        pendingManualTransitionMediaId = null;
        pendingNextSource = null;
        nextAppliedUri = null;
        currentEnded = false;
        bufferingForCache = false;
        awaitingLoad = false;
        waitingForStartFile = false;
        loadGeneration++;
        firstFrameGeneration++;
        firstFramePolling = false;
        pendingSource = null;
        seekHoldTargetMs = -1L;
        seekHoldUntilElapsedMs = 0L;
        try {
            if (initialized) {
                MPVLib.detachSurface();
                MPVLib.removeObserver(observer);
                MPVLib.removeLogObserver(logObserver);
            }
            if (configured) {
                MPVLib.destroy();
            }
        } catch (Throwable ignored) {
        }
        configured = false;
        initialized = false;
        releaseWake();
        abandonAudioFocus();
        releaseInstanceLock();
        if (listener != null) {
            listener.onReleased();
        }
        listener = null;
        config = null;
        surface = null;
        attachedSurface = null;
    }

    private void releaseInstanceLock() {
        if (lockHeld) {
            lockHeld = false;
            KernelInstanceLock.release(INSTANCE_KEY);
        }
    }

    @Override
    public void setScrubbing(boolean scrubbing) {
        this.scrubbing = scrubbing;
    }

    @Override
    public void seekTo(long positionMs) {
        long target = Math.max(0L, positionMs);
        seekHoldTargetMs = target;
        seekHoldUntilElapsedMs = SystemClock.elapsedRealtime() + 1_500L;
        if (!initialized || !prepared || awaitingLoad) {
            pendingSeekMs = target;
            return;
        }
        String mode = scrubbing ? "absolute+keyframes" : "absolute+exact";
        try {
            MPVLib.command(new String[]{
                    "seek",
                    String.valueOf(target / 1000.0),
                    mode
            });
        } catch (Throwable problem) {
            report(KernelErrorCode.KERNEL_INTERNAL, "MPV seek 失败", problem);
        }
        if (listener != null) {
            listener.onPositionDiscontinuity(target);
        }
    }

    @Override
    public void setPlayWhenReady(boolean playWhenReady) {
        if (this.playWhenReady == playWhenReady) {
            return;
        }
        this.playWhenReady = playWhenReady;
        if (initialized) {
            try {
                MPVLib.setPropertyString("pause", playWhenReady ? "no" : "yes");
            } catch (Throwable problem) {
                report(KernelErrorCode.KERNEL_INTERNAL, "MPV 播放状态设置失败", problem);
            }
        }
        if (playWhenReady) {
            acquireWake();
            requestAudioFocus();
            startFrameProbe();
        } else {
            frameProbeToken++;
            releaseWake();
            abandonAudioFocus();
        }
        if (listener != null) {
            listener.onPlayWhenReadyChanged(playWhenReady);
            listener.onIsPlayingChanged(isPlaying());
        }
    }

    @Override
    public boolean getPlayWhenReady() {
        return playWhenReady;
    }

    @Override
    public void setVolume(float volume) {
        this.volume = Math.max(0f, Math.min(1f, volume));
        if (initialized) {
            try {
                MPVLib.setPropertyInt("volume", Math.round(this.volume * 100f));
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
        if (initialized) {
            try {
                MPVLib.setPropertyDouble("speed", (double) this.speed);
            } catch (Throwable problem) {
                report(KernelErrorCode.KERNEL_INTERNAL, "MPV 倍速设置失败", problem);
            }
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
        if (enabled) {
            if (playWhenReady) {
                requestAudioFocus();
            }
        } else {
            abandonAudioFocus();
        }
    }

    @Override
    public void setWakeLockEnabled(boolean enabled) {
        wakeLockEnabled = enabled;
        if (enabled) {
            if (playWhenReady) {
                acquireWake();
            }
        } else {
            releaseWake();
        }
    }

    @Override
    public void setVideoScalingMode(int mode) {
    }

    @Override
    public int getPlaybackState() {
        return state;
    }

    @Override
    public boolean isPlaying() {
        return initialized && state == KernelState.READY && playWhenReady && !stopped && !bufferingForCache;
    }

    @Override
    public long getCurrentPosition() {
        if (!initialized || !prepared) {
            return seekHoldTargetMs > 0L ? seekHoldTargetMs : 0L;
        }
        if (!firstFrameDispatched
                && lastTransitionAt > 0L
                && SystemClock.elapsedRealtime() - lastTransitionAt < 1_500L) {
            return 0L;
        }
        Double seconds = MPVLib.getPropertyDouble("time-pos");
        long liveMs = seconds == null ? 0L : Math.max(0L, Math.round(seconds * 1000.0));
        if (seekHoldTargetMs >= 0L) {
            long now = SystemClock.elapsedRealtime();
            if (now >= seekHoldUntilElapsedMs || Math.abs(liveMs - seekHoldTargetMs) <= 1_000L) {
                seekHoldTargetMs = -1L;
                seekHoldUntilElapsedMs = 0L;
            } else {
                // 异步 seek 尚未落盘前暂保目标刻度，避免进度条瞬间倒跳回起拖位置
                return seekHoldTargetMs;
            }
        }
        return liveMs;
    }

    @Override
    public long getDuration() {
        if (durationMs > 0L) {
            return durationMs;
        }
        if (!initialized || !prepared) {
            return PlayerApi.TIME_UNSET;
        }
        Double seconds = MPVLib.getPropertyDouble("duration");
        if (seconds == null || seconds <= 0.0) {
            return PlayerApi.TIME_UNSET;
        }
        durationMs = Math.round(seconds * 1000.0);
        return durationMs;
    }

    @Override
    public long getBufferedPosition() {
        long current = getCurrentPosition();
        if (!initialized || !prepared) {
            return current;
        }
        Double cached = MPVLib.getPropertyDouble("demuxer-cache-time");
        long buffered = cached == null ? current : current + Math.max(0L, Math.round(cached * 1000.0));
        long duration = getDuration();
        return duration > 0L ? Math.min(duration, buffered) : buffered;
    }

    @Override
    public int getVideoWidth() {
        if (!initialized) {
            return 0;
        }
        Integer width = MPVLib.getPropertyInt("width");
        return width == null ? 0 : width;
    }

    @Override
    public int getVideoHeight() {
        if (!initialized) {
            return 0;
        }
        Integer height = MPVLib.getPropertyInt("height");
        return height == null ? 0 : height;
    }

    @Override
    public KernelError getLastError() {
        return lastError;
    }

    // ---------------------------------------------------------------- events & diagnostics

    private void onMpvFlagProperty(String property, boolean value) {
        if (released || !prepared || stopped || !"paused-for-cache".equals(property)) {
            return;
        }
        if (bufferingForCache == value) {
            return;
        }
        bufferingForCache = value;
        if (value) {
            if (state == KernelState.READY) {
                setState(KernelState.BUFFERING);
            }
        } else {
            if (state == KernelState.BUFFERING) {
                setState(KernelState.READY);
            }
        }
        if (listener != null) {
            listener.onIsPlayingChanged(isPlaying());
            listener.onBufferedPositionChanged(getBufferedPosition());
        }
    }

    private void onMpvEvent(int event) {
        if (released) {
            return;
        }
        if (event == MPVLib.MPV_EVENT_FILE_LOADED) {
            endWatchdogToken++;
            awaitingLoad = false;
            waitingForStartFile = false;
            bufferingForCache = false;
            loadGeneration++;
            fileLoadedAt = SystemClock.elapsedRealtime();
            int playlistPos = playlistPosition();
            String path = null;
            try {
                path = MPVLib.getPropertyString("path");
            } catch (Throwable ignored) {
            }
            boolean nextLoaded = MpvEventPolicy.isNextLoaded(
                    nextQueued, nextUri, nextMediaId, path, playlistPos);
            if (nextLoaded) {
                String mediaId = nextMediaId;
                lastTransitionAt = SystemClock.elapsedRealtime();
                if (nextSource != null) {
                    currentSource = nextSource;
                }
                nextSource = null;
                pendingNextSource = null;
                nextAppliedUri = null;
                nextMediaId = null;
                nextUri = null;
                nextQueued = false;
                currentEnded = false;
                currentMediaId = mediaId;
                prepared = true;
                stopped = false;
                durationMs = 0L;
                lastProbeTimePos = -1.0;
                pendingSeekMs = 0L;
                firstFrameDispatched = false;
                lastEndWatchPosition = -1;
                startEndWatch();
                // B3：清掉已播条目，防止内建 playlist 随连播无限增长。
                // 必须在 onMediaItemTransition 之前：会话收到 transition 会立即
                // syncNextSource append 下一集，先 append 后 clear 会把刚入队的
                // 下一集一起清掉。playlist-clear 保留当前文件、丢弃已播条目。
                try {
                    MPVLib.command(new String[]{"playlist-clear"});
                } catch (Throwable ignored) {
                }
                if (listener != null) {
                    listener.onMediaItemTransition(mediaId);
                }
                setState(KernelState.READY);
                reportMediaDiagnostics();
                if (listener != null) {
                    listener.onVideoSizeChanged(getVideoWidth(), getVideoHeight());
                    listener.onIsPlayingChanged(isPlaying());
                }
                startFirstFramePoll();
                startFrameProbe();
                return;
            }
            prepared = true;
            stopped = false;
            currentEnded = false;
            durationMs = 0L;
            lastProbeTimePos = -1.0;
            if (!videoOutputBound) {
                videoOutputBound = true;
                bindVideoOutputIfNeeded();
            }
            String manualTransitionMediaId = pendingManualTransitionMediaId;
            pendingManualTransitionMediaId = null;
            if (MpvEventPolicy.shouldDispatchManualTransition(manualTransitionMediaId)
                    && listener != null) {
                listener.onMediaItemTransition(manualTransitionMediaId);
            }
            setState(KernelState.READY);
            if (pendingSeekMs > 0L) {
                seekTo(pendingSeekMs);
                pendingSeekMs = 0L;
            }
            if (nextQueued && pendingNextSource != null) {
                appendNext(pendingNextSource);
            }
            reportMediaDiagnostics();
            if (listener != null) {
                listener.onVideoSizeChanged(getVideoWidth(), getVideoHeight());
                listener.onIsPlayingChanged(isPlaying());
            }
            lastEndWatchPosition = -1;
            startEndWatch();
            startFirstFramePoll();
            startFrameProbe();
        } else if (event == MPVLib.MPV_EVENT_START_FILE) {
            if (awaitingLoad) {
                waitingForStartFile = false;
            }
        } else if (event == MPVLib.MPV_EVENT_END_FILE) {
            if (awaitingLoad) {
                // START_FILE 之前只可能是 stop/replace 对旧文件的收尾；
                // START_FILE 之后但 FILE_LOADED 之前才是当前 loadfile 真失败。
                if (!waitingForStartFile) {
                    awaitingLoad = false;
                    waitingForStartFile = false;
                    fail(KernelErrorCode.PLAYER_IO_UNSPECIFIED, "MPV 打开片源失败", null);
                }
                return;
            }
            if (fileLoadedAt > 0L
                    && SystemClock.elapsedRealtime() - fileLoadedAt < 1_000L) {
                if (stopped) {
                    // stop / replace 命令竞态产生的收尾事件：stopped 标志已兜底，直接吞掉。
                    return;
                }
                // 1 秒守卫按「是否明显没播完」分流（判定规则在 MpvEventPolicy，
                // :player-kernel-test 逐条钉死）：截断 → 真失败；接近时长 → 交给
                // EOF 流程（超短视频、seek 到片尾、时长未知的流都走 EOF 兜底）。
                if (MpvEventPolicy.isTruncatedPlayback(getDuration(), getCurrentPosition())) {
                    fail(KernelErrorCode.PLAYER_IO_UNSPECIFIED, "MPV 播放中断", null);
                    return;
                }
                handleEndOfFile();
                return;
            }
            handleEndOfFile();
        } else if (event == MPVLib.MPV_EVENT_VIDEO_RECONFIG) {
            reportMediaDiagnostics();
            if (listener != null) {
                listener.onVideoSizeChanged(getVideoWidth(), getVideoHeight());
            }
            if (prepared && !firstFrameDispatched && !firstFramePolling) {
                startFirstFramePoll();
            }
        } else if (event == MPVLib.MPV_EVENT_SEEK) {
            if (prepared && listener != null) {
                long pos = getCurrentPosition();
                listener.onPositionDiscontinuity(pos);
                listener.onBufferedPositionChanged(getBufferedPosition());
            }
        } else if (event == MPVLib.MPV_EVENT_PLAYBACK_RESTART) {
            if (prepared && !firstFrameDispatched && !firstFramePolling) {
                startFirstFramePoll();
            }
            if (prepared && playWhenReady) {
                startFrameProbe();
            }
        } else if (event == MPVLib.MPV_EVENT_SHUTDOWN) {
            setState(KernelState.IDLE);
        }
    }

    private void reportMediaDiagnostics() {
        if (!initialized || listener == null) {
            return;
        }
        try {
            String hwdec = MPVLib.getPropertyString("hwdec-current");
            String decoderLabel = (hwdec != null && !hwdec.isEmpty() && !"no".equals(hwdec))
                    ? "mpv (" + hwdec + ")"
                    : "mpv (ffmpeg/sw)";
            listener.onVideoDecoderInitialized(decoderLabel, -1L);

            String codec = MPVLib.getPropertyString("video-codec");
            String mime = mapCodecMime(codec);
            int width = getVideoWidth();
            int height = getVideoHeight();
            Double fpsProp = MPVLib.getPropertyDouble("container-fps");
            if (fpsProp == null || fpsProp <= 0.0) {
                fpsProp = MPVLib.getPropertyDouble("estimated-vf-fps");
            }
            float fps = fpsProp != null && fpsProp > 0.0 ? fpsProp.floatValue() : 0f;
            Double bitrateProp = MPVLib.getPropertyDouble("video-bitrate");
            int bitrate = bitrateProp != null && bitrateProp > 0.0
                    ? (int) Math.min(Integer.MAX_VALUE, Math.round(bitrateProp))
                    : 0;
            Integer rotateProp = MPVLib.getPropertyInt("video-params/rotate");
            int rotation = rotateProp != null ? rotateProp : 0;
            listener.onVideoFormat(mime, codec != null ? codec : "", width, height, fps, bitrate, rotation);
        } catch (Throwable ignored) {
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
        return "";
    }

    private void handleEndOfFile() {
        if (released || stopped) {
            return;
        }
        if (nextQueued) {
            if (currentEnded) {
                nextQueued = false;
                nextMediaId = null;
                nextUri = null;
                pendingNextSource = null;
                nextAppliedUri = null;
                currentEnded = false;
            } else {
                // P1-09：header 不兼容时下一集没有入 MPV playlist（pendingNextSource 非空），
                // 手动走 setSource 完整切集：先 applyHeaders 再 loadfile，不再用错误 header。
                if (pendingNextSource != null) {
                    PlaybackSource pending = pendingNextSource;
                    pendingNextSource = null;
                    nextQueued = false;
                    nextMediaId = null;
                    nextUri = null;
                    nextAppliedUri = null;
                    currentEnded = false;
                    pendingManualTransitionMediaId = pending.mediaId();
                    setSource(pending);
                    return;
                }
                currentEnded = true;
                if (listener != null) {
                    listener.onSeamlessTransitionStarting();
                }
                final int token = ++endWatchdogToken;
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (!released && token == endWatchdogToken && nextQueued) {
                            currentEnded = false;
                            stopped = true;
                            frameProbeToken++;
                            setState(KernelState.ENDED);
                            if (listener != null) {
                                listener.onIsPlayingChanged(false);
                            }
                        }
                    }
                }, 8_000L);
                return;
            }
        }
        if (!stopped) {
            stopped = true;
            frameProbeToken++;
            setState(KernelState.ENDED);
            releaseWake();
            abandonAudioFocus();
            if (listener != null) {
                listener.onIsPlayingChanged(false);
            }
        }
    }

    /** 仅当 `vo-configured` 尚未成立时再补绑，避免冷起播稳定状态下多余执行 `video-reload` 拖慢首帧。 */
    private void bindVideoOutputIfNeeded() {
        Surface target = surface;
        if (target == null || !target.isValid()) {
            return;
        }
        try {
            Boolean voConfigured = MPVLib.getPropertyBoolean("vo-configured");
            if (Boolean.TRUE.equals(voConfigured) && attachedSurface == target) {
                return;
            }
            MPVLib.attachSurface(target);
            attachedSurface = target;
            MPVLib.command(new String[]{"video-reload"});
        } catch (Throwable problem) {
            android.util.Log.w("HGTV-MPV", "bind video output failed", problem);
        }
    }

    private void startFirstFramePoll() {
        final int generation = ++firstFrameGeneration;
        firstFrameStartedAt = SystemClock.elapsedRealtime();
        firstFramePolling = true;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (released || !prepared) {
                    firstFramePolling = false;
                    return;
                }
                if (generation != firstFrameGeneration) {
                    return;
                }
                if (firstFrameDispatched) {
                    firstFramePolling = false;
                    return;
                }
                boolean videoUp = false;
                long elapsed = SystemClock.elapsedRealtime() - firstFrameStartedAt;
                try {
                    Boolean vo = MPVLib.getPropertyBoolean("vo-configured");
                    Integer width = MPVLib.getPropertyInt("width");
                    Double fps = MPVLib.getPropertyDouble("estimated-vf-fps");
                    Double videoPts = MPVLib.getPropertyDouble("video-pts");
                    boolean isConfigured = vo != null && vo && width != null && width > 0;
                    videoUp = isConfigured
                            && ((fps != null && fps > 0.1)
                            || (videoPts != null && videoPts > 0.0));
                    if (!videoUp && isConfigured && elapsed >= 1_500L) {
                        videoUp = true;
                    }
                } catch (Throwable ignored) {
                }
                if (videoUp) {
                    firstFramePolling = false;
                    dispatchFirstFrame();
                    return;
                }
                if (elapsed < 4_000L) {
                    main.postDelayed(this, 60L);
                } else {
                    firstFramePolling = false;
                }
            }
        }, 60L);
    }

    /** 播放期监测真实视频配置/帧率/时间推进，输出真实 `onVideoFrameRendered` 看门狗脉冲与缓冲进度。 */
    private void startFrameProbe() {
        if (released || !prepared || !playWhenReady || stopped) {
            return;
        }
        final int token = ++frameProbeToken;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (released || token != frameProbeToken || !prepared || !playWhenReady || stopped) {
                    return;
                }
                if (!bufferingForCache) {
                    try {
                        Boolean vo = MPVLib.getPropertyBoolean("vo-configured");
                        Double fps = MPVLib.getPropertyDouble("estimated-vf-fps");
                        Double pos = MPVLib.getPropertyDouble("time-pos");
                        boolean moved = pos != null && pos > lastProbeTimePos;
                        if (moved) {
                            lastProbeTimePos = pos;
                        }
                        if (Boolean.TRUE.equals(vo) && ((fps != null && fps > 0.5) || moved)) {
                            if (listener != null) {
                                listener.onVideoFrameRendered();
                                listener.onBufferedPositionChanged(getBufferedPosition());
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
                main.postDelayed(this, FRAME_PROBE_INTERVAL_MS);
            }
        }, FRAME_PROBE_INTERVAL_MS);
    }

    private void startEndWatch() {
        if (endWatching || released) {
            return;
        }
        endWatching = true;
        main.postDelayed(endWatch, 700L);
    }

    private final Runnable endWatch = new Runnable() {
        @Override
        public void run() {
            if (released || !endWatching) {
                return;
            }
            if (prepared && !stopped && !currentEnded) {
                try {
                    Boolean paused = MPVLib.getPropertyBoolean("pause");
                    Double duration = MPVLib.getPropertyDouble("duration");
                    Double position = MPVLib.getPropertyDouble("time-pos");
                    if (duration != null && position != null && duration > 0.5) {
                        if (position >= duration - 0.3) {
                            if ((paused == null || !paused)
                                    && lastEndWatchPosition >= 0
                                    && Math.abs(position - lastEndWatchPosition) < 0.01) {
                                lastEndWatchPosition = -1;
                                handleEndOfFile();
                            } else {
                                lastEndWatchPosition = position;
                            }
                        } else {
                            lastEndWatchPosition = position;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            if (!released && endWatching) {
                main.postDelayed(this, 700L);
            }
        }
    };

    private void dispatchFirstFrame() {
        if (firstFrameDispatched || !prepared) {
            return;
        }
        firstFrameDispatched = true;
        firstFrameGeneration++;
        firstFramePolling = false;
        if (listener != null) {
            listener.onFirstFrameRendered();
        }
    }

    private int playlistPosition() {
        try {
            Integer value = MPVLib.getPropertyInt("playlist-pos");
            return value == null ? -1 : value;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private void applyHeaders(PlaybackSource src) {
        Map<String, String> merged = new LinkedHashMap<>();
        if (config != null) {
            if (config.defaultHeaders() != null) {
                merged.putAll(config.defaultHeaders());
            }
            KernelHttpHeaders provider = config.headerProvider();
            if (provider != null && src.uri() != null) {
                Map<String, String> dynamic = provider.headersFor(src.uri());
                if (dynamic != null) {
                    merged.putAll(dynamic);
                }
            }
            if (config.userAgent() != null && !config.userAgent().isEmpty() && !merged.containsKey("User-Agent")) {
                merged.put("User-Agent", config.userAgent());
            }
        }
        if (src.headers() != null) {
            merged.putAll(src.headers());
        }
        StringBuilder value = new StringBuilder();
        for (Map.Entry<String, String> entry : merged.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            value.append(entry.getKey()).append(": ").append(entry.getValue()).append("\r\n");
        }
        if (value.length() == 0) {
            return;
        }
        try {
            MPVLib.setPropertyString("http-header-fields", value.toString());
        } catch (Throwable ignored) {
            try {
                MPVLib.setOptionString("http-header-fields", value.toString());
            } catch (Throwable ignoredAgain) {
            }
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

    private void fail(String code, String message, Throwable problem) {
        awaitingLoad = false;
        waitingForStartFile = false;
        KernelError error = KernelError.builder(code)
                .stage("mpv")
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
        android.util.Log.e(
                "HGTV-MPV",
                message + (problem == null ? "" : "：" + problem),
                problem);
        KernelError error = KernelError.builder(code)
                .stage("mpv")
                .message(message + (problem == null ? "" : "：" + problem.getMessage()))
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
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hgtv:mpv-kernel");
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

    /** 焦点瞬断：只暂停，不放弃焦点，否则收不到 GAIN。 */
    private void pauseForFocusLoss() {
        playWhenReady = false;
        frameProbeToken++;
        if (initialized) {
            try {
                MPVLib.setPropertyString("pause", "yes");
            } catch (Throwable ignored) {
            }
        }
        releaseWake();
        if (listener != null) {
            listener.onPlayWhenReadyChanged(false);
            listener.onIsPlayingChanged(false);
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
}
