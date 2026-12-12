// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hgtv.star.player.api.KernelError
import com.hgtv.star.player.api.KernelState
import com.hgtv.star.player.host.KernelHandle
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.Player
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.core.StreamInfo
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import android.os.Looper
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * P2-04 假内核契约测试：[SessionPlaybackPlayer] 对内核回调的状态契约。
 *
 * 覆盖：
 * 1. ERROR 后 `hasRenderedFirstFrame` 复位（画面诊断不能残留旧帧）；
 * 2. READY → playWhenReady → isPlaying 链路；
 * 3. stop() → state 回 IDLE，再次 prepare 可用；
 * 4. ERROR 后 playbackState 进入 IDLE（宿主等错误页，不留在 READY）。
 */
@RunWith(RobolectricTestRunner::class)
class SessionPlaybackPlayerContractTest {
    private lateinit var context: Context
    private lateinit var fake: FakeKernel
    private lateinit var session: SessionPlaybackPlayer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        fake = FakeKernel()
        val descriptor = FakeKernel.descriptor()
        val handle = KernelHandle(descriptor, fake, null)
        session = SessionPlaybackPlayer(context, handle)
        // KernelHost.create 会调 kernel.initialize(config, listener)；
        // 这里绕过 KernelHost 直接建 handle，必须手动接上回调链。
        fake.initialize(com.hgtv.star.player.api.PlayerKernelConfig.builder().build(), session)
        session.setMediaItem(MediaItem.builder().setMediaId("ep-1").build())
        session.prepare()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun readyThenFirstFrame_marksFirstFrameSeen() {
        fake.emitReady()
        idle()
        assertEquals(Player.STATE_READY, session.playbackState)

        fake.emitFirstFrame()
        idle()
        assertTrue(session.hasRenderedFirstFrame)
    }

    @Test
    fun errorAfterFirstFrame_resetsFirstFrame() {
        fake.emitReady()
        idle()
        fake.emitFirstFrame()
        idle()
        assertTrue(session.hasRenderedFirstFrame)

        fake.emitError(
            KernelError.builder("KERNEL_INTERNAL")
                .stage("contract-test")
                .message("simulate decode error")
                .build(),
        )
        idle()
        assertFalse("ERROR 后首帧标记必须复位", session.hasRenderedFirstFrame)
    }

    @Test
    fun errorAfterReady_exitsReadyState() {
        fake.emitReady()
        idle()
        assertEquals(Player.STATE_READY, session.playbackState)

        fake.emitError(
            KernelError.builder("PLAYER_TIMEOUT")
                .stage("contract-test")
                .message("simulate timeout")
                .build(),
        )
        idle()
        assertFalse("ERROR 后不能仍处于 READY", session.playbackState == Player.STATE_READY)
    }

    @Test
    fun readyWithPlayWhenReady_reportsIsPlaying() {
        fake.emitReady()
        idle()
        session.play()
        idle()
        assertTrue(session.playWhenReady)
        assertTrue(session.isPlaying)
    }

    @Test
    fun stop_returnsToIdle_andCanBePreparedAgain() {
        fake.emitReady()
        idle()
        assertEquals(Player.STATE_READY, session.playbackState)

        session.stop()
        idle()
        assertTrue(fake.stopCalled)
        assertEquals(Player.STATE_IDLE, session.playbackState)
        assertFalse(session.hasRenderedFirstFrame)

        fake.emitReady()
        idle()
        assertEquals(Player.STATE_READY, session.playbackState)
    }

    @Test
    fun stop_resetsCurrentSourceState() {
        fake.emitReady()
        fake.emit { it.onVideoSizeChanged(640, 360) }
        fake.emit { it.onBufferedPositionChanged(100L) }
        fake.emitFirstFrame()
        fake.emitError(
            KernelError.builder("KERNEL_INTERNAL")
                .stage("contract-test")
                .message("simulate decode error")
                .build(),
        )
        idle()

        session.stop()
        idle()

        assertFalse(session.hasRenderedFirstFrame)
        assertEquals(0, session.videoSize.width)
        assertEquals(0, session.videoSize.height)
        assertEquals(0L, session.getBufferedPosition())
        assertNull(session.playerError)
    }

    @Test
    fun stop_keepsDirectProviderForReuse() {
        val remote = RemoteVideo(
            OkHttpClient(),
            StreamInfo(
                url = "https://cdn.invalid/ep-1.mp4",
                key = null,
                quality = "1080P",
                requestedQuality = 1080,
                actualQuality = 1080,
            ),
        )
        session.setMediaItem(
            MediaItem.builder()
                .setMediaId("ep-1")
                .setTag(remote)
                .build(),
        )
        assertTrue(session.proxyLifecycle.hasProxy("ep-1"))

        session.stop()
        idle()
        assertTrue(session.proxyLifecycle.hasProxy("ep-1"))

        session.prepare()
        idle()
        assertTrue(fake.prepareCalled)

        session.release()
        idle()
        assertFalse(session.proxyLifecycle.hasProxy("ep-1"))
    }

    @Test
    fun clearMediaItems_resetsCurrentSourceState() {
        fake.emitReady()
        fake.emit { it.onVideoSizeChanged(640, 360) }
        fake.emit { it.onBufferedPositionChanged(100L) }
        fake.emitFirstFrame()
        idle()

        session.clearMediaItems()
        idle()

        assertEquals(-1, session.currentMediaItemIndex)
        assertFalse(session.hasRenderedFirstFrame)
        assertEquals(0, session.videoSize.width)
        assertEquals(0, session.videoSize.height)
        assertEquals(0L, session.getBufferedPosition())
    }

    @Test
    fun repeatAll_wrapsToFirstItemOnEnd() {
        session.addMediaItem(MediaItem.builder().setMediaId("ep-2").build())
        session.setRepeatMode(Player.REPEAT_MODE_ALL)
        session.play()
        session.seekTo(1, 0L)
        idle()
        assertEquals(1, session.currentMediaItemIndex)

        fake.emit { it.onStateChanged(KernelState.ENDED) }
        idle()

        assertEquals("REPEAT_MODE_ALL 必须回卷到第一集", 0, session.currentMediaItemIndex)
        assertEquals("ep-1", session.currentMediaItem?.mediaId)
        assertTrue(fake.prepareCalled)
    }

    @Test
    fun clearMediaItems_afterRelease_isNoOp() {
        session.release()
        idle()

        session.clearMediaItems()
        idle()

        assertTrue(session.isReleased())
        // release 不清队列（原索引保持），守卫后的重复调用必须完全不改动状态。
        assertEquals(0, session.currentMediaItemIndex)
    }

    @Test
    fun applySource_resetsVideoFormatForNewSource() {
        // P3-01 对齐：applySource 的内联复位块原来漏掉 videoFormat，
        // 换源后旧源的编码/尺寸诊断会残留。现在统一走 resetSourceState。
        fake.emit { it.onVideoFormat("video/hevc", "hvc1", 1920, 1080, 30f, 4_000_000, 0) }
        idle()
        assertTrue(session.videoFormat.width > 0)

        session.setMediaItem(MediaItem.builder().setMediaId("ep-2").build())
        idle()

        assertEquals(0, session.videoFormat.width)
        assertEquals(0, session.videoFormat.height)
        assertFalse(session.prepared)
        assertFalse(session.hasRenderedFirstFrame)
    }

    @Test
    fun mediaItemTransition_doesNotFakeFirstFrame() {
        fake.emitReady()
        fake.emitFirstFrame()
        idle()
        assertTrue(session.hasRenderedFirstFrame)

        session.addMediaItem(MediaItem.builder().setMediaId("ep-2").build())
        fake.emit { it.onMediaItemTransition("ep-2") }
        idle()

        assertEquals(1, session.currentMediaItemIndex)
        assertFalse("transition 本身不能当作首帧证据", session.hasRenderedFirstFrame)
    }

    @Test
    fun bufferedPosition_readsLiveKernelValueWithoutCallback() {
        fake.setBufferedPosition(1_234L)

        assertEquals(1_234L, session.bufferedPosition)
    }

    @Test
    fun checkedNextSeek_returnsFalseAtLastItem() {
        assertFalse(session.seekToNextMediaItemChecked())

        session.addMediaItem(MediaItem.builder().setMediaId("ep-2").build())
        assertTrue(session.seekToNextMediaItemChecked())
        assertEquals(1, session.currentMediaItemIndex)
    }

    @Test
    fun error_clearsQueuedNextSource() {
        session.addMediaItem(MediaItem.builder().setMediaId("ep-2").build())
        assertEquals("ep-2", session.nextQueuedMediaId)

        fake.emitError(
            KernelError.builder("KERNEL_INTERNAL")
                .stage("contract-test")
                .message("simulate active error")
                .build(),
        )
        idle()

        assertNull(session.nextQueuedMediaId)
    }

    @Test
    fun currentTracks_areNotSynthesizedFromVideoSize() {
        fake.emit { it.onVideoSizeChanged(1920, 1080) }
        idle()

        assertTrue(session.currentTracks.groups.isEmpty())
    }

    @Test
    fun release_marksReleasedAndClearsRuntime() {
        fake.emitReady()
        fake.emitFirstFrame()
        idle()
        assertTrue(session.hasRenderedFirstFrame)

        session.release()
        idle()

        assertTrue(session.isReleased())
        assertTrue(fake.releaseCalled)
        assertFalse(session.hasRenderedFirstFrame)
        assertEquals(0, session.videoSize.width)
        assertEquals(0, session.videoSize.height)
    }

    @Test
    fun mediaItemTransition_clearsPreviousVideoFormat() {
        session.setMediaItem(MediaItem.builder().setMediaId("ep-1").build())
        session.addMediaItem(MediaItem.builder().setMediaId("ep-2").build())
        session.prepare()
        fake.emitReady()
        fake.emitFirstFrame()
        fake.emit {
            it.onVideoFormat(
                "video/hevc",
                "hvc1",
                1920,
                1080,
                30f,
                2_000_000,
                0,
            )
        }
        idle()
        assertEquals("video/hevc", session.videoFormat.sampleMimeType)

        fake.emit { it.onMediaItemTransition("ep-2") }
        idle()

        assertEquals("", session.videoFormat.sampleMimeType)
        assertEquals(0, session.videoSize.width)
    }

    @Test
    fun repeatOneBeforePrepare_isForwardedToKernel() {
        session.setMediaItem(MediaItem.builder().setMediaId("ep-1").build())
        session.addMediaItem(MediaItem.builder().setMediaId("ep-2").build())
        session.setRepeatMode(Player.REPEAT_MODE_ONE)
        session.prepare()
        idle()

        assertTrue(fake.looping)
    }

    @Test
    fun endedWithRepeatOne_doesNotAdvanceToNextItem() {
        session.setMediaItem(MediaItem.builder().setMediaId("ep-1").build())
        session.addMediaItem(MediaItem.builder().setMediaId("ep-2").build())
        session.prepare()
        session.setRepeatMode(Player.REPEAT_MODE_ONE)
        fake.emitReady()
        idle()

        fake.emit { it.onStateChanged(com.hgtv.star.player.api.KernelState.ENDED) }
        idle()

        assertEquals("ep-1", session.currentMediaItem?.mediaId)
        assertTrue(fake.stopCalled)
        assertTrue(fake.prepareCalled)
    }

    @Test
    fun prepare_beforeItem_noCrash() {
        // 空 mediaItems 时 prepare() 是 no-op（contract：不崩溃、不置 READY）。
        val freshFake = FakeKernel()
        val freshSession = SessionPlaybackPlayer(context, KernelHandle(FakeKernel.descriptor(), freshFake, null))
        freshSession.prepare()
        idle()
        assertFalse(freshFake.prepareCalled)
        assertEquals(Player.STATE_IDLE, freshSession.playbackState)
    }

    @Test
    fun removeCurrentMediaItem_rebindsNextEpisode() {
        session.setMediaItem(
            MediaItem.builder().setMediaId("ep-1").build(),
        )
        session.addMediaItem(MediaItem.builder().setMediaId("ep-2").build())
        session.addMediaItem(MediaItem.builder().setMediaId("ep-3").build())
        session.prepare()
        fake.emitReady()
        idle()

        session.removeMediaItem(0)
        idle()

        assertEquals("ep-2", session.currentMediaItem?.mediaId)
        assertEquals(0, session.currentMediaItemIndex)
        assertTrue(fake.prepareCalled)
    }

    @Test
    fun removeCurrentMediaItems_rebindsRemainingEpisode() {
        session.setMediaItem(
            MediaItem.builder().setMediaId("ep-1").build(),
        )
        session.addMediaItem(MediaItem.builder().setMediaId("ep-2").build())
        session.addMediaItem(MediaItem.builder().setMediaId("ep-3").build())
        session.prepare()
        fake.emitReady()
        idle()

        session.removeMediaItems(0, 2)
        idle()

        assertEquals("ep-3", session.currentMediaItem?.mediaId)
        assertEquals(0, session.currentMediaItemIndex)
        assertTrue(fake.prepareCalled)
    }

    @Test
    fun removeItemsAcrossCurrent_rebindsDeletedTail() {
        session.setMediaItem(MediaItem.builder().setMediaId("ep-1").build())
        session.addMediaItem(MediaItem.builder().setMediaId("ep-2").build())
        session.addMediaItem(MediaItem.builder().setMediaId("ep-3").build())
        session.addMediaItem(MediaItem.builder().setMediaId("ep-4").build())
        session.prepare()
        fake.emitReady()
        idle()

        session.removeMediaItems(0, 3)
        idle()

        assertEquals("ep-4", session.currentMediaItem?.mediaId)
        assertEquals(0, session.currentMediaItemIndex)
        assertTrue(fake.prepareCalled)
    }

    @Test
    fun removeAllItems_stopsAndClearsCurrentItem() {
        session.setMediaItem(MediaItem.builder().setMediaId("ep-1").build())
        session.addMediaItem(MediaItem.builder().setMediaId("ep-2").build())
        session.prepare()
        fake.emitReady()
        idle()
        fake.emitFirstFrame()
        idle()

        session.removeMediaItems(0, 2)
        idle()

        assertEquals(-1, session.currentMediaItemIndex)
        assertEquals(Player.STATE_IDLE, session.playbackState)
        assertFalse(session.hasRenderedFirstFrame)
        assertTrue(fake.stopCalled)
    }

    @Test
    fun seekFallbackRebuild_clearsKernelQueuedNext() {
        // 内核支持无缝切集（FakeKernel 走 UNSPECIFIED → supportsSeamlessNext=true），
        // advanceToNext 永远失败。seekTo(next) 会先 syncNextSource 把下一集排进
        // 内核，然后走 fallback 重建源。重建时必须清掉刚排进去的 queued next，
        // 否则内核在后台继续消费残留源，或播完当前集后跳到残留项。
        session.addMediaItem(MediaItem.builder().setMediaId("ep-2").build())
        idle()

        // addMediaItem 已把下一集排进内核（syncNextSource 的正常行为）。
        val setBeforeSeek = fake.setNextSourceCalled
        // setUp 的 setMediaItem 也走 applySource，clear 计数已有基线。
        val clearBeforeSeek = fake.clearNextSourceCalled
        session.seekTo(1, 0L)
        idle()

        assertEquals(1, fake.setNextSourceCalled)
        // fallback 重建 applySource 必须清掉内核里残留的 queued next；
        // 重建后的 syncNextSource 已是最后一集，不会再排也不会再清。
        assertEquals(setBeforeSeek, fake.setNextSourceCalled)
        assertEquals(clearBeforeSeek + 1, fake.clearNextSourceCalled)
        assertEquals("ep-2", session.currentMediaItem?.mediaId)
        assertEquals(1, session.currentMediaItemIndex)
    }

    @Test
    fun stateSink_receivesStateSizeAndFailureEvents() {
        // P0-1 阶段一：SessionPlaybackPlayer 必须把内核事件投递给状态机出口，
        // 这是「状态机接入生产路径」的接缝契约。TV 端此前从未喂过状态机。
        val states = mutableListOf<Int>()
        val sizes = mutableListOf<Pair<Int, Int>>()
        val failures = mutableListOf<Pair<Int, String?>>()
        val sink = object : PlaybackStateSink {
            override fun onPlayerStateChanged(playbackState: Int, playWhenReady: Boolean) {
                states += playbackState
            }

            override fun onVideoSizeChanged(width: Int, height: Int) {
                sizes += width to height
            }

            override fun onSpeedChanged(speed: Float) = Unit

            override fun onPlaybackFailed(code: Int, canonicalCode: String?) {
                failures += code to canonicalCode
            }
        }
        val sinkFake = FakeKernel()
        val sinkHandle = KernelHandle(FakeKernel.descriptor(), sinkFake, null)
        val sinkSession = SessionPlaybackPlayer(context, sinkHandle, stateSink = sink)
        sinkFake.initialize(
            com.hgtv.star.player.api.PlayerKernelConfig.builder().build(),
            sinkSession,
        )
        sinkSession.setMediaItem(MediaItem.builder().setMediaId("ep-1").build())
        idle()

        // 会话初始即 IDLE：setMediaItem → setState(IDLE) 是无迁移，不产生事件。
        assertEquals(emptyList<Int>(), states)

        sinkFake.emitReady()
        idle()
        assertEquals(Player.STATE_READY, states.last())
        assertEquals(listOf(Player.STATE_READY), states)

        sinkFake.emitVideoSize(1920, 1080)
        idle()
        assertEquals(1920 to 1080, sizes.last())

        sinkFake.emitError(
            KernelError.builder("KERNEL_INTERNAL")
                .stage("sink-test")
                .message("sink failure")
                .build(),
        )
        idle()
        assertTrue(failures.isNotEmpty())
        assertTrue(failures.last().first != 0 || failures.last().second != null)
    }
}
