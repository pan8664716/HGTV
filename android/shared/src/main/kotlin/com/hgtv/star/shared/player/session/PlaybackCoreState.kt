// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.player.api.Format
import com.hgtv.star.player.api.PlaybackException
import com.hgtv.star.player.api.Player

/**
 * 会话瞬态播放状态的**唯一存储**。
 *
 * 改造前这 13 个字段是散在 [SessionPlaybackPlayer] 上的 `internal var`，
 * 「源级复位」在三处各写一遍（resetCurrentSourceState / applySource 内联块 /
 * onHandleMediaItemTransition），任何一条新路径漏掉一个字段就复现
 * 「画面没变但进度条跳了 / 首帧标志卡死」。现在：
 *
 * - 所有字段只存在于这个不可变数据类里，变更一律 copy-on-write；
 * - 源级复位收敛为 [resetSourceState] 一个入口：新实例只保留播放意图
 *   （playWhenReady / volume / speed / repeatMode），其余字段全部回到初值；
 * - 无缝 promote 用 `adoptSnapshot` 一次性落快照，不会出现半迁移状态。
 *
 * 不在这里的字段：`released`（生命周期守卫，读多写一）、`playlist` /
 * `currentIndex`（已有 [PlaylistState]）、无缝换集瞬态（已有 [SeamlessState]）。
 */
internal data class PlaybackCoreState(
    val state: Int = Player.STATE_IDLE,
    val playWhenReady: Boolean = false,
    val volume: Float = 1f,
    val speed: Float = 1f,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoFormat: Format = Format("", "", "", 0, 0, 0f, 0, 0),
    val bufferedMs: Long = 0L,
    val durationMs: Long = 0L,
    val lastError: PlaybackException? = null,
    val firstFrameSeen: Boolean = false,
    val prepared: Boolean = false,
) {
    companion object {
        /** 源级复位：保留播放意图，渲染与源状态全部归零。 */
        fun resetFrom(previous: PlaybackCoreState): PlaybackCoreState = PlaybackCoreState(
            state = previous.state,
            playWhenReady = previous.playWhenReady,
            volume = previous.volume,
            speed = previous.speed,
            repeatMode = previous.repeatMode,
        )
    }
}
