// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.hgtv.star.player.api.KernelState
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.Player
import com.hgtv.star.player.api.PlayerKernelBehavior
import com.hgtv.star.player.api.PlayerKernelConfig
import com.hgtv.star.player.host.KernelHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SessionPlaybackBehaviorContractTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun newSession(behavior: PlayerKernelBehavior): Pair<FakeKernel, SessionPlaybackPlayer> {
        val fake = FakeKernel(behavior)
        val handle = KernelHandle(FakeKernel.descriptor(behavior), fake, null)
        val session = SessionPlaybackPlayer(context, handle)
        fake.initialize(PlayerKernelConfig.builder().build(), session)
        session.setMediaItem(MediaItem.builder().setMediaId("ep-1").build())
        return fake to session
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun seekBeforePrepareFalse_defersSeekUntilReady() {
        val behavior = PlayerKernelBehavior.builder().seekBeforePrepare(false).build()
        val (fake, session) = newSession(behavior)
        session.prepare()
        session.seekTo(5_000L)
        idle()
        assertEquals(0, fake.seekCalls)

        fake.emitReady()
        idle()

        assertEquals(1, fake.seekCalls)
        assertEquals(5_000L, fake.lastSeekMs)
    }

    @Test
    fun requiresSurfaceBeforePrepare_defersPrepare() {
        val behavior = PlayerKernelBehavior.builder().requiresSurfaceBeforePrepare(true).build()
        val (fake, session) = newSession(behavior)

        session.prepare()
        idle()

        assertFalse(fake.prepareCalled)
        assertTrue(session.pendingPrepare)
    }

    @Test
    fun reportsFirstFrameFalse_usesRealFrameCallback() {
        val behavior = PlayerKernelBehavior.builder().reportsFirstFrame(false).build()
        val (fake, session) = newSession(behavior)
        session.prepare()
        fake.emitReady()
        idle()
        assertFalse(session.hasRenderedFirstFrame)

        fake.emitVideoFrameRendered()
        idle()

        assertTrue(session.hasRenderedFirstFrame)
    }

    @Test
    fun emitsEndedOnStop_ignoresLateEnded() {
        val behavior = PlayerKernelBehavior.builder().emitsEndedOnStop(true).build()
        val (fake, session) = newSession(behavior)
        session.prepare()
        fake.emitReady()
        idle()

        session.stop()
        idle()
        fake.emit { it.onStateChanged(KernelState.ENDED) }
        idle()

        assertTrue(session.playbackState != Player.STATE_ENDED)
    }
}
