// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.os.Handler
import android.os.Looper
import android.view.Surface
import com.hgtv.star.player.api.KernelError
import com.hgtv.star.player.api.KernelListener
import com.hgtv.star.player.api.KernelState
import com.hgtv.star.player.api.PlaybackSource
import com.hgtv.star.player.api.PlayerApi
import com.hgtv.star.player.api.PlayerKernel
import com.hgtv.star.player.api.PlayerKernelBehavior
import com.hgtv.star.player.api.PlayerSeamlessMode
import com.hgtv.star.player.api.PlayerKernelConfig
import com.hgtv.star.player.api.PlayerKernelDescriptor

/**
 * P2-04 假内核：可编程状态转换，驱动 [SessionPlaybackPlayer] 的契约测试。
 *
 * 宿主调用 prepare / play 等方法后，测试用 [emit] 在主线程投递内核回调，
 * 验证 `prepared` / `hasRenderedFirstFrame` / `playbackState` 是否按契约变化。
 */
class FakeKernel(
    private val behavior: PlayerKernelBehavior = PlayerKernelBehavior.defaults(),
) : PlayerKernel {
    private val main = Handler(Looper.getMainLooper())
    private var listener: KernelListener? = null
    private var state = KernelState.IDLE
    private var prepared = false
    private var playWhenReadyFlag = false
    private var source: PlaybackSource? = null
    private var surface: Surface? = null
    private var released = false
    private var lastError: KernelError? = null
    private var bufferedPositionMs = 0L
    var initializeCalled = false
        private set
    var prepareCalled = false
        private set
    var stopCalled = false
        private set
    var releaseCalled = false
        private set
    var clearSurfaceCalled = false
        private set
    var looping = false
        private set
    var setNextSourceCalled = 0
        private set
    var clearNextSourceCalled = 0
        private set
    var advanceToNextCalled = 0
        private set
    var seekCalls = 0
        private set
    var lastSeekMs = -1L
        private set

    override fun initialize(config: PlayerKernelConfig, listener: KernelListener?) {
        initializeCalled = true
        this.listener = listener
    }

    override fun setSurface(surface: Surface?) {
        this.surface = surface
    }

    override fun clearSurface() {
        clearSurfaceCalled = true
        this.surface = null
        listener?.let { l -> l.onStateChanged(state) }
    }

    override fun setSource(source: PlaybackSource?) {
        this.source = source
        state = KernelState.IDLE
        prepared = false
    }

    override fun supportsSeamlessNext(): Boolean = behavior.seamlessMode() != PlayerSeamlessMode.NONE

    override fun setNextSource(source: PlaybackSource?) {
        setNextSourceCalled++
    }

    override fun clearNextSource() {
        clearNextSourceCalled++
    }

    override fun advanceToNext(): Boolean {
        advanceToNextCalled++
        return false
    }

    override fun prepare() {
        prepareCalled = true
    }

    override fun play() {
        setPlayWhenReady(true)
    }

    override fun pause() {
        setPlayWhenReady(false)
    }

    override fun stop() {
        stopCalled = true
        prepared = false
        state = KernelState.IDLE
        listener?.onStateChanged(state)
    }

    override fun release() {
        releaseCalled = true
        released = true
        listener?.onReleased()
        listener = null
    }

    override fun seekTo(positionMs: Long) {
        seekCalls++
        lastSeekMs = positionMs
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        playWhenReadyFlag = playWhenReady
        listener?.onPlayWhenReadyChanged(playWhenReady)
    }

    override fun getPlayWhenReady(): Boolean = playWhenReadyFlag

    override fun setVolume(volume: Float) {}

    override fun getVolume(): Float = 1f

    override fun setSpeed(speed: Float) {}

    override fun getSpeed(): Float = 1f

    override fun setAudioFocusEnabled(enabled: Boolean) {}

    override fun setWakeLockEnabled(enabled: Boolean) {}

    override fun setVideoScalingMode(mode: Int) {}

    override fun setLooping(looping: Boolean) {
        this.looping = looping
    }

    override fun isLooping(): Boolean = looping

    override fun getPlaybackState(): Int = state

    override fun isPlaying(): Boolean = prepared && playWhenReadyFlag && state == KernelState.READY

    override fun getCurrentPosition(): Long = 0L

    override fun getDuration(): Long = PlayerApi.TIME_UNSET

    override fun getBufferedPosition(): Long = bufferedPositionMs

    fun setBufferedPosition(positionMs: Long) {
        bufferedPositionMs = positionMs
    }

    override fun getVideoWidth(): Int = 0

    override fun getVideoHeight(): Int = 0

    override fun getLastError(): KernelError? = lastError

    /** 测试驱动：模拟内核回调。 */
    fun emit(block: (KernelListener) -> Unit) {
        val l = listener ?: return
        main.post { block(l) }
    }

    fun emitReady() {
        emit { l ->
            if (!released) {
                prepared = true
                state = KernelState.READY
                l.onStateChanged(state)
            }
        }
    }

    fun emitError(error: KernelError) {
        emit { l ->
            if (!released) {
                prepared = false
                state = KernelState.ERROR
                lastError = error
                l.onError(error)
                l.onStateChanged(state)
            }
        }
    }

    fun emitFirstFrame() {
        emit { l ->
            if (!released) {
                l.onFirstFrameRendered()
            }
        }
    }

    fun emitVideoFrameRendered() {
        emit { l ->
            if (!released) {
                l.onVideoFrameRendered()
            }
        }
    }

    fun emitVideoSize(width: Int, height: Int) {
        emit { l ->
            if (!released) {
                l.onVideoSizeChanged(width, height)
            }
        }
    }

    companion object {
        fun descriptor(behavior: PlayerKernelBehavior = PlayerKernelBehavior.defaults()): PlayerKernelDescriptor =
            PlayerKernelDescriptor.builder()
                .id("fake")
                .displayName("Fake")
                .behavior(behavior)
                .builtIn(true)
                .build()
    }
}
