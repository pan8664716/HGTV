// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.player

import com.hgtv.star.core.VideoDecoderMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvPlaybackSessionTest {

    private fun populated(): TvPlaybackSession = TvPlaybackSession().apply {
        player = null
        playerBuildEpoch = 7L
        playerBuildPending = true
        builtPlayerDecoderMode = VideoDecoderMode.SOFTWARE
        kernelFallbackUsed = true
        forceExoForSession = true
        playerDisposed = true
        video = null
        lastStreamHost = "cdn.example.com"
        hostSwitchPending = true
        failureHandledSession = 42
        failureHandledAt = 999L
        failureHandledEpisode = "ep-3"
        playedItemPending = true
        playedItemId = "ep-2"
        transitionCleanupToken = 5
        transitionMediaId = "ep-3"
        transitionReady = true
        transitionFirstFrame = true
        transitionDropRequested = true
        transitionConfirmAttempts = 3
        lastRenderedMediaId = "ep-3"
        pendingSeek = 12_000L
        startPosition = 5_000L
        lastEpisodeDuration = 300_000L
        advancedAt = 888L
        readySince = 777L
        prefetchHttp = null
        playbackFetching = true
        playbackFetchSeq.set(4)
        prefetchJob = null
        prefetchScope = null
        prefetchedFor = "ep-3:1080"
        bufferingSuppressed = true
        playbackWatchdogSession = 9
        retryPending = true
        autoRecovery = true
        retryPosition = 60_000L
        retryEpisodeId = "ep-3"
        retryAutoplay = false
        requestedAutoplay = false
        pausedForLifecycle = true
        playbackFromRecommend = true
        detail = null
        episodeIndex = 4
        sessionSeriesId = "series-99"
    }

    @Test
    fun `fresh session starts in a clean state`() {
        val s = TvPlaybackSession()

        assertNull(s.player)
        assertEquals(0L, s.playerBuildEpoch)
        assertFalse(s.playerBuildPending)
        assertNull(s.builtPlayerDecoderMode)
        assertNull(s.builtPlayerKernel)
        assertFalse(s.kernelFallbackUsed)
        assertFalse(s.forceExoForSession)
        assertFalse(s.playerDisposed)
        assertNull(s.configuredPlayer)
        assertNull(s.video)
        assertNull(s.playbackHttp)
        assertEquals("", s.lastStreamHost)
        assertFalse(s.hostSwitchPending)
        assertEquals(-1, s.failureHandledSession)
        assertEquals(0L, s.failureHandledAt)
        assertEquals("", s.failureHandledEpisode)
        assertFalse(s.playedItemPending)
        assertEquals("", s.playedItemId)
        assertEquals(0, s.transitionCleanupToken)
        assertNull(s.pendingSeek)
        assertEquals(0L, s.startPosition)
        assertFalse(s.playbackFetching)
        assertFalse(s.bufferingSuppressed)
        assertEquals(-1, s.playbackWatchdogSession)
        assertFalse(s.retryPending)
        assertFalse(s.autoRecovery)
        assertTrue(s.retryAutoplay)
    }

    @Test
    fun `reset clears every session field`() {
        val s = populated()
        s.reset()

        assertEquals(0L, s.playerBuildEpoch)
        assertFalse(s.playerBuildPending)
        assertNull(s.builtPlayerDecoderMode)
        assertFalse(s.kernelFallbackUsed)
        assertFalse(s.forceExoForSession)
        assertFalse(s.playerDisposed)
        assertNull(s.configuredPlayer)
        assertEquals("", s.lastStreamHost)
        assertFalse(s.hostSwitchPending)
        assertEquals(-1, s.failureHandledSession)
        assertEquals(0L, s.failureHandledAt)
        assertEquals("", s.failureHandledEpisode)
        assertFalse(s.playedItemPending)
        assertEquals("", s.playedItemId)
        assertEquals(0, s.transitionCleanupToken)
        assertEquals("", s.transitionMediaId)
        assertFalse(s.transitionReady)
        assertFalse(s.transitionFirstFrame)
        assertFalse(s.transitionDropRequested)
        assertEquals(0, s.transitionConfirmAttempts)
        assertEquals("", s.lastRenderedMediaId)
        assertNull(s.pendingSeek)
        assertEquals(0L, s.startPosition)
        assertEquals(0L, s.lastEpisodeDuration)
        assertEquals(0L, s.advancedAt)
        assertEquals(0L, s.readySince)
        assertFalse(s.playbackFetching)
        assertEquals(0, s.playbackFetchSeq.get())
        assertEquals("", s.prefetchedFor)
        assertFalse(s.bufferingSuppressed)
        assertEquals(-1, s.playbackWatchdogSession)
        assertFalse(s.retryPending)
        assertFalse(s.autoRecovery)
        assertEquals(0L, s.retryPosition)
        assertEquals("", s.retryEpisodeId)
        assertTrue(s.retryAutoplay)
        assertTrue(s.requestedAutoplay)
        assertFalse(s.pausedForLifecycle)
        assertFalse(s.playbackFromRecommend)
        assertEquals(0, s.episodeIndex)
        assertEquals("", s.sessionSeriesId)
    }

    @Test
    fun `reset is idempotent`() {
        val s = populated()
        s.reset()
        s.reset()
        assertEquals(-1, s.failureHandledSession)
        assertFalse(s.playedItemPending)
        assertFalse(s.retryPending)
    }

    @Test
    fun `decision facade objects are distinct instances`() {
        val s = TvPlaybackSession()

        assertNotEquals(s.playback, s.ledger)
        assertEquals(
            s.playbackSessionState.controller,
            s.playback,
        )
        assertEquals(
            s.playbackSessionState.policy,
            s.sessionPlayback,
        )
    }

    @Test
    fun `session reset does not tear down decision facade`() {
        val s = populated()
        val controllerBefore = s.playback
        s.reset()
        // 决策门面由调用方显式 release；reset() 只清播放现场。
        assertEquals(controllerBefore, s.playback)
    }
}
