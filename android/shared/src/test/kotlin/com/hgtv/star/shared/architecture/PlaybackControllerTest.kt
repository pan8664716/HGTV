// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.architecture

import com.hgtv.star.core.playback.PlaybackPhase
import com.hgtv.star.core.playback.PlaybackMachine
import com.hgtv.star.core.playback.MediaTrack
import com.hgtv.star.core.playback.PlaybackFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackControllerTest {
    @Test
    fun `prepared only advances from kernel events`() {
        val controller = PlaybackController()
        controller.open("series", "episode", 0)
        controller.onPlayerState(PlaybackMachine.STATE_READY, true)
        assertTrue(controller.prepared)

        // 兼容层删除后，prepared 没有 undo 通道：BUFFERING 仍保持已准备
        // （PlaybackMachine 规则 2：prepared 只进不退）。
        controller.onPlayerState(PlaybackMachine.STATE_BUFFERING, true)

        assertTrue(controller.prepared)
        assertEquals(PlaybackPhase.BUFFERING, controller.phase)
    }

    @Test
    fun `failed then recovered returns to buffering when prepared`() {
        // TvMainActivity 的 playError 投影删除 setter 后，「撤掉误报错误页」
        // 走的就是这条机器路径（PlaybackRecovery.clearFalsePlaybackError）。
        val controller = PlaybackController()
        controller.open("series", "episode", 0)
        controller.onPlayerState(PlaybackMachine.STATE_READY, true)
        controller.fail(
            PlaybackFailure(track = MediaTrack.UNKNOWN, code = 4003, reason = "decoding", retryable = true),
        )
        assertEquals(PlaybackPhase.FAILED, controller.phase)

        controller.recover()

        assertEquals(PlaybackPhase.BUFFERING, controller.phase)
    }

    @Test
    fun `failed before prepared recovers to preparing`() {
        val controller = PlaybackController()
        controller.open("series", "episode", 0)
        controller.fail(
            PlaybackFailure(track = MediaTrack.UNKNOWN, code = 0, reason = "", retryable = true),
        )
        assertEquals(PlaybackPhase.FAILED, controller.phase)

        controller.recover()

        assertEquals(PlaybackPhase.PREPARING, controller.phase)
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
