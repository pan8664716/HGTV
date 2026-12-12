// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.player.api.Format
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class SessionFrameMonitorTest {
    private lateinit var monitor: SessionFrameMonitor
    private var frameCount = 0

    @Before
    fun setUp() {
        monitor = SessionFrameMonitor(videoFormat = { Format("", "", "", 0, 0, 0f, 0, 0) })
        monitor.setListener { _, _, _, _ -> frameCount++ }
    }

    @Test
    fun `real kernel frames reach the page listener`() {
        monitor.noteKernelFrame()
        assertEquals(1, frameCount)

        monitor.noteKernelFrame()
        assertEquals(2, frameCount)
    }

    @Test
    fun `clearing the listener stops frame delivery`() {
        val listener = com.hgtv.star.player.api.VideoFrameMetadataListener { _, _, _, _ -> frameCount++ }
        monitor.setListener(listener)
        monitor.noteKernelFrame()
        assertEquals(1, frameCount)

        monitor.clearListener(listener)
        monitor.noteKernelFrame()
        assertEquals(1, frameCount)
    }
}
