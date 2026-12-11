// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.player.api.Format
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.Player

/**
 * 当前媒体源与自动切集的生命周期。
 *
 * 这里负责「旧源什么时候失效、新源什么时候进内核」；内核事件路由只消费结果。
 */
internal fun SessionPlaybackPlayer.bindCurrentAfterRemoval() {
    if (mediaItems.isEmpty()) {
        playlist = PlaylistReducer.clear()
        nextQueuedMediaId = null
        pendingSeekTransitionIndex = -1
        disposeStandby()
        runCatching { kernel.stop() }
        resetCurrentSourceState()
        setState(Player.STATE_IDLE)
        closeProxies()
        return
    }
    currentIndex = currentIndex.coerceIn(0, mediaItems.lastIndex)
    val nextCurrent = mediaItems[currentIndex]
    nextQueuedMediaId = null
    pendingSeekTransitionIndex = -1
    applySource(nextCurrent, 0L)
    prepareInternal()
    kernel.setPlayWhenReady(playWhenReadyFlag)
    syncNextSource()
    dispatch {
        it.onMediaItemTransition(nextCurrent, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
    }
}

internal fun SessionPlaybackPlayer.prepareInternal() {
    // GuardedPlayerKernel 的 setSource / prepare 是同步资源型操作：失败会抛异常，
    // 调用方（这里）必须接住并转成会话内错误，否则异常会冒到 Activity 的主线程
    // 调用栈上，直接崩掉播放页。
    try {
        kernel.prepare()
    } catch (problem: Throwable) {
        onHandleError(activeHandle, com.hgtv.star.player.api.KernelError
            .builder(com.hgtv.star.player.api.KernelErrorCode.KERNEL_INTERNAL)
            .stage("prepare")
            .message("prepare 失败：${problem.message.orEmpty()}")
            .cause(problem)
            .build())
    }
}

internal fun SessionPlaybackPlayer.resetRenderedSourceStateForError() {
    resetCurrentSourceState()
}

internal fun SessionPlaybackPlayer.resetCurrentSourceState() {
    prepared = false
    firstFrameSeen = false
    frameMonitor.resetKernelFrameReports()
    durationMs = 0L
    bufferedMs = 0L
    videoWidth = 0
    videoHeight = 0
    videoFormat = Format("", "", "", 0, 0, 0f, 0, 0)
    lastError = null
}

internal fun SessionPlaybackPlayer.applySource(item: MediaItem, startPositionMs: Long) {
    android.util.Log.i(
        "HGTV-PLAYER",
        "applySource media=${item.mediaId} index=$currentIndex size=${mediaItems.size} " +
            "at=$startPositionMs",
    )
    nextQueuedMediaId = null
    disposeStandby()
    // 上一条路径（advanceNext fallback / seekTo 重建 / 换剧）可能已经把下一集
    // 排进内核（setNextSource）。重建源之前必须显式清掉，否则内核会在后台
    // 继续消费残留源的带宽，某些内核还会在当前集播完后跳到残留项——
    // 用户看到的就是「切集后流量翻倍」或「自动连播跳集」。
    // GuardedPlayerKernel.call 已吞异常；runCatching 只兜住未走护栏的直连内核。
    runCatching { kernel.clearNextSource() }
    runCatching { kernel.stop() }
    closeProxies()
    firstFrameSeen = false
    frameMonitor.resetKernelFrameReports()
    durationMs = 0L
    bufferedMs = 0L
    videoWidth = 0
    videoHeight = 0
    lastError = null
    prepared = false
    try {
        kernel.setSource(buildSource(item, startPositionMs))
    } catch (problem: Throwable) {
        onHandleError(activeHandle, com.hgtv.star.player.api.KernelError
            .builder(com.hgtv.star.player.api.KernelErrorCode.KERNEL_INTERNAL)
            .stage("set_source")
            .message("setSource 失败：${problem.message.orEmpty()}")
            .cause(problem)
            .build())
        return
    }
    setState(Player.STATE_IDLE)
}

internal fun SessionPlaybackPlayer.onEnded() {
    if (repeatMode == Player.REPEAT_MODE_ONE && mediaItems.isNotEmpty()) {
        // Exo/Media3 自己处理 looping；System/IJK/MPV 可能丢掉 prepare 前的标志，
        // 或者内核仍然上报 ENDED。会话层这里是最后一道兜底：有下一集也不推进。
        val current = mediaItems[currentIndex]
        applySource(current, 0L)
        prepareInternal()
        kernel.setPlayWhenReady(true)
        return
    }
    // REPEAT_MODE_ALL：播到最后一集后回卷到第一集，而不是停在 ENDED。
    // 内核只支持 setLooping(REPEAT_ONE)，ALL 传下去会被静默当 OFF，
    // 会话层是唯一能实现回卷的位置。
    if (currentIndex + 1 < mediaItems.size ||
        (repeatMode == Player.REPEAT_MODE_ALL && mediaItems.isNotEmpty())
    ) {
        val textureStandbyReady = useHostDualSeamless &&
            standbySurfaceHost != null &&
            seamless.standbyHandle != null &&
            seamless.standbySurface != null
        val listener = seamlessFrameListener
        if (listener != null && playWhenReadyFlag && !textureStandbyReady) {
            if (pendingAdvance) return
            pendingAdvance = true
            var advanced = false
            val proceed = {
                if (!advanced) {
                    advanced = true
                    if (pendingAdvance) {
                        pendingAdvance = false
                        advanceNext()
                    }
                }
            }
            main.postDelayed(proceed, 600L)
            listener.onBeforeSeamlessAdvance(proceed)
            return
        }
        advanceNext()
        return
    }
    if (repeatMode == Player.REPEAT_MODE_ONE) {
        applySource(mediaItems[currentIndex], 0L)
        prepareInternal()
        kernel.setPlayWhenReady(true)
        return
    }
    setState(Player.STATE_ENDED)
    dispatch { it.onIsPlayingChanged(false) }
}

internal fun SessionPlaybackPlayer.advanceNext() {
    val nextIndex = when {
        currentIndex + 1 < mediaItems.size -> currentIndex + 1
        repeatMode == Player.REPEAT_MODE_ALL && mediaItems.isNotEmpty() -> 0
        else -> return
    }
    if (useHostDualSeamless) {
        if (promoteStandbyIfReady(Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)) return
    } else if (kernel.supportsSeamlessNext()) {
        syncNextSource()
        if (runCatching { kernel.advanceToNext() }.getOrDefault(false)) return
    }
    currentIndex = nextIndex
    applySource(mediaItems[nextIndex], 0L)
    prepareInternal()
    kernel.setPlayWhenReady(playWhenReadyFlag)
    syncNextSource()
    dispatch {
        it.onMediaItemTransition(
            mediaItems[nextIndex],
            Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
        )
    }
}
