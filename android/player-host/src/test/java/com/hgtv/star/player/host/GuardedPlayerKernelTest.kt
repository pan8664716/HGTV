// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import com.hgtv.star.player.api.KernelError
import com.hgtv.star.player.api.KernelListener
import com.hgtv.star.player.api.KernelState
import com.hgtv.star.player.api.PlaybackSource
import com.hgtv.star.player.api.PlayerApi
import com.hgtv.star.player.api.PlayerKernel
import com.hgtv.star.player.api.PlayerKernelConfig
import com.hgtv.star.player.api.PlayerKernelDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P3-03：护栏的错误通道分轨契约。
 *
 * getter / 只读探测失败只记日志，不置 lastError、不派发 onError——
 * 否则 IJK 释放竞态的一次 getCurrentPosition 异常会触发与播放无关的
 * 恢复循环；advanceToNext 失败会与会话层的 applySource 兜底重建打架。
 * 同步资源型命令（setSource / prepare / seekTo）失败必须立刻上报。
 */
class GuardedPlayerKernelTest {

    private class ThrowingKernel : PlayerKernel {
        var released = false
        override fun initialize(config: PlayerKernelConfig, listener: KernelListener?) = Unit
        override fun setSurface(surface: android.view.Surface?) = Unit
        override fun clearSurface() = Unit
        override fun setSource(source: PlaybackSource) {
            throw IllegalStateException("boom-source")
        }
        override fun supportsSeamlessNext(): Boolean = false
        override fun setNextSource(source: PlaybackSource?) = Unit
        override fun clearNextSource() = Unit
        override fun advanceToNext(): Boolean = throw IllegalStateException("boom-advance")
        override fun prepare() = Unit
        override fun play() = Unit
        override fun pause() = Unit
        override fun stop() = Unit
        override fun release() {
            released = true
        }
        override fun seekTo(positionMs: Long) = Unit
        override fun setPlayWhenReady(playWhenReady: Boolean) = Unit
        override fun getPlayWhenReady(): Boolean = false
        override fun setVolume(volume: Float) = Unit
        override fun getVolume(): Float = 1f
        override fun setSpeed(speed: Float) = Unit
        override fun getSpeed(): Float = 1f
        override fun setAudioFocusEnabled(enabled: Boolean) = Unit
        override fun setWakeLockEnabled(enabled: Boolean) = Unit
        override fun setVideoScalingMode(mode: Int) = Unit
        override fun getPlaybackState(): Int = KernelState.IDLE
        override fun isPlaying(): Boolean = false
        override fun getCurrentPosition(): Long = throw IllegalStateException("boom-position")
        override fun getDuration(): Long = PlayerApi.TIME_UNSET
        override fun getBufferedPosition(): Long = 0L
        override fun getVideoWidth(): Int = 0
        override fun getVideoHeight(): Int = 0
        override fun getLastError(): KernelError? = null
        override fun setLooping(looping: Boolean) = Unit
        override fun isLooping(): Boolean = false
    }

    /** 记录 onError 派发次数的监听器。 */
    private class RecordingListener : KernelListener {
        var errorCount = 0
        var lastErrorCanonicalCode: String? = null
        override fun onStateChanged(state: Int) = Unit
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean) = Unit
        override fun onIsPlayingChanged(isPlaying: Boolean) = Unit
        override fun onVideoSizeChanged(width: Int, height: Int) = Unit
        override fun onVideoFormat(
            mimeType: String?, codecs: String?, width: Int, height: Int,
            frameRate: Float, bitrate: Int, rotationDegrees: Int,
        ) = Unit
        override fun onVideoDecoderInitialized(decoderName: String?, initializationDurationMs: Long) = Unit
        override fun onFirstFrameRendered() = Unit
        override fun onVideoFrameRendered() = Unit
        override fun onBufferedPositionChanged(positionMs: Long) = Unit
        override fun onPositionDiscontinuity(positionMs: Long) = Unit
        override fun onSeamlessTransitionStarting() = Unit
        override fun onMediaItemTransition(mediaId: String) = Unit
        override fun onSpeedChanged(speed: Float) = Unit
        override fun onAudioSessionId(audioSessionId: Int) = Unit
        override fun onError(error: KernelError) {
            errorCount++
            lastErrorCanonicalCode = error.canonicalCode()
        }
        override fun onReleased() = Unit
    }

    private fun guarded(listener: RecordingListener, kernel: PlayerKernel = ThrowingKernel()):
            GuardedPlayerKernel {
        val guarded = GuardedPlayerKernel(kernel, "throwing")
        guarded.initialize(PlayerKernelConfig.builder().build(), listener)
        return guarded
    }

    @Test
    fun getterFailure_returnsFallbackWithoutErrorDispatch() {
        val listener = RecordingListener()
        val guarded = guarded(listener)

        assertEquals(0L, guarded.currentPosition)
        assertEquals(0, guarded.videoWidth)

        assertEquals("getter 失败不得派发 onError", 0, listener.errorCount)
        assertNull("getter 失败不得置 lastError", guarded.lastError)
    }

    @Test
    fun advanceToNextFailure_returnsFalseWithoutErrorDispatch() {
        val listener = RecordingListener()
        val guarded = guarded(listener)

        assertFalse(guarded.advanceToNext())
        assertEquals(0, listener.errorCount)
        assertNull(guarded.lastError)
    }

    @Test
    fun commandFailure_dispatchesErrorImmediately() {
        val listener = RecordingListener()
        val guarded = guarded(listener)

        var thrown = false
        try {
            guarded.setSource(PlaybackSource.builder("https://cdn.invalid/ep-1.mp4").build())
        } catch (expected: IllegalStateException) {
            thrown = true
        }
        assertTrue("同步资源型命令失败必须抛出", thrown)
        assertEquals("命令失败必须走错误通道", 1, listener.errorCount)
        assertEquals("KERNEL_INTERNAL", listener.lastErrorCanonicalCode)
    }

    @Test
    fun releasedKernel_swallowsWithoutErrorDispatch() {
        val listener = RecordingListener()
        val kernel = ThrowingKernel()
        val guarded = guarded(listener, kernel)
        guarded.release()

        assertEquals(0L, guarded.currentPosition)
        assertFalse(guarded.advanceToNext())
        assertEquals(0, listener.errorCount)
    }
}
