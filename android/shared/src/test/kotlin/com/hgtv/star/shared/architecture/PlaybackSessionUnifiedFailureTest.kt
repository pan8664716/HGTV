// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.architecture

import com.hgtv.star.core.FailureFacts
import com.hgtv.star.core.FailureAttribution
import com.hgtv.star.core.MediaKind
import com.hgtv.star.core.PlaybackErrorCode
import com.hgtv.star.core.RecoveryErrorKind
import com.hgtv.star.core.RecoveryLayer
import com.hgtv.star.core.VideoDecoderMode
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSessionUnifiedFailureTest {
    @Test
    fun `unified decision preserves error kind and budget metadata`() {
        val session = PlaybackSession()
        val facts = FailureFacts(
            errorCode = PlaybackErrorCode.FORMAT_EXCEEDS_CAPABILITIES,
            stage = "playback",
            media = MediaKind.VIDEO,
            retryable = false,
        )
        val attr = FailureAttribution(
            media = MediaKind.VIDEO,
            errorCode = PlaybackErrorCode.FORMAT_EXCEEDS_CAPABILITIES,
            currentQuality = 1080,
            currentMode = VideoDecoderMode.HARDWARE,
            available = listOf(1080, 720),
        )

        val decision = session.decideUnifiedFailure(facts, attr)

        assertEquals(RecoveryErrorKind.FORMAT_EXCEEDS, decision.kind)
        assertEquals(RecoveryLayer.PLAYER, decision.layer)
        assertEquals(0, decision.attempt)
        assertEquals(session.recovery.budget.limit, decision.maxAttempts)
    }
}
