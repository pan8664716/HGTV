// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.architecture

import com.hgtv.star.core.playback.PlaybackPhase
import com.hgtv.star.core.playback.PlaybackMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackControllerTest {
    @Test
    fun `prepared false cannot undo an already prepared session`() {
        val controller = PlaybackController()
        controller.open("series", "episode", 0)
        controller.onPlayerState(PlaybackMachine.STATE_READY, true)
        assertTrue(controller.prepared)

        controller.setPrepared(false)

        assertTrue(controller.prepared)
    }

    @Test
    fun `release clears prepared and returns to idle`() {
        val controller = PlaybackController()
        controller.open("series", "episode", 0)
        controller.onPlayerState(PlaybackMachine.STATE_READY, true)
        assertTrue(controller.prepared)

        controller.release()

        assertEquals(PlaybackPhase.IDLE, controller.phase)
        assertFalse(controller.prepared)
    }
}
