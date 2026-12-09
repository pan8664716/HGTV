// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.os.Handler
import com.hgtv.star.player.api.Format
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.PlaybackException
import com.hgtv.star.player.api.Player
import com.hgtv.star.player.api.PlayerKernel
import com.hgtv.star.player.api.PlayerKernelConfig
import com.hgtv.star.player.api.PlaybackSource
import com.hgtv.star.player.host.KernelHandle

/**
 * SeamlessCoordinator 对 SessionPlaybackPlayer 的依赖边界。
 *
 * 该接口只描述无缝换集需要的会话操作，避免协调器直接读写一千行的
 * SessionPlaybackPlayer 类型。字段名与会话保持一致，减小拆分 diff。
 */
internal interface SeamlessHost {
    var activeHandle: KernelHandle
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

    var currentIndex: Int
    var nextQueuedMediaId: String?
    var prepared: Boolean
    var released: Boolean
    var firstFrameSeen: Boolean
    var lastError: PlaybackException?
    var durationMs: Long
    var bufferedMs: Long
    var videoWidth: Int
    var videoHeight: Int
    var videoFormat: Format

    val audioFocusEnabledFlag: Boolean
    val wakeLockEnabledFlag: Boolean
    val volume: Float
    val speed: Float
    val repeatMode: Int
    val playWhenReadyFlag: Boolean
    val videoScalingModeFlag: Int?

    fun setState(next: Int)
    fun dispatch(block: (Player.Listener) -> Unit)
    fun now(): Long
    fun onHandleAudioSessionId(source: KernelHandle, audioSessionId: Int)
    fun buildSource(item: MediaItem, startPositionMs: Long): PlaybackSource
    fun buildStandbySource(item: MediaItem, startPositionMs: Long): PlaybackSource
    fun standbyBridge(): StandbyBridge
}

internal class SeamlessSessionHost(
    private val session: SessionPlaybackPlayer,
) : SeamlessHost {
    override var activeHandle: KernelHandle
        get() = session.activeHandle
        set(value) { session.activeHandle = value }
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

    override var currentIndex: Int
        get() = session.currentIndex
        set(value) { session.currentIndex = value }
    override var nextQueuedMediaId: String?
        get() = session.nextQueuedMediaId
        set(value) { session.nextQueuedMediaId = value }
    override var prepared: Boolean
        get() = session.prepared
        set(value) { session.prepared = value }
    override var released: Boolean
        get() = session.released
        set(value) { session.released = value }
    override var firstFrameSeen: Boolean
        get() = session.firstFrameSeen
        set(value) { session.firstFrameSeen = value }
    override var lastError: PlaybackException?
        get() = session.lastError
        set(value) { session.lastError = value }
    override var durationMs: Long
        get() = session.durationMs
        set(value) { session.durationMs = value }
    override var bufferedMs: Long
        get() = session.bufferedMs
        set(value) { session.bufferedMs = value }
    override var videoWidth: Int
        get() = session.videoWidth
        set(value) { session.videoWidth = value }
    override var videoHeight: Int
        get() = session.videoHeight
        set(value) { session.videoHeight = value }
    override var videoFormat: Format
        get() = session.videoFormat
        set(value) { session.videoFormat = value }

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

    override fun setState(next: Int) = session.setState(next)
    override fun dispatch(block: (Player.Listener) -> Unit) = session.dispatch(block)
    override fun now(): Long = session.now()
    override fun onHandleAudioSessionId(source: KernelHandle, audioSessionId: Int) =
        session.onHandleAudioSessionId(source, audioSessionId)
    override fun buildSource(item: MediaItem, startPositionMs: Long): PlaybackSource =
        session.buildSource(item, startPositionMs)
    override fun buildStandbySource(item: MediaItem, startPositionMs: Long): PlaybackSource =
        session.buildStandbySource(item, startPositionMs)
    override fun standbyBridge(): StandbyBridge = StandbyBridge(session)
}
