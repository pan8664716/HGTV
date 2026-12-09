// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.player.api.PlayerKernelCapabilities
import com.hgtv.star.shared.media.swapMediaItem
import com.hgtv.star.shared.player.uiKernel
import com.hgtv.star.shared.player.ui.SeamlessFrameHold

/** 把已准备好的视频源挂到当前形态对应的 PlaybackView，并安排首帧前的 prepare。 */
internal fun PhonePlayerActivity.attach(
    video: RemoteVideo,
    startAt: Long,
    rebindSurface: Boolean = false,
) {
    remote = video
    if (!currentKernelSupports(video)) {
        if (remote === video) remote = null
        return
    }
    val d = detail
    val episodeIndex = index
    val session = playbackSessionState.sessionId
    val episodeId = d?.episodes?.getOrNull(index).orEmpty()
    setBufferingLabel("正在准备播放内核…")
    PhoneServices.playbackRuntime.playerAsync(this, playbackDecoderMode) { result ->
        if (isFinishing || isDestroyed) {
            return@playerAsync
        }
        if (playbackSessionState.sessionId != session || index != episodeIndex) {
            if (remote === video) runCatching { video.close() }
            return@playerAsync
        }
        val exo = result.getOrElse { problem ->
            handleUnifiedPlaybackFailure(problem, com.hgtv.star.core.RecoveryLayer.PLAYER)
            return@playerAsync
        }
        continueAttach(
            video = video,
            startAt = startAt,
            rebindSurface = rebindSurface,
            session = session,
            detail = d,
            episodeIndex = episodeIndex,
            episodeId = episodeId,
            exo = exo,
        )
    }
}

/** raw / HLS 不满足时直接终止本次 attach，不允许运行中换内核。 */
private fun PhonePlayerActivity.currentKernelSupports(video: RemoteVideo): Boolean {
    val kernelId = PhoneServices.playbackRuntime.desiredKernelId(this, playbackDecoderMode)
    val kernel = PlayerKernel(kernelId, kernelId)
    val needsExo = video.info.raw ||
        (video.info.hls && !uiKernel.supports(this, kernel, PlayerKernelCapabilities.HLS))
    if (!needsExo) return true
    runCatching { video.close() }
    playbackSessionState.release()
    setBufferingLabel("当前内核不支持此片源，请退出后在设置中更换内核")
    toast("当前内核不支持此片源，请退出后在设置中更换内核")
    return false
}

private fun PhonePlayerActivity.continueAttach(
    video: RemoteVideo,
    startAt: Long,
    rebindSurface: Boolean,
    session: Long,
    detail: com.hgtv.star.core.Detail?,
    episodeIndex: Int,
    episodeId: String,
    exo: com.hgtv.star.player.api.PlaybackPlayer,
) {
    holdFirstFrameAspectRatio()
    exo.swapMediaItem(episodeId, video)
    // 新源已经替换整条播放列表：旧的“下一集已排队”标志不能跨到这一集，
    // 否则最后一集片尾会被误判成还有队列项而卡住。
    queuedVideo?.let { runCatching { it.close() } }
    queuedVideo = null
    queuedEpisodeId = ""
    PhoneSession.clearNext()
    SeamlessFrameHold.cancelPendingAdvance(exo)
    playerSeamlessFrameHold.clear()
    exo.setPlaybackSpeed(sessionUserSpeed)
    exo.playWhenReady = true
    attachPlayerListener(exo)
    playerSeamlessFrameHold.bind(exo)
    if (detail != null) {
        PhoneSession.publish(detail, index, video, video.info.quality, PhoneSession.Owner.PLAYER)
    }

    player = exo
    val landscape = playerLandscapeMode
    if (landscape) {
        if (hostPortraitVideoInitialized) hostPortraitVideo.player = null else playerPage.playerView.player = null
        scheduleCurrentLandscapeAttach()
    } else {
        playerLandscapeVideo.player = null
        if (!(playerFeedUnderlay && attachUnderlay())) {
            dropUnderlay()
            PhoneSession.underlayActive = false
            selectPlayerPagerEpisode(index)
            attachCurrentPlayerToPagerPage()
            playerEpisodePager.post {
                if (player === exo && !playerLandscapeMode) {
                    attachCurrentPlayerToPagerPage()
                }
            }
        }
    }
    setBufferingLabel("正在缓冲…")
    syncVideoFrameImpl()
    if (
        player === exo &&
        index == episodeIndex &&
        playbackSessionState.sessionId == session &&
        exo.playbackState == com.hgtv.star.player.api.Player.STATE_IDLE
    ) {
        exo.prepare()
        if (startAt > 0) exo.seekTo(startAt)
    }
    // 媒体源已经挂好，交接结束：之后退到后台就按正常规则暂停。
    PhoneSession.endHandoff()
    syncPlayGlyph()
    syncChips()
    startTicker()
    armPictureWatchdog()
    if (rebindSurface && !playerFeedUnderlay) {
        // 非相邻集切换时，目标页和旧页可能复用同一个进程级播放器。PlaybackView 与
        // PlaybackPlayer 都会把“同一个 player / surface”当成无需重绑，实际输出面却还
        // 停在旧页，表现为一直缓冲。这里显式固定三页映射，并立即补目标集前后两集，
        // 不等待主播放器缓冲到某个阈值后才开始预热。
        reconcilePlayerPagerWindow()
        ensureAdjacentEpisode(index - 1)
        ensureAdjacentEpisode(index + 1)
        android.util.Log.i(
            "HGTV-PHONE",
            "surface rebind queued episode=${episodeIndex + 1}",
        )
        val bound = runCatching { exo.videoSurface }.getOrNull()
        if (bound == null || !bound.isValid) {
            scheduleCurrentPlayerSurfaceRebind(baselineFrameAt = 0L, attempts = 24)
        }
    }
    scheduleAdjacentEpisodeWarmup()

    if (listenerPendingFullscreen) {
        // 画面已经挂上解码器，这时切换全屏不会黑屏。
        root.post { enterPendingFullscreenForListener() }
    }
}
