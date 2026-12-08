// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.kernel.exo;

import android.content.Context;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Surface;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.Format;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.PlaybackParameters;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.SeekParameters;
import com.google.android.exoplayer2.analytics.AnalyticsListener;
import com.google.android.exoplayer2.audio.AudioAttributes;
import com.google.android.exoplayer2.decoder.DecoderReuseEvaluation;
import com.google.android.exoplayer2.mediacodec.MediaCodecInfo;
import com.google.android.exoplayer2.mediacodec.MediaCodecSelector;
import com.google.android.exoplayer2.mediacodec.MediaCodecUtil;
import com.google.android.exoplayer2.source.DefaultMediaSourceFactory;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.source.hls.HlsMediaSource;
import com.google.android.exoplayer2.upstream.BaseDataSource;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DataSourceException;
import com.google.android.exoplayer2.upstream.DataSpec;
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource;
import com.google.android.exoplayer2.upstream.HttpDataSource;
import com.google.android.exoplayer2.upstream.ResolvingDataSource;
import com.google.android.exoplayer2.util.MimeTypes;
import com.google.android.exoplayer2.video.VideoFrameMetadataListener;
import com.google.android.exoplayer2.video.VideoSize;
import com.hgtv.star.player.api.BufferProfile;
import com.hgtv.star.player.api.ContentType;
import com.hgtv.star.player.api.DecoderMode;
import com.hgtv.star.player.api.DrmConfig;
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
import com.hgtv.star.player.api.VideoScalingMode;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.net.ssl.SSLException;

/**
 * ExoPlayer 2.19.1 播放内核实现，与 {@code Media3PlaybackKernel} 保持 100% 行为与诊断对齐：
 * <ul>
 *   <li>250ms 起播 / 1000ms 重缓冲 / 15s 内存回看缓冲（{@code DefaultLoadControl}）；</li>
 *   <li>2s 关键帧吸附寻址（{@code SeekParameters}），兼顾拖动跟手度与定点精度；</li>
 *   <li>进程内 {@link KernelStreamProvider} 零回环读取；</li>
 *   <li>真实渲染帧心跳回调（节流 250ms 驱动宿主看门狗）；</li>
 *   <li>统一编码/解码器诊断与完整错误规范化映射。</li>
 * </ul>
 */
public final class ExoPlaybackKernel implements PlayerKernel {
    private static final int BUFFER_FOR_PLAYBACK_MS = 250;
    private static final int BUFFER_FOR_REBUFFER_MS = 1_000;
    private static final int BACK_BUFFER_DURATION_MS = 15_000;
    private static final long SEEK_TOLERANCE_US = 2_000_000L;
    private static final SeekParameters DEFAULT_SEEK_PARAMETERS =
            new SeekParameters(SEEK_TOLERANCE_US, SEEK_TOLERANCE_US);
    private static final long SCRUB_RAPID_WINDOW_MS = 450L;
    private static final long SCRUB_RESTORE_DELAY_MS = 400L;
    private static final int HTTP_CONNECT_TIMEOUT_MS = 8_000;
    private static final int HTTP_READ_TIMEOUT_MS = 12_000;
    private static final long FRAME_PING_INTERVAL_MS = 250L;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable restoreSeekParameters = () -> {
        dynamicScrubbing = false;
        applyEffectiveSeekParameters();
    };
    private PlayerKernelConfig config;
    private KernelListener listener;
    private ExoPlayer player;
    private Player.Listener playerListener;
    private AnalyticsListener analyticsListener;
    private VideoFrameMetadataListener frameMetadataListener;

    private Surface surface;
    private int kernelState = KernelState.IDLE;
    private boolean playWhenReady;
    private boolean looping;
    private float volume = 1f;
    private float speed = 1f;
    private int videoWidth;
    private int videoHeight;
    private long durationMs;
    private long bufferedMs;
    private boolean firstFrameDispatched;
    private KernelError lastError;
    private boolean released;
    private volatile long lastFrameNotifyMs;
    private boolean explicitScrubbing;
    private boolean dynamicScrubbing;
    private long lastSeekDispatchMs;
    private int reportedAudioSessionId;

    public ExoPlaybackKernel(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public void initialize(PlayerKernelConfig config, KernelListener listener) {
        this.config = config != null ? config : PlayerKernelConfig.builder().build();
        this.listener = listener;
        this.released = false;

        DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(context)
                .setEnableDecoderFallback(true)
                .setMediaCodecSelector(new ModeSelector(this.config.decoderMode()));

        int minBufferMs = resolveMinBufferMs(this.config.bufferProfile());
        int maxBufferMs = resolveMaxBufferMs(this.config.bufferProfile(), minBufferMs);
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(minBufferMs, maxBufferMs, BUFFER_FOR_PLAYBACK_MS, BUFFER_FOR_REBUFFER_MS)
                .setBackBuffer(BACK_BUFFER_DURATION_MS, true)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build();

        player = new ExoPlayer.Builder(context, renderersFactory)
                .setLoadControl(loadControl)
                .setSeekParameters(DEFAULT_SEEK_PARAMETERS)
                .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
                .build();

        player.setAudioAttributes(AudioAttributes.DEFAULT, this.config.audioFocus());
        player.setWakeMode(this.config.wakeLock() ? C.WAKE_MODE_NETWORK : C.WAKE_MODE_NONE);
        player.setRepeatMode(Player.REPEAT_MODE_OFF);
        player.setVolume(volume);
        player.setPlaybackParameters(new PlaybackParameters(speed));

        playerListener = createPlayerListener();
        analyticsListener = createAnalyticsListener();
        frameMetadataListener = createFrameMetadataListener();
        player.addListener(playerListener);
        player.addAnalyticsListener(analyticsListener);
        player.setVideoFrameMetadataListener(frameMetadataListener);
    }

    @Override
    public void setSurface(Surface surface) {
        Surface valid = (surface != null && surface.isValid()) ? surface : null;
        if (valid != null && this.surface == valid) return;
        this.surface = valid;
        if (player != null) {
            player.setVideoSurface(valid);
        }
    }

    @Override
    public void clearSurface() {
        this.surface = null;
        if (player != null) {
            player.clearVideoSurface();
        }
    }

    @Override
    public void setSource(PlaybackSource source) {
        if (player == null || source == null) return;
        firstFrameDispatched = false;
        lastError = null;
        MediaSource mediaSource = buildMediaSource(source);
        long startPositionMs = Math.max(0L, source.startPositionMs());
        if (startPositionMs > 0L) {
            player.setMediaSource(mediaSource, startPositionMs);
        } else {
            player.setMediaSource(mediaSource, true);
        }
    }

    @Override
    public boolean supportsSeamlessNext() {
        return true;
    }

    @Override
    public void setNextSource(PlaybackSource source) {
        if (player == null || source == null) return;
        clearNextSource();
        player.addMediaSource(buildMediaSource(source));
    }

    @Override
    public void clearNextSource() {
        if (player == null) return;
        int count = player.getMediaItemCount();
        int current = player.getCurrentMediaItemIndex();
        int removeFrom = Math.max(0, current + 1);
        if (count > removeFrom) {
            player.removeMediaItems(removeFrom, count);
        }
    }

    @Override
    public boolean advanceToNext() {
        if (player == null || !player.hasNextMediaItem()) return false;
        player.seekToNextMediaItem();
        return true;
    }

    @Override
    public void prepare() {
        if (player == null) return;
        lastError = null;
        player.prepare();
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
        main.removeCallbacks(restoreSeekParameters);
        explicitScrubbing = false;
        dynamicScrubbing = false;
        lastSeekDispatchMs = 0L;
        reportedAudioSessionId = 0;
        firstFrameDispatched = false;
        durationMs = 0L;
        bufferedMs = 0L;
        videoWidth = 0;
        videoHeight = 0;
        lastError = null;
        kernelState = KernelState.IDLE;
        if (player != null) {
            player.stop();
            player.clearMediaItems();
            applyEffectiveSeekParameters();
        }
    }

    @Override
    public void release() {
        if (released) return;
        released = true;
        explicitScrubbing = false;
        dynamicScrubbing = false;
        lastSeekDispatchMs = 0L;
        reportedAudioSessionId = 0;
        ExoPlayer target = player;
        player = null;
        surface = null;
        lastError = null;
        kernelState = KernelState.IDLE;
        if (target != null) {
            if (analyticsListener != null) target.removeAnalyticsListener(analyticsListener);
            if (playerListener != null) target.removeListener(playerListener);
            if (frameMetadataListener != null) target.clearVideoFrameMetadataListener(frameMetadataListener);
            target.clearVideoSurface();
            target.release();
        }
        main.removeCallbacksAndMessages(null);
        KernelListener cb = listener;
        listener = null;
        if (cb != null) cb.onReleased();
    }

    @Override
    public void setScrubbing(boolean scrubbing) {
        explicitScrubbing = scrubbing;
        if (!scrubbing) {
            dynamicScrubbing = false;
            main.removeCallbacks(restoreSeekParameters);
        }
        applyEffectiveSeekParameters();
    }

    @Override
    public void seekTo(long positionMs) {
        if (player == null) return;
        long now = SystemClock.elapsedRealtime();
        if (!explicitScrubbing && lastSeekDispatchMs > 0L && now - lastSeekDispatchMs <= SCRUB_RAPID_WINDOW_MS) {
            dynamicScrubbing = true;
            applyEffectiveSeekParameters();
            main.removeCallbacks(restoreSeekParameters);
            main.postDelayed(restoreSeekParameters, SCRUB_RESTORE_DELAY_MS);
        }
        lastSeekDispatchMs = now;
        player.seekTo(Math.max(0L, positionMs));
    }

    private void applyEffectiveSeekParameters() {
        if (player == null) return;
        boolean fast = explicitScrubbing || dynamicScrubbing;
        player.setSeekParameters(fast ? SeekParameters.CLOSEST_SYNC : DEFAULT_SEEK_PARAMETERS);
    }

    @Override
    public void setPlayWhenReady(boolean playWhenReady) {
        this.playWhenReady = playWhenReady;
        if (player != null) {
            player.setPlayWhenReady(playWhenReady);
        }
    }

    @Override
    public boolean getPlayWhenReady() {
        return player != null ? player.getPlayWhenReady() : playWhenReady;
    }

    @Override
    public void setVolume(float volume) {
        float clamped = Math.max(0f, Math.min(1f, volume));
        this.volume = clamped;
        if (player != null) {
            player.setVolume(clamped);
        }
    }

    @Override
    public float getVolume() {
        return player != null ? player.getVolume() : volume;
    }

    @Override
    public void setSpeed(float speed) {
        if (speed <= 0f) return;
        this.speed = speed;
        if (player != null) {
            player.setPlaybackParameters(new PlaybackParameters(speed));
        }
    }

    @Override
    public float getSpeed() {
        return player != null ? player.getPlaybackParameters().speed : speed;
    }

    @Override
    public void setAudioFocusEnabled(boolean enabled) {
        if (player != null) {
            player.setAudioAttributes(AudioAttributes.DEFAULT, enabled);
        }
    }

    @Override
    public void setWakeLockEnabled(boolean enabled) {
        if (player != null) {
            player.setWakeMode(enabled ? C.WAKE_MODE_NETWORK : C.WAKE_MODE_NONE);
        }
    }

    @Override
    public void setVideoScalingMode(int mode) {
        if (player == null) return;
        int scaling = (mode == VideoScalingMode.FILL || mode == VideoScalingMode.ZOOM)
                ? C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                : C.VIDEO_SCALING_MODE_SCALE_TO_FIT;
        player.setVideoScalingMode(scaling);
    }

    @Override
    public int getPlaybackState() {
        return kernelState;
    }

    @Override
    public boolean isPlaying() {
        return player != null && player.isPlaying();
    }

    @Override
    public long getCurrentPosition() {
        if (player == null) return 0L;
        return Math.max(0L, player.getCurrentPosition());
    }

    @Override
    public long getDuration() {
        if (player == null) return durationMs;
        long live = player.getDuration();
        if (live > 0L && live != C.TIME_UNSET && live != PlayerApi.TIME_UNSET) {
            durationMs = live;
        }
        return durationMs;
    }

    @Override
    public long getBufferedPosition() {
        if (player == null) return bufferedMs;
        long live = Math.max(0L, player.getBufferedPosition());
        bufferedMs = live;
        return live;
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
        this.looping = looping;
        if (player != null) {
            player.setRepeatMode(looping ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
        }
    }

    @Override
    public boolean isLooping() {
        return looping;
    }

    // ---------------------------------------------------------------- listeners

    private Player.Listener createPlayerListener() {
        return new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (released) return;
                int mapped = mapState(playbackState);
                if (kernelState == KernelState.ERROR && mapped == KernelState.IDLE) return;
                if (mapped == KernelState.READY) {
                    refreshTimelineMetrics();
                    dispatchAudioSessionIfChanged(player.getAudioSessionId());
                } else if (mapped == KernelState.BUFFERING) {
                    refreshBufferedMetric();
                }
                kernelState = mapped;
                if (listener != null) {
                    listener.onStateChanged(mapped);
                }
            }

            @Override
            public void onPlayWhenReadyChanged(boolean value, int reason) {
                if (released) return;
                playWhenReady = value;
                if (listener != null) {
                    listener.onPlayWhenReadyChanged(value);
                }
            }

            @Override
            public void onIsPlayingChanged(boolean playing) {
                if (!released && listener != null) {
                    listener.onIsPlayingChanged(playing);
                }
            }

            @Override
            public void onVideoSizeChanged(VideoSize size) {
                if (released) return;
                videoWidth = size.width;
                videoHeight = size.height;
                if (listener != null) {
                    listener.onVideoSizeChanged(size.width, size.height);
                }
            }

            @Override
            public void onRenderedFirstFrame() {
                if (released || firstFrameDispatched) return;
                firstFrameDispatched = true;
                if (listener != null) {
                    listener.onFirstFrameRendered();
                }
            }

            @Override
            public void onPositionDiscontinuity(
                    Player.PositionInfo oldPosition,
                    Player.PositionInfo newPosition,
                    int reason) {
                if (released || listener == null) return;
                if (reason == Player.DISCONTINUITY_REASON_SEEK
                        || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                    listener.onPositionDiscontinuity(Math.max(0L, newPosition.positionMs));
                }
            }

            @Override
            public void onMediaItemTransition(MediaItem mediaItem, int reason) {
                if (released || mediaItem == null) return;
                lastError = null;
                firstFrameDispatched = false;
                refreshTimelineMetrics();
                if (listener != null) {
                    listener.onMediaItemTransition(mediaItem.mediaId);
                }
            }

            @Override
            public void onPlaybackParametersChanged(PlaybackParameters playbackParameters) {
                if (released) return;
                speed = playbackParameters.speed;
                if (listener != null) {
                    listener.onSpeedChanged(playbackParameters.speed);
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                if (released) return;
                KernelError mapped = buildKernelError(error);
                lastError = mapped;
                kernelState = KernelState.ERROR;
                KernelListener currentListener = listener;
                if (currentListener != null) {
                    currentListener.onError(mapped);
                }
                // onError 回调（如相邻预加载释放）可能同步调用 release() 并置空 listener
                if (!released && listener != null) {
                    listener.onStateChanged(KernelState.ERROR);
                }
            }
        };
    }

    private AnalyticsListener createAnalyticsListener() {
        return new AnalyticsListener() {
            @Override
            public void onVideoInputFormatChanged(
                    EventTime eventTime,
                    Format format,
                    DecoderReuseEvaluation decoderReuseEvaluation) {
                if (released || format == null) return;
                if (format.width > 0) videoWidth = format.width;
                if (format.height > 0) videoHeight = format.height;
                if (listener != null) {
                    listener.onVideoFormat(
                            format.sampleMimeType != null ? format.sampleMimeType : "",
                            format.codecs != null ? format.codecs : "",
                            Math.max(0, format.width),
                            Math.max(0, format.height),
                            format.frameRate == Format.NO_VALUE ? 0f : format.frameRate,
                            format.bitrate == Format.NO_VALUE ? 0 : format.bitrate,
                            format.rotationDegrees == Format.NO_VALUE ? 0 : format.rotationDegrees);
                }
            }

            @Override
            public void onVideoDecoderInitialized(
                    EventTime eventTime,
                    String decoderName,
                    long initializedTimestampMs,
                    long initializationDurationMs) {
                if (!released && listener != null && decoderName != null) {
                    listener.onVideoDecoderInitialized(decoderName, initializationDurationMs);
                }
            }

            @Override
            public void onAudioSessionIdChanged(EventTime eventTime, int audioSessionId) {
                if (!released) {
                    dispatchAudioSessionIfChanged(audioSessionId);
                }
            }

            @Override
            public void onRenderedFirstFrame(EventTime eventTime, Object output, long renderTimeMs) {
                if (released || firstFrameDispatched) return;
                firstFrameDispatched = true;
                if (listener != null) {
                    listener.onFirstFrameRendered();
                }
            }
        };
    }

    private VideoFrameMetadataListener createFrameMetadataListener() {
        return (long presentationTimeUs, long releaseTimeNs, Format format, MediaFormat mediaFormat) -> {
            if (released || listener == null) return;
            long now = SystemClock.elapsedRealtime();
            if (now - lastFrameNotifyMs >= FRAME_PING_INTERVAL_MS) {
                lastFrameNotifyMs = now;
                main.post(() -> {
                    if (!released && listener != null) {
                        listener.onVideoFrameRendered();
                    }
                });
            }
        };
    }

    private void dispatchAudioSessionIfChanged(int sessionId) {
        if (sessionId > 0 && sessionId != reportedAudioSessionId) {
            reportedAudioSessionId = sessionId;
            if (!released && listener != null) {
                listener.onAudioSessionId(sessionId);
            }
        }
    }

    private void refreshTimelineMetrics() {
        if (player == null) return;
        long liveDuration = player.getDuration();
        durationMs = (liveDuration > 0L && liveDuration != C.TIME_UNSET && liveDuration != PlayerApi.TIME_UNSET)
                ? liveDuration
                : 0L;
        refreshBufferedMetric();
    }

    private void refreshBufferedMetric() {
        if (player == null) return;
        long liveBuffered = Math.max(0L, player.getBufferedPosition());
        if (liveBuffered != bufferedMs) {
            bufferedMs = liveBuffered;
            if (!released && listener != null) {
                listener.onBufferedPositionChanged(liveBuffered);
            }
        }
    }

    // ---------------------------------------------------------------- MediaSource & DataSource

    private MediaSource buildMediaSource(PlaybackSource source) {
        DataSource.Factory dataSourceFactory = createDataSourceFactory(source);
        String resolvedMime = resolveMimeType(source);

        MediaItem.Builder itemBuilder = new MediaItem.Builder()
                .setUri(Uri.parse(source.uri() != null ? source.uri() : ""));
        if (source.mediaId() != null) {
            itemBuilder.setMediaId(source.mediaId());
        }
        if (!resolvedMime.isEmpty()) {
            itemBuilder.setMimeType(resolvedMime);
        }
        DrmConfig drm = source.drm();
        if (drm != null && drm.schemeUuid() != null && !drm.schemeUuid().isEmpty()) {
            UUID scheme = parseUuid(drm.schemeUuid());
            if (scheme != null) {
                MediaItem.DrmConfiguration.Builder drmBuilder = new MediaItem.DrmConfiguration.Builder(scheme)
                        .setMultiSession(drm.multiSession());
                if (drm.licenseUrl() != null && !drm.licenseUrl().isEmpty()) {
                    drmBuilder.setLicenseUri(drm.licenseUrl());
                }
                if (drm.licenseHeaders() != null && !drm.licenseHeaders().isEmpty()) {
                    drmBuilder.setLicenseRequestHeaders(drm.licenseHeaders());
                }
                itemBuilder.setDrmConfiguration(drmBuilder.build());
            }
        }

        MediaItem mediaItem = itemBuilder.build();
        if (MimeTypes.APPLICATION_M3U8.equals(resolvedMime)) {
            return new HlsMediaSource.Factory(dataSourceFactory)
                    .setAllowChunklessPreparation(true)
                    .createMediaSource(mediaItem);
        }
        if (drm == null && !MimeTypes.APPLICATION_MPD.equals(resolvedMime)) {
            return new ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem);
        }
        return new DefaultMediaSourceFactory(dataSourceFactory).createMediaSource(mediaItem);
    }

    private DataSource.Factory createDataSourceFactory(PlaybackSource source) {
        KernelStreamProvider provider = source.streamProvider();
        if (provider != null) {
            return () -> new StreamProviderDataSource(provider);
        }

        String userAgent = (config != null && config.userAgent() != null && !config.userAgent().isEmpty())
                ? config.userAgent()
                : "HGTV/1.0";
        DefaultHttpDataSource.Factory httpFactory = new DefaultHttpDataSource.Factory()
                .setUserAgent(userAgent)
                .setConnectTimeoutMs(HTTP_CONNECT_TIMEOUT_MS)
                .setReadTimeoutMs(HTTP_READ_TIMEOUT_MS)
                .setAllowCrossProtocolRedirects(true);

        Map<String, String> staticHeaders = new LinkedHashMap<>();
        if (config != null && config.defaultHeaders() != null) {
            staticHeaders.putAll(config.defaultHeaders());
        }
        if (source.headers() != null) {
            staticHeaders.putAll(source.headers());
        }
        if (!staticHeaders.isEmpty()) {
            httpFactory.setDefaultRequestProperties(staticHeaders);
        }

        KernelHttpHeaders headerProvider = config != null ? config.headerProvider() : null;
        if (headerProvider == null) {
            return httpFactory;
        }
        return new ResolvingDataSource.Factory(httpFactory, dataSpec -> {
            Map<String, String> dynamic = headerProvider.headersFor(dataSpec.uri.toString());
            if (dynamic == null || dynamic.isEmpty()) {
                return dataSpec;
            }
            Map<String, String> merged = new LinkedHashMap<>(dynamic);
            merged.putAll(dataSpec.httpRequestHeaders);
            return dataSpec.buildUpon().setHttpRequestHeaders(merged).build();
        });
    }

    private static String resolveMimeType(PlaybackSource source) {
        if (source.mimeType() != null && !source.mimeType().isEmpty()) {
            return source.mimeType();
        }
        String contentType = source.contentType();
        if (ContentType.HLS.equals(contentType)) return MimeTypes.APPLICATION_M3U8;
        if (ContentType.DASH.equals(contentType)) return MimeTypes.APPLICATION_MPD;
        if (ContentType.MP4.equals(contentType)) return MimeTypes.VIDEO_MP4;
        if (ContentType.MKV.equals(contentType)) return MimeTypes.VIDEO_MATROSKA;
        String uri = source.uri();
        if (uri != null) {
            String lower = uri.toLowerCase(Locale.ROOT);
            if (lower.contains(".m3u8")) return MimeTypes.APPLICATION_M3U8;
            if (lower.contains(".mpd")) return MimeTypes.APPLICATION_MPD;
        }
        return "";
    }

    private static UUID parseUuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static final class StreamProviderDataSource extends BaseDataSource {
        private final KernelStreamProvider provider;
        private Uri uri;
        private long position;
        private long bytesRemaining;
        private boolean opened;

        StreamProviderDataSource(KernelStreamProvider provider) {
            super(false);
            this.provider = provider;
        }

        @Override
        public long open(DataSpec dataSpec) throws IOException {
            uri = dataSpec.uri;
            position = dataSpec.position;
            transferInitializing(dataSpec);

            long total = provider.length();
            if (total >= 0L && position > total) {
                throw new DataSourceException(DataSourceException.POSITION_OUT_OF_RANGE);
            }
            if (dataSpec.length != C.LENGTH_UNSET) {
                bytesRemaining = dataSpec.length;
            } else if (total >= 0L) {
                bytesRemaining = total - position;
            } else {
                bytesRemaining = C.LENGTH_UNSET;
            }

            opened = true;
            transferStarted(dataSpec);
            return bytesRemaining;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (length == 0) return 0;
            if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT;

            int toRead = bytesRemaining == C.LENGTH_UNSET
                    ? length
                    : (int) Math.min(length, bytesRemaining);
            int read = provider.read(position, buffer, offset, toRead);
            if (read < 0) {
                return C.RESULT_END_OF_INPUT;
            }
            position += read;
            if (bytesRemaining != C.LENGTH_UNSET) {
                bytesRemaining -= read;
            }
            bytesTransferred(read);
            return read;
        }

        
        @Override
        public Uri getUri() {
            return uri;
        }

        @Override
        public void close() {
            uri = null;
            if (opened) {
                opened = false;
                transferEnded();
            }
        }
    }

    // ---------------------------------------------------------------- config / errors / codec selector

    private static int resolveMinBufferMs(int profile) {
        if (profile == BufferProfile.LOW) return 6_000;
        if (profile == BufferProfile.HIGH) return 25_000;
        return 15_000;
    }

    private static int resolveMaxBufferMs(int profile, int minBufferMs) {
        int raw;
        if (profile == BufferProfile.LOW) raw = 15_000;
        else if (profile == BufferProfile.HIGH) raw = 60_000;
        else raw = 35_000;
        return Math.max(minBufferMs, raw);
    }

    private static int mapState(int playbackState) {
        switch (playbackState) {
            case Player.STATE_BUFFERING:
                return KernelState.BUFFERING;
            case Player.STATE_READY:
                return KernelState.READY;
            case Player.STATE_ENDED:
                return KernelState.ENDED;
            case Player.STATE_IDLE:
            default:
                return KernelState.IDLE;
        }
    }

    private static KernelError buildKernelError(PlaybackException error) {
        String code = canonicalFor(error);
        Integer httpStatus = extractHttpStatus(error);
        boolean retryable = isRetryable(error.errorCode, httpStatus);
        String msg = error.getMessage();
        return KernelError.builder(code)
                .stage("playback")
                .message(msg != null && !msg.isEmpty() ? msg : error.getErrorCodeName())
                .retryable(retryable)
                .httpStatus(httpStatus)
                .upstreamCode(String.valueOf(error.errorCode))
                .upstreamMessage(msg)
                .cause(error)
                .build();
    }

    private static Integer extractHttpStatus(Throwable error) {
        Throwable cursor = error;
        int depth = 0;
        while (cursor != null && depth++ < 10) {
            if (cursor instanceof HttpDataSource.InvalidResponseCodeException) {
                return ((HttpDataSource.InvalidResponseCodeException) cursor).responseCode;
            }
            cursor = cursor.getCause();
        }
        return null;
    }

    private static boolean hasCause(Throwable error, Class<? extends Throwable> type) {
        Throwable cursor = error;
        int depth = 0;
        while (cursor != null && depth++ < 10) {
            if (type.isInstance(cursor)) return true;
            cursor = cursor.getCause();
        }
        return false;
    }

    private static String canonicalFor(PlaybackException error) {
        Integer httpStatus = extractHttpStatus(error);
        if (httpStatus != null) {
            if (httpStatus == 401) return KernelErrorCode.HTTP_401;
            if (httpStatus == 403) return KernelErrorCode.HTTP_403;
            if (httpStatus == 404) return KernelErrorCode.HTTP_404;
            if (httpStatus == 416) return KernelErrorCode.HTTP_416;
            if (httpStatus == 429) return KernelErrorCode.HTTP_429;
            if (httpStatus >= 500) return KernelErrorCode.HTTP_5XX;
            return KernelErrorCode.HTTP_OTHER;
        }
        if (hasCause(error, UnknownHostException.class)) return KernelErrorCode.NET_DNS;
        if (hasCause(error, SocketTimeoutException.class)) return KernelErrorCode.NET_TIMEOUT;
        if (hasCause(error, SSLException.class)) return KernelErrorCode.NET_TLS;
        if (hasCause(error, ConnectException.class)) return KernelErrorCode.NET_CONNECT;

        switch (error.errorCode) {
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED:
                return KernelErrorCode.NET_CONNECT;
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT:
                return KernelErrorCode.NET_TIMEOUT;
            case PlaybackException.ERROR_CODE_TIMEOUT:
                return KernelErrorCode.PLAYER_TIMEOUT;
            case PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND:
                return KernelErrorCode.MEDIA_NOT_FOUND;
            case PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE:
                return KernelErrorCode.PLAYER_RANGE_INVALID;
            case PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS:
                return KernelErrorCode.HTTP_OTHER;
            case PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE:
            case PlaybackException.ERROR_CODE_IO_NO_PERMISSION:
            case PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED:
            case PlaybackException.ERROR_CODE_IO_UNSPECIFIED:
                return KernelErrorCode.PLAYER_IO_UNSPECIFIED;
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED:
                return KernelErrorCode.PLAYER_CONTAINER_MALFORMED;
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED:
                return KernelErrorCode.PLAYER_CONTAINER_UNSUPPORTED;
            case PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED:
                return KernelErrorCode.PLAYER_MANIFEST_MALFORMED;
            case PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED:
                return KernelErrorCode.PLAYER_MANIFEST_UNSUPPORTED;
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED:
                return KernelErrorCode.PLAYER_DECODER_INIT_FAILED;
            case PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED:
                return KernelErrorCode.PLAYER_DECODER_QUERY_FAILED;
            case PlaybackException.ERROR_CODE_DECODING_FAILED:
                return KernelErrorCode.PLAYER_DECODING_FAILED;
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES:
                return KernelErrorCode.PLAYER_FORMAT_EXCEEDS_CAPABILITIES;
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED:
                return KernelErrorCode.PLAYER_FORMAT_UNSUPPORTED;
            case PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED:
                return KernelErrorCode.PLAYER_AUDIO_INIT_FAILED;
            case PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED:
                return KernelErrorCode.PLAYER_AUDIO_WRITE_FAILED;
            case PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED:
                return KernelErrorCode.PLAYER_VIDEO_FRAME_PROCESSOR_INIT_FAILED;
            case PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED:
                return KernelErrorCode.PLAYER_VIDEO_FRAME_PROCESSING_FAILED;
            case PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW:
                return KernelErrorCode.PLAYER_LIVE_WINDOW;
            case PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK:
                return KernelErrorCode.PLAYER_RUNTIME_CHECK;
            case PlaybackException.ERROR_CODE_REMOTE_ERROR:
                return KernelErrorCode.PLAYER_REMOTE_ERROR;
            case PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED:
                return KernelErrorCode.DRM_SCHEME_UNSUPPORTED;
            case PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED:
                return KernelErrorCode.DRM_PROVISIONING_FAILED;
            case PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED:
                return KernelErrorCode.DRM_LICENSE_ACQUISITION_FAILED;
            case PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED:
                return KernelErrorCode.DRM_LICENSE_EXPIRED;
            case PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED:
                return KernelErrorCode.DRM_DEVICE_REVOKED;
            case PlaybackException.ERROR_CODE_DRM_UNSPECIFIED:
            case PlaybackException.ERROR_CODE_DRM_CONTENT_ERROR:
            case PlaybackException.ERROR_CODE_DRM_DISALLOWED_OPERATION:
            case PlaybackException.ERROR_CODE_DRM_SYSTEM_ERROR:
                return KernelErrorCode.DRM_UNSPECIFIED;
            default:
                return KernelErrorCode.PLAYER_UNKNOWN;
        }
    }

    private static boolean isRetryable(int errorCode, Integer httpStatus) {
        if (httpStatus != null) {
            return httpStatus == 408 || httpStatus == 429 || httpStatus >= 500;
        }
        return errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                || errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                || errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                || errorCode == PlaybackException.ERROR_CODE_TIMEOUT
                || errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW;
    }

    private static final class ModeSelector implements MediaCodecSelector {
        private final int mode;

        ModeSelector(int mode) {
            this.mode = mode;
        }

        @Override
        public List<MediaCodecInfo> getDecoderInfos(
                String mimeType,
                boolean requiresSecureDecoder,
                boolean requiresTunnelingDecoder) throws MediaCodecUtil.DecoderQueryException {
            List<MediaCodecInfo> all = MediaCodecSelector.DEFAULT
                    .getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder);
            if (mode == DecoderMode.AUTO || all.size() <= 1) {
                return all;
            }
            List<MediaCodecInfo> primary = new ArrayList<>(all.size());
            List<MediaCodecInfo> fallback = new ArrayList<>(all.size());
            for (MediaCodecInfo info : all) {
                boolean prefer = (mode == DecoderMode.HARDWARE) ? !info.softwareOnly : info.softwareOnly;
                if (prefer) {
                    primary.add(info);
                } else {
                    fallback.add(info);
                }
            }
            if (primary.isEmpty()) return fallback;
            primary.addAll(fallback);
            return primary;
        }
    }
}
