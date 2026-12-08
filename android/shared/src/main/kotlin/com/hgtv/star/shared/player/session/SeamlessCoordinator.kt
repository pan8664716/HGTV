// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.view.Surface
import com.hgtv.star.player.api.Format
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.Player
import com.hgtv.star.player.api.VideoSize
import com.hgtv.star.player.api.AnalyticsListener
import com.hgtv.star.player.host.KernelHandle
import com.hgtv.star.player.host.KernelHost

/**
 * P1-01：无缝换集状态机，从 SessionPlaybackPlayer 拆出的方法。
 *
 * 拥有 [SeamlessState]；通过 [host] 读写 active 侧状态（currentIndex / duration / surface 等）。
 * 六个方法的逻辑与拆分前逐行一致（只改了字段前缀），时序零改动。
 */
internal class SeamlessCoordinator(
    private val host: SessionPlaybackPlayer,
) {
    val state = SeamlessState()

    internal fun syncNextSource() {
        if (host.released) return
        if (host.useHostDualSeamless) {
            syncStandbyNextSource()
            return
        }
        if (!host.kernel.supportsSeamlessNext()) return
        val nextItem = host.mediaItems.getOrNull(host.currentIndex + 1)
        if (nextItem == null) {
            if (host.nextQueuedMediaId != null) {
                host.nextQueuedMediaId = null
                runCatching { host.kernel.clearNextSource() }
            }
            return
        }
        if (host.nextQueuedMediaId == nextItem.mediaId) return
        host.nextQueuedMediaId = nextItem.mediaId
        runCatching { host.kernel.setNextSource(host.buildSource(nextItem, 0L)) }
    }

    internal fun syncStandbyNextSource() {
        val nextItem = host.mediaItems.getOrNull(host.currentIndex + 1)
        if (nextItem == null) {
            dispose()
            return
        }
        // createAsync 回调可能尚未返回；只要已经为同一集排队，就不能再次创建。
        if (state.standbyMediaId == nextItem.mediaId) return
        dispose()
        val bridge = StandbyBridge(host)
        val targetMediaId = nextItem.mediaId
        state.standbyMediaId = targetMediaId
        state.standbyPrepared = false
        state.standbyReady = false
        state.standbyDurationMs = 0L
        state.standbyBufferedMs = 0L
        state.standbyVideoWidth = 0
        state.standbyVideoHeight = 0
        state.standbyVideoFormat = Format("", "", "", 0, 0, 0f, 0, 0)
        state.standbyFirstFrameSeen = false
        state.standbyDecoderName = null
        state.standbyDecoderInitMs = 0L
        state.standbyAudioSessionId = 0
        KernelHost.createAsync(host.kernelId, host.config, bridge) { result ->
            val nextHandle = result.getOrNull()
            if (host.released) {
                nextHandle?.release()
                return@createAsync
            }
            if (nextHandle == null) {
                dispose()
                return@createAsync
            }
            if (state.standbyMediaId != targetMediaId || state.standbyHandle != null) {
                nextHandle.release()
                return@createAsync
            }
            bridge.attach(nextHandle)
            state.standbyHandle = nextHandle
            runCatching {
                nextHandle.kernel.setAudioFocusEnabled(false)
                nextHandle.kernel.setWakeLockEnabled(false)
                nextHandle.kernel.setVolume(host.volume)
                nextHandle.kernel.setSpeed(host.speed)
                nextHandle.kernel.setLooping(false)
                host.videoScalingModeFlag?.let { nextHandle.kernel.setVideoScalingMode(it) }
                nextHandle.kernel.setPlayWhenReady(false)
                nextHandle.kernel.setSource(host.buildStandbySource(nextItem, 0L))
            }.onFailure {
                dispose()
                return@createAsync
            }
            prepareStandbyHandle(nextHandle)
        }
    }

    internal fun prepareStandbyHandle(nextHandle: KernelHandle) {
        if (host.released || state.standbyHandle !== nextHandle || state.standbyPrepared) return
        val surfaceHost = host.standbySurfaceHost
        if (surfaceHost != null) {
            surfaceHost.acquireStandbySurface { readySurface ->
                if (host.released || state.standbyHandle !== nextHandle || state.standbyPrepared) return@acquireStandbySurface
                state.standbySurface = readySurface
                state.standbyPrepared = true
                runCatching {
                    nextHandle.kernel.setSurface(readySurface)
                    nextHandle.kernel.prepare()
                }.onFailure {
                    dispose()
                }
            }
            return
        }
        // SurfaceView（TV）单一输出面：不在 surface == null 时提前 prepare，
        // 避免 MediaPlayer / IjkMediaPlayer(MediaCodec) 在无 Surface 状态下配错解码器；
        // 仅保活 Handle 与代理源，切集摘旧面后再绑 Surface 并 prepare。
    }

    internal fun promoteIfReady(reason: Int): Boolean {
        val nextItem = host.mediaItems.getOrNull(host.currentIndex + 1) ?: return false
        val nextHandle = state.standbyHandle ?: return false
        if (state.standbyMediaId != nextItem.mediaId) return false

        finishPendingCommit(commitView = false)
        val oldHandle = host.activeHandle
        val oldMediaId = host.mediaItems.getOrNull(host.currentIndex)?.mediaId
        val oldProxy = oldMediaId?.let { host.proxyLifecycle.take(it) }
        val nextSurface = state.standbySurface?.takeIf { it.isValid }
        val useTextureDualSurface = host.standbySurfaceHost != null && nextSurface != null
        val wasPrepared = state.standbyPrepared

        state.standbyHandle = null
        state.standbyMediaId = null
        state.standbySurface = null
        state.standbyPrepared = false
        val readyNow = state.standbyReady
        val decodedFirstFrame = state.standbyFirstFrameSeen
        val nextDuration = state.standbyDurationMs
        val nextBuffered = state.standbyBufferedMs
        val nextWidth = state.standbyVideoWidth
        val nextHeight = state.standbyVideoHeight
        val nextFormat = state.standbyVideoFormat
        val decoderName = state.standbyDecoderName
        val decoderInitMs = state.standbyDecoderInitMs
        val nextAudioSessionId = state.standbyAudioSessionId

        state.standbyReady = false
        state.standbyFirstFrameSeen = false
        state.standbyDurationMs = 0L
        state.standbyBufferedMs = 0L
        state.standbyVideoWidth = 0
        state.standbyVideoHeight = 0
        state.standbyVideoFormat = Format("", "", "", 0, 0, 0f, 0, 0)
        state.standbyDecoderName = null
        state.standbyDecoderInitMs = 0L
        state.standbyAudioSessionId = 0

        host.proxyLifecycle.promoteStandby(nextItem.mediaId)

        host.currentIndex++
        host.activeHandle = nextHandle
        host.prepared = readyNow
        host.lastError = null
        host.nextQueuedMediaId = null
        host.durationMs = nextDuration.takeIf { it > 0L }
            ?: runCatching { nextHandle.kernel.getDuration() }.getOrDefault(0L)
        host.bufferedMs = nextBuffered
        host.videoWidth = nextWidth
        host.videoHeight = nextHeight
        host.videoFormat = nextFormat

        if (useTextureDualSurface) {
            runCatching {
                oldHandle.kernel.setAudioFocusEnabled(false)
                oldHandle.kernel.setWakeLockEnabled(false)
                oldHandle.kernel.pause()
            }
            state.retiringHandle = oldHandle
            host.proxyLifecycle.setRetiring(oldProxy)
            state.pendingStandbySwap = true
            state.pendingCommitSurface = nextSurface
            host.firstFrameSeen = false
        } else {
            runCatching { oldHandle.kernel.clearSurface() }
            runCatching { oldHandle.kernel.stop() }
            oldProxy?.let { runCatching { it.close() } }
            oldHandle.release()
            host.standbySurfaceHost?.releaseStandbySurface()
            host.surfaceCoordinator.surface?.takeIf { it.isValid }?.let { runCatching { nextHandle.kernel.setSurface(it) } }
            if (!wasPrepared) {
                runCatching { nextHandle.kernel.prepare() }
            }
            host.firstFrameSeen = false
        }

        runCatching {
            nextHandle.kernel.setAudioFocusEnabled(host.audioFocusEnabledFlag)
            nextHandle.kernel.setWakeLockEnabled(host.wakeLockEnabledFlag)
            nextHandle.kernel.setVolume(host.volume)
            nextHandle.kernel.setSpeed(host.speed)
            nextHandle.kernel.setLooping(host.repeatMode == Player.REPEAT_MODE_ONE)
            host.videoScalingModeFlag?.let { nextHandle.kernel.setVideoScalingMode(it) }
            nextHandle.kernel.setPlayWhenReady(host.playWhenReadyFlag)
        }
        host.onHandleAudioSessionId(nextHandle, nextAudioSessionId)

        if (!readyNow) {
            host.setState(Player.STATE_BUFFERING)
        } else {
            host.setState(Player.STATE_READY)
        }
        if (host.videoWidth > 0 && host.videoHeight > 0) {
            val size = VideoSize(host.videoWidth, host.videoHeight)
            host.dispatch { it.onVideoSizeChanged(size) }
            host.analytics.forEach { runCatching { it.onVideoSizeChanged(AnalyticsListener.EventTime(host.now()), size) } }
        }
        if (!decoderName.isNullOrBlank()) {
            val event = AnalyticsListener.EventTime(host.now())
            host.analytics.forEach {
                runCatching { it.onVideoDecoderInitialized(event, decoderName, host.now(), decoderInitMs) }
            }
        }
        host.dispatch { it.onMediaItemTransition(nextItem, reason) }

        if (useTextureDualSurface) {
            if (!host.playWhenReadyFlag) {
                finishPendingCommit(commitView = true)
            } else {
                val timeoutMs = if (decodedFirstFrame && readyNow) 120L else 700L
                val timeout = Runnable {
                    if (!host.released && state.pendingStandbySwap) {
                        finishPendingCommit(commitView = true)
                    }
                }
                state.standbySwapTimeout?.let { host.main.removeCallbacks(it) }
                state.standbySwapTimeout = timeout
                host.main.postDelayed(timeout, timeoutMs)
            }
            // 双 TextureView 切换完成前不能预热下一集，否则会抢占刚激活的 state.standbySurface。
            return true
        }
        if (decodedFirstFrame && readyNow && !host.firstFrameSeen) {
            host.main.postDelayed(
                {
                    if (!host.released && host.activeHandle === nextHandle && !host.firstFrameSeen) {
                        host.firstFrameSeen = true
                        host.dispatch { it.onRenderedFirstFrame() }
                        host.seamlessFrameListener?.onSeamlessFirstFrame()
                    }
                },
                80L,
            )
        }
        syncNextSource()
        return true
    }

    internal fun finishPendingCommit(commitView: Boolean) {
        state.standbySwapTimeout?.let { host.main.removeCallbacks(it) }
        state.standbySwapTimeout = null
        val wasPending = state.pendingStandbySwap
        state.pendingStandbySwap = false
        val newSurface = state.pendingCommitSurface
        state.pendingCommitSurface = null
        val committed = commitView && wasPending
        if (committed) {
            host.standbySurfaceHost?.commitStandbySurface()
            if (newSurface != null && newSurface.isValid) {
                host.surfaceCoordinator.commit(newSurface)
            }
            if (!host.firstFrameSeen) {
                host.firstFrameSeen = true
                host.dispatch { it.onRenderedFirstFrame() }
                host.seamlessFrameListener?.onSeamlessFirstFrame()
            }
        }
        val old = state.retiringHandle
        state.retiringHandle = null
        if (old != null) {
            runCatching { old.kernel.clearSurface() }
            runCatching { old.kernel.stop() }
            old.release()
        }
        host.proxyLifecycle.flushRetiring()
        if (committed && !host.released) {
            syncNextSource()
        }
    }

    internal fun dispose() {
        finishPendingCommit(commitView = false)
        val pending = state.standbyHandle
        state.standbyHandle = null
        state.standbyMediaId = null
        state.standbySurface = null
        state.standbyPrepared = false
        state.standbyReady = false
        state.standbyFirstFrameSeen = false
        state.standbyDurationMs = 0L
        state.standbyBufferedMs = 0L
        state.standbyVideoWidth = 0
        state.standbyVideoHeight = 0
        state.standbyVideoFormat = Format("", "", "", 0, 0, 0f, 0, 0)
        state.standbyDecoderName = null
        state.standbyDecoderInitMs = 0L
        state.standbyAudioSessionId = 0
        if (pending != null) {
            runCatching { pending.kernel.clearSurface() }
            runCatching { pending.kernel.stop() }
            pending.release()
        }
        host.proxyLifecycle.setStandby(null)
        host.standbySurfaceHost?.releaseStandbySurface()
    }
}
