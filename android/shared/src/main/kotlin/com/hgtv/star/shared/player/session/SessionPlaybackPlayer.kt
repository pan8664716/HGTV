// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.LoudnessEnhancer
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceView
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.player.api.AnalyticsListener
import com.hgtv.star.player.api.AudioAttributes
import com.hgtv.star.player.api.C
import com.hgtv.star.player.api.Format
import com.hgtv.star.player.api.KernelError
import com.hgtv.star.player.api.KernelErrorCode
import com.hgtv.star.player.api.KernelListener
import com.hgtv.star.player.api.KernelState
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.PlaybackException
import com.hgtv.star.player.api.PlaybackParameters
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.player.api.PlaybackSource
import com.hgtv.star.player.api.Player
import com.hgtv.star.player.api.PlayerKernelConfig
import com.hgtv.star.player.api.PlayerSeamlessMode
import com.hgtv.star.player.api.Timeline
import com.hgtv.star.player.api.Tracks
import com.hgtv.star.player.api.VideoFrameMetadataListener
import com.hgtv.star.player.api.VideoSize
import com.hgtv.star.player.host.KernelHandle
import com.hgtv.star.player.host.KernelHost
import com.hgtv.star.shared.player.RemoteVideoStreamProvider
import com.hgtv.star.shared.player.SystemStreamProxy
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 统一播放器会话：页面只认这个类，底下是任意 [PlayerKernel]。
 *
 * 状态机、播放意图、片源、预加载和代理生命周期都在这里；内核只负责原语。
 */
class SessionPlaybackPlayer(
    private val context: Context,
    initialHandle: KernelHandle,
    private val config: PlayerKernelConfig = PlayerKernelConfig.builder().build(),
) : PlaybackPlayer, KernelListener {
    interface SeamlessFrameListener {
        fun onBeforeSeamlessAdvance(proceed: () -> Unit)
        fun onSeamlessFirstFrame()
    }

    interface StandbySurfaceHost {
        fun acquireStandbySurface(onReady: (Surface) -> Unit)
        fun commitStandbySurface()
        fun releaseStandbySurface()
    }

    private var activeHandle: KernelHandle = initialHandle
    private val kernel get() = activeHandle.kernel
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Player.Listener>()
    private val analytics = CopyOnWriteArrayList<AnalyticsListener>()
    private val mediaItems = ArrayList<MediaItem>()
    private val proxies = HashMap<String, AutoCloseable>()

    private var currentIndex = -1
    private var state = Player.STATE_IDLE
    private var playWhenReadyFlag = false
    private var volume = 1f
    private var speed = 1f
    private var repeatMode = Player.REPEAT_MODE_OFF
    private var surface: Surface? = null
    private var videoWidth = 0
    private var videoHeight = 0
    private var videoFormat: Format = Format("", "", "", 0, 0, 0f, 0, 0)
    private var bufferedMs = 0L
    private var durationMs = 0L
    private var lastError: PlaybackException? = null
    private var firstFrameSeen = false
    private var prepared = false
    private var released = false
    val isReleased: Boolean get() = released
    private var frameListener: VideoFrameMetadataListener? = null
    private var frameHeartbeat: Runnable? = null
    @Volatile
    private var kernelReportsVideoFrames = false
    var seamlessFrameListener: SeamlessFrameListener? = null
    private var pendingAdvance = false
    private var nextQueuedMediaId: String? = null
    private var pendingSeekTransitionIndex = -1

    private var standbySurfaceHost: StandbySurfaceHost? = null
    private var standbyHandle: KernelHandle? = null
    private var standbyMediaId: String? = null
    private var standbySurface: Surface? = null
    private var standbyProxy: AutoCloseable? = null
    private var standbyPrepared = false
    private var standbyReady = false
    private var standbyDurationMs = 0L
    private var standbyBufferedMs = 0L
    private var standbyVideoWidth = 0
    private var standbyVideoHeight = 0
    private var standbyVideoFormat: Format = Format("", "", "", 0, 0, 0f, 0, 0)
    private var standbyFirstFrameSeen = false
    private var standbyDecoderName: String? = null
    private var standbyDecoderInitMs = 0L
    private var standbyAudioSessionId = 0
    private var pendingStandbySwap = false
    private var standbySwapTimeout: Runnable? = null
    private var pendingCommitSurface: Surface? = null
    private var retiringHandle: KernelHandle? = null
    private var retiringProxy: AutoCloseable? = null
    private var audioFocusEnabledFlag = config.audioFocus()
    private var wakeLockEnabledFlag = config.wakeLock()
    private var videoScalingModeFlag: Int? = null
    private val isTvDevice = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    private var attachedAudioSessionId = 0
    private var loudnessEnhancer: LoudnessEnhancer? = null

    val kernelId: String get() = activeHandle.descriptor.id()
    val kernelLabel: String get() = activeHandle.descriptor.displayName()
    val hasRenderedFirstFrame: Boolean get() = firstFrameSeen
    private val seamlessMode: PlayerSeamlessMode
        get() = activeHandle.descriptor.behavior().seamlessMode()
    private val useHostDualSeamless: Boolean
        get() {
            if (!activeHandle.descriptor.behavior().supportsConcurrentInstances()) return false
            return when (seamlessMode) {
                PlayerSeamlessMode.HOST_DUAL -> standbySurfaceHost != null
                PlayerSeamlessMode.UNSPECIFIED -> legacyUseHostDualSeamless
                else -> false
            }
        }
    private val legacyUseHostDualSeamless: Boolean
        get() = (kernelId == "system" || kernelId == "ijk") && standbySurfaceHost != null

    /** 内核或宿主双实例是否能把下一集无缝接上。 */
    val supportsSeamlessNext: Boolean
        get() = when (seamlessMode) {
            PlayerSeamlessMode.NATIVE -> runCatching { kernel.supportsSeamlessNext() }.getOrDefault(false)
            PlayerSeamlessMode.HOST_DUAL -> useHostDualSeamless
            PlayerSeamlessMode.NONE -> false
            PlayerSeamlessMode.UNSPECIFIED ->
                useHostDualSeamless ||
                    runCatching { kernel.supportsSeamlessNext() }.getOrDefault(false)
        }

    fun setStandbySurfaceHost(host: StandbySurfaceHost?) {
        if (standbySurfaceHost === host) return
        val oldHost = standbySurfaceHost
        standbySurfaceHost = host
        if (oldHost != null && host == null) {
            finishPendingStandbyCommit(commitView = false)
            oldHost.releaseStandbySurface()
            standbySurface = null
        }
        val currentStandby = standbyHandle
        if (!released && currentStandby != null && !standbyPrepared) {
            prepareStandbyHandle(currentStandby)
        } else if (oldHost == null && host != null && !released && currentStandby == null && useHostDualSeamless) {
            syncNextSource()
        }
    }

    override fun addListener(listener: Player.Listener) {
        listeners += listener
        // 推荐页会把已经预渲染过的播放器重新挂到另一块 PlaybackView 上。
        // ExoPlayer 的 onRenderedFirstFrame 每个媒体项只发一次；新 View 挂上来时
        // 收不到，快门就会一直盖着。这里给新监听补发一次，让 View 立刻开快门。
        if (firstFrameSeen) {
            main.post {
                if (!released && listeners.contains(listener)) {
                    runCatching { listener.onRenderedFirstFrame() }
                }
            }
        }
    }

    override fun removeListener(listener: Player.Listener) {
        listeners -= listener
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReadyFlag == playWhenReady) return
        playWhenReadyFlag = playWhenReady
        kernel.setPlayWhenReady(playWhenReady)
        dispatch { it.onPlayWhenReadyChanged(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) }
    }

    override fun getPlayWhenReady(): Boolean = playWhenReadyFlag

    override fun getPlaybackState(): Int = state

    override fun isPlaying(): Boolean = runCatching { kernel.isPlaying() }.getOrDefault(false)

    override fun getCurrentPosition(): Long =
        runCatching { kernel.getCurrentPosition() }.getOrDefault(0L)

    override fun getDuration(): Long {
        val live = runCatching { kernel.getDuration() }.getOrDefault(0L)
        if (live > 0L && live != com.hgtv.star.player.api.PlayerApi.TIME_UNSET) durationMs = live
        return durationMs
    }

    override fun getBufferedPosition(): Long =
        if (bufferedMs > 0L) bufferedMs else getCurrentPosition()

    override fun getBufferedPercentage(): Int {
        val total = getDuration()
        if (total <= 0L) return 0
        return (getBufferedPosition() * 100 / total).toInt().coerceIn(0, 100)
    }

    override fun getPlaybackLooper(): Looper = Looper.getMainLooper()

    override fun getMediaItemCount(): Int = mediaItems.size

    override fun getMediaItemAt(index: Int): MediaItem? = mediaItems.getOrNull(index)

    override fun getCurrentMediaItem(): MediaItem? = mediaItems.getOrNull(currentIndex)

    override fun getCurrentMediaItemIndex(): Int = currentIndex

    override fun hasNextMediaItem(): Boolean = currentIndex + 1 < mediaItems.size

    override fun hasPreviousMediaItem(): Boolean = currentIndex > 0

    override fun seekToNextMediaItem() {
        if (hasNextMediaItem()) seekTo(currentIndex + 1, 0L)
    }

    override fun seekToPreviousMediaItem() {
        if (hasPreviousMediaItem()) seekTo(currentIndex - 1, 0L)
    }

    override fun setScrubbing(scrubbing: Boolean) {
        runCatching { kernel.setScrubbing(scrubbing) }
    }

    override fun seekTo(positionMs: Long) {
        kernel.seekTo(positionMs.coerceAtLeast(0L))
        dispatch { it.onPositionDiscontinuity(
            Player.PositionInfo(null, currentIndex, null, currentIndex, positionMs, positionMs, -1, -1),
            Player.PositionInfo(null, currentIndex, null, currentIndex, positionMs, positionMs, -1, -1),
            Player.DISCONTINUITY_REASON_SEEK,
        ) }
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        if (mediaItemIndex !in mediaItems.indices) return
        if (mediaItemIndex != currentIndex) {
            if (mediaItemIndex == currentIndex + 1 && positionMs <= 0L && useHostDualSeamless) {
                if (promoteStandbyIfReady(Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)) return
            } else if (mediaItemIndex == currentIndex + 1 && positionMs <= 0L && kernel.supportsSeamlessNext()) {
                syncNextSource()
                pendingSeekTransitionIndex = mediaItemIndex
                val advanced = runCatching { kernel.advanceToNext() }.getOrDefault(false)
                if (advanced) {
                    if (currentIndex == mediaItemIndex) {
                        pendingSeekTransitionIndex = -1
                    }
                    return
                }
                pendingSeekTransitionIndex = -1
            }
            pendingSeekTransitionIndex = -1
            currentIndex = mediaItemIndex
            applySource(mediaItems[mediaItemIndex], positionMs)
            prepareInternal()
            kernel.setPlayWhenReady(playWhenReadyFlag)
            syncNextSource()
            dispatch { it.onMediaItemTransition(mediaItems[currentIndex], Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) }
        } else {
            seekTo(positionMs)
        }
    }

    override fun setPlaybackSpeed(speed: Float) {
        if (speed <= 0f) return
        this.speed = speed
        kernel.setSpeed(speed)
        standbyHandle?.let { runCatching { it.kernel.setSpeed(speed) } }
        dispatch { it.onPlaybackParametersChanged(PlaybackParameters(speed)) }
    }

    override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters(speed)

    override fun getVolume(): Float = volume

    override fun setVolume(volume: Float) {
        this.volume = volume.coerceIn(0f, 1f)
        kernel.setVolume(this.volume)
        standbyHandle?.let { runCatching { it.kernel.setVolume(this.volume) } }
    }

    override fun getRepeatMode(): Int = repeatMode

    override fun setRepeatMode(repeatMode: Int) {
        this.repeatMode = repeatMode
        kernel.setLooping(repeatMode == Player.REPEAT_MODE_ONE)
    }

    override fun getVideoSize(): VideoSize = VideoSize(videoWidth, videoHeight)

    override fun getCurrentTracks(): Tracks {
        if (videoWidth <= 0 || videoHeight <= 0) return Tracks.EMPTY
        return Tracks(listOf(Tracks.TrackGroup(C.TRACK_TYPE_VIDEO, true, listOf(videoFormat))))
    }

    override fun getPlayerError(): PlaybackException? = lastError

    override fun prepare() {
        if (released || mediaItems.isEmpty()) return
        if (currentIndex !in mediaItems.indices) currentIndex = 0
        prepareInternal()
    }

    override fun play() {
        if (released) return
        setPlayWhenReady(true)
    }

    override fun pause() {
        if (released) return
        setPlayWhenReady(false)
    }

    override fun stop() {
        if (released) return
        nextQueuedMediaId = null
        pendingSeekTransitionIndex = -1
        disposeStandby()
        runCatching { kernel.stop() }
        prepared = false
        releaseLoudnessEnhancer()
        setState(Player.STATE_IDLE)
        closeProxies()
    }

    override fun release() {
        if (released) return
        released = true
        pendingAdvance = false
        seamlessFrameListener = null
        stopFrameHeartbeat()
        disposeStandby()
        // 先摘输出面再停/释放：Media3 的 setVideoSurface 是异步消息，顺序反过来
        // 会让消息落到已经释放的 codec 上（native_setSurface IllegalStateException）。
        runCatching { kernel.clearSurface() }
        runCatching { kernel.stop() }
        releaseLoudnessEnhancer()
        closeProxies()
        activeHandle.release()
        listeners.clear()
        analytics.clear()
        frameListener = null
        surface = null
    }

    override fun setMediaItem(mediaItem: MediaItem) {
        setMediaItem(mediaItem, 0L)
    }

    override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) {
        if (released) return
        mediaItems.clear()
        mediaItems += mediaItem
        currentIndex = 0
        applySource(mediaItem, startPositionMs)
        dispatch { it.onTimelineChanged(Timeline(), Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) }
        dispatch { it.onMediaItemTransition(mediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) }
    }

    override fun addMediaItem(mediaItem: MediaItem) {
        mediaItems += mediaItem
        if (currentIndex < 0) {
            currentIndex = 0
            applySource(mediaItem, 0L)
        } else {
            syncNextSource()
        }
        dispatch { it.onTimelineChanged(Timeline(), Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) }
    }

    override fun addMediaItem(index: Int, mediaItem: MediaItem) {
        val at = index.coerceIn(0, mediaItems.size)
        mediaItems.add(at, mediaItem)
        if (currentIndex >= at) currentIndex++
        syncNextSource()
        dispatch { it.onTimelineChanged(Timeline(), Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) }
    }

    override fun removeMediaItem(index: Int) {
        if (index !in mediaItems.indices) return
        val removed = mediaItems.removeAt(index)
        closeProxy(removed.mediaId)
        if (index < currentIndex) currentIndex--
        if (currentIndex >= mediaItems.size) currentIndex = mediaItems.lastIndex
        syncNextSource()
        dispatch { it.onTimelineChanged(Timeline(), Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) }
    }

    override fun removeMediaItems(fromIndex: Int, toIndex: Int) {
        val end = toIndex.coerceAtMost(mediaItems.size)
        if (fromIndex < 0 || fromIndex >= end) return
        val removed = mediaItems.subList(fromIndex, end).toList()
        removed.forEach { closeProxy(it.mediaId) }
        mediaItems.subList(fromIndex, end).clear()
        if (currentIndex >= end) currentIndex -= end - fromIndex
        if (currentIndex >= mediaItems.size) currentIndex = mediaItems.lastIndex
        syncNextSource()
        dispatch { it.onTimelineChanged(Timeline(), Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) }
    }

    override fun clearMediaItems() {
        nextQueuedMediaId = null
        pendingSeekTransitionIndex = -1
        disposeStandby()
        runCatching { kernel.stop() }
        mediaItems.clear()
        currentIndex = -1
        prepared = false
        setState(Player.STATE_IDLE)
        closeProxies()
        dispatch { it.onTimelineChanged(Timeline(), Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) }
    }

    override fun setVideoSurface(surface: Surface?) {
        val valid = surface?.takeIf { it.isValid }
        if (valid != null && this.surface === valid) return
        this.surface = valid
        kernel.setSurface(valid)
    }

    override fun clearVideoSurface() {
        surface = null
        kernel.clearSurface()
    }

    override fun getVideoSurface(): Surface? = surface

    override fun setAudioAttributes(audioAttributes: AudioAttributes, handleAudioFocus: Boolean) {
        audioFocusEnabledFlag = handleAudioFocus
        kernel.setAudioFocusEnabled(handleAudioFocus)
    }

    override fun setHandleAudioBecomingNoisy(handleAudioBecomingNoisy: Boolean) = Unit

    override fun setWakeMode(wakeMode: Int) {
        wakeLockEnabledFlag = wakeMode != C.WAKE_MODE_NONE
        kernel.setWakeLockEnabled(wakeLockEnabledFlag)
    }

    override fun setVideoScalingMode(videoScalingMode: Int) {
        videoScalingModeFlag = videoScalingMode
        kernel.setVideoScalingMode(videoScalingMode)
        standbyHandle?.let { runCatching { it.kernel.setVideoScalingMode(videoScalingMode) } }
    }

    override fun setVideoTrackEnabled(enabled: Boolean) = Unit

    override fun setVideoFrameMetadataListener(listener: VideoFrameMetadataListener?) {
        frameListener = listener
        if (listener != null) startFrameHeartbeat() else stopFrameHeartbeat()
    }

    override fun clearVideoFrameMetadataListener(listener: VideoFrameMetadataListener?) {
        if (frameListener === listener) {
            frameListener = null
            stopFrameHeartbeat()
        }
    }

    override fun addAnalyticsListener(listener: AnalyticsListener) {
        analytics += listener
    }

    override fun removeAnalyticsListener(listener: AnalyticsListener) {
        analytics -= listener
    }

    override fun setVideoSurfaceView(surfaceView: SurfaceView?) {
        setVideoSurface(surfaceView?.holder?.surface)
    }

    // ---------------------------------------------------------------- KernelListener

    override fun onStateChanged(state: Int) = onHandleStateChanged(activeHandle, state)

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean) =
        onHandlePlayWhenReadyChanged(activeHandle, playWhenReady)

    override fun onIsPlayingChanged(isPlaying: Boolean) =
        onHandleIsPlayingChanged(activeHandle, isPlaying)

    override fun onVideoSizeChanged(width: Int, height: Int) =
        onHandleVideoSizeChanged(activeHandle, width, height)

    override fun onVideoFormat(
        mimeType: String?,
        codecs: String?,
        width: Int,
        height: Int,
        frameRate: Float,
        bitrate: Int,
        rotationDegrees: Int,
    ) = onHandleVideoFormat(activeHandle, mimeType, codecs, width, height, frameRate, bitrate, rotationDegrees)

    override fun onVideoDecoderInitialized(decoderName: String?, initializationDurationMs: Long) =
        onHandleVideoDecoderInitialized(activeHandle, decoderName, initializationDurationMs)

    override fun onFirstFrameRendered() = onHandleFirstFrameRendered(activeHandle)

    override fun onVideoFrameRendered() = onHandleVideoFrameRendered(activeHandle)

    override fun onBufferedPositionChanged(positionMs: Long) =
        onHandleBufferedPositionChanged(activeHandle, positionMs)

    override fun onPositionDiscontinuity(positionMs: Long) =
        onHandlePositionDiscontinuity(activeHandle, positionMs)

    override fun onSeamlessTransitionStarting() =
        onHandleSeamlessTransitionStarting(activeHandle)

    override fun onMediaItemTransition(mediaId: String) =
        onHandleMediaItemTransition(activeHandle, mediaId)

    override fun onSpeedChanged(speed: Float) = onHandleSpeedChanged(activeHandle, speed)

    override fun onAudioSessionId(audioSessionId: Int) =
        onHandleAudioSessionId(activeHandle, audioSessionId)

    override fun onError(error: KernelError) = onHandleError(activeHandle, error)

    override fun onReleased() = Unit

    // ---------------------------------------------------------------- handle-routed events

    internal fun onHandleStateChanged(source: KernelHandle, state: Int) {
        if (released || source === retiringHandle) return
        if (source === standbyHandle) {
            when (state) {
                KernelState.READY -> {
                    standbyReady = true
                    standbyDurationMs = runCatching { source.kernel.getDuration() }.getOrDefault(standbyDurationMs)
                    runCatching { source.kernel.setVolume(volume) }
                    runCatching { source.kernel.setSpeed(speed) }
                    if (!pendingStandbySwap) {
                        runCatching { source.kernel.setPlayWhenReady(false) }
                    }
                }
                KernelState.ERROR -> disposeStandby()
            }
            return
        }
        if (source !== activeHandle) return
        when (state) {
            KernelState.READY -> {
                prepared = true
                durationMs = runCatching { kernel.getDuration() }.getOrDefault(durationMs)
                if (this.state != Player.STATE_READY) setState(Player.STATE_READY)
                kernel.setVolume(volume)
                kernel.setSpeed(speed)
                kernel.setPlayWhenReady(playWhenReadyFlag)
            }
            KernelState.BUFFERING -> {
                if (this.state != Player.STATE_BUFFERING) setState(Player.STATE_BUFFERING)
            }
            KernelState.ENDED -> onEnded()
            // 具体错误由 onError 上报；这里不再补一条泛化错误，避免页面收到两次。
            // 但无论错误走哪条回调，源级“已可信”状态都必须失效。
            KernelState.ERROR -> resetRenderedSourceStateForError()
            else -> {
                if (this.state != Player.STATE_IDLE) setState(Player.STATE_IDLE)
            }
        }
    }

    internal fun onHandlePlayWhenReadyChanged(source: KernelHandle, playWhenReady: Boolean) {
        if (released || source !== activeHandle) return
        playWhenReadyFlag = playWhenReady
        dispatch { it.onPlayWhenReadyChanged(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) }
    }

    internal fun onHandleIsPlayingChanged(source: KernelHandle, isPlaying: Boolean) {
        if (released || source !== activeHandle) return
        dispatch { it.onIsPlayingChanged(isPlaying) }
        if (pendingStandbySwap && isPlaying && standbyFirstFrameSeen) {
            finishPendingStandbyCommit(commitView = true)
        }
    }

    internal fun onHandleVideoSizeChanged(source: KernelHandle, width: Int, height: Int) {
        if (released || source === retiringHandle) return
        if (source === standbyHandle) {
            if (width > 0 && height > 0) {
                standbyVideoWidth = width
                standbyVideoHeight = height
            }
            return
        }
        if (source !== activeHandle) return
        videoWidth = width
        videoHeight = height
        val size = VideoSize(width, height)
        dispatch { it.onVideoSizeChanged(size) }
        analytics.forEach { runCatching { it.onVideoSizeChanged(AnalyticsListener.EventTime(now()), size) } }
    }

    internal fun onHandleVideoFormat(
        source: KernelHandle,
        mimeType: String?,
        codecs: String?,
        width: Int,
        height: Int,
        frameRate: Float,
        bitrate: Int,
        rotationDegrees: Int,
    ) {
        if (released || source === retiringHandle) return
        val fmt = Format(
            mimeType.orEmpty(),
            codecs.orEmpty(),
            "",
            width,
            height,
            frameRate,
            bitrate,
            rotationDegrees,
        )
        if (source === standbyHandle) {
            if (width > 0) standbyVideoWidth = width
            if (height > 0) standbyVideoHeight = height
            standbyVideoFormat = fmt
            return
        }
        if (source !== activeHandle) return
        if (width > 0) videoWidth = width
        if (height > 0) videoHeight = height
        videoFormat = fmt
        analytics.forEach {
            runCatching {
                it.onVideoInputFormatChanged(
                    AnalyticsListener.EventTime(now()),
                    fmt,
                    null,
                )
            }
        }
    }

    internal fun onHandleVideoDecoderInitialized(
        source: KernelHandle,
        decoderName: String?,
        initializationDurationMs: Long,
    ) {
        if (released || source === retiringHandle || decoderName.isNullOrBlank()) return
        if (source === standbyHandle) {
            standbyDecoderName = decoderName
            standbyDecoderInitMs = initializationDurationMs
            return
        }
        if (source !== activeHandle) return
        val event = AnalyticsListener.EventTime(now())
        analytics.forEach {
            runCatching {
                it.onVideoDecoderInitialized(event, decoderName, now(), initializationDurationMs)
            }
        }
    }

    internal fun onHandleFirstFrameRendered(source: KernelHandle) {
        if (released || source === retiringHandle) return
        if (source === standbyHandle) {
            standbyFirstFrameSeen = true
            return
        }
        if (source !== activeHandle) return
        if (pendingStandbySwap) {
            finishPendingStandbyCommit(commitView = true)
            return
        }
        if (!firstFrameSeen) {
            firstFrameSeen = true
            dispatch { it.onRenderedFirstFrame() }
            seamlessFrameListener?.onSeamlessFirstFrame()
            val event = AnalyticsListener.EventTime(now())
            analytics.forEach {
                runCatching { it.onRenderedFirstFrame(event, surface ?: Any(), 0L) }
            }
        }
        frameListener?.let {
            runCatching { it.onVideoFrameAboutToBeRendered(0L, System.nanoTime(), videoFormat, null) }
        }
    }

    internal fun onHandleVideoFrameRendered(source: KernelHandle) {
        if (released || source === retiringHandle || source !== activeHandle) return
        kernelReportsVideoFrames = true
        frameListener?.let {
            runCatching { it.onVideoFrameAboutToBeRendered(0L, System.nanoTime(), videoFormat, null) }
        }
    }

    internal fun onHandleBufferedPositionChanged(source: KernelHandle, positionMs: Long) {
        if (released || source === retiringHandle) return
        if (source === standbyHandle) {
            standbyBufferedMs = positionMs
            return
        }
        if (source !== activeHandle) return
        bufferedMs = positionMs
    }

    internal fun onHandlePositionDiscontinuity(source: KernelHandle, positionMs: Long) {
        if (released || source !== activeHandle) return
        dispatch {
            it.onPositionDiscontinuity(
                Player.PositionInfo(null, currentIndex, null, currentIndex, positionMs, positionMs, -1, -1),
                Player.PositionInfo(null, currentIndex, null, currentIndex, positionMs, positionMs, -1, -1),
                Player.DISCONTINUITY_REASON_SEEK,
            )
        }
    }

    internal fun onHandleSeamlessTransitionStarting(source: KernelHandle) {
        if (released || source !== activeHandle || !playWhenReadyFlag) return
        // TextureView（手机）原位保留上一帧且连续渲染，不需要主线程 getBitmap() 抢占 GPU；
        // SurfaceView（电视）切流前截一帧定格兜底即可。
        if (standbySurfaceHost != null) return
        seamlessFrameListener?.onBeforeSeamlessAdvance {}
    }

    internal fun onHandleMediaItemTransition(source: KernelHandle, mediaId: String) {
        if (released || source !== activeHandle) return
        val index = mediaItems.indexOfFirst { it.mediaId == mediaId }
        if (index < 0) return
        val reason = if (pendingSeekTransitionIndex == index) {
            pendingSeekTransitionIndex = -1
            Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
        } else {
            Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
        }
        val wasSurfaceHot = firstFrameSeen && surface != null
        val instantNativeFrame = wasSurfaceHot && kernelId != "mpv" && !useHostDualSeamless
        currentIndex = index
        nextQueuedMediaId = null
        for (i in 0 until index) {
            closeProxy(mediaItems[i].mediaId)
        }
        durationMs = 0L
        bufferedMs = 0L
        videoWidth = 0
        videoHeight = 0
        syncNextSource()
        dispatch { it.onMediaItemTransition(mediaItems[index], reason) }
        if (instantNativeFrame) {
            firstFrameSeen = true
            dispatch { it.onRenderedFirstFrame() }
            seamlessFrameListener?.onSeamlessFirstFrame()
        } else {
            firstFrameSeen = false
        }
    }

    internal fun onHandleSpeedChanged(source: KernelHandle, speed: Float) {
        if (released || source !== activeHandle) return
        this.speed = speed
        dispatch { it.onPlaybackParametersChanged(PlaybackParameters(speed)) }
    }

    internal fun onHandleAudioSessionId(source: KernelHandle, audioSessionId: Int) {
        if (released || source === retiringHandle || audioSessionId <= 0) return
        if (source === standbyHandle) {
            standbyAudioSessionId = audioSessionId
            return
        }
        if (source !== activeHandle || isTvDevice) return
        if (attachedAudioSessionId == audioSessionId && loudnessEnhancer != null) return
        releaseLoudnessEnhancer()
        runCatching {
            val enhancer = LoudnessEnhancer(audioSessionId)
            enhancer.setTargetGain(LOUDNESS_GAIN_MB)
            enhancer.enabled = true
            attachedAudioSessionId = audioSessionId
            loudnessEnhancer = enhancer
        }
    }

    private fun releaseLoudnessEnhancer() {
        attachedAudioSessionId = 0
        val current = loudnessEnhancer ?: return
        loudnessEnhancer = null
        runCatching { current.release() }
    }

    internal fun onHandleError(source: KernelHandle, error: KernelError) {
        if (released || source === retiringHandle) return
        if (source === standbyHandle) {
            disposeStandby()
            return
        }
        if (source !== activeHandle) return
        resetRenderedSourceStateForError()
        val mapped = toPlaybackException(error)
        lastError = mapped
        setState(Player.STATE_IDLE)
        dispatch { it.onPlayerError(mapped) }
        dispatch { it.onIsPlayingChanged(false) }
    }

    // ---------------------------------------------------------------- internals

    private fun prepareInternal() {
        kernel.prepare()
    }

    private fun resetRenderedSourceStateForError() {
        prepared = false
        firstFrameSeen = false
        kernelReportsVideoFrames = false
        bufferedMs = 0L
        videoWidth = 0
        videoHeight = 0
        videoFormat = Format("", "", "", 0, 0, 0f, 0, 0)
    }

    private fun syncNextSource() {
        if (released) return
        if (useHostDualSeamless) {
            syncStandbyNextSource()
            return
        }
        if (!kernel.supportsSeamlessNext()) return
        val nextItem = mediaItems.getOrNull(currentIndex + 1)
        if (nextItem == null) {
            if (nextQueuedMediaId != null) {
                nextQueuedMediaId = null
                runCatching { kernel.clearNextSource() }
            }
            return
        }
        if (nextQueuedMediaId == nextItem.mediaId) return
        nextQueuedMediaId = nextItem.mediaId
        runCatching { kernel.setNextSource(buildSource(nextItem, 0L)) }
    }

    private fun syncStandbyNextSource() {
        val nextItem = mediaItems.getOrNull(currentIndex + 1)
        if (nextItem == null) {
            disposeStandby()
            return
        }
        // createAsync 回调可能尚未返回；只要已经为同一集排队，就不能再次创建。
        if (standbyMediaId == nextItem.mediaId) return
        disposeStandby()
        val bridge = StandbyBridge(this)
        val targetMediaId = nextItem.mediaId
        standbyMediaId = targetMediaId
        standbyPrepared = false
        standbyReady = false
        standbyDurationMs = 0L
        standbyBufferedMs = 0L
        standbyVideoWidth = 0
        standbyVideoHeight = 0
        standbyVideoFormat = Format("", "", "", 0, 0, 0f, 0, 0)
        standbyFirstFrameSeen = false
        standbyDecoderName = null
        standbyDecoderInitMs = 0L
        standbyAudioSessionId = 0
        KernelHost.createAsync(kernelId, config, bridge) { result ->
            val nextHandle = result.getOrNull()
            if (released) {
                nextHandle?.release()
                return@createAsync
            }
            if (nextHandle == null) {
                disposeStandby()
                return@createAsync
            }
            if (standbyMediaId != targetMediaId || standbyHandle != null) {
                nextHandle.release()
                return@createAsync
            }
            bridge.attach(nextHandle)
            standbyHandle = nextHandle
            runCatching {
                nextHandle.kernel.setAudioFocusEnabled(false)
                nextHandle.kernel.setWakeLockEnabled(false)
                nextHandle.kernel.setVolume(volume)
                nextHandle.kernel.setSpeed(speed)
                nextHandle.kernel.setLooping(false)
                videoScalingModeFlag?.let { nextHandle.kernel.setVideoScalingMode(it) }
                nextHandle.kernel.setPlayWhenReady(false)
                nextHandle.kernel.setSource(buildStandbySource(nextItem, 0L))
            }.onFailure {
                disposeStandby()
                return@createAsync
            }
            prepareStandbyHandle(nextHandle)
        }
    }

    private fun prepareStandbyHandle(nextHandle: KernelHandle) {
        if (released || standbyHandle !== nextHandle || standbyPrepared) return
        val host = standbySurfaceHost
        if (host != null) {
            host.acquireStandbySurface { readySurface ->
                if (released || standbyHandle !== nextHandle || standbyPrepared) return@acquireStandbySurface
                standbySurface = readySurface
                standbyPrepared = true
                runCatching {
                    nextHandle.kernel.setSurface(readySurface)
                    nextHandle.kernel.prepare()
                }.onFailure {
                    disposeStandby()
                }
            }
            return
        }
        // SurfaceView（TV）单一输出面：不在 surface == null 时提前 prepare，
        // 避免 MediaPlayer / IjkMediaPlayer(MediaCodec) 在无 Surface 状态下配错解码器；
        // 仅保活 Handle 与代理源，切集摘旧面后再绑 Surface 并 prepare。
    }

    private fun promoteStandbyIfReady(reason: Int): Boolean {
        val nextItem = mediaItems.getOrNull(currentIndex + 1) ?: return false
        val nextHandle = standbyHandle ?: return false
        if (standbyMediaId != nextItem.mediaId) return false

        finishPendingStandbyCommit(commitView = false)
        val oldHandle = activeHandle
        val oldMediaId = mediaItems.getOrNull(currentIndex)?.mediaId
        val oldProxy = oldMediaId?.let { proxies.remove(it) }
        val nextSurface = standbySurface?.takeIf { it.isValid }
        val useTextureDualSurface = standbySurfaceHost != null && nextSurface != null
        val wasPrepared = standbyPrepared

        standbyHandle = null
        standbyMediaId = null
        standbySurface = null
        standbyPrepared = false
        val readyNow = standbyReady
        val decodedFirstFrame = standbyFirstFrameSeen
        val nextDuration = standbyDurationMs
        val nextBuffered = standbyBufferedMs
        val nextWidth = standbyVideoWidth
        val nextHeight = standbyVideoHeight
        val nextFormat = standbyVideoFormat
        val decoderName = standbyDecoderName
        val decoderInitMs = standbyDecoderInitMs
        val nextAudioSessionId = standbyAudioSessionId

        standbyReady = false
        standbyFirstFrameSeen = false
        standbyDurationMs = 0L
        standbyBufferedMs = 0L
        standbyVideoWidth = 0
        standbyVideoHeight = 0
        standbyVideoFormat = Format("", "", "", 0, 0, 0f, 0, 0)
        standbyDecoderName = null
        standbyDecoderInitMs = 0L
        standbyAudioSessionId = 0

        standbyProxy?.let {
            proxies[nextItem.mediaId] = it
            standbyProxy = null
        }

        currentIndex++
        activeHandle = nextHandle
        prepared = readyNow
        lastError = null
        nextQueuedMediaId = null
        durationMs = nextDuration.takeIf { it > 0L }
            ?: runCatching { nextHandle.kernel.getDuration() }.getOrDefault(0L)
        bufferedMs = nextBuffered
        videoWidth = nextWidth
        videoHeight = nextHeight
        videoFormat = nextFormat

        if (useTextureDualSurface) {
            runCatching {
                oldHandle.kernel.setAudioFocusEnabled(false)
                oldHandle.kernel.setWakeLockEnabled(false)
                oldHandle.kernel.pause()
            }
            retiringHandle = oldHandle
            retiringProxy = oldProxy
            pendingStandbySwap = true
            pendingCommitSurface = nextSurface
            firstFrameSeen = false
        } else {
            runCatching { oldHandle.kernel.clearSurface() }
            runCatching { oldHandle.kernel.stop() }
            oldProxy?.let { runCatching { it.close() } }
            oldHandle.release()
            standbySurfaceHost?.releaseStandbySurface()
            surface?.takeIf { it.isValid }?.let { runCatching { nextHandle.kernel.setSurface(it) } }
            if (!wasPrepared) {
                runCatching { nextHandle.kernel.prepare() }
            }
            firstFrameSeen = false
        }

        runCatching {
            nextHandle.kernel.setAudioFocusEnabled(audioFocusEnabledFlag)
            nextHandle.kernel.setWakeLockEnabled(wakeLockEnabledFlag)
            nextHandle.kernel.setVolume(volume)
            nextHandle.kernel.setSpeed(speed)
            nextHandle.kernel.setLooping(repeatMode == Player.REPEAT_MODE_ONE)
            videoScalingModeFlag?.let { nextHandle.kernel.setVideoScalingMode(it) }
            nextHandle.kernel.setPlayWhenReady(playWhenReadyFlag)
        }
        onHandleAudioSessionId(nextHandle, nextAudioSessionId)

        if (!readyNow) {
            setState(Player.STATE_BUFFERING)
        } else {
            setState(Player.STATE_READY)
        }
        if (videoWidth > 0 && videoHeight > 0) {
            val size = VideoSize(videoWidth, videoHeight)
            dispatch { it.onVideoSizeChanged(size) }
            analytics.forEach { runCatching { it.onVideoSizeChanged(AnalyticsListener.EventTime(now()), size) } }
        }
        if (!decoderName.isNullOrBlank()) {
            val event = AnalyticsListener.EventTime(now())
            analytics.forEach {
                runCatching { it.onVideoDecoderInitialized(event, decoderName, now(), decoderInitMs) }
            }
        }
        dispatch { it.onMediaItemTransition(nextItem, reason) }

        if (useTextureDualSurface) {
            if (!playWhenReadyFlag) {
                finishPendingStandbyCommit(commitView = true)
            } else {
                val timeoutMs = if (decodedFirstFrame && readyNow) 120L else 700L
                val timeout = Runnable {
                    if (!released && pendingStandbySwap) {
                        finishPendingStandbyCommit(commitView = true)
                    }
                }
                standbySwapTimeout?.let { main.removeCallbacks(it) }
                standbySwapTimeout = timeout
                main.postDelayed(timeout, timeoutMs)
            }
            // 双 TextureView 切换完成前不能预热下一集，否则会抢占刚激活的 standbySurface。
            return true
        }
        if (decodedFirstFrame && readyNow && !firstFrameSeen) {
            main.postDelayed(
                {
                    if (!released && activeHandle === nextHandle && !firstFrameSeen) {
                        firstFrameSeen = true
                        dispatch { it.onRenderedFirstFrame() }
                        seamlessFrameListener?.onSeamlessFirstFrame()
                    }
                },
                80L,
            )
        }
        syncNextSource()
        return true
    }

    private fun finishPendingStandbyCommit(commitView: Boolean) {
        standbySwapTimeout?.let { main.removeCallbacks(it) }
        standbySwapTimeout = null
        val wasPending = pendingStandbySwap
        pendingStandbySwap = false
        val newSurface = pendingCommitSurface
        pendingCommitSurface = null
        val committed = commitView && wasPending
        if (committed) {
            standbySurfaceHost?.commitStandbySurface()
            if (newSurface != null && newSurface.isValid) {
                surface = newSurface
            }
            if (!firstFrameSeen) {
                firstFrameSeen = true
                dispatch { it.onRenderedFirstFrame() }
                seamlessFrameListener?.onSeamlessFirstFrame()
            }
        }
        val old = retiringHandle
        retiringHandle = null
        if (old != null) {
            runCatching { old.kernel.clearSurface() }
            runCatching { old.kernel.stop() }
            old.release()
        }
        retiringProxy?.let { runCatching { it.close() } }
        retiringProxy = null
        if (committed && !released) {
            syncNextSource()
        }
    }

    private fun disposeStandby() {
        finishPendingStandbyCommit(commitView = false)
        val pending = standbyHandle
        standbyHandle = null
        standbyMediaId = null
        standbySurface = null
        standbyPrepared = false
        standbyReady = false
        standbyFirstFrameSeen = false
        standbyDurationMs = 0L
        standbyBufferedMs = 0L
        standbyVideoWidth = 0
        standbyVideoHeight = 0
        standbyVideoFormat = Format("", "", "", 0, 0, 0f, 0, 0)
        standbyDecoderName = null
        standbyDecoderInitMs = 0L
        standbyAudioSessionId = 0
        if (pending != null) {
            runCatching { pending.kernel.clearSurface() }
            runCatching { pending.kernel.stop() }
            pending.release()
        }
        standbyProxy?.let { runCatching { it.close() } }
        standbyProxy = null
        standbySurfaceHost?.releaseStandbySurface()
    }

    private fun applySource(item: MediaItem, startPositionMs: Long) {
        android.util.Log.i(
            "HGTV-PLAYER",
            "applySource media=${item.mediaId} index=$currentIndex size=${mediaItems.size} " +
                "at=$startPositionMs",
        )
        nextQueuedMediaId = null
        disposeStandby()
        runCatching { kernel.stop() }
        closeProxies()
        firstFrameSeen = false
        kernelReportsVideoFrames = false
        durationMs = 0L
        bufferedMs = 0L
        videoWidth = 0
        videoHeight = 0
        lastError = null
        prepared = false
        kernel.setSource(buildSource(item, startPositionMs))
        setState(Player.STATE_IDLE)
    }

    private fun buildSource(item: MediaItem, startPositionMs: Long): PlaybackSource =
        buildSource(item, startPositionMs) { id, proxy -> proxies[id] = proxy }

    private fun buildStandbySource(item: MediaItem, startPositionMs: Long): PlaybackSource =
        buildSource(item, startPositionMs) { _, proxy ->
            standbyProxy?.let { runCatching { it.close() } }
            standbyProxy = proxy
        }

    private fun buildSource(
        item: MediaItem,
        startPositionMs: Long,
        onProxyCreated: (String, AutoCloseable) -> Unit,
    ): PlaybackSource {
        val remote = item.localConfiguration.tag as? RemoteVideo
        if (remote == null) {
            return PlaybackSource.builder(item.localConfiguration.uri?.toString().orEmpty())
                .mediaId(item.mediaId)
                .mimeType(item.localConfiguration.mimeType)
                .startPositionMs(startPositionMs)
                .build()
        }
        if (remote.info.raw) {
            return PlaybackSource.builder(remote.info.url)
                .mediaId(item.mediaId)
                .mimeType("video/mp4")
                .startPositionMs(startPositionMs)
                .headers(remote.info.requestHeaders)
                .build()
        }
        if (remote.info.hls) {
            return PlaybackSource.builder(remote.info.url)
                .mediaId(item.mediaId)
                .mimeType("application/x-mpegURL")
                .startPositionMs(startPositionMs)
                .headers(remote.info.requestHeaders)
                .build()
        }
        val useDirectStreamProvider =
            kernelId == "exo" ||
                kernelId == "media3" ||
                kernelId == "ijk" ||
                (kernelId == "system" && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M)
        if (useDirectStreamProvider) {
            val provider = RemoteVideoStreamProvider(remote)
            onProxyCreated(item.mediaId, AutoCloseable { provider.close() })
            return PlaybackSource.builder("hgtv://stream/${item.mediaId}")
                .mediaId(item.mediaId)
                .mimeType("video/mp4")
                .startPositionMs(startPositionMs)
                .headers(remote.info.requestHeaders)
                .streamProvider(provider)
                .build()
        }
        val proxy = SystemStreamProxy(remote)
        onProxyCreated(item.mediaId, AutoCloseable { proxy.close() })
        return PlaybackSource.builder(proxy.url)
            .mediaId(item.mediaId)
            .mimeType("video/mp4")
            .startPositionMs(startPositionMs)
            .build()
    }

    private fun onEnded() {
        if (currentIndex + 1 < mediaItems.size) {
            val textureStandbyReady =
                useHostDualSeamless && standbySurfaceHost != null && standbyHandle != null && standbySurface != null
            val listener = seamlessFrameListener
            if (listener != null && playWhenReadyFlag && !textureStandbyReady) {
                if (pendingAdvance) return
                pendingAdvance = true
                var advanced = false
                val proceed = {
                    if (!advanced) {
                        advanced = true
                        if (pendingAdvance) {
                            pendingAdvance = false
                            advanceNext()
                        }
                    }
                }
                main.postDelayed(proceed, 600L)
                listener.onBeforeSeamlessAdvance(proceed)
                return
            }
            advanceNext()
            return
        }
        if (repeatMode == Player.REPEAT_MODE_ONE) {
            applySource(mediaItems[currentIndex], 0L)
            prepareInternal()
            kernel.setPlayWhenReady(true)
            return
        }
        setState(Player.STATE_ENDED)
        dispatch { it.onIsPlayingChanged(false) }
    }

    private fun advanceNext() {
        if (currentIndex + 1 >= mediaItems.size) return
        if (useHostDualSeamless) {
            if (promoteStandbyIfReady(Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)) return
        } else if (kernel.supportsSeamlessNext()) {
            syncNextSource()
            if (runCatching { kernel.advanceToNext() }.getOrDefault(false)) return
        }
        currentIndex++
        applySource(mediaItems[currentIndex], 0L)
        prepareInternal()
        kernel.setPlayWhenReady(playWhenReadyFlag)
        syncNextSource()
        dispatch {
            it.onMediaItemTransition(
                mediaItems[currentIndex],
                Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
            )
        }
    }

    fun cancelPendingAdvance() {
        pendingAdvance = false
    }

    private fun setState(next: Int) {
        if (state == next) return
        state = next
        dispatch { it.onPlaybackStateChanged(next) }
    }

    private fun dispatch(block: (Player.Listener) -> Unit) {
        listeners.forEach { runCatching { block(it) } }
    }

    private fun closeProxies() {
        proxies.values.forEach { runCatching { it.close() } }
        proxies.clear()
    }

    private fun closeProxy(mediaId: String) {
        proxies.remove(mediaId)?.let { runCatching { it.close() } }
    }

    private fun startFrameHeartbeat() {
        if (frameHeartbeat != null) return
        val runnable = object : Runnable {
            override fun run() {
                if (released) return
                if (isPlaying() && !kernelReportsVideoFrames && kernelId != "exo" && kernelId != "media3") {
                    frameListener?.let {
                        runCatching {
                            it.onVideoFrameAboutToBeRendered(0L, System.nanoTime(), videoFormat, null)
                        }
                    }
                }
                main.postDelayed(this, 1_000L)
            }
        }
        frameHeartbeat = runnable
        main.postDelayed(runnable, 1_000L)
    }

    private fun stopFrameHeartbeat() {
        frameHeartbeat?.let { main.removeCallbacks(it) }
        frameHeartbeat = null
    }

    private fun toPlaybackException(error: KernelError): PlaybackException =
        PlaybackException(
            error.message(),
            error.cause(),
            exoCode(error.canonicalCode()),
            error.canonicalCode(),
            videoFormat,
            error.diagnostics(),
        )

    private fun exoCode(canonical: String): Int = when (canonical) {
        KernelErrorCode.NET_TIMEOUT, KernelErrorCode.PLAYER_TIMEOUT -> PlaybackException.ERROR_CODE_TIMEOUT
        KernelErrorCode.NET_CONNECT, KernelErrorCode.NET_TLS, KernelErrorCode.NET_DNS ->
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
        KernelErrorCode.NET_IO, KernelErrorCode.PLAYER_IO_UNSPECIFIED ->
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        KernelErrorCode.HTTP_401, KernelErrorCode.HTTP_403, KernelErrorCode.HTTP_404,
        KernelErrorCode.HTTP_416, KernelErrorCode.HTTP_429, KernelErrorCode.HTTP_5XX,
        KernelErrorCode.HTTP_OTHER -> PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        KernelErrorCode.PLAYER_CONTAINER_MALFORMED, KernelErrorCode.PLAYER_MANIFEST_MALFORMED ->
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
        KernelErrorCode.PLAYER_CONTAINER_UNSUPPORTED, KernelErrorCode.PLAYER_MANIFEST_UNSUPPORTED ->
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
        KernelErrorCode.PLAYER_DECODER_INIT_FAILED -> PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        KernelErrorCode.PLAYER_DECODER_QUERY_FAILED -> PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED
        KernelErrorCode.PLAYER_DECODING_FAILED -> PlaybackException.ERROR_CODE_DECODING_FAILED
        KernelErrorCode.PLAYER_FORMAT_EXCEEDS_CAPABILITIES ->
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
        KernelErrorCode.PLAYER_FORMAT_UNSUPPORTED, KernelErrorCode.PLAYER_UNSUPPORTED ->
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
        KernelErrorCode.PLAYER_AUDIO_INIT_FAILED -> PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
        KernelErrorCode.PLAYER_AUDIO_WRITE_FAILED -> PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
        else -> PlaybackException.ERROR_CODE_UNSPECIFIED
    }

    private fun now(): Long = android.os.SystemClock.elapsedRealtime()

    private companion object {
        const val LOUDNESS_GAIN_MB = 150
    }
}

private class StandbyBridge(
    private val player: SessionPlaybackPlayer,
) : KernelListener {
    private var handle: KernelHandle? = null
    private val pending = ArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    fun attach(handle: KernelHandle) {
        val queued = synchronized(lock) {
            this.handle = handle
            val result = pending.toList()
            pending.clear()
            result
        }
        queued.forEach { runCatching { it() } }
    }

    private fun deliver(block: (KernelHandle) -> Unit) {
        val runnable = {
            val current = synchronized(lock) { handle }
            if (current != null) block(current)
        }
        val shouldQueue = synchronized(lock) {
            if (handle == null) {
                pending += runnable
                true
            } else {
                false
            }
        }
        if (shouldQueue) {
            // attach() 会在主线程回放 pending；这里不能再另投一份，否则同一事件会执行两次。
            return
        }
        if (Looper.myLooper() == main.looper) {
            runnable()
        } else {
            main.post(runnable)
        }
    }

    override fun onStateChanged(state: Int) = deliver { player.onHandleStateChanged(it, state) }
    override fun onPlayWhenReadyChanged(playWhenReady: Boolean) =
        deliver { player.onHandlePlayWhenReadyChanged(it, playWhenReady) }
    override fun onIsPlayingChanged(isPlaying: Boolean) =
        deliver { player.onHandleIsPlayingChanged(it, isPlaying) }
    override fun onVideoSizeChanged(width: Int, height: Int) =
        deliver { player.onHandleVideoSizeChanged(it, width, height) }
    override fun onVideoFormat(
        mimeType: String?,
        codecs: String?,
        width: Int,
        height: Int,
        frameRate: Float,
        bitrate: Int,
        rotationDegrees: Int,
    ) = deliver {
        player.onHandleVideoFormat(it, mimeType, codecs, width, height, frameRate, bitrate, rotationDegrees)
    }
    override fun onVideoDecoderInitialized(decoderName: String?, initializationDurationMs: Long) =
        deliver { player.onHandleVideoDecoderInitialized(it, decoderName, initializationDurationMs) }
    override fun onFirstFrameRendered() = deliver { player.onHandleFirstFrameRendered(it) }
    override fun onVideoFrameRendered() = deliver { player.onHandleVideoFrameRendered(it) }
    override fun onBufferedPositionChanged(positionMs: Long) =
        deliver { player.onHandleBufferedPositionChanged(it, positionMs) }
    override fun onPositionDiscontinuity(positionMs: Long) =
        deliver { player.onHandlePositionDiscontinuity(it, positionMs) }
    override fun onSeamlessTransitionStarting() =
        deliver { player.onHandleSeamlessTransitionStarting(it) }
    override fun onMediaItemTransition(mediaId: String) =
        deliver { player.onHandleMediaItemTransition(it, mediaId) }
    override fun onSpeedChanged(speed: Float) = deliver { player.onHandleSpeedChanged(it, speed) }
    override fun onAudioSessionId(audioSessionId: Int) =
        deliver { player.onHandleAudioSessionId(it, audioSessionId) }
    override fun onError(error: KernelError) = deliver { player.onHandleError(it, error) }
    override fun onReleased() = Unit
}
