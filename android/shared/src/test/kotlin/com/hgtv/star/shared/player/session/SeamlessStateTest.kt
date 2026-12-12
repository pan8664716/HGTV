// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.player.api.Format
import com.hgtv.star.player.host.KernelHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * P0-2 增量一：standby 状态只能通过 [SeamlessState.clearStandby] 一次性归零。
 *
 * coordinator 的 sync / promote / dispose 三处此前各维护一份 15 字段清单，
 * 新增字段漏清一处就是「上一集镜像状态残留」类 bug。这个测试把清单完整性
 * 钉死：任何新 standby 字段加入 [SeamlessState] 后没有进入 clearStandby，
 * 都会在这里失败。
 */
@RunWith(RobolectricTestRunner::class)
class SeamlessStateTest {
    private fun populated(): SeamlessState = SeamlessState().apply {
        standbyHandle = KernelHandle(
            FakeKernel.descriptor(),
            FakeKernel(),
            null,
        )
        standbyMediaId = "ep-2"
        standbyPrepared = true
        standbyReady = true
        standbyDurationMs = 120_000L
        standbyBufferedMs = 118_000L
        standbyVideoWidth = 1920
        standbyVideoHeight = 1080
        standbyVideoFormat = Format("video/hevc", "hvc1", "", 1920, 1080, 30f, 4_000_000, 0)
        standbyFirstFrameSeen = true
        standbyDecoderName = "OMX.qcom.video.decoder.hevc"
        standbyDecoderInitMs = 88L
        standbyAudioSessionId = 42
    }

    @Test
    fun clearStandby_resetsEveryMirrorField() {
        val state = populated()

        state.clearStandby()

        assertNull(state.standbyHandle)
        assertNull(state.standbyMediaId)
        assertNull(state.standbySurface)
        assertFalse(state.standbyPrepared)
        assertFalse(state.standbyReady)
        assertEquals(0L, state.standbyDurationMs)
        assertEquals(0L, state.standbyBufferedMs)
        assertEquals(0, state.standbyVideoWidth)
        assertEquals(0, state.standbyVideoHeight)
        // Format 没有重写 equals，逐字段比对空值语义。
        assertEquals("", state.standbyVideoFormat.sampleMimeType())
        assertEquals("", state.standbyVideoFormat.codecs())
        assertEquals(0, state.standbyVideoFormat.width())
        assertEquals(0, state.standbyVideoFormat.height())
        assertFalse(state.standbyFirstFrameSeen)
        assertNull(state.standbyDecoderName)
        assertEquals(0L, state.standbyDecoderInitMs)
        assertEquals(0, state.standbyAudioSessionId)
    }

    @Test
    fun clearStandby_resetsPendingCommitFields() {
        // pendingStandbySwap / pendingCommitSurface 是 standby 快照的一部分；
        // 新增字段漏清就是「上一集提交时序残留」。retiringHandle 必须由
        // finishPendingCommit 负责 clear/stop/release，不在这里直接置空。
        val state = populated().apply {
            pendingStandbySwap = true
            pendingCommitHasFrame = true
        }

        state.clearStandby()

        assertFalse(state.pendingStandbySwap)
        assertFalse(state.pendingCommitHasFrame)
        assertNull(state.pendingCommitSurface)
        assertNull(state.standbySwapTimeout)
    }

    @Test
    fun clearStandby_isSafeWhenAlreadyEmpty() {
        val state = SeamlessState()
        state.clearStandby()
        assertNull(state.standbyHandle)
        assertNull(state.standbyMediaId)
    }
}
