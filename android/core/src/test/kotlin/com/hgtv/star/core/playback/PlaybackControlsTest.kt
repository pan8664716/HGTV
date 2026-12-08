// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackControlsTest {
    @Test
    fun `ready exposes every control when bounds allow`() {
        val controls = PlaybackControls.of(
            PlaybackPhase.READY,
            hasPrev = true,
            hasNext = true,
            hasDuration = true,
        )
        assertTrue(controls.canPlayPause)
        assertTrue(controls.canPrev)
        assertTrue(controls.canNext)
        assertTrue(controls.canSeek)
    }

    @Test
    fun `preparing cannot seek but can switch episodes`() {
        val controls = PlaybackControls.of(
            PlaybackPhase.PREPARING,
            hasPrev = false,
            hasNext = true,
            hasDuration = true,
        )
        assertTrue(controls.canPlayPause)
        assertFalse(controls.canPrev)
        assertTrue(controls.canNext)
        assertFalse(controls.canSeek)
    }

    @Test
    fun `failed and idle expose nothing`() {
        listOf(PlaybackPhase.FAILED, PlaybackPhase.IDLE).forEach { phase ->
            val controls = PlaybackControls.of(phase, true, true, true)
            assertFalse(controls.canPlayPause)
            assertFalse(controls.canPrev)
            assertFalse(controls.canNext)
            assertFalse(controls.canSeek)
        }
    }

    @Test
    fun `seek needs a trusted duration`() {
        val controls = PlaybackControls.of(PlaybackPhase.READY, true, true, hasDuration = false)
        assertFalse(controls.canSeek)
    }
}
