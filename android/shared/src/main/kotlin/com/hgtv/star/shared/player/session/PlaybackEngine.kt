// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.content.Context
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
    ): PlaybackPlayer {
        val config = PlayerKernels.config(
            context,
            decoderMode,
            bufferProfile,
            audioFocus = audioFocus,
            wakeLock = wakeLock,
        )
        val bridge = SessionBridge()
        val handle = KernelHost.create(kernelId, config, bridge)
        val player = SessionPlaybackPlayer(context.applicationContext, handle, config)
        bridge.attach(player, handle)
        return player
    }
}

/**
 * 内核初始化可能同步回调 READY / 错误；先把事件排队，Session 构造完再回放。
 */
private class SessionBridge : KernelListener {
    private var target: SessionPlaybackPlayer? = null
    private var handle: KernelHandle? = null
    private val pending = ArrayList<(SessionPlaybackPlayer, KernelHandle) -> Unit>()

    fun attach(player: SessionPlaybackPlayer, handle: KernelHandle) {
        target = player
        this.handle = handle
        pending.forEach { runCatching { it(player, handle) } }
        pending.clear()
    }

    private fun deliver(block: (SessionPlaybackPlayer, KernelHandle) -> Unit) {
        val player = target
        val source = handle
        if (player == null || source == null) pending += block else block(player, source)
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
