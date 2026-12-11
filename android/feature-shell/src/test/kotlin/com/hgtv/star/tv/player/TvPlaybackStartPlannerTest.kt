// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.player

import com.hgtv.star.tv.TvPlaybackStartInput
import com.hgtv.star.tv.TvPlaybackStartPlanner
import com.hgtv.star.core.VideoDecoderMode
import com.hgtv.star.tv.TvBufferProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TvPlaybackStartPlannerTest {
    private fun input(
        screen: String = "player",
        sessionSeriesId: String = "series",
        requestedIndex: Int = 1,
        positionMs: Long = 0L,
        recovering: Boolean = false,
        keepMedia: Boolean = false,
        direct: Boolean = true,
        queuedEpisodeId: String? = null,
        hasPlayer: Boolean = true,
        hasPlayerView: Boolean = true,
        playError: Boolean = false,
        currentVideoReusable: Boolean = false,
        builtDecoderMode: VideoDecoderMode? = VideoDecoderMode.HARDWARE,
        requestedDecoderMode: VideoDecoderMode = VideoDecoderMode.HARDWARE,
        builtKernelId: String? = "exo",
        requestedKernelId: String = "exo",
        builtBufferProfile: TvBufferProfile? = TvBufferProfile("FAST", 10_000, 30_000, targetBufferBytes = 2_000_000),
        requestedBufferProfile: TvBufferProfile = TvBufferProfile("FAST", 10_000, 30_000, targetBufferBytes = 2_000_000),
        episodeIds: List<String> = listOf("ep-1", "ep-2", "ep-3"),
    ) = TvPlaybackStartInput(
        screen = screen,
        sessionSeriesId = sessionSeriesId,
        seriesId = "series",
        requestedIndex = requestedIndex,
        episodeIds = episodeIds,
        positionMs = positionMs,
        recovering = recovering,
        keepMedia = keepMedia,
        direct = direct,
        queuedEpisodeId = queuedEpisodeId,
        hasPlayer = hasPlayer,
        hasPlayerView = hasPlayerView,
        playError = playError,
        currentVideoReusable = currentVideoReusable,
        builtDecoderMode = builtDecoderMode,
        requestedDecoderMode = requestedDecoderMode,
        builtKernelId = builtKernelId,
        requestedKernelId = requestedKernelId,
        builtBufferProfile = builtBufferProfile,
        requestedBufferProfile = requestedBufferProfile,
    )

    @Test
    fun `player screen with idle player resolves soft switch`() {
        val plan = TvPlaybackStartPlanner.resolve(input())

        assertEquals(1, plan.selectedIndex)
        assertEquals("ep-2", plan.targetId)
        assertTrue(plan.sameSeriesEntry)
        assertTrue(plan.reuse)
        assertFalse(plan.keep)
        assertFalse(plan.fromQueue)
        assertTrue(plan.softSwitch)
        assertTrue(plan.holdFirstFrameAspectRatio)
        assertTrue(plan.clearQueuedEpisode)
    }

    @Test
    fun `queued target transfers from queue and suppresses model queue`() {
        val plan = TvPlaybackStartPlanner.resolve(
            input(
                queuedEpisodeId = "ep-2",
                direct = false,
            ),
        )

        assertTrue(plan.fromQueue)
        assertFalse(plan.clearQueuedEpisode)
        assertEquals(listOf("ep-3"), plan.modelQueue)
        assertTrue(plan.resumeAtMs == 0L)
    }

    @Test
    fun `different session series marks fresh series entry`() {
        val plan = TvPlaybackStartPlanner.resolve(
            input(sessionSeriesId = "previous-series"),
        )

        assertFalse(plan.sameSeriesEntry)
        assertTrue(plan.recommendEntry.not())
        assertTrue(plan.reuse)
    }

    @Test
    fun `keepMedia marks same source rebuild instead of soft switch`() {
        val plan = TvPlaybackStartPlanner.resolve(
            input(
                keepMedia = true,
                currentVideoReusable = true,
            ),
        )

        assertTrue(plan.reuse)
        assertTrue(plan.keep)
        assertFalse(plan.softSwitch)
        assertFalse(plan.holdFirstFrameAspectRatio)
        assertTrue(plan.suppressBufferingUi)
    }

    @Test
    fun `recommend entry clears model queue`() {
        val plan = TvPlaybackStartPlanner.resolve(
            input(
                screen = "recommend",
                direct = false,
            ),
        )

        assertTrue(plan.recommendEntry)
        assertFalse(plan.screenIsPlayer)
        assertTrue(plan.reuse)
        assertTrue(plan.modelQueue.isEmpty())
    }

    @Test
    fun `requested index is clamped and model queue follows next episodes`() {
        val plan = TvPlaybackStartPlanner.resolve(
            input(
                requestedIndex = 99,
                direct = false,
            ),
        )

        assertEquals(2, plan.selectedIndex)
        assertEquals("ep-3", plan.targetId)
        assertEquals(0, plan.modelQueue.size)
    }

    @Test
    fun `missing player view prevents reuse`() {
        val plan = TvPlaybackStartPlanner.resolve(
            input(
                hasPlayerView = false,
            ),
        )

        assertFalse(plan.reuse)
        assertFalse(plan.softSwitch)
    }

    @Test
    fun `empty episode list is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            TvPlaybackStartPlanner.resolve(
                input(
                    episodeIds = emptyList(),
                ),
            )
        }
    }

    @Test
    fun `decoder mismatch forces player rebuild and blocks reuse`() {
        val plan = TvPlaybackStartPlanner.resolve(
            input(builtDecoderMode = VideoDecoderMode.SOFTWARE),
        )

        assertTrue(plan.rebuildPlayer)
        assertFalse(plan.reuse)
        assertFalse(plan.softSwitch)
    }

    @Test
    fun `kernel mismatch forces player rebuild`() {
        val plan = TvPlaybackStartPlanner.resolve(
            input(builtKernelId = "system", requestedKernelId = "exo"),
        )

        assertTrue(plan.rebuildPlayer)
        assertFalse(plan.reuse)
    }

    @Test
    fun `buffer mismatch on player screen forces rebuild`() {
        val plan = TvPlaybackStartPlanner.resolve(
            input(
                builtBufferProfile = TvBufferProfile("SLOW_NETWORK", 5_000, 15_000, targetBufferBytes = 1_000_000),
            ),
        )

        assertTrue(plan.rebuildPlayer)
        assertFalse(plan.reuse)
    }

    @Test
    fun `buffer mismatch on recommend screen does not force rebuild`() {
        val plan = TvPlaybackStartPlanner.resolve(
            input(
                screen = "recommend",
                direct = false,
                builtBufferProfile = TvBufferProfile("SLOW_NETWORK", 5_000, 15_000, targetBufferBytes = 1_000_000),
            ),
        )

        assertFalse(plan.rebuildPlayer)
        assertTrue(plan.reuse)
    }

    @Test
    fun `no player instance means no rebuild decision`() {
        val plan = TvPlaybackStartPlanner.resolve(
            input(
                hasPlayer = false,
                builtDecoderMode = null,
                builtKernelId = null,
                builtBufferProfile = null,
            ),
        )

        assertFalse(plan.rebuildPlayer)
    }
}
