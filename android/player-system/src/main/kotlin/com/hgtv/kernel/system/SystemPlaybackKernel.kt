// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.kernel.system

import android.annotation.TargetApi
import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaFormat
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Surface
import com.hgtv.star.player.api.ContentType
import com.hgtv.star.player.api.DecoderMode
import com.hgtv.star.player.api.KernelError
import com.hgtv.star.player.api.KernelErrorCode
import com.hgtv.star.player.api.KernelListener
import com.hgtv.star.player.api.KernelState
import com.hgtv.star.player.api.KernelStreamProvider
import com.hgtv.star.player.api.PlaybackSource
import com.hgtv.star.player.api.PlayerApi
import com.hgtv.star.player.api.PlayerKernel
import com.hgtv.star.player.api.PlayerKernelConfig
import com.hgtv.star.player.api.VideoScalingMode
import java.util.LinkedHashMap
import java.util.concurrent.Executors

/**
 * 系统播放器内核：`android.media.MediaPlayer`。
 *
 * 优化要点：
 * - API 23+ 加密直链通过 [MediaDataSource] 复用进程内 [KernelStreamProvider]（512KB 分块缓存，零 HTTP 回环）；
 * - 显式先解绑 `Surface` 再 `reset()` / 后台串行 `release()`，避免 TV 单一 `SurfaceView` `BufferQueue` 竞争卡帧；
 * - 常规 `1.0x` 倍速暂停恢复不反复覆写 `playbackParams`，避免 NuPlayer 时钟重建导致回退与先声后画；
 * - 补齐 `OnSeekCompleteListener`、HTTP 自定义请求头、API 26+ `MetricsConstants.FRAMES` 真实出画看门狗信号。
 */
class SystemPlaybackKernel(private val context: Context) : PlayerKernel {
    private val main = Handler(Looper.getMainLooper())

    private var listener: KernelListener? = null
    private var config: PlayerKernelConfig? = null
    private var mediaPlayer: MediaPlayer? = null
    private var source: PlaybackSource? = null
    private var state = KernelState.IDLE
    private var playWhenReadyFlag = false
    private var prepared = false
    /** P1-08：seek 目标、token、在途标记集中在同一个会话对象，避免散落多字段漏复位。 */
    private val seek = SeekSession()
    private var durationMs = 0L
    private var bufferPercent = 0
    private var videoWidth = 0
    private var videoHeight = 0
    private var firstFrameDispatched = false
    private var firstFramePollToken = 0
    private var speed = 1f
    private var appliedPlaybackSpeed = 1f
    private var volume = 1f
    private var surface: Surface? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var released = false
    private var lastError: KernelError? = null
    private var scalingMode = VideoScalingMode.FIT
    private var audioFocusEnabled = true
    private var wakeLockEnabled = true
    private var audioFocusListener: AudioManager.OnAudioFocusChangeListener? = null
    private var audioFocusRequest: Any? = null
    private var audioFocusHeld = false
    private var resumeOnFocusGain = false
    private var metricsProbeToken = 0
    private var lastReportedMetricFrames = -1L
    private var videoNotPlaying = false
    private var scrubbingActive = false

    override fun initialize(config: PlayerKernelConfig, listener: KernelListener) {
        this.config = config
        this.listener = listener
        // MediaPlayer 没有公开的解码器选择接口。宿主应在软解档改走内置 Exo
        //（电视见 `effectiveEngineKernel`，手机见 `PhoneServices.newPlayer`）；
        // 走到这里说明调用方绕过了那条路由，至少留下一条可排查的日志。
        if (config.decoderMode() == DecoderMode.SOFTWARE) {
            android.util.Log.w(
                "HGTV",
                "SystemPlaybackKernel cannot force software decoding; MediaPlayer will decide",
            )
        }
        this.audioFocusEnabled = config.audioFocus()
        this.wakeLockEnabled = config.wakeLock()
        this.volume = 1f
    }

    override fun setSurface(surface: Surface?) {
        val valid = surface?.takeIf { it.isValid }
        if (valid != null && this.surface === valid) return
        this.surface = valid
        mediaPlayer?.let { player -> runCatching { player.setSurface(valid) } }
    }

    override fun clearSurface() {
        surface = null
        mediaPlayer?.let { player -> runCatching { player.setSurface(null) } }
    }

    override fun setSource(source: PlaybackSource) {
        stopInternal(keepSource = false)
        this.source = source
        seek.reset()
        seek.target = source.startPositionMs()
        this.durationMs = 0L
        this.videoWidth = 0
        this.videoHeight = 0
        this.bufferPercent = 0
        this.firstFrameDispatched = false
        this.lastReportedMetricFrames = -1L
        this.videoNotPlaying = false
        this.lastError = null
        setState(KernelState.IDLE)
    }

    override fun prepare() {
        if (released) return
        val source = source ?: run {
            fail("没有片源", KernelErrorCode.PLAYER_UNKNOWN)
            return
        }
        if (source.contentType() == ContentType.DASH) {
            fail("系统播放器不支持 DASH", KernelErrorCode.PLAYER_MANIFEST_UNSUPPORTED)
            return
        }
        val provider = source.streamProvider()
        if (provider == null && source.uri().startsWith("hgtv://")) {
            fail("系统播放器需要明文 HTTP 片源", KernelErrorCode.PLAYER_UNSUPPORTED)
            return
        }
        val player = ensureMediaPlayer()
        runCatching {
            // 先清空再重绑，确保 NuPlayer 旧管线与 Surface 干净同步。
            runCatching { player.setSurface(null) }
            player.reset()
            appliedPlaybackSpeed = 1f
            videoNotPlaying = false
            lastReportedMetricFrames = -1L
            bindListeners(player)
            if (provider != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                player.setDataSource(StreamMediaDataSource(provider))
            } else {
                val headers = buildHeaders(source)
                val uri = Uri.parse(source.uri())
                if (headers.isEmpty()) {
                    player.setDataSource(context, uri)
                } else {
                    player.setDataSource(context, uri, headers)
                }
            }
            applyAudioAttributes(player)
            player.setVolume(volume, volume)
            player.setSurface(surface)
            applyScalingMode(player)
            player.prepareAsync()
        }.onFailure { problem ->
            fail(
                "系统播放器无法打开视频：${problem.message.orEmpty()}",
                KernelErrorCode.PLAYER_IO_UNSPECIFIED,
                problem,
            )
            return
        }
        setState(KernelState.BUFFERING)
    }

    override fun play() {
        setPlayWhenReady(true)
    }

    override fun pause() {
        setPlayWhenReady(false)
    }

    override fun stop() {
        stopInternal(keepSource = true)
    }

    override fun release() {
        if (released) return
        released = true
        stopInternal(keepSource = false)
        val toRelease = mediaPlayer
        mediaPlayer = null
        main.removeCallbacksAndMessages(null)
        if (toRelease != null) {
            detachListenersAndSurface(toRelease)
            releaseExecutor.execute {
                runCatching { toRelease.reset() }
                runCatching { toRelease.release() }
            }
        }
        listener?.onReleased()
        listener = null
        config = null
        surface = null
    }

    override fun setScrubbing(scrubbing: Boolean) {
        scrubbingActive = scrubbing
    }

    override fun seekTo(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        seek.target = target
        bufferPercent = 0
        if (prepared) {
            val wasEnded = state == KernelState.ENDED
            // 目标和补偿起点使用同一个值。播放中 seek 不再把 target 归零：
            // 否则 OnSeekComplete 后无法校验落点，暂停恢复时也无法识别这次 seek 的目标。
            seek.startMs = target
            seek.target = target
            seek.inFlight = true
            mediaPlayer?.let { seekPlayer(it, target) }
            if (state == KernelState.ENDED && (durationMs <= 0L || target < durationMs)) {
                setState(KernelState.READY)
            }
            verifySeek(target)
            if (wasEnded && playWhenReadyFlag) startPlayback()
        } else {
            seek.target = target
        }
        listener?.onPositionDiscontinuity(target)
    }

    /**
     * 部分盒子在 Seek 完成前读位置仍是旧值，只有在 `OnSeekCompleteListener` 尚未触发时
     * 才保留一次 1.2s 超时校验；正常完成 Seek 的设备不会在 1.2s 后再次被强行回拉。
     *
     * 门槛从 3s 降到 500ms：短目标 seek 也要跑校验。`landedWrong` 的
     * drift > 5s 门槛保持不变，小目标误判会被它挡住——真正能触发重试的
     * 只有「seek 到 0.5–3s 却被 keyframe 落到 8s 之外」这类远端错位。
     */
    private fun verifySeek(target: Long) {
        if (target <= 500L) return
        val token = ++seek.token
        main.postDelayed({
            if (released || token != seek.token || !prepared || !seek.inFlight || scrubbingActive) return@postDelayed
            val player = mediaPlayer ?: return@postDelayed
            val current = runCatching { player.currentPosition.toLong() }.getOrDefault(0L)
            val drift = kotlin.math.abs(current - target)
            val landedWrong = drift > 5_000L &&
                (current < target / 2 || current > target * 2)
            if (!landedWrong) {
                seek.inFlight = false
                return@postDelayed
            }
            android.util.Log.w(
                "HGTV",
                "System seek landed at ${current}ms, expected ${target}ms; retrying once",
            )
            seekPlayer(player, target)
        }, 1_200L)
    }

    private fun seekPlayer(player: MediaPlayer, targetMs: Long) {
        val target = targetMs.coerceAtLeast(0L)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (runCatching { player.seekTo(target, MediaPlayer.SEEK_CLOSEST_SYNC) }.isSuccess) {
                return
            }
        }
        runCatching { player.seekTo(target.toInt()) }
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReadyFlag == playWhenReady) {
            if (playWhenReady && state == KernelState.READY) startPlayback()
            return
        }
        playWhenReadyFlag = playWhenReady
        listener?.onPlayWhenReadyChanged(playWhenReady)
        if (playWhenReady) startPlayback() else pausePlayback()
    }

    override fun getPlayWhenReady(): Boolean = playWhenReadyFlag

    override fun setVolume(volume: Float) {
        this.volume = volume.coerceIn(0f, 1f)
        mediaPlayer?.let { player -> runCatching { player.setVolume(this.volume, this.volume) } }
    }

    override fun getVolume(): Float = volume

    override fun setSpeed(speed: Float) {
        if (speed <= 0f) return
        val clamped = speed.coerceIn(0.25f, 4f)
        if (this.speed == clamped) return
        this.speed = clamped
        if (prepared && playWhenReadyFlag) {
            mediaPlayer?.let(::applySpeedIfNeeded)
        }
        listener?.onSpeedChanged(this.speed)
    }

    override fun getSpeed(): Float = speed

    override fun setAudioFocusEnabled(enabled: Boolean) {
        audioFocusEnabled = enabled
        if (!enabled) {
            abandonAudioFocus()
        } else if (playWhenReadyFlag && isPlaying()) {
            requestAudioFocus()
        }
    }

    override fun setWakeLockEnabled(enabled: Boolean) {
        wakeLockEnabled = enabled
        if (!enabled) {
            releaseWake()
        } else if (playWhenReadyFlag && isPlaying()) {
            acquireWake()
        }
    }

    override fun setVideoScalingMode(mode: Int) {
        scalingMode = mode
        mediaPlayer?.let(::applyScalingMode)
    }

    override fun getPlaybackState(): Int = state

    override fun isPlaying(): Boolean {
        if (!prepared || released) return false
        return runCatching { mediaPlayer?.isPlaying == true }.getOrDefault(false)
    }

    override fun getCurrentPosition(): Long {
        if (!prepared) return 0L
        return runCatching { mediaPlayer?.currentPosition?.toLong() ?: 0L }.getOrDefault(0L)
    }

    override fun getDuration(): Long {
        if (durationMs > 0L) return durationMs
        if (!prepared) return PlayerApi.TIME_UNSET
        val live = runCatching { mediaPlayer?.duration?.toLong() ?: 0L }.getOrDefault(0L)
        return if (live > 0L) live else PlayerApi.TIME_UNSET
    }

    override fun getBufferedPosition(): Long {
        val current = getCurrentPosition()
        if (durationMs <= 0L) return current
        return (durationMs * bufferPercent / 100).coerceAtLeast(current)
    }

    override fun getVideoWidth(): Int = videoWidth

    override fun getVideoHeight(): Int = videoHeight

    override fun getLastError(): KernelError? = lastError

    override fun setLooping(looping: Boolean) {
        mediaPlayer?.let { player -> runCatching { player.isLooping = looping } }
    }

    private fun ensureMediaPlayer(): MediaPlayer =
        mediaPlayer ?: MediaPlayer().also { mediaPlayer = it }

    private fun bindListeners(player: MediaPlayer) {
        player.setOnPreparedListener { onPrepared(it) }
        player.setOnCompletionListener { onCompletion() }
        player.setOnSeekCompleteListener {
            if (released || !prepared) return@setOnSeekCompleteListener
            seek.inFlight = false
            seek.token++
            val actual = getCurrentPosition()
            listener?.onPositionDiscontinuity(actual)
            if (playWhenReadyFlag && state == KernelState.READY) {
                scheduleMetricsProbe()
            }
        }
        player.setOnErrorListener { _, what, extra ->
            onError(what, extra)
            true
        }
        player.setOnInfoListener { _, what, _ ->
            when (what) {
                MediaPlayer.MEDIA_INFO_BUFFERING_START -> {
                    if (state == KernelState.READY) setState(KernelState.BUFFERING)
                }
                MediaPlayer.MEDIA_INFO_BUFFERING_END -> {
                    if (state == KernelState.BUFFERING && prepared) {
                        setState(KernelState.READY)
                        if (playWhenReadyFlag && isPlaying()) {
                            listener?.onIsPlayingChanged(true)
                        }
                    }
                }
                MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START -> {
                    videoNotPlaying = false
                    if (prepared) {
                        dispatchFirstFrame()
                        listener?.onVideoFrameRendered()
                        scheduleMetricsProbe()
                    }
                }
                MediaPlayer.MEDIA_INFO_VIDEO_TRACK_LAGGING -> {
                    android.util.Log.w("HGTV", "System MediaPlayer reported MEDIA_INFO_VIDEO_TRACK_LAGGING")
                }
                MediaPlayer.MEDIA_INFO_VIDEO_NOT_PLAYING -> {
                    videoNotPlaying = true
                    android.util.Log.w("HGTV", "System MediaPlayer reported MEDIA_INFO_VIDEO_NOT_PLAYING")
                }
                MediaPlayer.MEDIA_INFO_AUDIO_NOT_PLAYING -> {
                    android.util.Log.w("HGTV", "System MediaPlayer reported MEDIA_INFO_AUDIO_NOT_PLAYING")
                }
            }
            false
        }
        player.setOnVideoSizeChangedListener { _, width, height ->
            if (released) return@setOnVideoSizeChangedListener
            videoWidth = width
            videoHeight = height
            listener?.onVideoSizeChanged(width, height)
        }
        player.setOnBufferingUpdateListener { _, percent ->
            val clamped = percent.coerceIn(0, 100)
            // 防止局部重连时百分比如突然回 0 造成缓冲进度条回弹。
            if (clamped >= bufferPercent || clamped >= 98) {
                bufferPercent = clamped
                listener?.onBufferedPositionChanged(getBufferedPosition())
            }
        }
    }

    private fun detachListenersAndSurface(player: MediaPlayer) {
        runCatching {
            player.setOnPreparedListener(null)
            player.setOnCompletionListener(null)
            player.setOnSeekCompleteListener(null)
            player.setOnErrorListener(null)
            player.setOnInfoListener(null)
            player.setOnVideoSizeChangedListener(null)
            player.setOnBufferingUpdateListener(null)
            player.setSurface(null)
        }
    }

    private fun onPrepared(player: MediaPlayer) {
        if (released) return
        prepared = true
        seek.inFlight = false
        durationMs = runCatching { player.duration.toLong() }.getOrDefault(0L).coerceAtLeast(0L)
        reportVideoFormat(player)
        val audioSession = runCatching { player.audioSessionId }.getOrDefault(0)
        if (audioSession > 0) listener?.onAudioSessionId(audioSession)
        val initialSeek = seek.target
        seek.target = 0L
        seek.startMs = initialSeek
        if (initialSeek > 0L) {
            seek.inFlight = true
            seekPlayer(player, initialSeek)
        }
        bufferPercent = 0
        setState(KernelState.READY)
        if (playWhenReadyFlag) {
            startPlayback()
        }
    }

    private fun reportVideoFormat(player: MediaPlayer) {
        val tracks = runCatching { player.trackInfo }.getOrNull() ?: return
        val video = tracks.firstOrNull { track ->
            runCatching {
                track.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_VIDEO
            }.getOrDefault(false)
        } ?: return
        val format = runCatching { video.format }.getOrNull() ?: return
        val mime = runCatching { format.getString(MediaFormat.KEY_MIME) }.getOrNull().orEmpty()
        val codecs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { format.getString(MediaFormat.KEY_CODECS_STRING) }.getOrNull().orEmpty()
        } else {
            ""
        }
        val width = runCatching { format.getInteger(MediaFormat.KEY_WIDTH) }.getOrDefault(0)
        val height = runCatching { format.getInteger(MediaFormat.KEY_HEIGHT) }.getOrDefault(0)
        val frameRate = runCatching { format.getFloat("frame-rate") }
            .recoverCatching { format.getInteger("frame-rate").toFloat() }
            .getOrDefault(0f)
        val bitrate = runCatching { format.getInteger(MediaFormat.KEY_BIT_RATE) }.getOrDefault(0)
        val rotation = runCatching { format.getInteger("rotation-degrees") }.getOrDefault(0)
        listener?.onVideoFormat(mime, codecs, width, height, frameRate, bitrate, rotation)
        val decoder = runCatching { format.getString("codec-name") }
            .getOrNull()
            .orEmpty()
            .ifBlank { "系统自选" }
        listener?.onVideoDecoderInitialized(decoder, -1L)
    }

    private fun dispatchFirstFrame() {
        firstFramePollToken++
        if (firstFrameDispatched) return
        firstFrameDispatched = true
        listener?.onFirstFrameRendered()
    }

    private fun onCompletion() {
        if (released) return
        seek.reset()
        metricsProbeToken++
        setState(KernelState.ENDED)
        listener?.onIsPlayingChanged(false)
        releaseWake()
        abandonAudioFocus()
    }

    private fun onError(what: Int, extra: Int) {
        if (released || state == KernelState.IDLE) return
        val code = errorCodeFor(what, extra)
        val error = KernelError.builder(code)
            .stage("system")
            .message("系统播放器：what=$what extra=$extra")
            .retryable(code == KernelErrorCode.PLAYER_IO_UNSPECIFIED)
            .upstreamCode("$what/$extra")
            .diagnostic("what", what.toString())
            .diagnostic("extra", extra.toString())
            .build()
        lastError = error
        listener?.onError(error)
        setState(KernelState.ERROR)
        listener?.onIsPlayingChanged(false)
        releasePlaybackResources()
    }

    private fun fail(message: String, code: String, cause: Throwable? = null) {
        val error = KernelError.builder(code)
            .stage("system")
            .message(message)
            .cause(cause)
            .retryable(code == KernelErrorCode.PLAYER_IO_UNSPECIFIED)
            .build()
        lastError = error
        listener?.onError(error)
        setState(KernelState.ERROR)
        releasePlaybackResources()
    }

    private fun errorCodeFor(what: Int, extra: Int): String = when {
        what == MediaPlayer.MEDIA_ERROR_SERVER_DIED -> KernelErrorCode.PLAYER_UNKNOWN
        extra == MediaPlayer.MEDIA_ERROR_IO -> KernelErrorCode.PLAYER_IO_UNSPECIFIED
        extra == MediaPlayer.MEDIA_ERROR_MALFORMED -> KernelErrorCode.PLAYER_CONTAINER_MALFORMED
        extra == MediaPlayer.MEDIA_ERROR_UNSUPPORTED -> KernelErrorCode.PLAYER_FORMAT_UNSUPPORTED
        extra == MediaPlayer.MEDIA_ERROR_TIMED_OUT -> KernelErrorCode.PLAYER_TIMEOUT
        else -> KernelErrorCode.PLAYER_UNKNOWN
    }

    private fun startPlayback() {
        if (released) return
        val player = mediaPlayer ?: return
        if (!prepared) return
        if (state == KernelState.ENDED) {
            val replayAt = if (seek.target > 0L) seek.target else 0L
            seekPlayer(player, replayAt)
            setState(KernelState.READY)
        }
        runCatching {
            player.setVolume(volume, volume)
            player.start()
            // 仅在倍速偏离默认 1.0x 时才触碰 playbackParams，避免暂停恢复重建 AudioTrack 造成回退或音画不同步。
            applySpeedIfNeeded(player)
        }.onFailure { problem ->
            fail(
                "系统播放器无法继续播放：${problem.message.orEmpty()}",
                KernelErrorCode.PLAYER_UNKNOWN,
                problem,
            )
            return
        }
        val resumeAt = seek.startMs
        seek.startMs = 0L
        if (resumeAt > 5_000L) {
            main.postDelayed({
                if (!released && prepared && playWhenReadyFlag) {
                    mediaPlayer?.let { currentPlayer ->
                        val actual = runCatching { currentPlayer.currentPosition.toLong() }.getOrDefault(0L)
                        if (actual < resumeAt / 2) {
                            seekPlayer(currentPlayer, resumeAt)
                        }
                    }
                }
            }, 350L)
        }
        acquireWake()
        requestAudioFocus()
        listener?.onIsPlayingChanged(isPlaying())
        main.postDelayed({
            if (!released && prepared && playWhenReadyFlag && isPlaying()) {
                listener?.onIsPlayingChanged(true)
            }
        }, 120L)
        scheduleFirstFramePoll()
        scheduleMetricsProbe()
    }

    private fun applySpeedIfNeeded(player: MediaPlayer) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        if (speed == 1f && appliedPlaybackSpeed == 1f) return
        if (appliedPlaybackSpeed == speed) return
        runCatching {
            val params = player.playbackParams ?: PlaybackParams()
            player.playbackParams = params.setSpeed(speed)
            appliedPlaybackSpeed = speed
        }
    }

    private fun scheduleFirstFramePoll() {
        if (firstFrameDispatched) return
        val token = ++firstFramePollToken
        val startedAt = SystemClock.elapsedRealtime()
        main.postDelayed(object : Runnable {
            override fun run() {
                if (released || firstFrameDispatched || token != firstFramePollToken) return
                if (!prepared || !playWhenReadyFlag) return
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                val player = mediaPlayer
                val realFrames = player?.let(::readDecodedFrames)?.takeIf { it > 0L } != null
                val hasVideoTrack = videoWidth > 0 && videoHeight > 0
                val positionAdvanced = getCurrentPosition() >= 60L || elapsed >= 800L
                if ((realFrames || hasVideoTrack) && isPlaying() && positionAdvanced) {
                    dispatchFirstFrame()
                    return
                }
                if (elapsed < 1_000L) {
                    main.postDelayed(this, 30L)
                }
            }
        }, 30L)
    }

    /**
     * API 26+ 使用 `MediaPlayer.getMetrics()` 监测真实解码帧计数推进，
     * 向宿主上报 `onVideoFrameRendered()`，让看门狗能第一时间捕获“有声无画”停帧。
     */
    private fun scheduleMetricsProbe() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || released || !prepared || !playWhenReadyFlag) return
        val token = ++metricsProbeToken
        main.postDelayed(object : Runnable {
            override fun run() {
                if (released || token != metricsProbeToken || !prepared || !playWhenReadyFlag) return
                val player = mediaPlayer ?: return
                if (!videoNotPlaying && runCatching { player.isPlaying }.getOrDefault(false)) {
                    val frames = readDecodedFrames(player)
                    if (frames > lastReportedMetricFrames) {
                        lastReportedMetricFrames = frames
                        listener?.onVideoFrameRendered()
                    }
                }
                main.postDelayed(this, METRICS_PROBE_INTERVAL_MS)
            }
        }, METRICS_PROBE_INTERVAL_MS)
    }

    private fun readDecodedFrames(player: MediaPlayer): Long {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return -1L
        return runCatching {
            val metrics = player.metrics ?: return@runCatching -1L
            (metrics.get(MediaPlayer.MetricsConstants.FRAMES) as? Number)?.toLong() ?: -1L
        }.getOrDefault(-1L)
    }

    private fun pausePlayback() {
        metricsProbeToken++
        if (prepared) mediaPlayer?.let { player -> runCatching { player.pause() } }
        releaseWake()
        abandonAudioFocus()
        listener?.onIsPlayingChanged(false)
    }

    /**
     * 焦点瞬断导致的暂停：只停播放，不放弃焦点。
     *
     * 放弃焦点后系统不会再发 GAIN，`resumeOnFocusGain` 永远等不到恢复。
     */
    private fun pauseForFocusLoss() {
        metricsProbeToken++
        if (prepared) mediaPlayer?.let { player -> runCatching { player.pause() } }
        releaseWake()
        listener?.onPlayWhenReadyChanged(false)
        listener?.onIsPlayingChanged(false)
    }

    private fun stopInternal(keepSource: Boolean) {
        releaseWake()
        abandonAudioFocus()
        metricsProbeToken++
        firstFramePollToken++
        seek.reset()
        mediaPlayer?.let { player ->
            runCatching { player.setSurface(null) }
            runCatching { player.reset() }
        }
        prepared = false
        appliedPlaybackSpeed = 1f
        durationMs = 0L
        bufferPercent = 0
        firstFrameDispatched = false
        lastReportedMetricFrames = -1L
        videoNotPlaying = false
        if (!keepSource) {
            source = null
            videoWidth = 0
            videoHeight = 0
        }
        setState(KernelState.IDLE)
    }

    private fun releasePlaybackResources() {
        metricsProbeToken++
        firstFramePollToken++
        seek.reset()
        firstFrameDispatched = false
        videoWidth = 0
        videoHeight = 0
        mediaPlayer?.let { player ->
            runCatching { player.setSurface(null) }
            runCatching { player.reset() }
        }
        prepared = false
        appliedPlaybackSpeed = 1f
        durationMs = 0L
        bufferPercent = 0
        lastReportedMetricFrames = -1L
        videoNotPlaying = false
        releaseWake()
        abandonAudioFocus()
    }

    private fun setState(next: Int) {
        if (state == next) return
        state = next
        listener?.onStateChanged(next)
    }

    private fun buildHeaders(source: PlaybackSource): Map<String, String> {
        val merged = LinkedHashMap<String, String>()
        val cfg = config
        if (cfg != null) {
            merged.putAll(cfg.defaultHeaders())
            val dynamic = runCatching { cfg.headerProvider()?.headersFor(source.uri()) }.getOrNull()
            if (dynamic != null) merged.putAll(dynamic)
            val ua = cfg.userAgent()
            if (!ua.isNullOrBlank() && !merged.containsKey("User-Agent")) {
                merged["User-Agent"] = ua
            }
        }
        merged.putAll(source.headers())
        return merged
    }

    private fun acquireWake() {
        if (!wakeLockEnabled) return
        if (wakeLock?.isHeld == true) return
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hgtv:system-kernel")
        lock.setReferenceCounted(false)
        runCatching { lock.acquire(4 * 60 * 60 * 1000L) }
        wakeLock = lock
    }

    private fun releaseWake() {
        val lock = wakeLock ?: return
        wakeLock = null
        runCatching { if (lock.isHeld) lock.release() }
    }

    private fun requestAudioFocus() {
        if (!audioFocusEnabled || audioFocusHeld) return
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val focusListener = audioFocusListener ?: AudioManager.OnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    resumeOnFocusGain = false
                    playWhenReadyFlag = false
                    pauseForFocusLoss()
                    abandonAudioFocus()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    resumeOnFocusGain = playWhenReadyFlag
                    playWhenReadyFlag = false
                    pauseForFocusLoss()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    mediaPlayer?.let { player ->
                        runCatching { player.setVolume(volume * 0.3f, volume * 0.3f) }
                    }
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    mediaPlayer?.let { player -> runCatching { player.setVolume(volume, volume) } }
                    if (resumeOnFocusGain) {
                        resumeOnFocusGain = false
                        setPlayWhenReady(true)
                    }
                }
            }
        }.also { audioFocusListener = it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(androidAudioAttributes())
                .setOnAudioFocusChangeListener(focusListener)
                .setWillPauseWhenDucked(true)
                .build()
            audioFocusRequest = request
            val granted = runCatching { manager.requestAudioFocus(request) }
                .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
            audioFocusHeld = granted == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            val granted = runCatching {
                manager.requestAudioFocus(
                    focusListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN,
                )
            }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
            audioFocusHeld = granted == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        if (!audioFocusHeld) return
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = audioFocusRequest as? AudioFocusRequest
            if (request != null) runCatching { manager.abandonAudioFocusRequest(request) }
        } else {
            val focusListener = audioFocusListener
            if (focusListener != null) {
                @Suppress("DEPRECATION")
                runCatching { manager.abandonAudioFocus(focusListener) }
            }
        }
        audioFocusRequest = null
        audioFocusHeld = false
    }

    private fun androidAudioAttributes(): android.media.AudioAttributes =
        android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE)
            .build()

    private fun applyAudioAttributes(player: MediaPlayer) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            runCatching { player.setAudioAttributes(androidAudioAttributes()) }
        }
    }

    private fun applyScalingMode(player: MediaPlayer) {
        val mode = when (scalingMode) {
            VideoScalingMode.FILL,
            VideoScalingMode.ZOOM -> MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            else -> MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT
        }
        runCatching { player.setVideoScalingMode(mode) }
    }

    @TargetApi(Build.VERSION_CODES.M)
    private class StreamMediaDataSource(
        private val provider: KernelStreamProvider,
    ) : MediaDataSource() {
        override fun getSize(): Long = provider.length()

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            return provider.read(position, buffer, offset, size)
        }

        // 生命周期交由 SessionPlaybackPlayer 统一关闭 provider，避免内部重置/Seek 误提前关闭缓存。
        override fun close() = Unit
    }

    companion object {
        private const val METRICS_PROBE_INTERVAL_MS = 500L
        private val releaseExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "hgtv-system-release").apply { isDaemon = true }
        }
    }

    /** P1-08：seek 补偿会话。目标、取消 token、在途标记、起始位置都在这里，复位一次到位。 */
    private class SeekSession {
        var target: Long = 0L
        var startMs: Long = 0L
        var token: Int = 0
        var inFlight: Boolean = false

        fun invalidate() { token++ }
        fun reset() { target = 0L; startMs = 0L; token++; inFlight = false }
    }

}
