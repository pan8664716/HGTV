// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.playback

import com.hgtv.star.core.PlaybackAttemptLedger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackAttemptLedgerTest {

    @Test
    fun autoRetryUsesBackoffAndStopsAfterLimit() {
        val ledger = PlaybackAttemptLedger()

        assertEquals(3_000L, ledger.delayMillis)
        ledger.consumeAttempt()
        assertEquals(6_000L, ledger.delayMillis)
        ledger.consumeAttempt()
        assertEquals(12_000L, ledger.delayMillis)
        ledger.consumeAttempt()
        assertNull(ledger.delayMillis)
        assertEquals(false, ledger.canAttempt)
    }
}
