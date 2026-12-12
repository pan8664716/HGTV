// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.playback

import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.RecoveryAction
import com.hgtv.star.core.RecoveryLayer
import com.hgtv.star.core.RecoveryRequest
import com.hgtv.star.core.RecoverySurface
import com.hgtv.star.core.UnifiedPlaybackRecoveryPolicy
import com.hgtv.star.core.UnifiedRecoveryBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedPlaybackRecoveryPolicyTest {

    private fun request(
        surface: RecoverySurface = RecoverySurface.FORMAL,
        queued: Boolean = false,
        queuedNearEnd: Boolean = false,
        recommendFailures: Int = 0,
        streamExpired: Boolean = false,
    ) = RecoveryRequest(
        layer = RecoveryLayer.PLAYER,
        surface = surface,
        errorCode = 2001,
        retryable = true,
        streamExpired = streamExpired,
        queued = queued,
        queuedNearEnd = queuedNearEnd,
        recommendFailures = recommendFailures,
    )

    @Test
    fun recommendFailureSkipsUntilLimit() {
        val policy = UnifiedPlaybackRecoveryPolicy
        val limit = AppConfig.Playback.FAILURE_RECOMMEND_SKIP_LIMIT

        val skip = policy.decide(
            request(surface = RecoverySurface.RECOMMEND, recommendFailures = limit - 1),
            UnifiedRecoveryBudget(),
        )
        assertEquals(RecoveryAction.SkipRecommend, skip.action)

        val giveUp = policy.decide(
            request(surface = RecoverySurface.RECOMMEND, recommendFailures = limit),
            UnifiedRecoveryBudget(),
        )
        assertEquals(RecoveryAction.GiveUpRecommend, giveUp.action)
    }

    @Test
    fun staleRecommendSourceStillRefetchesBeforeSkipping() {
        val decision = UnifiedPlaybackRecoveryPolicy.decide(
            request(surface = RecoverySurface.RECOMMEND, streamExpired = true),
            UnifiedRecoveryBudget(),
        )
        assertEquals(RecoveryAction.RefetchAddress, decision.action)
    }

    @Test
    fun queuedNearEndRefetchesNextEpisodeOnce() {
        val budget = UnifiedRecoveryBudget()
        val first = UnifiedPlaybackRecoveryPolicy.decide(
            request(queued = true, queuedNearEnd = true),
            budget,
        )
        assertTrue(first.action is RecoveryAction.RefetchStream)
        val refetch = first.action as RecoveryAction.RefetchStream
        assertEquals(1, refetch.episodeOffset)
        assertTrue(refetch.fromStart)
        assertEquals(false, refetch.consumeStreamBudget)

        val second = UnifiedPlaybackRecoveryPolicy.decide(
            request(queued = true, queuedNearEnd = true),
            budget,
        )
        assertTrue("第二次不能再无限重切下一集", second.action !is RecoveryAction.RefetchStream)
    }

    @Test
    fun queuedMidPlaybackRecoversCurrentEpisode() {
        val decision = UnifiedPlaybackRecoveryPolicy.decide(
            request(queued = true, queuedNearEnd = false),
            UnifiedRecoveryBudget(),
        )
        assertEquals(RecoveryAction.RecoverQueuedCurrent, decision.action)
    }
}
