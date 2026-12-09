// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.shared.media.swapMediaItem

internal fun PhoneFeedView.attachImpl(
    index: Int,
    video: RemoteVideo,
    startAt: Long = 0L,
    clearDanmakuOnSwitch: Boolean = false,
) {
    feedAdvancing = false
    val token = feedPlayToken
    val series = feedItems.getOrNull(index) ?: run {
        runCatching { video.close() }
        return
    }
    val episodeIndex = feedCurrentEpisodeIndex[index] ?: 0
    val episodeId = feedCurrentEpisodeIds[index].orEmpty()
    ensurePooledPlayerSlotAsync(index, series.id, episodeId) { result ->
        if (token != feedPlayToken) {
            // 回调晚于下一次起播：释放这一轮刚创建的槽位，媒体源由新一轮接管/关闭。
            result.onSuccess { releasePooledPlayerSlot(index) }
            return@ensurePooledPlayerSlotAsync
        }
        val slot = result.getOrElse { problem ->
            runCatching { video.close() }
            android.util.Log.w("HGTV-PHONE", "feed player creation failed", problem)
            return@ensurePooledPlayerSlotAsync
        }
        slot.detail = feedPlayingDetail
        slot.episodeIndex = episodeIndex
        slot.remote = video
        slot.sourcePrepared = false
        slot.firstFrameRendered = false
        slot.preRendering = false
        slot.previewPlaying = false
        slot.everActivated = true
        slot.startPositionMs = startAt.coerceAtLeast(0L)
        slot.lastKnownPosition = slot.startPositionMs
        val exo = slot.player
        pausePooledPlayersExcept(exo)
        runCatching { exo.volume = 1f }
        PhoneServices.playbackRuntime.enableAudioFocus(exo, true)
        feedPlayerSlot = exo
        runCatching {
            if (exo.mediaItemCount > 1) exo.removeMediaItems(1, exo.mediaItemCount)
        }
        PhoneSession.nextQueued = false
        PhoneSession.clearNext()

        val page = feedPageAt(index)
        if (page != null) {
            attachPageForSurface(
                exo,
                page,
                series,
                episodeIndex,
                forceRebind = false,
                clearDanmakuOnSwitch = clearDanmakuOnSwitch,
                videoInfo = video.info,
            )
        }

            exo.swapMediaItem(episodeId, video)
        slot.sourcePrepared = false
        feedRemoteSlot = video
        val d = feedPlayingDetail
        if (d != null) {
            publishPooledSession(d, episodeIndex, video, video.info.quality)
        }
        exo.setPlaybackSpeed(feedUserSpeed)
        attachFeedListener(exo, index)
        exo.playWhenReady = !feedPaused
        if (
            feedPlayer === exo &&
            feedPlayingIndex == index &&
            token == feedPlayToken
        ) {
            exo.prepare()
            if (startAt > 0) exo.seekTo(startAt)
            slot.sourcePrepared = true
            slot.preparedAt = android.os.SystemClock.elapsedRealtime()
        }
        startProgressTicker()
        trimPooledPlayers(index)
        // 监听器是在播放器可能已经在播之后才挂上的；显式同步一次，宿主不会漏掉常亮。
        notifyPlayStateChangedImpl()
    }
}
