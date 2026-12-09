// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.hgtv.star.core.VideoDecoderMode
import com.hgtv.star.player.api.BufferProfile
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.player.api.PlaybackException
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.player.api.Player
import kotlin.math.abs

/**
 * GSY SmartPickVideo 的 HGTV 版本：候选实例预加载 → seek 对齐 → 原子提交。
 *
 * 候选实例静音、关闭音频焦点，确认 READY 且落点正确后才接管输出面和播放意图；
 * 失败/超时释放候选，旧实例继续播。
 */
object KernelSwitchCoordinator {
    private const val TIMEOUT_MS = 10_000L
    private const val SEEK_TOLERANCE_MS = 1_000L
    private const val SEEK_RETRY_MS = 300L
    private const val MAX_SEEK_RETRY = 2

    /**
     * 一次异步内核切换的代际快照。
     *
     * candidate 创建 / READY / 失败都在回调里；回调到达时页面可能已经换集、重建播放层
     * 或再次发起切换。调用方用 [isCurrent] 判定 ticket 是否仍然有效；过期 candidate
     * 只释放，不再接管 UI。
     */
    data class Ticket(
        val sessionId: Long,
        val generation: Long,
        val episodeIndex: Int,
        val targetKernelId: String,
    )

    fun switchTo(
        context: Context,
        old: PlaybackPlayer,
        targetKernelId: String,
        decoderMode: VideoDecoderMode,
        bufferProfile: Int = BufferProfile.BALANCED,
        ticket: Ticket? = null,
        isCurrent: (Ticket) -> Boolean = { true },
        onCommitted: (PlaybackPlayer) -> Unit,
        onFailed: (Throwable, Boolean) -> Unit,
    ) {
        val media = old.currentMediaItem
        if (media == null) {
            if (ticket == null || isCurrent(ticket)) {
                onFailed(IllegalStateException("没有可切换的片源"), false)
            }
            return
        }
        val targetPosition = old.currentPosition.coerceAtLeast(0L)
        val playIntent = old.playWhenReady
        val speed = old.playbackParameters.speed
        val volume = old.volume
        val repeat = old.repeatMode
        val surface = old.videoSurface
        val main = Handler(Looper.getMainLooper())

        val remote = media.localConfiguration.tag as? RemoteVideo
        val concurrent = com.hgtv.star.player.host.KernelHost.descriptor(targetKernelId)
            ?.behavior()
            ?.supportsConcurrentInstances()
            ?: true
        val needsSequential = !concurrent ||
            (remote != null && !remote.info.hls && !remote.info.raw)
        var oldReleased = false
        if (needsSequential) {
            // MPV 是进程级单实例、加密 MP4 共用同一个解密器：必须先释放旧实例，
            // 再创建候选，否则会撞单实例锁或共享解密器。
            runCatching { old.clearVideoSurface() }
            val released = runCatching { old.release() }
            if (released.isFailure) {
                if (ticket == null || isCurrent(ticket)) {
                    onFailed(
                        released.exceptionOrNull() ?: IllegalStateException("旧播放器释放失败"),
                        false,
                    )
                }
                return
            }
            oldReleased = true
        }

        var finished = false
        var seekRetries = 0
        var timeout: Runnable? = null

        fun ticketCurrent(): Boolean = ticket == null || isCurrent(ticket)

        PlaybackEngine.createAsync(
            context,
            targetKernelId,
            decoderMode,
            bufferProfile,
            audioFocus = false,
            wakeLock = true,
        ) { result ->
            val candidate = result.getOrElse { problem ->
                if (ticketCurrent()) onFailed(problem, oldReleased)
                return@createAsync
            }
            runCatching {
                candidate.setVolume(0f)
                candidate.setPlayWhenReady(false)
                candidate.setMediaItem(media, targetPosition)
            }
                .onFailure { problem ->
                    runCatching { candidate.release() }
                    if (ticketCurrent()) onFailed(problem, oldReleased)
                    return@createAsync
                }
            if (!ticketCurrent()) {
                runCatching { candidate.release() }
                return@createAsync
            }

            if (needsSequential) {
                runCatching {
                    candidate.setVideoSurface(surface)
                    candidate.setVolume(volume)
                    candidate.setPlaybackSpeed(speed)
                    candidate.setRepeatMode(repeat)
                    candidate.setAudioAttributes(
                        com.hgtv.star.player.api.AudioAttributes.DEFAULT,
                        true,
                    )
                    candidate.prepare()
                    candidate.setPlayWhenReady(playIntent)
                }.onFailure { problem ->
                    runCatching { candidate.release() }
                    if (ticketCurrent()) onFailed(problem, oldReleased)
                    return@createAsync
                }
                if (ticketCurrent()) onCommitted(candidate)
                return@createAsync
            }

            candidate.prepare()

            fun fail(problem: Throwable) {
                if (finished) return
                finished = true
                timeout?.let(main::removeCallbacks)
                runCatching { candidate.release() }
                if (ticketCurrent()) onFailed(problem, oldReleased)
            }

            fun commit() {
                if (finished) return
                finished = true
                timeout?.let(main::removeCallbacks)
                if (!ticketCurrent()) {
                    runCatching { candidate.release() }
                    return
                }
                // 同一 SurfaceView 不能让两个内核同时渲染。先把旧实例摘面，
                // 再绑定候选；短暂摘面换来的是 MediaCodec/BufferQueue 的确定性时序。
                runCatching { old.clearVideoSurface() }
                runCatching {
                    candidate.setVolume(volume)
                    candidate.setPlaybackSpeed(speed)
                    candidate.setRepeatMode(repeat)
                    candidate.setVideoSurface(surface)
                    candidate.setAudioAttributes(
                        com.hgtv.star.player.api.AudioAttributes.DEFAULT,
                        true,
                    )
                    candidate.setPlayWhenReady(playIntent)
                }.onFailure {
                    fail(it)
                    runCatching { old.release() }
                    return
                }
                onCommitted(candidate)
                runCatching { old.release() }
            }

            fun align() {
                if (finished) return
                if (!ticketCurrent()) {
                    finished = true
                    timeout?.let(main::removeCallbacks)
                    runCatching { candidate.release() }
                    return
                }
                if (candidate.playbackState == Player.STATE_ENDED) {
                    fail(IllegalStateException("候选实例已播完"))
                    return
                }
                val drift = abs(candidate.currentPosition - targetPosition)
                if (drift > SEEK_TOLERANCE_MS && seekRetries < MAX_SEEK_RETRY) {
                    seekRetries++
                    candidate.seekTo(targetPosition)
                    main.postDelayed({ align() }, SEEK_RETRY_MS)
                    return
                }
                commit()
            }

            candidate.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) align()
                }

                override fun onPlayerError(error: PlaybackException) {
                    fail(error)
                }
            })

            val timeoutTask = Runnable {
                fail(IllegalStateException("切换内核超时"))
            }
            timeout = timeoutTask
            main.postDelayed(timeoutTask, TIMEOUT_MS)
        }
    }
}
