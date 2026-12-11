// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.player.api.PlaybackPlayer

/**
 * P1-02：从 TV UI 层（TvPlaybackListener.kt）迁入的播放绑定状态。
 *
 * identity 字段（player / generation / session / mediaId）由 [PlaybackSession] 持有，
 * UI 不再单独维护副本；TV 专属的追踪字段（recommendRevealed 等）仍在此对象上原地更新。
 */
class PlaybackBinding(
    val player: PlaybackPlayer,
    val generation: Int,
    val session: Int,
    val mediaId: String,
    val recommendEntry: Boolean,
    val playbackStarted: Long,
    val prefetched: Boolean,
    val reuse: Boolean,
) {
    var sourceSetAt=0L
    var videoSizeReady=false
    var firstFrameRendered=false
    var firstReady=true
    var firstFrame=true
    var recommendRevealed=false

    /**
     * 无缝换集时创建一份新的绑定：身份（mediaId）不可变，只拷贝可变追踪状态。
     * 旧实例立即作废——此前直接改旧实例的 mediaId 会让 transition 之后、
     * 集号更新完成之前的旧源首帧回调被误判成新源。
     */
    fun withMediaId(newMediaId: String): PlaybackBinding = PlaybackBinding(
        player = player,
        generation = generation,
        session = session,
        mediaId = newMediaId,
        recommendEntry = recommendEntry,
        playbackStarted = playbackStarted,
        prefetched = prefetched,
        reuse = reuse,
    ).also {
        it.sourceSetAt = sourceSetAt
        it.videoSizeReady = videoSizeReady
        it.firstFrameRendered = firstFrameRendered
        it.firstReady = firstReady
        it.firstFrame = firstFrame
        it.recommendRevealed = recommendRevealed
    }
}
