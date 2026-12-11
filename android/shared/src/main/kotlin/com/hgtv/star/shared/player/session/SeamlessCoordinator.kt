// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.view.Surface
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.Player
import com.hgtv.star.player.api.VideoSize
import com.hgtv.star.player.host.KernelHandle
import com.hgtv.star.player.host.KernelHost

/**
 * P1-01：无缝换集状态机，从 SessionPlaybackPlayer 拆出的方法。
 *
 * 拥有 [SeamlessState]；通过 [host] 读写 active 侧状态（currentIndex / duration / surface 等）。
 * 六个方法的逻辑与拆分前逐行一致（只改了字段前缀），时序零改动。
 */
internal class SeamlessCoordinator(
    private val host: SeamlessHost,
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
        val bridge = host.standbyBridge()
        val targetMediaId = nextItem.mediaId
        // dispose 已释放旧 standby；clearStandby 保证 15 个字段一次归零，
        // 再只写回新目标 mediaId——不会有上一集的镜像状态残留。
        state.clearStandby()
        state.standbyMediaId = targetMediaId
        KernelHost.createAsync(host.kernelId, host.config, bridge) { result ->
            val nextHandle = result.getOrNull()
            // 收养决定收在纯函数里（见文件底部 [decideStandbyAdoption]），
            // 让「回调晚于下一次 sync 到达」这类竞态的处理规则可以被单测钉死。
            when (
                decideStandbyAdoption(
                    released = host.released,
                    handleCreated = nextHandle != null,
                    targetMediaId = targetMediaId,
                    queuedMediaId = state.standbyMediaId,
                    existingHandle = state.standbyHandle,
                )
            ) {
                StandbyAdoption.DISCARD_NEW -> nextHandle?.release()
                StandbyAdoption.DISPOSE -> dispose()
                StandbyAdoption.ADOPT -> {
                    val nextHandle = nextHandle ?: return@createAsync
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

        // 先完整捕获快照，再一次性清空：字段清单只维护在 clearStandby 一处，
        // 不会出现「加了一个 standby 字段但这里忘清」的半一致性状态。
        state.clearStandby()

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
            host.eventBus.onVideoSizeChanged(size)
        }
        if (!decoderName.isNullOrBlank()) {
            host.eventBus.onVideoDecoderInitialized(decoderName, decoderInitMs)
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
        val old = state.retiringHandle
        state.retiringHandle = null
        if (old != null) {
            runCatching { old.kernel.clearSurface() }
            runCatching { old.kernel.stop() }
            old.release()
        }
        host.proxyLifecycle.flushRetiring()
        if (committed) {
            // 旧内核已经 clear/stop/release，才能安全地释放旧 TextureView 的 Surface。
            // commit 内部会移除旧 view、释放旧 Surface，并把新 view 提为主输出面。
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
        if (committed && !host.released) {
            syncNextSource()
        }
    }

    internal fun dispose() {
        finishPendingCommit(commitView = false)
        val pending = state.standbyHandle
        state.clearStandby()
        if (pending != null) {
            runCatching { pending.kernel.clearSurface() }
            runCatching { pending.kernel.stop() }
            pending.release()
        }
        host.proxyLifecycle.setStandby(null)
        host.standbySurfaceHost?.releaseStandbySurface()
    }
}

/** [decideStandbyAdoption] 的三种结论：收养新 handle / 丢弃新 handle / 重置 standby。 */
internal enum class StandbyAdoption {
    ADOPT,
    DISCARD_NEW,
    DISPOSE,
}

/**
 * createAsync 回调的收养决定（P0-2 增量二）。
 *
 * 回调可能晚于下一次 [SeamlessCoordinator.syncStandbyNextSource] 到达；
 * 「晚到的回调该收养、丢弃还是重置」的规则以前内联在 lambda 里无法单测，
 * 现在收进纯函数，五种竞态场景全部由 [SeamlessAdoptionTest] 钉死。
 */
internal fun decideStandbyAdoption(
    released: Boolean,
    handleCreated: Boolean,
    targetMediaId: String,
    queuedMediaId: String?,
    existingHandle: KernelHandle?,
): StandbyAdoption = when {
    // 会话已释放：新 handle 直接丢弃（释放），不再触碰任何 standby 状态。
    released -> StandbyAdoption.DISCARD_NEW
    // 内核创建失败：清掉现有 standby（桥、镜像状态），让下一次 sync 重建。
    !handleCreated -> StandbyAdoption.DISPOSE
    // 回调晚到、排队目标已被下一次 sync 改写：这颗 handle 属于旧目标，丢弃。
    queuedMediaId != targetMediaId -> StandbyAdoption.DISCARD_NEW
    // 同目标重复回调（理论上被 sync 的早退守卫挡住，这里兜底）：丢弃重复。
    existingHandle != null -> StandbyAdoption.DISCARD_NEW
    else -> StandbyAdoption.ADOPT
}
