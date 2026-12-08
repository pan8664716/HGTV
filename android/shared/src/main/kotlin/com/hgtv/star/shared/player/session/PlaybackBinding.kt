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
    var mediaId: String,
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
}
