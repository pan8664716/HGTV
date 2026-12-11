// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.os.Handler
import com.hgtv.star.player.api.Format
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.Player
import com.hgtv.star.player.api.PlayerKernel
import com.hgtv.star.player.api.PlayerKernelConfig
import com.hgtv.star.player.api.PlaybackSource
import com.hgtv.star.player.host.KernelHandle

/**
 * SeamlessCoordinator 对 SessionPlaybackPlayer 的依赖边界。
 *
 * P3-02 收口后写面只剩 [nextQueuedMediaId] 一个可写字段与三个显式操作
 * （[setState] / [adoptStandbyCore] / [markFirstFrameSeen]）；promote 的
 * 逐字段写（prepared / lastError / 时长 / 尺寸 / 格式 / 首帧）全部收进
 * 会话唯一写入口，接口从「12 个可写镜像」瘦成「读模型 + 显式写操作」。
 */
internal interface SeamlessHost {
    // ---- 读模型：coordinator 只读不写 ----
    val activeHandle: KernelHandle
    val kernel: PlayerKernel
    val main: Handler
    val eventBus: SessionEventBus
    val mediaItems: List<MediaItem>
    val proxyLifecycle: ProxyLifecycle
    val standbySurfaceHost: SessionPlaybackPlayer.StandbySurfaceHost?
    val surfaceCoordinator: SurfaceCoordinator
    val seamlessFrameListener: SessionPlaybackPlayer.SeamlessFrameListener?
    val config: PlayerKernelConfig
    val kernelId: String
    val useHostDualSeamless: Boolean
    val currentIndex: Int
    val released: Boolean
    val firstFrameSeen: Boolean
    val videoWidth: Int
    val videoHeight: Int

    val audioFocusEnabledFlag: Boolean
    val wakeLockEnabledFlag: Boolean
    val volume: Float
    val speed: Float
    val repeatMode: Int
    val playWhenReadyFlag: Boolean
    val videoScalingModeFlag: Int?

    // ---- 写操作：唯一允许的状态写入点 ----

    /** 内建 next 排队标记（native seamless 路径的队列去重键）。 */
    var nextQueuedMediaId: String?

    fun setState(next: Int)
    fun dispatch(block: (Player.Listener) -> Unit)

    /**
     * promote 的核心状态唯一写入口：代理晋升、索引推进、handle 换正、
     * coreState 快照一次到位。实现见 [SessionPlaybackPlayer.adoptStandbyCore]。
     */
    fun adoptStandbyCore(
        nextHandle: KernelHandle,
        nextItem: MediaItem,
        readyNow: Boolean,
        nextDurationMs: Long,
        nextBufferedMs: Long,
        nextWidth: Int,
        nextHeight: Int,
        nextFormat: Format,
    )

    /** 首帧标记唯一入口；返回是否本次新标记。 */
    fun markFirstFrameSeen(): Boolean

    fun now(): Long
    fun onHandleAudioSessionId(source: KernelHandle, audioSessionId: Int)
    fun buildSource(item: MediaItem, startPositionMs: Long): PlaybackSource
    fun buildStandbySource(item: MediaItem, startPositionMs: Long): PlaybackSource
    fun standbyBridge(): StandbyBridge
}

internal class SeamlessSessionHost(
    private val session: SessionPlaybackPlayer,
) : SeamlessHost {
    override val activeHandle: KernelHandle
        get() = session.activeHandle
    override val kernel: PlayerKernel
        get() = session.kernel
    override val main: Handler
        get() = session.main
    override val eventBus: SessionEventBus
        get() = session.eventBus
    override val mediaItems: List<MediaItem>
        get() = session.mediaItems
    override val proxyLifecycle: ProxyLifecycle
        get() = session.proxyLifecycle
    override val standbySurfaceHost: SessionPlaybackPlayer.StandbySurfaceHost?
        get() = session.standbySurfaceHost
    override val surfaceCoordinator: SurfaceCoordinator
        get() = session.surfaceCoordinator
    override val seamlessFrameListener: SessionPlaybackPlayer.SeamlessFrameListener?
        get() = session.seamlessFrameListener
    override val config: PlayerKernelConfig
        get() = session.config
    override val kernelId: String
        get() = session.kernelId
    override val useHostDualSeamless: Boolean
        get() = session.useHostDualSeamless
    override val currentIndex: Int
        get() = session.currentIndex
    override val released: Boolean
        get() = session.released
    override val firstFrameSeen: Boolean
        get() = session.firstFrameSeen
    override val videoWidth: Int
        get() = session.videoWidth
    override val videoHeight: Int
        get() = session.videoHeight
    override val audioFocusEnabledFlag: Boolean
        get() = session.audioFocusEnabledFlag
    override val wakeLockEnabledFlag: Boolean
        get() = session.wakeLockEnabledFlag
    override val volume: Float
        get() = session.volume
    override val speed: Float
        get() = session.speed
    override val repeatMode: Int
        get() = session.repeatMode
    override val playWhenReadyFlag: Boolean
        get() = session.playWhenReadyFlag
    override val videoScalingModeFlag: Int?
        get() = session.videoScalingModeFlag

    override var nextQueuedMediaId: String?
        get() = session.nextQueuedMediaId
        set(value) {
            session.nextQueuedMediaId = value
        }

    override fun setState(next: Int) = session.setState(next)
    override fun dispatch(block: (Player.Listener) -> Unit) = session.dispatch(block)
    override fun adoptStandbyCore(
        nextHandle: KernelHandle,
        nextItem: MediaItem,
        readyNow: Boolean,
        nextDurationMs: Long,
        nextBufferedMs: Long,
        nextWidth: Int,
        nextHeight: Int,
        nextFormat: Format,
    ) = session.adoptStandbyCore(
        nextHandle,
        nextItem,
        readyNow,
        nextDurationMs,
        nextBufferedMs,
        nextWidth,
        nextHeight,
        nextFormat,
    )
    override fun markFirstFrameSeen(): Boolean = session.markFirstFrameSeen()
    override fun now(): Long = session.now()
    override fun onHandleAudioSessionId(source: KernelHandle, audioSessionId: Int) =
        session.onHandleAudioSessionId(source, audioSessionId)
    override fun buildSource(item: MediaItem, startPositionMs: Long): PlaybackSource =
        session.buildSource(item, startPositionMs)
    override fun buildStandbySource(item: MediaItem, startPositionMs: Long): PlaybackSource =
        session.buildStandbySource(item, startPositionMs)
    override fun standbyBridge(): StandbyBridge = StandbyBridge(session)
}
