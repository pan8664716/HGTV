// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.os.Handler
import com.hgtv.star.player.api.Format
import com.hgtv.star.player.api.VideoFrameMetadataListener

/**
 * 播放帧回调与兜底心跳。
 *
 * 部分内核只上报首帧、不逐帧回调；这里用一秒心跳补齐，同时把
 * `kernelReportsVideoFrames` 标记从 Session 状态里拆出去。
 */
internal class SessionFrameMonitor(
    private val main: Handler,
    private val isPlaying: () -> Boolean,
    private val needsHeartbeat: () -> Boolean,
    private val videoFormat: () -> Format,
    private val nowMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private var listener: VideoFrameMetadataListener? = null
    private var heartbeat: Runnable? = null
    @Volatile
    private var lastKernelFrameAtMs = 0L

    fun setListener(next: VideoFrameMetadataListener?) {
        listener = next
        if (next != null) startHeartbeat() else stopHeartbeat()
    }

    fun clearListener(target: VideoFrameMetadataListener?) {
        if (listener === target) {
            listener = null
            stopHeartbeat()
        }
    }

    fun release() {
        listener = null
        stopHeartbeat()
    }

    fun notifyFrame() {
        listener?.let { next ->
            runCatching {
                next.onVideoFrameAboutToBeRendered(0L, System.nanoTime(), videoFormat(), null)
            }
        }
    }

    fun noteKernelFrame() {
        lastKernelFrameAtMs = nowMs()
        notifyFrame()
    }

    fun resetKernelFrameReports() {
        lastKernelFrameAtMs = 0L
    }

    fun heartbeatTick(): Boolean {
        val shouldNotify = isPlaying() &&
            needsHeartbeat() &&
            nowMs() - lastKernelFrameAtMs >= HEARTBEAT_INTERVAL_MS
        if (shouldNotify) notifyFrame()
        return shouldNotify
    }

    private fun startHeartbeat() {
        if (heartbeat != null) return
        val runnable = object : Runnable {
            override fun run() {
                heartbeatTick()
                main.postDelayed(this, HEARTBEAT_INTERVAL_MS)
            }
        }
        heartbeat = runnable
        main.postDelayed(runnable, HEARTBEAT_INTERVAL_MS)
    }

    private fun stopHeartbeat() {
        heartbeat?.let(main::removeCallbacks)
        heartbeat = null
    }

    private companion object {
        const val HEARTBEAT_INTERVAL_MS = 1_000L
    }
}
