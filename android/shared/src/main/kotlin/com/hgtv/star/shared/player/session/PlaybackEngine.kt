// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.hgtv.star.core.VideoDecoderMode
import com.hgtv.star.player.api.BufferProfile
import com.hgtv.star.player.api.KernelError
import com.hgtv.star.player.api.KernelListener
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.player.host.KernelHandle
import com.hgtv.star.player.host.KernelHost
import com.hgtv.star.shared.player.PlayerKernels

/**
 * 创建统一播放器会话。
 *
 * Exo / System 是编译期内置工厂，IJK / MPV / Media3 走 KernelHost 的 DexClassLoader；
 * 页面只看到同一个 [PlaybackPlayer]。
 */
object PlaybackEngine {
    fun create(
        context: Context,
        kernelId: String,
        decoderMode: VideoDecoderMode = VideoDecoderMode.HARDWARE,
        bufferProfile: Int = BufferProfile.BALANCED,
        audioFocus: Boolean = true,
        wakeLock: Boolean = true,
        stateSink: PlaybackStateSink? = null,
    ): PlaybackPlayer {
        val config = PlayerKernels.config(
            context,
            decoderMode,
            bufferProfile,
            audioFocus = audioFocus,
            wakeLock = wakeLock,
        )
        val effectiveKernelId = PlayerKernels.effectiveKernelId(context, kernelId)
        val bridge = SessionBridge()
        val handle = KernelHost.create(effectiveKernelId, config, bridge)
        val player = SessionPlaybackPlayer(context.applicationContext, handle, config, stateSink)
        bridge.attach(player, handle)
        return player
    }

    fun createAsync(
        context: Context,
        kernelId: String,
        decoderMode: VideoDecoderMode = VideoDecoderMode.HARDWARE,
        bufferProfile: Int = BufferProfile.BALANCED,
        audioFocus: Boolean = true,
        wakeLock: Boolean = true,
        stateSink: PlaybackStateSink? = null,
        callback: (Result<PlaybackPlayer>) -> Unit,
    ) {
        val config = PlayerKernels.config(
            context,
            decoderMode,
            bufferProfile,
            audioFocus = audioFocus,
            wakeLock = wakeLock,
        )
        val effectiveKernelId = PlayerKernels.effectiveKernelId(context, kernelId)
        val bridge = SessionBridge()
        KernelHost.createAsync(effectiveKernelId, config, bridge) { result ->
            result.fold(
                onSuccess = { handle ->
                    val player = SessionPlaybackPlayer(
                        context.applicationContext,
                        handle,
                        config,
                        stateSink,
                    )
                    bridge.attach(player, handle)
                    callback(Result.success(player))
                },
                onFailure = { callback(Result.failure(it)) },
            )
        }
    }
}

/**
 * 内核初始化可能同步回调 READY / 错误；先把事件排队，Session 构造完再回放。
 */
private class SessionBridge : KernelListener {
    private var target: SessionPlaybackPlayer? = null
    private var handle: KernelHandle? = null
    private val pending = ArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    fun attach(player: SessionPlaybackPlayer, handle: KernelHandle) {
        val queued = synchronized(lock) {
            target = player
            this.handle = handle
            val result = pending.toList()
            pending.clear()
            result
        }
        queued.forEach { runCatching { it() } }
    }

    private fun deliver(block: (SessionPlaybackPlayer, KernelHandle) -> Unit) {
        val runnable = {
            val player = synchronized(lock) { target }
            val source = synchronized(lock) { handle }
            if (player != null && source != null) block(player, source)
        }
        val shouldQueue = synchronized(lock) {
            if (target == null || handle == null) {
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
        // 统一走 main.post：即使当前已在主线程，也必须排队而不是内联执行。
        // 否则内核在 attach() 已经设置 target 但还没跑完 pending 回放时，从主线程
        // 回调的新事件会插队到 pending 之前，READY 覆盖 ERROR 的状态。
        main.post(runnable)
    }

    override fun onStateChanged(state: Int) = deliver { p, h -> p.onHandleStateChanged(h, state) }
    override fun onPlayWhenReadyChanged(playWhenReady: Boolean) =
        deliver { p, h -> p.onHandlePlayWhenReadyChanged(h, playWhenReady) }
    override fun onIsPlayingChanged(isPlaying: Boolean) =
        deliver { p, h -> p.onHandleIsPlayingChanged(h, isPlaying) }
    override fun onVideoSizeChanged(width: Int, height: Int) =
        deliver { p, h -> p.onHandleVideoSizeChanged(h, width, height) }
    override fun onVideoFormat(
        mimeType: String?,
        codecs: String?,
        width: Int,
        height: Int,
        frameRate: Float,
        bitrate: Int,
        rotationDegrees: Int,
    ) = deliver { p, h ->
        p.onHandleVideoFormat(h, mimeType, codecs, width, height, frameRate, bitrate, rotationDegrees)
    }
    override fun onVideoDecoderInitialized(decoderName: String?, initializationDurationMs: Long) =
        deliver { p, h -> p.onHandleVideoDecoderInitialized(h, decoderName, initializationDurationMs) }
    override fun onFirstFrameRendered() = deliver { p, h -> p.onHandleFirstFrameRendered(h) }
    override fun onVideoFrameRendered() = deliver { p, h -> p.onHandleVideoFrameRendered(h) }
    override fun onBufferedPositionChanged(positionMs: Long) =
        deliver { p, h -> p.onHandleBufferedPositionChanged(h, positionMs) }
    override fun onPositionDiscontinuity(positionMs: Long) =
        deliver { p, h -> p.onHandlePositionDiscontinuity(h, positionMs) }
    override fun onSeamlessTransitionStarting() =
        deliver { p, h -> p.onHandleSeamlessTransitionStarting(h) }
    override fun onMediaItemTransition(mediaId: String) =
        deliver { p, h -> p.onHandleMediaItemTransition(h, mediaId) }
    override fun onSpeedChanged(speed: Float) = deliver { p, h -> p.onHandleSpeedChanged(h, speed) }
    override fun onAudioSessionId(audioSessionId: Int) =
        deliver { p, h -> p.onHandleAudioSessionId(h, audioSessionId) }
    override fun onError(error: KernelError) = deliver { p, h -> p.onHandleError(h, error) }
    override fun onReleased() = Unit
}
