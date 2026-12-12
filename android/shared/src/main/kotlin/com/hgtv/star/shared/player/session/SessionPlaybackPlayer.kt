// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceView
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
import com.hgtv.star.player.api.Tracks
import com.hgtv.star.player.api.VideoFrameMetadataListener
import com.hgtv.star.player.api.VideoSize
import com.hgtv.star.player.host.KernelHandle
import com.hgtv.star.player.host.KernelHost

/**
 * 统一播放器会话：页面只认这个类，底下是任意 [PlayerKernel]。
 *
 * 状态机、播放意图、片源、预加载和代理生命周期都在这里；内核只负责原语。
 */
class SessionPlaybackPlayer(
    private val context: Context,
    initialHandle: KernelHandle,
    internal val config: PlayerKernelConfig = PlayerKernelConfig.builder().build(),
    internal val stateSink: PlaybackStateSink? = null,
) : PlaybackPlayer, KernelListener {
    interface SeamlessFrameListener {
        fun onBeforeSeamlessAdvance(proceed: () -> Unit)
        fun onSeamlessFirstFrame()
    }

    interface StandbySurfaceHost {
        fun acquireStandbySurface(onReady: (Surface) -> Unit)
        /**
         * 交换 standby / 主输出面。
         *
         * [hasFrame] 为 false 时只交换视图，**不能**打开快门：此时新内核还没有
         * 真实渲染过一帧，提前开快门就是一块黑屏。
         */
        fun commitStandbySurface(hasFrame: Boolean)
        fun releaseStandbySurface()
    }

    internal var activeHandle: KernelHandle = initialHandle
    internal val kernel get() = activeHandle.kernel
    internal val main = Handler(Looper.getMainLooper())
    internal val eventBus = SessionEventBus { now() }
    internal val frameMonitor = SessionFrameMonitor(videoFormat = { videoFormat })
    internal var playlist = PlaylistState()
    internal val mediaItems: List<MediaItem> get() = playlist.items
    internal val proxyLifecycle = ProxyLifecycle()
    internal val sourceFactory = SessionSourceFactory { activeHandle.descriptor }

    internal var currentIndex: Int
        get() = playlist.currentIndex
        set(value) {
            playlist = playlist.copy(currentIndex = value)
        }
    internal val surfaceCoordinator = SurfaceCoordinator()
    internal var released = false

    /**
     * P3-01：会话瞬态状态的唯一存储（见 [PlaybackCoreState]）。
     * 下方属性全部委托到 coreState，调用点零改动；写入产生新实例。
     */
    internal var coreState = PlaybackCoreState()
        private set

    private var state: Int
        get() = coreState.state
        set(value) {
            coreState = coreState.copy(state = value)
        }
    internal var playWhenReadyFlag: Boolean
        get() = coreState.playWhenReady
        set(value) {
            coreState = coreState.copy(playWhenReady = value)
        }
    internal var volume: Float
        get() = coreState.volume
        set(value) {
            coreState = coreState.copy(volume = value)
        }
    internal var speed: Float
        get() = coreState.speed
        set(value) {
            coreState = coreState.copy(speed = value)
        }
    internal var repeatMode: Int
        get() = coreState.repeatMode
        set(value) {
            coreState = coreState.copy(repeatMode = value)
        }
    internal var videoWidth: Int
        get() = coreState.videoWidth
        set(value) {
            coreState = coreState.copy(videoWidth = value)
        }
    internal var videoHeight: Int
        get() = coreState.videoHeight
        set(value) {
            coreState = coreState.copy(videoHeight = value)
        }
    internal var videoFormat: Format
        get() = coreState.videoFormat
        set(value) {
            coreState = coreState.copy(videoFormat = value)
        }
    internal var bufferedMs: Long
        get() = coreState.bufferedMs
        set(value) {
            coreState = coreState.copy(bufferedMs = value)
        }
    internal var durationMs: Long
        get() = coreState.durationMs
        set(value) {
            coreState = coreState.copy(durationMs = value)
        }
    internal var lastError: PlaybackException?
        get() = coreState.lastError
        set(value) {
            coreState = coreState.copy(lastError = value)
        }
    internal var firstFrameSeen: Boolean
        get() = coreState.firstFrameSeen
        set(value) {
            coreState = coreState.copy(firstFrameSeen = value)
        }
    internal var prepared: Boolean
        get() = coreState.prepared
        set(value) {
            coreState = coreState.copy(prepared = value)
        }

    /**
     * P3-01：源级复位的唯一入口（错误 / 换源 / stop / release / 清队列共用）。
     * 保留播放意图，渲染与源状态一次归零；实现见 [PlaybackCoreState.resetFrom]。
     * 是成员而非扩展：coreState 的写权限只保留在类体内。
     */
    internal fun resetSourceState() {
        pendingPrepare = false
        pendingSeekBeforePrepare = null
        ignoreEndedAfterStop = false
        coreState = PlaybackCoreState.resetFrom(coreState)
    }

    /**
     * P3-02：无缝 promote 的核心状态落地（唯一写入口）。
     *
     * 顺序与拆分前 promoteIfReady 的写块逐行一致：代理晋升 → 索引推进 →
     * handle 换正 → 源级快照落 coreState → 清 next 排队标记。
     * firstFrameSeen 在 promote 的两个分支（双 Surface / 单 Surface）里都
     * 复位 false，一并收进来。
     */
    internal fun adoptStandbyCore(
        nextHandle: KernelHandle,
        nextItem: MediaItem,
        readyNow: Boolean,
        nextDurationMs: Long,
        nextBufferedMs: Long,
        nextWidth: Int,
        nextHeight: Int,
        nextFormat: Format,
    ) {
        proxyLifecycle.promoteStandby(nextItem.mediaId)
        currentIndex++
        activeHandle = nextHandle
        coreState = coreState.copy(
            prepared = readyNow,
            lastError = null,
            firstFrameSeen = false,
            durationMs = nextDurationMs.takeIf { it > 0L }
                ?: runCatching { nextHandle.kernel.getDuration() }.getOrDefault(0L),
            bufferedMs = nextBufferedMs,
            videoWidth = nextWidth,
            videoHeight = nextHeight,
            videoFormat = nextFormat,
        )
        nextQueuedMediaId = null
    }

    /**
     * P3-02：标记首帧并派发（coordinator promote / commit 路径用）。
     *
     * 与 [onHandleFirstFrameRendered] 不同：这里不调
     * `eventBus.onRenderedFirstFrame`——保持拆分前行为；两条首帧路径的
     * analytics 钩子差异在 TransitionProtocol 统一时再修。
     *
     * @return 是否本次新标记（此前未见过首帧）。
     */
    internal fun markFirstFrameSeen(): Boolean {
        if (firstFrameSeen) return false
        firstFrameSeen = true
        dispatch { it.onRenderedFirstFrame() }
        seamlessFrameListener?.onSeamlessFirstFrame()
        return true
    }
    override fun isReleased(): Boolean = released

    /**
     * 主线程契约断言（仅 Debug）。
     *
     * 会话的全部可变状态（state / prepared / playlist / seamless）都只在主线程
     * 读写；任何后台线程改写都会产生「半迁移状态」，而这类 bug 在Release 上
     * 只表现为偶发黑屏。Debug 构建在入口处直接失败，把问题挡在开发期。
     */
    private fun assertMainThread(operation: String) {
        if (!com.hgtv.star.shared.BuildConfig.DEBUG) return
        if (Looper.myLooper() != main.looper) {
            throw IllegalStateException(
                "SessionPlaybackPlayer.$operation 必须在主线程调用（当前线程：${Thread.currentThread().name}）",
            )
        }
    }
    @Volatile
    var seamlessFrameListener: SeamlessFrameListener? = null
    internal var pendingAdvance = false
    internal var nextQueuedMediaId: String? = null
    internal var pendingSeekTransitionIndex = -1
    /** 内核要求先有 Surface 才能 prepare 时，暂存这次 prepare。 */
    internal var pendingPrepare = false
    /** 内核不支持 prepare 前 seek 时，暂存目标，READY 后再补。 */
    internal var pendingSeekBeforePrepare: Long? = null
    /** stop() 后内核可能补发 ENDED；按 behavior 声明决定是否吞掉。 */
    internal var ignoreEndedAfterStop = false

    internal var standbySurfaceHost: StandbySurfaceHost? = null

    /** P1-01：无缝换集状态机（拥有 SeamlessState + 六个方法）。 */
    internal val seamlessHost: SeamlessHost = SeamlessSessionHost(this)
    internal val seamlessCoordinator = SeamlessCoordinator(seamlessHost)

    /** 兼容别名：现有引用点直接读 `seamless.xxx`。 */
    internal val seamless get() = seamlessCoordinator.state
    internal var audioFocusEnabledFlag = config.audioFocus()
    internal var wakeLockEnabledFlag = config.wakeLock()
    internal var videoScalingModeFlag: Int? = null
    internal val isTvDevice = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    internal val audioPolicy = AudioPolicy()

    val kernelId: String get() = activeHandle.descriptor.id()
    val kernelLabel: String get() = activeHandle.descriptor.displayName()
    val hasRenderedFirstFrame: Boolean get() = firstFrameSeen
    internal val seamlessMode: PlayerSeamlessMode
        get() = activeHandle.descriptor.behavior().seamlessMode()
    internal val useHostDualSeamless: Boolean
        get() {
            if (!activeHandle.descriptor.behavior().supportsConcurrentInstances()) return false
            return when (seamlessMode) {
                PlayerSeamlessMode.HOST_DUAL -> standbySurfaceHost != null
                PlayerSeamlessMode.UNSPECIFIED -> legacyUseHostDualSeamless
                else -> false
            }
        }
    internal val legacyUseHostDualSeamless: Boolean
        get() = activeHandle.descriptor.behavior().legacyHostDualSeamless() && standbySurfaceHost != null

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
            seamless.standbySurface = null
        }
        val currentStandby = seamless.standbyHandle
        if (!released && currentStandby != null && !seamless.standbyPrepared) {
            prepareStandbyHandle(currentStandby)
        } else if (oldHost == null && host != null && !released && currentStandby == null && useHostDualSeamless) {
            syncNextSource()
        }
    }

    override fun addListener(listener: Player.Listener) {
        eventBus.addListener(listener)
        // 推荐页会把已经预渲染过的播放器重新挂到另一块 PlaybackView 上。
        // ExoPlayer 的 onRenderedFirstFrame 每个媒体项只发一次；新 View 挂上来时
        // 收不到，快门就会一直盖着。这里给新监听补发一次，让 View 立刻开快门。
        if (firstFrameSeen) {
            main.post {
                if (!released && eventBus.containsListener(listener)) {
                    runCatching { listener.onRenderedFirstFrame() }
                }
            }
        }
    }

    override fun removeListener(listener: Player.Listener) {
        eventBus.removeListener(listener)
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        assertMainThread("setPlayWhenReady")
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

    override fun getBufferedPosition(): Long {
        // Exo / Media3 只在状态切换时回调缓冲位置，播放中不会持续上报。
        // 直接返回 bufferedMs 会让缓冲条停住，也会让 stall_buffer 看门狗
        // 把「缓冲还在前进」误判成「不再前进」。优先问内核实时值，再回落缓存。
        val live = runCatching { kernel.getBufferedPosition() }.getOrDefault(0L)
        if (live > 0L) {
            bufferedMs = live
            return live
        }
        return if (bufferedMs > 0L) bufferedMs else getCurrentPosition()
    }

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

    /**
     * 带结果的下一项 seek。队列被并发清空时返回 false，调用方不要据此推进 UI。
     *
     * [Player.seekToNextMediaItem] 是 `Unit`，no-op 也会被 `runCatching` 当成成功；
     * 手机端手动上滑依赖这个返回值判断是否真的发出了切集。
     */
    fun seekToNextMediaItemChecked(): Boolean {
        if (!hasNextMediaItem()) return false
        seekTo(currentIndex + 1, 0L)
        return true
    }

    override fun seekToPreviousMediaItem() {
        if (hasPreviousMediaItem()) seekTo(currentIndex - 1, 0L)
    }

    override fun setScrubbing(scrubbing: Boolean) {
        runCatching { kernel.setScrubbing(scrubbing) }
    }

    override fun seekTo(positionMs: Long) {
        assertMainThread("seekTo")
        if (!prepared && !activeHandle.descriptor.behavior().seekBeforePrepare()) {
            pendingSeekBeforePrepare = positionMs.coerceAtLeast(0L)
            return
        }
        kernel.seekTo(positionMs.coerceAtLeast(0L))
        dispatch { it.onPositionDiscontinuity(
            Player.PositionInfo(null, currentIndex, null, currentIndex, positionMs, positionMs, -1, -1),
            Player.PositionInfo(null, currentIndex, null, currentIndex, positionMs, positionMs, -1, -1),
            Player.DISCONTINUITY_REASON_SEEK,
        ) }
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        assertMainThread("seekTo(index)")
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
        assertMainThread("setPlaybackSpeed")
        if (speed <= 0f) return
        this.speed = speed
        stateSink?.onSpeedChanged(speed)
        kernel.setSpeed(speed)
        seamless.standbyHandle?.let { runCatching { it.kernel.setSpeed(speed) } }
        dispatch { it.onPlaybackParametersChanged(PlaybackParameters(speed)) }
    }

    override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters(speed)

    override fun getVolume(): Float = volume

    override fun setVolume(volume: Float) {
        assertMainThread("setVolume")
        this.volume = volume.coerceIn(0f, 1f)
        kernel.setVolume(this.volume)
        seamless.standbyHandle?.let { runCatching { it.kernel.setVolume(this.volume) } }
    }

    override fun getRepeatMode(): Int = repeatMode

    override fun setRepeatMode(repeatMode: Int) {
        assertMainThread("setRepeatMode")
        this.repeatMode = repeatMode
        kernel.setLooping(repeatMode == Player.REPEAT_MODE_ONE)
        seamless.standbyHandle?.let {
            runCatching { it.kernel.setLooping(repeatMode == Player.REPEAT_MODE_ONE) }
        }
    }

    override fun getVideoSize(): VideoSize = VideoSize(videoWidth, videoHeight)

    override fun getCurrentTracks(): Tracks = Tracks.EMPTY

    override fun getPlayerError(): PlaybackException? = lastError

    override fun prepare() {
        assertMainThread("prepare")
        if (released || mediaItems.isEmpty()) return
        if (currentIndex !in mediaItems.indices) currentIndex = 0
        prepareInternal()
    }

    override fun play() {
        assertMainThread("play")
        if (released) return
        setPlayWhenReady(true)
    }

    override fun pause() {
        assertMainThread("pause")
        if (released) return
        setPlayWhenReady(false)
    }

    override fun stop() {
        assertMainThread("stop")
        if (released) return
        nextQueuedMediaId = null
        pendingSeekTransitionIndex = -1
        disposeStandby()
        runCatching { kernel.stop() }
        releaseLoudnessEnhancer()
        resetSourceState()
        ignoreEndedAfterStop = activeHandle.descriptor.behavior().emitsEndedOnStop()
        setState(Player.STATE_IDLE)
    }

    override fun release() {
        assertMainThread("release")
        if (released) return
        released = true
        pendingAdvance = false
        seamlessFrameListener = null
        frameMonitor.release()
        disposeStandby()
        // 先摘输出面再停/释放：Media3 的 setVideoSurface 是异步消息，顺序反过来
        // 会让消息落到已经释放的 codec 上（native_setSurface IllegalStateException）。
        runCatching { kernel.clearSurface() }
        runCatching { kernel.stop() }
        releaseLoudnessEnhancer()
        resetSourceState()
        closeProxies()
        activeHandle.release()
        eventBus.clear()
        surfaceCoordinator.clear()
    }

    override fun setMediaItem(mediaItem: MediaItem) {
        setMediaItem(mediaItem, 0L)
    }

    override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) {
        assertMainThread("setMediaItem")
        if (released) return
        playlist = PlaylistReducer.set(mediaItem)
        applySource(mediaItem, startPositionMs)
        dispatch { it.onPlaylistChanged(Player.PLAYLIST_CHANGE_REASON_SOURCE_UPDATE) }
        dispatch { it.onMediaItemTransition(mediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) }
    }

    override fun addMediaItem(mediaItem: MediaItem) {
        assertMainThread("addMediaItem")
        playlist = PlaylistReducer.add(playlist, mediaItem)
        if (currentIndex < 0) {
            currentIndex = 0
            applySource(mediaItem, 0L)
        } else {
            syncNextSource()
        }
        dispatch { it.onPlaylistChanged(Player.PLAYLIST_CHANGE_REASON_SOURCE_UPDATE) }
    }

    override fun addMediaItem(index: Int, mediaItem: MediaItem) {
        assertMainThread("addMediaItem(index)")
        playlist = PlaylistReducer.insert(playlist, index, mediaItem)
        syncNextSource()
        dispatch { it.onPlaylistChanged(Player.PLAYLIST_CHANGE_REASON_SOURCE_UPDATE) }
    }

    override fun removeMediaItem(index: Int) {
        assertMainThread("removeMediaItem")
        val currentBefore = currentIndex
        val (nextState, removed) = PlaylistReducer.remove(playlist, index)
        if (removed == null) return
        closeProxy(removed.mediaId)
        playlist = nextState
        if (index == currentBefore) {
            bindCurrentAfterRemoval()
        }
        syncNextSource()
        dispatch { it.onPlaylistChanged(Player.PLAYLIST_CHANGE_REASON_SOURCE_UPDATE) }
    }

    override fun removeMediaItems(fromIndex: Int, toIndex: Int) {
        assertMainThread("removeMediaItems")
        val currentBefore = currentIndex
        val end = toIndex.coerceAtMost(mediaItems.size)
        if (fromIndex < 0 || fromIndex >= end) return
        val (nextState, removed) = PlaylistReducer.removeRange(playlist, fromIndex, toIndex)
        removed.forEach { closeProxy(it.mediaId) }
        playlist = nextState
        if (mediaItems.isEmpty() || currentBefore in fromIndex until end) {
            bindCurrentAfterRemoval()
        } else {
            syncNextSource()
        }
        dispatch { it.onPlaylistChanged(Player.PLAYLIST_CHANGE_REASON_SOURCE_UPDATE) }
    }

    override fun clearMediaItems() {
        assertMainThread("clearMediaItems")
        if (released) return
        nextQueuedMediaId = null
        pendingSeekTransitionIndex = -1
        disposeStandby()
        runCatching { kernel.stop() }
        playlist = PlaylistReducer.clear()
        resetSourceState()
        setState(Player.STATE_IDLE)
        closeProxies()
        dispatch { it.onPlaylistChanged(Player.PLAYLIST_CHANGE_REASON_SOURCE_UPDATE) }
    }

    override fun setVideoSurface(surface: Surface?) {
        val applied = surfaceCoordinator.set(surface)
        when {
            applied != null -> kernel.setSurface(applied)
            surface == null -> kernel.setSurface(null)
            // 非空但已失效的 Surface 不能静默丢弃：当前内核可能还挂着旧面，
            // 必须显式解绑，否则会出现旧 SurfaceView 继续接管渲染的状态漂移。
            !surface.isValid -> kernel.setSurface(null)
        }
        if (pendingPrepare && !released && surfaceCoordinator.hasValidSurface) {
            pendingPrepare = false
            prepareInternal()
        }
    }

    override fun clearVideoSurface() {
        surfaceCoordinator.clear()
        kernel.clearSurface()
    }

    override fun getVideoSurface(): Surface? = surfaceCoordinator.surface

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
        seamless.standbyHandle?.let { runCatching { it.kernel.setVideoScalingMode(videoScalingMode) } }
    }

    override fun setVideoTrackEnabled(enabled: Boolean) = Unit

    override fun setVideoFrameMetadataListener(listener: VideoFrameMetadataListener?) {
        frameMonitor.setListener(listener)
    }

    override fun clearVideoFrameMetadataListener(listener: VideoFrameMetadataListener?) {
        frameMonitor.clearListener(listener)
    }

    override fun addAnalyticsListener(listener: AnalyticsListener) {
        eventBus.addAnalyticsListener(listener)
    }

    override fun removeAnalyticsListener(listener: AnalyticsListener) {
        eventBus.removeAnalyticsListener(listener)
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

    // ---------------------------------------------------------------- internals

    // P1-01：无缝换集方法委托给 SeamlessCoordinator（方法体已搬入）。
    internal fun syncNextSource() = seamlessCoordinator.syncNextSource()
    private fun syncStandbyNextSource() = seamlessCoordinator.syncStandbyNextSource()
    private fun prepareStandbyHandle(handle: com.hgtv.star.player.host.KernelHandle) = seamlessCoordinator.prepareStandbyHandle(handle)
    internal fun promoteStandbyIfReady(reason: Int) = seamlessCoordinator.promoteIfReady(reason)
    internal fun finishPendingStandbyCommit(commitView: Boolean) = seamlessCoordinator.finishPendingCommit(commitView)
    internal fun disposeStandby() = seamlessCoordinator.dispose()

    internal fun buildSource(item: MediaItem, startPositionMs: Long): PlaybackSource =
        buildSource(item, startPositionMs) { id, proxy -> proxyLifecycle.put(id, proxy) }

    internal fun buildStandbySource(item: MediaItem, startPositionMs: Long): PlaybackSource =
        buildSource(item, startPositionMs) { _, proxy ->
            proxyLifecycle.setStandby(proxy)
        }


    internal fun buildSource(
        item: MediaItem,
        startPositionMs: Long,
        onProxyCreated: (String, AutoCloseable) -> Unit,
    ): PlaybackSource = sourceFactory.build(item, startPositionMs, onProxyCreated)

    fun cancelPendingAdvance() {
        pendingAdvance = false
    }

    internal fun setState(next: Int) {
        if (state == next) return
        state = next
        stateSink?.onPlayerStateChanged(next, playWhenReadyFlag)
        dispatch { it.onPlaybackStateChanged(next) }
    }

    internal fun dispatch(block: (Player.Listener) -> Unit) {
        eventBus.dispatch(block)
    }

    internal fun closeProxies() {
        proxyLifecycle.closeAll()
    }

    internal fun closeProxy(mediaId: String) {
        proxyLifecycle.close(mediaId)
    }

    internal fun now(): Long = android.os.SystemClock.elapsedRealtime()
}
