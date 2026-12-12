// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.os.Handler
import android.os.Looper
import com.hgtv.star.player.api.KernelError
import com.hgtv.star.player.api.KernelListener
import com.hgtv.star.player.host.KernelHandle

/** P1-01：standby 内核桥接，从 SessionPlaybackPlayer 拆出。 */
internal class StandbyBridge(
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
        // 与 SessionBridge 保持一致：即使当前已在主线程也排队。
        // 内联执行会让内核在 prepare() 栈内同步回调 READY/ERROR，
        // 宿主可能在 prepare 还没返回时就把 standby dispose 掉。
        main.post(runnable)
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
