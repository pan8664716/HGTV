// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.media

import com.hgtv.star.player.api.PlaybackParameters
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.player.api.Player
import kotlin.math.abs

/**
 * 弹幕时钟与播放器事件的统一同步器（TV / 手机共用）。
 *
 * 1. **事件驱动**：状态、倍速、跳转与首帧到达即刻校准，不依赖每秒轮询兜底。
 * 2. **平滑追赶**：连续播放中微小采样抖动（<= [DRIFT_IGNORE_MS]）直接忽略；
 *    中等漂移（<= [DRIFT_HARD_SNAP_MS]）半步收敛，避免弹幕逐帧抽动；
 *    大跨度跳转或 Seek 立即硬对齐。
 */
object DanmakuClockSync {
    const val DRIFT_IGNORE_MS = 80L
    const val DRIFT_HARD_SNAP_MS = 350L

    /**
     * 计算连续播放下的平滑校准目标位置；[positionMs] 为播放器采样值，[viewClockMs] 为弹幕当前外推时钟。
     * 返回 `null` 表示偏差在可忽略窗口内，不需要打扰外推时钟。
     */
    fun computeSmoothedTarget(
        positionMs: Long,
        viewClockMs: Long,
    ): Long? {
        if (viewClockMs < 0L) return positionMs.coerceAtLeast(0L)
        val diff = positionMs - viewClockMs
        val absDiff = abs(diff)
        return when {
            absDiff <= DRIFT_IGNORE_MS -> null
            absDiff <= DRIFT_HARD_SNAP_MS -> (viewClockMs + diff / 2L).coerceAtLeast(0L)
            else -> positionMs.coerceAtLeast(0L)
        }
    }

    /**
     * 将播放器当前状态精确采样并喂给 [DanmakuLoader]；异常（如 timeline 为 null）时退化为暂停。
     */
    fun syncFromPlayer(
        player: PlaybackPlayer?,
        loader: DanmakuLoader,
        view: DanmakuLayer?,
        allowRunning: Boolean = true,
        forceHardSync: Boolean = false,
    ) {
        if (player == null) {
            view?.stopClock()
            loader.syncClock(view?.clockPositionMillis() ?: 0L, running = false, speed = 1f)
            return
        }
        val sample = runCatching {
            Triple(
                player.currentPosition.coerceAtLeast(0L),
                player.isPlaying && player.playbackState == Player.STATE_READY,
                player.playbackParameters.speed,
            )
        }.getOrNull()
        if (sample == null) {
            loader.syncClock(view?.clockPositionMillis() ?: 0L, running = false, speed = 1f)
            return
        }
        val (posMs, isReadyPlaying, speed) = sample
        val running = isReadyPlaying && allowRunning
        if (forceHardSync || !running || view == null || !view.isClockRunning) {
            loader.syncClock(posMs, running, speed)
            return
        }
        val viewClock = view.clockPositionMillis()
        val absDiff = abs(posMs - viewClock)
        when {
            absDiff <= DRIFT_IGNORE_MS -> Unit
            absDiff <= DRIFT_HARD_SNAP_MS -> view.nudgeClock(posMs, speed)
            else -> loader.syncClock(posMs, true, speed)
        }
    }

    /**
     * 挂载轻量监听器：在播控状态、倍速、跳转和首帧事件到达时立刻对齐弹幕。
     */
    fun bindListener(
        player: PlaybackPlayer,
        loader: DanmakuLoader,
        viewProvider: () -> DanmakuLayer?,
        allowRunning: () -> Boolean = { true },
    ): Player.Listener {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                syncFromPlayer(player, loader, viewProvider(), allowRunning(), forceHardSync = true)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                syncFromPlayer(player, loader, viewProvider(), allowRunning(), forceHardSync = true)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                syncFromPlayer(player, loader, viewProvider(), allowRunning(), forceHardSync = true)
            }

            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                syncFromPlayer(player, loader, viewProvider(), allowRunning(), forceHardSync = true)
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                loader.resyncClock()
                viewProvider()?.resetCursor()
                syncFromPlayer(player, loader, viewProvider(), allowRunning(), forceHardSync = true)
            }

            override fun onRenderedFirstFrame() {
                val pos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                loader.onFrameRendered(pos)
                syncFromPlayer(player, loader, viewProvider(), allowRunning(), forceHardSync = true)
            }
        }
        player.addListener(listener)
        return listener
    }
}
