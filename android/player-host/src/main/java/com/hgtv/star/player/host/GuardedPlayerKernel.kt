// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import android.view.Surface
import com.hgtv.star.player.api.KernelError
import com.hgtv.star.player.api.KernelErrorCode
import com.hgtv.star.player.api.KernelListener
import com.hgtv.star.player.api.KernelState
import com.hgtv.star.player.api.PlaybackSource
import com.hgtv.star.player.api.PlayerApi
import com.hgtv.star.player.api.PlayerKernel
import com.hgtv.star.player.api.PlayerKernelConfig

/**
 * 内核异常护栏。
 *
 * 动态内核是第三方代码：`setSource` / `prepare` / `seekTo` 里任何一个未捕获异常
 * 都不应该把宿主播放页带崩。这里把所有调用包起来，异常统一转成
 * [KernelErrorCode.KERNEL_INTERNAL] 走错误页；getter 失败则返回安全默认值。
 *
 * 回调方向也做一层保护：插件调用宿主 listener 时如果宿主抛异常，不能反向把
 * 插件线程打断。
 */
internal class GuardedPlayerKernel(
    private val delegate: PlayerKernel,
    private val kernelId: String,
) : PlayerKernel {
    private var listener: KernelListener? = null
    private var released = false
    private var lastError: KernelError? = null

    override fun initialize(config: PlayerKernelConfig, listener: KernelListener) {
        this.listener = listener
        try {
            delegate.initialize(config, SafeListener(listener))
        } catch (problem: Throwable) {
            report("initialize", problem)
            throw problem
        }
    }

    /**
     * 同步资源型操作：调用方必须立刻知道失败，否则后续的 seek / play 会在
     * 一个没有 prepare 过的内核上执行，表现为「方法没抛异常但画面不出来」。
     * 这三个方法抛异常，调用方（SessionPlaybackPlayer / 页面层）据此走
     * 恢复路径而不是继续往下发指令。
     */
    private inline fun requireCall(operation: String, block: () -> Unit) {
        if (released && operation != "release") return
        try {
            block()
        } catch (problem: Throwable) {
            report(operation, problem)
            throw problem
        }
    }

    override fun setSurface(surface: Surface?) = call("setSurface") { delegate.setSurface(surface) }

    override fun clearSurface() = call("clearSurface") {
        try {
            delegate.clearSurface()
        } catch (_: AbstractMethodError) {
            // 宿主为 minSdk 19 做了接口默认方法脱糖，`PlayerKernel.clearSurface`
            // 在宿主 dex 里是抽象方法；按 min-api 26 编译的动态内核没实现它时，
            // invokeinterface 会抛 AbstractMethodError。默认语义就是 setSurface(null)。
            delegate.setSurface(null)
        }
    }

    override fun setSource(source: PlaybackSource) = requireCall("setSource") { delegate.setSource(source) }

    override fun supportsSeamlessNext(): Boolean =
        get("supportsSeamlessNext", false) { delegate.supportsSeamlessNext() }

    override fun setNextSource(source: PlaybackSource) =
        call("setNextSource") { delegate.setNextSource(source) }

    override fun clearNextSource() = call("clearNextSource") { delegate.clearNextSource() }

    /**
     * P3-03：advanceToNext 是「尝试」语义——失败返回 false，会话层有
     * applySource 重建兜底。若在这里报错误通道，会话会先收到 onError
     * （复位源级状态 + 派发错误页），紧接着 fallback 重建又开始跑，
     * 两条路径互相打架。降级为只记日志。
     */
    override fun advanceToNext(): Boolean = read("advanceToNext", false) {
        try {
            delegate.advanceToNext()
        } catch (_: AbstractMethodError) {
            false
        }
    }

    override fun prepare() = requireCall("prepare") { delegate.prepare() }

    override fun play() = call("play") { delegate.play() }

    override fun pause() = call("pause") { delegate.pause() }

    override fun stop() = call("stop") { delegate.stop() }

    override fun release() {
        if (released) return
        released = true
        call("release") { delegate.release() }
        listener = null
    }

    override fun seekTo(positionMs: Long) = call("seekTo") { delegate.seekTo(positionMs) }

    override fun setPlayWhenReady(playWhenReady: Boolean) =
        call("setPlayWhenReady") { delegate.setPlayWhenReady(playWhenReady) }

    override fun getPlayWhenReady(): Boolean =
        get("getPlayWhenReady", false) { delegate.playWhenReady }

    override fun setVolume(volume: Float) = call("setVolume") { delegate.setVolume(volume) }

    override fun getVolume(): Float = get("getVolume", 1f) { delegate.volume }

    override fun setSpeed(speed: Float) = call("setSpeed") { delegate.setSpeed(speed) }

    override fun getSpeed(): Float = get("getSpeed", 1f) { delegate.speed }

    override fun setAudioFocusEnabled(enabled: Boolean) =
        call("setAudioFocusEnabled") { delegate.setAudioFocusEnabled(enabled) }

    override fun setWakeLockEnabled(enabled: Boolean) =
        call("setWakeLockEnabled") { delegate.setWakeLockEnabled(enabled) }

    override fun setVideoScalingMode(mode: Int) =
        call("setVideoScalingMode") { delegate.setVideoScalingMode(mode) }

    override fun getPlaybackState(): Int =
        get("getPlaybackState", KernelState.IDLE) { delegate.playbackState }

    override fun isPlaying(): Boolean = get("isPlaying", false) { delegate.isPlaying }

    override fun getCurrentPosition(): Long = get("getCurrentPosition", 0L) { delegate.currentPosition }

    override fun getDuration(): Long = get("getDuration", PlayerApi.TIME_UNSET) { delegate.duration }

    override fun getBufferedPosition(): Long =
        get("getBufferedPosition", 0L) { delegate.bufferedPosition }

    override fun getVideoWidth(): Int = get("getVideoWidth", 0) { delegate.videoWidth }

    override fun getVideoHeight(): Int = get("getVideoHeight", 0) { delegate.videoHeight }

    override fun getLastError(): KernelError? =
        get("getLastError", lastError) { delegate.lastError }

    override fun setLooping(looping: Boolean) = call("setLooping") {
        try {
            delegate.setLooping(looping)
        } catch (_: AbstractMethodError) {
            // 同上：旧内核没实现默认方法时不能让整台播放器报错。
        }
    }

    override fun isLooping(): Boolean {
        if (released) return false
        return try {
            delegate.isLooping()
        } catch (_: AbstractMethodError) {
            false
        } catch (problem: Throwable) {
            logFailure("isLooping", problem)
            false
        }
    }

    private inline fun call(operation: String, block: () -> Unit) {
        if (released && operation != "release") return
        runCatching(block).onFailure { report(operation, it) }
    }

    private inline fun <T> get(operation: String, fallback: T, block: () -> T): T {
        if (released) return fallback
        return runCatching(block).getOrElse {
            // P3-03：getter 失败不再进错误通道。IJK 释放竞态时
            // getCurrentPosition / getDuration 抛一次异常，原来会派发
            // KERNEL_INTERNAL 错误，触发一次与播放无关的恢复循环。
            // getter 只记日志 + 返回安全默认值。
            logFailure(operation, it)
            fallback
        }
    }

    /** 只读探测的通用降级路径：记日志，不置 lastError，不派发错误。 */
    private inline fun <T> read(operation: String, fallback: T, block: () -> T): T {
        if (released) return fallback
        return runCatching(block).getOrElse {
            logFailure(operation, it)
            fallback
        }
    }

    private fun logFailure(operation: String, problem: Throwable) {
        KernelLog.warn("Kernel $kernelId.$operation failed (logged only)", problem)
    }

    private fun report(operation: String, problem: Throwable) {
        KernelLog.warn("Kernel $kernelId.$operation threw", problem)
        val error = KernelError.builder(KernelErrorCode.KERNEL_INTERNAL)
            .stage("kernel")
            .message("$kernelId.$operation 失败：${problem.message.orEmpty()}")
            .cause(problem)
            .diagnostic("kernel", kernelId)
            .diagnostic("operation", operation)
            .build()
        lastError = error
        runCatching { listener?.onError(error) }
    }

    /** 宿主 listener 的异常不能反向打断插件线程。 */
    private class SafeListener(private val delegate: KernelListener) : KernelListener {
        override fun onStateChanged(state: Int) = guard { delegate.onStateChanged(state) }
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean) =
            guard { delegate.onPlayWhenReadyChanged(playWhenReady) }
        override fun onIsPlayingChanged(isPlaying: Boolean) = guard { delegate.onIsPlayingChanged(isPlaying) }
        override fun onVideoSizeChanged(width: Int, height: Int) =
            guard { delegate.onVideoSizeChanged(width, height) }
        override fun onVideoFormat(
            mimeType: String?,
            codecs: String?,
            width: Int,
            height: Int,
            frameRate: Float,
            bitrate: Int,
            rotationDegrees: Int,
        ) = guard {
            delegate.onVideoFormat(mimeType, codecs, width, height, frameRate, bitrate, rotationDegrees)
        }
        override fun onVideoDecoderInitialized(decoderName: String?, initializationDurationMs: Long) =
            guard { delegate.onVideoDecoderInitialized(decoderName, initializationDurationMs) }
        override fun onFirstFrameRendered() = guard { delegate.onFirstFrameRendered() }
        override fun onVideoFrameRendered() = guard { delegate.onVideoFrameRendered() }
        override fun onBufferedPositionChanged(positionMs: Long) =
            guard { delegate.onBufferedPositionChanged(positionMs) }
        override fun onPositionDiscontinuity(positionMs: Long) =
            guard { delegate.onPositionDiscontinuity(positionMs) }
        override fun onSeamlessTransitionStarting() =
            guard { delegate.onSeamlessTransitionStarting() }
        override fun onMediaItemTransition(mediaId: String) =
            guard { delegate.onMediaItemTransition(mediaId) }
        override fun onSpeedChanged(speed: Float) = guard { delegate.onSpeedChanged(speed) }
        override fun onAudioSessionId(audioSessionId: Int) =
            guard { delegate.onAudioSessionId(audioSessionId) }
        override fun onError(error: KernelError) = guard { delegate.onError(error) }
        override fun onReleased() = guard { delegate.onReleased() }

        private inline fun guard(block: () -> Unit) {
            runCatching(block)
        }
    }
}
