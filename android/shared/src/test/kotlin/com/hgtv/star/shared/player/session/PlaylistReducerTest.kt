// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.player.api.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaylistReducerTest {
    private fun item(id: String): MediaItem = MediaItem.builder().setMediaId(id).build()

    private fun state(ids: List<String>, index: Int): PlaylistState {
        val playlist = PlaylistState(ids.map(::item), index)
        return PlaylistState(playlist.items, playlist.currentIndex)
    }

    @Test
    fun `add on empty becomes current`() {
        val next = PlaylistReducer.add(PlaylistState.empty(), item("ep-1"))
        assertEquals(listOf("ep-1"), next.items.map { it.mediaId })
        assertEquals(0, next.currentIndex)
    }

    @Test
    fun `insert before current shifts current`() {
        val next = PlaylistReducer.insert(state(listOf("ep-1", "ep-2"), 1), 0, item("ep-0"))
        assertEquals(listOf("ep-0", "ep-1", "ep-2"), next.items.map { it.mediaId })
        assertEquals(2, next.currentIndex)
    }

    @Test
    fun `insert into empty list becomes current`() {
        val next = PlaylistReducer.insert(PlaylistState.empty(), 0, item("ep-1"))
        assertEquals(listOf("ep-1"), next.items.map { it.mediaId })
        assertEquals(0, next.currentIndex)
    }

    @Test
    fun `remove current keeps index for following item`() {
        val (next, removed) = PlaylistReducer.remove(state(listOf("ep-1", "ep-2", "ep-3"), 1), 1)
        assertEquals("ep-2", removed?.mediaId)
        assertEquals(listOf("ep-1", "ep-3"), next.items.map { it.mediaId })
        assertEquals(1, next.currentIndex)
    }

    @Test
    fun `remove range across current maps to start of remaining list`() {
        val (next, removed) = PlaylistReducer.removeRange(
            state(listOf("ep-1", "ep-2", "ep-3", "ep-4"), 2),
            0,
            2,
        )
        assertEquals(listOf("ep-1", "ep-2"), removed.map { it.mediaId })
        assertEquals(listOf("ep-3", "ep-4"), next.items.map { it.mediaId })
        assertEquals(0, next.currentIndex)
    }

    @Test
    fun `remove out of bounds returns unchanged state`() {
        val current = state(listOf("ep-1"), 0)
        val (next, removed) = PlaylistReducer.remove(current, 1)
        assertEquals(current, next)
        assertNull(removed)
    }
}
