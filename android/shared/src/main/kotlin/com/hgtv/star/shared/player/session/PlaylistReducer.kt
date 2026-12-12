// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.player.api.MediaItem

/**
 * [PlaylistState] 的纯命令计算。
 *
 * 只负责“命令执行后的列表与当前下标是什么”；闭包、proxy、内核和 UI 事件都
 * 由 SessionPlaybackPlayer 在拿到新状态后再处理。
 */
internal object PlaylistReducer {
    fun set(item: MediaItem): PlaylistState = PlaylistState.single(item)

    fun add(state: PlaylistState, item: MediaItem): PlaylistState =
        if (state.currentIndex < 0) {
            PlaylistState.single(item)
        } else {
            state.copy(items = state.items + item)
        }

    fun insert(state: PlaylistState, index: Int, item: MediaItem): PlaylistState {
        val at = index.coerceIn(0, state.items.size)
        if (state.currentIndex < 0) {
            // 空列表 / 已清空：插入第一项就必须成为当前项，否则调用方
            // addMediaItem(0, item) 之后没有可播放的 current，seek/prepare 全是 no-op。
            return PlaylistState(listOf(item), 0)
        }
        val nextItems = state.items.toMutableList().apply { add(at, item) }
        val nextIndex = if (state.currentIndex >= at) state.currentIndex + 1 else state.currentIndex
        return PlaylistState(nextItems, nextIndex)
    }

    fun remove(state: PlaylistState, index: Int): Pair<PlaylistState, MediaItem?> {
        if (index !in state.items.indices) return state to null
        val removed = state.items[index]
        val nextItems = state.items.toMutableList().apply { removeAt(index) }
        val nextIndex = when {
            index < state.currentIndex -> state.currentIndex - 1
            state.currentIndex >= nextItems.size -> nextItems.lastIndex
            else -> state.currentIndex
        }
        return PlaylistState(nextItems, nextIndex) to removed
    }

    fun removeRange(
        state: PlaylistState,
        fromIndex: Int,
        toIndex: Int,
    ): Pair<PlaylistState, List<MediaItem>> {
        val end = toIndex.coerceAtMost(state.items.size)
        if (fromIndex < 0 || fromIndex >= end) return state to emptyList()
        val removed = state.items.subList(fromIndex, end).toList()
        val nextItems = state.items.filterIndexed { index, _ -> index < fromIndex || index >= end }
        val nextIndex = when {
            state.currentIndex >= end -> state.currentIndex - (end - fromIndex)
            state.currentIndex in fromIndex until end -> fromIndex
            else -> state.currentIndex
        }
        return PlaylistState(nextItems, nextIndex) to removed
    }

    fun clear(): PlaylistState = PlaylistState.empty()
}
