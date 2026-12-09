// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.os.Handler
import android.os.Looper
import com.hgtv.star.player.api.Format
import com.hgtv.star.player.api.VideoFrameMetadataListener
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class SessionFrameMonitorTest {
    private lateinit var monitor: SessionFrameMonitor
    private var nowMs = 1_000L
    private var frameCount = 0

    @Before
    fun setUp() {
        monitor = SessionFrameMonitor(
            main = Handler(Looper.getMainLooper()),
            isPlaying = { true },
            needsHeartbeat = { true },
            videoFormat = { Format("", "", "", 0, 0, 0f, 0, 0) },
            nowMs = { nowMs },
        )
        monitor.setListener { _, _, _, _ -> frameCount++ }
    }

    @Test
    fun `heartbeat resumes after a kernel stops sending frames`() {
        assertEquals(true, monitor.heartbeatTick())
        assertEquals(1, frameCount)

        nowMs = 1_100L
        monitor.noteKernelFrame()
        assertEquals(2, frameCount)

        nowMs = 1_500L
        assertEquals(false, monitor.heartbeatTick())
        assertEquals(2, frameCount)

        nowMs = 2_101L
        assertEquals(true, monitor.heartbeatTick())
        assertEquals(3, frameCount)
    }
}
