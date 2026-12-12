// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.player.api.Format
import com.hgtv.star.player.api.VideoFrameMetadataListener

/**
 * 播放帧回调。
 *
 * 这里只转发内核真实上报的渲染帧。**不要**用定时心跳伪造
 * [VideoFrameMetadataListener]：页面把该回调当作「画面已经上屏」的硬证据，
 * 伪造一次就会让起播 / 停帧看门狗误判为健康，正好掩盖「有声音无画面」。
 *
 * 不能逐帧上报的内核应保持 `lastFrameAt == 0`，让看门狗主动让路。
 */
internal class SessionFrameMonitor(
    private val videoFormat: () -> Format,
) {
    private var listener: VideoFrameMetadataListener? = null

    fun setListener(next: VideoFrameMetadataListener?) {
        listener = next
    }

    fun clearListener(target: VideoFrameMetadataListener?) {
        if (listener === target) {
            listener = null
        }
    }

    fun release() {
        listener = null
    }

    fun notifyFrame() {
        listener?.let { next ->
            runCatching {
                next.onVideoFrameAboutToBeRendered(0L, System.nanoTime(), videoFormat(), null)
            }
        }
    }

    fun noteKernelFrame() {
        notifyFrame()
    }

}
