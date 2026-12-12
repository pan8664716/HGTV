// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.architecture

import com.hgtv.star.core.playback.PlaybackPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSessionRetryTest {

    @Test
    fun `retry advances session so old player callbacks are stale`() {
        val session = PlaybackSession()
        session.open("series", "episode", 0)
        val before = session.sessionId

        session.retry()

        assertTrue("retry 必须推进 sessionId", session.sessionId > before)
        assertEquals(PlaybackPhase.PREPARING, session.controller.phase)
        assertEquals(2, session.attemptId)
    }
}
