// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.player.api.AnalyticsListener
import com.hgtv.star.player.api.Format
import com.hgtv.star.player.api.Player
import com.hgtv.star.player.api.VideoSize
import java.util.concurrent.CopyOnWriteArrayList

/**
 * SessionPlaybackPlayer 的播放器 / analytics 事件出口。
 *
 * 会话只产生事件；这里负责收敛监听器集合、安全分发和时间戳格式，避免每个
 * 内核回调路径重复写 `listeners.forEach + analytics.forEach`。
 */
internal class SessionEventBus(
    private val now: () -> Long,
) {
    private val listeners = CopyOnWriteArrayList<Player.Listener>()
    private val analytics = CopyOnWriteArrayList<AnalyticsListener>()

    fun addListener(listener: Player.Listener) {
        listeners += listener
    }

    fun removeListener(listener: Player.Listener) {
        listeners -= listener
    }

    fun containsListener(listener: Player.Listener): Boolean = listeners.contains(listener)

    fun addAnalyticsListener(listener: AnalyticsListener) {
        analytics += listener
    }

    fun removeAnalyticsListener(listener: AnalyticsListener) {
        analytics -= listener
    }

    fun clear() {
        listeners.clear()
        analytics.clear()
    }

    fun dispatch(block: (Player.Listener) -> Unit) {
        listeners.forEach { runCatching { block(it) } }
    }

    fun onVideoSizeChanged(size: VideoSize) {
        dispatch { it.onVideoSizeChanged(size) }
        analytics.forEach {
            runCatching { it.onVideoSizeChanged(AnalyticsListener.EventTime(now()), size) }
        }
    }

    fun onVideoInputFormatChanged(format: Format) {
        analytics.forEach {
            runCatching { it.onVideoInputFormatChanged(AnalyticsListener.EventTime(now()), format, null) }
        }
    }

    fun onVideoDecoderInitialized(
        decoderName: String,
        initializationDurationMs: Long,
    ) {
        val event = AnalyticsListener.EventTime(now())
        analytics.forEach {
            runCatching { it.onVideoDecoderInitialized(event, decoderName, now(), initializationDurationMs) }
        }
    }

    fun onRenderedFirstFrame(surface: Any?) {
        dispatch { it.onRenderedFirstFrame() }
        analytics.forEach {
            runCatching { it.onRenderedFirstFrame(AnalyticsListener.EventTime(now()), surface, 0L) }
        }
    }
}
