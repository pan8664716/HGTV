// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.player.api.Format
import com.hgtv.star.player.api.KernelError
import com.hgtv.star.player.api.KernelState
import com.hgtv.star.player.api.PlaybackParameters
import com.hgtv.star.player.api.Player
import com.hgtv.star.player.api.VideoSize
import com.hgtv.star.player.host.KernelHandle

/**
 * 内核事件路由。
 *
 * 只允许 active / standby / retiring 三类 handle 中的一个进入状态更新；
 * 过期内核回调必须在这里丢弃，避免旧实例覆盖新内核状态。
 */
internal fun SessionPlaybackPlayer.onHandleStateChanged(source: KernelHandle, state: Int) {
    if (released || source === seamless.retiringHandle) return
    if (source === seamless.standbyHandle) {
        when (state) {
            KernelState.READY -> {
                seamless.standbyReady = true
                seamless.standbyDurationMs = runCatching { source.kernel.getDuration() }
                    .getOrDefault(seamless.standbyDurationMs)
                runCatching { source.kernel.setVolume(volume) }
                runCatching { source.kernel.setSpeed(speed) }
                if (!seamless.pendingStandbySwap) {
                    runCatching { source.kernel.setPlayWhenReady(false) }
                }
            }
            KernelState.ERROR -> disposeStandby()
        }
        return
    }
    if (source !== activeHandle) return
    when (state) {
        KernelState.READY -> {
            prepared = true
            durationMs = runCatching { kernel.getDuration() }.getOrDefault(durationMs)
            pendingSeekBeforePrepare?.let { target ->
                pendingSeekBeforePrepare = null
                runCatching { kernel.seekTo(target) }
            }
            if (playbackState != Player.STATE_READY) setState(Player.STATE_READY)
            kernel.setVolume(volume)
            kernel.setSpeed(speed)
            kernel.setPlayWhenReady(playWhenReadyFlag)
        }
        KernelState.BUFFERING -> {
            if (playbackState != Player.STATE_BUFFERING) setState(Player.STATE_BUFFERING)
        }
        KernelState.ENDED -> {
            if (ignoreEndedAfterStop) {
                ignoreEndedAfterStop = false
            } else {
                onEnded()
            }
        }
        // 具体错误由 onError 上报；这里不再补一条泛化错误，避免页面收到两次。
        // 但无论错误走哪条回调，源级“已可信”状态都必须失效。
        KernelState.ERROR -> resetSourceState()
        else -> {
            if (playbackState != Player.STATE_IDLE) setState(Player.STATE_IDLE)
        }
    }
}

internal fun SessionPlaybackPlayer.onHandlePlayWhenReadyChanged(
    source: KernelHandle,
    playWhenReady: Boolean,
) {
    if (released || source !== activeHandle) return
    playWhenReadyFlag = playWhenReady
    dispatch {
        it.onPlayWhenReadyChanged(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
    }
}

internal fun SessionPlaybackPlayer.onHandleIsPlayingChanged(source: KernelHandle, isPlaying: Boolean) {
    if (released || source !== activeHandle) return
    dispatch { it.onIsPlayingChanged(isPlaying) }
    if (seamless.pendingStandbySwap && isPlaying && seamless.standbyFirstFrameSeen) {
        finishPendingStandbyCommit(commitView = true)
    }
}

internal fun SessionPlaybackPlayer.onHandleVideoSizeChanged(
    source: KernelHandle,
    width: Int,
    height: Int,
) {
    if (released || source === seamless.retiringHandle) return
    if (source === seamless.standbyHandle) {
        if (width > 0 && height > 0) {
            seamless.standbyVideoWidth = width
            seamless.standbyVideoHeight = height
        }
        return
    }
    if (source !== activeHandle) return
    videoWidth = width
    videoHeight = height
    stateSink?.onVideoSizeChanged(width, height)
    val size = VideoSize(width, height)
    dispatch { it.onVideoSizeChanged(size) }
    eventBus.onVideoSizeChanged(size)
}

internal fun SessionPlaybackPlayer.onHandleVideoFormat(
    source: KernelHandle,
    mimeType: String?,
    codecs: String?,
    width: Int,
    height: Int,
    frameRate: Float,
    bitrate: Int,
    rotationDegrees: Int,
) {
    if (released || source === seamless.retiringHandle) return
    val fmt = Format(
        mimeType.orEmpty(),
        codecs.orEmpty(),
        "",
        width,
        height,
        frameRate,
        bitrate,
        rotationDegrees,
    )
    if (source === seamless.standbyHandle) {
        if (width > 0) seamless.standbyVideoWidth = width
        if (height > 0) seamless.standbyVideoHeight = height
        seamless.standbyVideoFormat = fmt
        return
    }
    if (source !== activeHandle) return
    if (width > 0) videoWidth = width
    if (height > 0) videoHeight = height
    videoFormat = fmt
    eventBus.onVideoInputFormatChanged(fmt)
}

internal fun SessionPlaybackPlayer.onHandleVideoDecoderInitialized(
    source: KernelHandle,
    decoderName: String?,
    initializationDurationMs: Long,
) {
    if (released || source === seamless.retiringHandle || decoderName.isNullOrBlank()) return
    if (source === seamless.standbyHandle) {
        seamless.standbyDecoderName = decoderName
        seamless.standbyDecoderInitMs = initializationDurationMs
        return
    }
    if (source !== activeHandle) return
    eventBus.onVideoDecoderInitialized(decoderName, initializationDurationMs)
}

internal fun SessionPlaybackPlayer.onHandleFirstFrameRendered(source: KernelHandle) {
    if (released || source === seamless.retiringHandle) return
    if (source === seamless.standbyHandle) {
        seamless.standbyFirstFrameSeen = true
        return
    }
    if (source !== activeHandle) return
    if (seamless.pendingStandbySwap) {
        finishPendingStandbyCommit(commitView = true)
        return
    }
    if (!firstFrameSeen) {
        firstFrameSeen = true
        dispatch { it.onRenderedFirstFrame() }
        seamlessFrameListener?.onSeamlessFirstFrame()
        eventBus.onRenderedFirstFrame(surfaceCoordinator.surface ?: Any())
    }
    frameMonitor.notifyFrame()
}

internal fun SessionPlaybackPlayer.onHandleVideoFrameRendered(source: KernelHandle) {
    if (released || source === seamless.retiringHandle || source !== activeHandle) return
    if (!firstFrameSeen && !activeHandle.descriptor.behavior().reportsFirstFrame()) {
        if (markFirstFrameSeen()) {
            eventBus.onRenderedFirstFrame(surfaceCoordinator.surface ?: Any())
        }
    }
    frameMonitor.noteKernelFrame()
}

internal fun SessionPlaybackPlayer.onHandleBufferedPositionChanged(
    source: KernelHandle,
    positionMs: Long,
) {
    if (released || source === seamless.retiringHandle) return
    if (source === seamless.standbyHandle) {
        seamless.standbyBufferedMs = positionMs
        return
    }
    if (source !== activeHandle) return
    bufferedMs = positionMs
}

internal fun SessionPlaybackPlayer.onHandlePositionDiscontinuity(source: KernelHandle, positionMs: Long) {
    if (released || source !== activeHandle) return
    dispatch {
        it.onPositionDiscontinuity(
            Player.PositionInfo(null, currentIndex, null, currentIndex, positionMs, positionMs, -1, -1),
            Player.PositionInfo(null, currentIndex, null, currentIndex, positionMs, positionMs, -1, -1),
            Player.DISCONTINUITY_REASON_SEEK,
        )
    }
}

internal fun SessionPlaybackPlayer.onHandleSeamlessTransitionStarting(source: KernelHandle) {
    if (released || source !== activeHandle || !playWhenReadyFlag) return
    // TextureView（手机）原位保留上一帧且连续渲染，不需要主线程 getBitmap() 抢占 GPU；
    // SurfaceView（电视）切流前截一帧定格兜底即可。
    if (standbySurfaceHost != null) return
    seamlessFrameListener?.onBeforeSeamlessAdvance {}
}

internal fun SessionPlaybackPlayer.onHandleMediaItemTransition(source: KernelHandle, mediaId: String) {
    if (released || source !== activeHandle) return
    val index = mediaItems.indexOfFirst { it.mediaId == mediaId }
    if (index < 0) return
    val reason = if (pendingSeekTransitionIndex == index) {
        pendingSeekTransitionIndex = -1
        Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
    } else {
        Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
    }
    currentIndex = index
    nextQueuedMediaId = null
    for (i in 0 until index) {
        closeProxy(mediaItems[i].mediaId)
    }
    durationMs = 0L
    bufferedMs = 0L
    videoWidth = 0
    videoHeight = 0
    videoFormat = Format("", "", "", 0, 0, 0f, 0, 0)
    // transition 后立即回读一次时长：Exo 的自动推进不伴随新的 READY 回调，
    // MPV 在 FILE_LOADED 时时长也已就绪；不回读会让 UI 进度条在
    // transition → 下一次状态回调之间闪一帧 0。getter 内部只在
    // live > 0 时写回 durationMs，内核尚未就绪时保持 0，无副作用。
    getDuration()
    syncNextSource()
    dispatch { it.onMediaItemTransition(mediaItems[index], reason) }
    // 新一集必须等内核真实渲染回调，不能因为上一集 Surface 还热就伪造首帧。
    firstFrameSeen = false
}

internal fun SessionPlaybackPlayer.onHandleSpeedChanged(source: KernelHandle, speed: Float) {
    if (released || source !== activeHandle) return
    // setPlaybackSpeed 已先写 this.speed 并派发一次；内核回执同值时不重复派发，
    // 否则 UI 每次调速收到两条 onPlaybackParametersChanged。回执值不同
    // （内核拒绝/钳制）时仍然采纳内核为真相并派发。
    if (this.speed == speed) return
    this.speed = speed
    dispatch { it.onPlaybackParametersChanged(PlaybackParameters(speed)) }
}

internal fun SessionPlaybackPlayer.onHandleAudioSessionId(source: KernelHandle, audioSessionId: Int) {
    if (released || source === seamless.retiringHandle || audioSessionId <= 0) return
    if (source === seamless.standbyHandle) {
        seamless.standbyAudioSessionId = audioSessionId
        return
    }
    if (source !== activeHandle || isTvDevice) return
    audioPolicy.attach(audioSessionId)
}

internal fun SessionPlaybackPlayer.onHandleError(source: KernelHandle, error: KernelError) {
    if (released || source === seamless.retiringHandle) return
    if (source === seamless.standbyHandle) {
        disposeStandby()
        return
    }
    if (source !== activeHandle) return
    // 当前集已经报错：standby、下一集排队和别的集的代理都不该继续跑。
    // 当前集代理保留给恢复路径（applySource / release 会统一关闭）。
    disposeStandby()
    nextQueuedMediaId = null
    pendingSeekTransitionIndex = -1
    mediaItems.forEachIndexed { index, item ->
        if (index != currentIndex) closeProxy(item.mediaId)
    }
    resetSourceState()
    val mapped = toPlaybackException(error, videoFormat)
    lastError = mapped
    stateSink?.onPlaybackFailed(mapped.errorCode(), mapped.canonicalCode())
    setState(Player.STATE_IDLE)
    dispatch { it.onPlayerError(mapped) }
    dispatch { it.onIsPlayingChanged(false) }
}

internal fun SessionPlaybackPlayer.releaseLoudnessEnhancer() {
    audioPolicy.release()
}
