// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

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
import com.hgtv.star.shared.lan.DeviceSyncMode
import com.hgtv.star.shared.lan.DeviceSyncSelection
import com.hgtv.star.tv.device.TvDeviceSyncBridge

internal fun TvMainActivity.reloadForPhoneModeChange() {
    if (!onPlaybackPage()) return
    val autoplay = player?.playWhenReady ?: requestedAutoplay
    playEpisode(
        episodeIndex,
        currentPosition(),
        autoplay,
        clearDanmakuOnSwitch = true,
    )
}

internal fun TvMainActivity.remoteStateSnapshot(): CastRemoteState {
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

internal fun TvMainActivity.applyRemoteCommand(command: CastRemoteCommand) {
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
