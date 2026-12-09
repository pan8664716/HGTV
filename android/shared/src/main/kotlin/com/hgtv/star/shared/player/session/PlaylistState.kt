// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.player.api.MediaItem

/**
 * SessionPlaybackPlayer 的唯一播放列表状态。
 *
 * `items + currentIndex` 一起变化；会话层先根据命令生成新状态，再 apply 到内核、
 * proxy 与 standby。这里故意保持为纯数据，不认识内核、Surface 和事件监听器。
 */
internal data class PlaylistState(
    val items: List<MediaItem> = emptyList(),
    val currentIndex: Int = -1,
) {
    val current: MediaItem? get() = items.getOrNull(currentIndex)
    val next: MediaItem? get() = items.getOrNull(currentIndex + 1)
    val hasCurrent: Boolean get() = currentIndex in items.indices
    val hasNext: Boolean get() = currentIndex + 1 < items.size
    val hasPrevious: Boolean get() = currentIndex > 0

    companion object {
        fun single(item: MediaItem, index: Int = 0): PlaylistState = PlaylistState(listOf(item), index)

        fun empty(): PlaylistState = PlaylistState()
    }
}
