// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

/**
 * 会话层 → 播放状态机的单向事件出口。

 * [SessionPlaybackPlayer] 把内核回调归一化之后投递给 [PlaybackStateSink]，
 * `PlaybackController`（`shared/architecture`）实现它，把事件喂给
 * [com.hgtv.star.core.playback.PlaybackMachine]。状态机不认识内核，会话层
 * 也不认识状态机——这个接口就是两者唯一的接缝。
 */
interface PlaybackStateSink {
    fun onPlayerStateChanged(playbackState: Int, playWhenReady: Boolean)

    fun onVideoSizeChanged(width: Int, height: Int)

    fun onSpeedChanged(speed: Float)

    fun onPlaybackFailed(code: Int, canonicalCode: String?)
}
