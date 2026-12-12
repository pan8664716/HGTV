// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackMachineTest {
    private val open = PlaybackEvent.Open(
        sessionId = 1L,
        seriesId = "series",
        episodeId = "episode",
        episodeIndex = 0,
        resumeAtMs = 2_000L,
        autoplay = true,
    )

    private fun reduced(event: PlaybackEvent, state: PlaybackState = PlaybackMachine.reduce(PlaybackState(), open)) =
        PlaybackMachine.reduce(state, event)

    @Test
    fun `open resets source level state`() {
        val stale = PlaybackState(
            sessionId = 0L,
            phase = PlaybackPhase.FAILED,
            prepared = true,
            positionMs = 8_000L,
            durationMs = 9_000L,
            videoWidth = 1080,
            videoHeight = 1920,
            failure = PlaybackFailure(MediaTrack.VIDEO, 1, "stale", false),
        )
        val state = PlaybackMachine.reduce(stale, open)
        assertEquals(1L, state.sessionId)
        assertEquals(PlaybackPhase.PREPARING, state.phase)
        assertFalse(state.prepared)
        assertEquals(2_000L, state.positionMs)
        assertEquals(0L, state.durationMs)
        assertEquals(0, state.videoWidth)
        assertEquals(0, state.videoHeight)
        assertNull(state.failure)
    }

    @Test
    fun `stale session events are discarded`() {
        val opened = PlaybackMachine.reduce(PlaybackState(), open)
        val stale = PlaybackEvent.Failed(
            sessionId = 0L,
            failure = PlaybackFailure(MediaTrack.VIDEO, 1, "old", true),
        )
        assertEquals(opened, PlaybackMachine.reduce(opened, stale))
    }

    @Test
    fun `progress is clamped to duration`() {
        val state = reduced(PlaybackEvent.Progress(1L, 3_000L, 2_000L))
        assertEquals(2_000L, state.positionMs)
        assertEquals(2_000L, state.durationMs)
    }

    @Test
    fun `idle before ready stays preparing and failure clears on ready`() {
        val idle = reduced(PlaybackEvent.PlayerState(1L, PlaybackMachine.STATE_IDLE, false))
        assertEquals(PlaybackPhase.PREPARING, idle.phase)
        val failed = PlaybackMachine.reduce(idle, PlaybackEvent.Failed(
            1L,
            PlaybackFailure(MediaTrack.VIDEO, 1, "io", true),
        ))
        assertEquals(PlaybackPhase.FAILED, failed.phase)
        val ready = PlaybackMachine.reduce(
            failed,
            PlaybackEvent.PlayerState(1L, PlaybackMachine.STATE_READY, false),
        )
        assertEquals(PlaybackPhase.READY, ready.phase)
        assertTrue(ready.prepared)
        assertNull(ready.failure)
    }

    @Test
    fun `idle after early failure keeps failed phase`() {
        val idle = reduced(PlaybackEvent.PlayerState(1L, PlaybackMachine.STATE_IDLE, false))
        val failure = PlaybackFailure(MediaTrack.VIDEO, 1, "prepare", true)
        val failed = PlaybackMachine.reduce(idle, PlaybackEvent.Failed(1L, failure))
        assertEquals(PlaybackPhase.FAILED, failed.phase)

        val afterIdle = PlaybackMachine.reduce(
            failed,
            PlaybackEvent.PlayerState(1L, PlaybackMachine.STATE_IDLE, false),
        )
        assertEquals(PlaybackPhase.FAILED, afterIdle.phase)
        assertEquals(failure, afterIdle.failure)
    }

    @Test
    fun `retry resets prepare state and increments attempt`() {
        val ready = reduced(PlaybackEvent.PlayerState(1L, PlaybackMachine.STATE_READY, true))
        val retried = PlaybackMachine.reduce(ready, PlaybackEvent.Retried(1L))
        assertEquals(PlaybackPhase.PREPARING, retried.phase)
        assertFalse(retried.prepared)
        assertEquals(1, retried.attempt)
    }

    @Test
    fun `release resets phase but keeps session identity`() {
        val ready = reduced(PlaybackEvent.PlayerState(1L, PlaybackMachine.STATE_READY, true))
        val released = PlaybackMachine.reduce(ready, PlaybackEvent.Released(1L))
        assertEquals(PlaybackPhase.IDLE, released.phase)
        assertEquals(1L, released.sessionId)
    }
}
