// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.playback

/**
 * 播放传输层可用的控制项。
 *
 * TV 的媒体键、手机的锁屏 / 通知、两端播放页的按钮都从这一份能力表出发，
 * 不再各自用「集号 > 0」「duration > 0」拼一套判断。
 */
data class PlaybackControlContract(
    val canPlayPause: Boolean,
    val canPrev: Boolean,
    val canNext: Boolean,
    val canSeek: Boolean,
)

object PlaybackControls {
    /**
     * 由播放阶段与「有没有上一集 / 下一集 / 可信时长」推导控制能力。
     *
     * - IDLE / FAILED：没有可操作的播放会话；
     * - PREPARING：可以暂停准备、可以切集，但进度还不可信，不允许 seek；
     * - BUFFERING / READY / ENDED：可以暂停、切集、seek（时长 > 0 时）。
     */
    fun of(
        phase: PlaybackPhase,
        hasPrev: Boolean,
        hasNext: Boolean,
        hasDuration: Boolean,
    ): PlaybackControlContract {
        val active = phase != PlaybackPhase.IDLE && phase != PlaybackPhase.FAILED
        return PlaybackControlContract(
            canPlayPause = active,
            canPrev = active && hasPrev,
            canNext = active && hasNext,
            canSeek = active && hasDuration && phase != PlaybackPhase.PREPARING,
        )
    }
}
