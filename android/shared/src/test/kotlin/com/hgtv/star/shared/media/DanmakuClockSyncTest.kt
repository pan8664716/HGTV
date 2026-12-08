// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DanmakuClockSyncTest {
    @Test
    fun tinyJitterWithinToleranceIsIgnored() {
        assertNull(DanmakuClockSync.computeSmoothedTarget(positionMs = 10_040L, viewClockMs = 10_000L))
        assertNull(DanmakuClockSync.computeSmoothedTarget(positionMs = 9_930L, viewClockMs = 10_000L))
    }

    @Test
    fun mediumDriftConvergesSmoothlyAtHalfStep() {
        assertEquals(
            10_100L,
            DanmakuClockSync.computeSmoothedTarget(positionMs = 10_200L, viewClockMs = 10_000L),
        )
        assertEquals(
            9_900L,
            DanmakuClockSync.computeSmoothedTarget(positionMs = 9_800L, viewClockMs = 10_000L),
        )
    }

    @Test
    fun largeJumpSnapsImmediatelyToPlayerPosition() {
        assertEquals(
            15_000L,
            DanmakuClockSync.computeSmoothedTarget(positionMs = 15_000L, viewClockMs = 10_000L),
        )
        assertEquals(
            2_000L,
            DanmakuClockSync.computeSmoothedTarget(positionMs = 2_000L, viewClockMs = -1L),
        )
    }
}
