// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import com.hgtv.star.core.PlaybackQuality
import com.hgtv.star.core.PlaybackSpeed
import com.hgtv.star.core.Series
import com.hgtv.star.core.VideoDecoderMode
import com.hgtv.star.core.DanmakuMode
import com.hgtv.star.core.DanmakuSpeed
import com.hgtv.star.core.DanmakuStyle
import com.hgtv.star.core.cast.CastRemoteActions
import com.hgtv.star.core.cast.CastRemoteCommand
import com.hgtv.star.core.cast.CastRemoteState
import com.hgtv.star.shared.cast.CastClient
import com.hgtv.star.shared.cast.CastDeviceBusyException
import com.hgtv.star.shared.data.PlaybackTransport
import com.hgtv.star.shared.lan.DeviceSyncMode
import com.hgtv.star.shared.lan.DeviceSyncSelection
import com.hgtv.star.tv.device.TvDeviceSyncBridge
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * TV 在手机解密播放期间回传播放状态，并拉取手机通知 / 控制页产生的命令。
 *
 * 传输复用现有投屏配对和长期令牌，不新增 NSD 服务。只在 TV 播放页前台运行。
 */
object TvRemoteSync {
    private const val SYNC_INTERVAL_MS = 500L
    private const val PHONE_MODE_INTERVAL_MS = 2_000L
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hgtv-tv-remote").apply { isDaemon = true }
    }
    private val modeWorker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hgtv-tv-phone-mode").apply { isDaemon = true }
    }
    private val http = PlaybackTransport.client.newBuilder()
        .callTimeout(3, TimeUnit.SECONDS)
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .writeTimeout(2, TimeUnit.SECONDS)
        .build()
    private var hostRef: WeakReference<TvMainActivity>? = null
    private var running = false
    private var syncing = false
    private var lastCommandSeq = 0L
    private var failures = 0
    private var modeProbing = false
    private var nextPhoneModeProbeAt = 0L

    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (!running) return
            val host = hostRef?.get()
            if (host == null || host.isDestroyed || !host.foreground ||
                !TvCastRuntime.connectionEnabled(host)
            ) {
                stop()
                return
            }
            if (syncing) {
                main.postDelayed(this, SYNC_INTERVAL_MS)
                return
            }
            probePhoneMode(host)
            val state = host.remoteStateSnapshot()
            syncing = true
            worker.execute {
                val outcome = runCatching {
                    CastClient(host.applicationContext, http)
                        .remoteSync(state, lastCommandSeq)
                }
                val result = outcome.getOrNull()
                val busy = outcome.exceptionOrNull() as? CastDeviceBusyException
                main.post {
                    if (!running || hostRef?.get() !== host) {
                        syncing = false
                        return@post
                    }
                    if (busy != null) {
                        TvCastRuntime.markBusy(busy.otherClientName)
                        failures = 0
                        syncing = false
                        main.postDelayed(this, SYNC_INTERVAL_MS)
                        return@post
                    }
                    if (result == null) {
                        failures++
                        if (failures >= 12) {
                            stop()
                            return@post
                        }
                    } else {
                        failures = 0
                        lastCommandSeq = result.latestSeq
                        result.commands.forEach(host::applyRemoteCommand)
                        TvCastRuntime.clearBusy()
                    }
                    syncing = false
                    main.postDelayed(this, SYNC_INTERVAL_MS)
                }
            }
        }
    }

    fun start(activity: TvMainActivity) {
        if (!TvCastRuntime.connectionEnabled(activity)) return
        hostRef = WeakReference(activity)
        if (running) return
        running = true
        syncing = false
        failures = 0
        lastCommandSeq = 0L
        nextPhoneModeProbeAt = 0L
        main.removeCallbacks(tick)
        main.post(tick)
    }

    fun stop(activity: TvMainActivity? = null) {
        val current = hostRef?.get()
        if (activity != null && current != null && current !== activity) return
        if (!running) return
        running = false
        syncing = false
        modeProbing = false
        nextPhoneModeProbeAt = 0L
        main.removeCallbacks(tick)
        val host = current ?: return
        if (host.isDestroyed) return
        val state = host.remoteStateSnapshot().copy(active = false, updatedAt = System.currentTimeMillis())
        worker.execute {
            runCatching {
                CastClient(host.applicationContext, http).remoteSync(state, lastCommandSeq)
            }
        }
    }

    private fun probePhoneMode(activity: TvMainActivity) {
        if (modeProbing || SystemClock.elapsedRealtime() < nextPhoneModeProbeAt) return
        val endpoint = CastClient(activity.applicationContext, http).endpoint() ?: return
        modeProbing = true
        nextPhoneModeProbeAt = SystemClock.elapsedRealtime() + PHONE_MODE_INTERVAL_MS
        modeWorker.execute {
            val mode = runCatching {
                CastClient(activity.applicationContext, http).probe(endpoint)
            }.getOrNull()
            main.post {
                modeProbing = false
                if (!running || hostRef?.get() !== activity || activity.isDestroyed) return@post
                if (mode != null && TvCastRuntime.applyPhoneMode(activity, mode)) {
                    activity.reloadForPhoneModeChange()
                }
            }
        }
    }
}

private fun TvMainActivity.reloadForPhoneModeChange() {
    if (!onPlaybackPage()) return
    val autoplay = player?.playWhenReady ?: requestedAutoplay
    playEpisode(
        episodeIndex,
        currentPosition(),
        autoplay,
        clearDanmakuOnSwitch = true,
    )
}

private fun TvMainActivity.remoteStateSnapshot(): CastRemoteState {
    val data = detail
    val currentPlayer = player
    val total = data?.episodes?.size ?: 0
    val sync = TvDeviceSyncBridge.snapshot()
    return CastRemoteState(
        active = foreground && onPlaybackPage() && !playError,
        seriesTitle = data?.series?.title.orEmpty(),
        episodeIndex = episodeIndex,
        episodeCount = total,
        positionMs = currentPosition(),
        durationMs = currentPlayer?.let(::playbackDuration) ?: 0L,
        playing = currentPlayer?.isPlaying == true && !sleepStopped,
        decryptEnabled = TvCastRuntime.isEnabled(this),
        decodeEnabled = TvCastRuntime.currentIsHls(),
        quality = playbackMaxQuality,
        speed = currentPlayer?.playbackParameters?.speed ?: library.playbackSpeed,
        decoder = playbackDecoderMode.name.lowercase(),
        danmakuEnabled = library.danmakuMode != DanmakuMode.HIDDEN,
        danmakuMode = library.danmakuMode.storedValue,
        danmakuSpeed = library.danmakuSpeed.storedValue,
        danmakuScale = library.danmakuScale,
        danmakuAlpha = library.danmakuAlpha,
        danmakuAvoidInfo = library.danmakuAvoidPlaybackInfo,
        syncStatus = sync.status,
        syncMessage = sync.message,
        syncAt = sync.at,
        updatedAt = System.currentTimeMillis(),
    )
}

private fun TvMainActivity.applyRemoteCommand(command: CastRemoteCommand) {
    when (command.action) {
        CastRemoteActions.PREVIOUS -> skipEpisode(-1)
        CastRemoteActions.REWIND -> seek(-1, 0)
        CastRemoteActions.PLAY_PAUSE -> togglePlayback()
        CastRemoteActions.FORWARD -> seek(1, 0)
        CastRemoteActions.NEXT -> skipEpisode(1)
        CastRemoteActions.SEEK -> command.value?.toLong()?.let(::seekTo)
        CastRemoteActions.SELECT_EPISODE -> command.index?.let {
            if (it in (detail?.episodes?.indices ?: IntRange.EMPTY)) {
                playEpisode(it, 0L, true, clearDanmakuOnSwitch = true)
            }
        }
        CastRemoteActions.SET_QUALITY -> command.value?.toInt()?.let { value ->
            val target = PlaybackQuality.options.minByOrNull { kotlin.math.abs(it - value) } ?: return
            if (target != playbackMaxQuality) {
                library.maxQuality = target
                playbackCoordinator.onManualQualityChange()
                playEpisode(
                    episodeIndex,
                    currentPosition(),
                    player?.playWhenReady ?: requestedAutoplay,
                )
            }
        }
        CastRemoteActions.SET_SPEED -> command.value?.toFloat()?.let { value ->
            val speed = PlaybackSpeed.normalize(value)
            library.playbackSpeed = speed
            player?.setPlaybackSpeed(speed)
            updatePlaybackText()
        }
        CastRemoteActions.SET_DECODER -> command.value?.toInt()?.let { index ->
            val mode = VideoDecoderMode.entries.getOrNull(index) ?: return
            if (playbackDecoderMode != mode) {
                library.decoderMode = mode
                playbackCoordinator.onManualDecoderChange()
                applyDecoderMode()
            }
        }
        CastRemoteActions.SET_DANMAKU_ENABLED -> command.value?.let { value ->
            val enabled = value != 0.0
            val next = if (enabled && library.danmakuMode == DanmakuMode.HIDDEN) {
                DanmakuMode.DEFAULT
            } else if (!enabled) {
                DanmakuMode.HIDDEN
            } else {
                library.danmakuMode
            }
            library.danmakuMode = next
            danmakuView?.mode = next
            if (next != DanmakuMode.HIDDEN) danmakuView?.requestRedraw()
            updatePlaybackText()
        }
        CastRemoteActions.SET_DANMAKU_MODE -> command.value?.toInt()?.let { index ->
            val next = DanmakuMode.entries.getOrNull(index) ?: return
            library.danmakuMode = next
            danmakuView?.mode = next
            if (next != DanmakuMode.HIDDEN) danmakuView?.requestRedraw()
            updatePlaybackText()
        }
        CastRemoteActions.SET_DANMAKU_SPEED -> command.value?.toInt()?.let { index ->
            val next = DanmakuSpeed.entries.getOrNull(index) ?: return
            library.danmakuSpeed = next
            danmakuView?.speed = next
            updatePlaybackText()
        }
        CastRemoteActions.SET_DANMAKU_SCALE -> command.value?.toFloat()?.let { value ->
            val next = DanmakuStyle.scale(value)
            library.danmakuScale = next
            danmakuView?.textScale = next
        }
        CastRemoteActions.SET_DANMAKU_ALPHA -> command.value?.toFloat()?.let { value ->
            val next = DanmakuStyle.alpha(value)
            library.danmakuAlpha = next
            danmakuView?.textAlpha = next
        }
        CastRemoteActions.SET_DANMAKU_AVOID_INFO -> command.value?.let { value ->
            library.danmakuAvoidPlaybackInfo = value != 0.0
            applyDanmakuTopProtection()
        }
        CastRemoteActions.SYNC_PULL -> {
            val selection = DeviceSyncSelection.fromMask(command.value?.toLong() ?: 0L)
            val mode = if (command.index == 1) DeviceSyncMode.OVERWRITE else DeviceSyncMode.MERGE
            TvDeviceSyncBridge.pullFromPhone(this, selection, mode)
        }
        CastRemoteActions.PLAY_SERIES -> {
            val seriesId = command.seriesId.orEmpty()
            if (seriesId.isNotBlank()) {
                openDirectPlayback(
                    Series(
                        id = seriesId,
                        title = command.title.orEmpty().ifBlank { "电视节目" },
                    ),
                    autoplay = true,
                    episode = command.index,
                    positionMs = command.value?.toLong(),
                )
            }
        }
    }
}
