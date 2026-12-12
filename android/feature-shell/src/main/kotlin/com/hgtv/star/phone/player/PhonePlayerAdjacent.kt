// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.os.SystemClock
import android.view.View
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.player.api.Player
import com.hgtv.star.shared.player.ui.PlaybackView
import com.hgtv.star.player.api.VideoSize
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.Detail
import com.hgtv.star.core.PlaybackCache
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.core.VideoFrameMode
import com.hgtv.star.core.toFit
import com.hgtv.star.phone.ui.resizeMode
import com.hgtv.star.shared.media.swapMediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

internal class PhonePlayerAdjacentSlot(
    val index: Int,
    val episodeId: String,
    val remote: RemoteVideo,
    val player: PlaybackPlayer,
) {
    var detail: Detail? = null
    var episodeIndex: Int = index
    var sourcePrepared: Boolean = true
    var firstFrameRendered: Boolean = false
    var preRendering: Boolean = false
    var previewPlaying: Boolean = false
    var preRenderToken: Int = 0
    var preparedAt: Long = 0L
    var listener: Player.Listener? = null
}

internal class PhonePlayerAdjacentState {
    val slots = LinkedHashMap<Int, PhonePlayerAdjacentSlot>()
    val warming = mutableSetOf<Int>()
    var generation = 0
    var detailKey = ""
    var warmRunnable: Runnable? = null
    var warmPreviousRunnable: Runnable? = null
}

private fun adjacentDetailKey(detail: Detail): String =
    "${detail.series.id}:${detail.episodes.hashCode()}"

/**
 * 当前详情变化时让旧的异步预热结果失效。
 *
 * 这里只递增 generation，不直接清槽位：下一季第一集也可能已经预热好，调用方会在
 * 真正取用时再按 series/episode 身份判断，避免把合法的跨季预热误杀。
 */
internal fun PhonePlayerActivity.syncAdjacentDetail(detail: Detail) {
    val key = adjacentDetailKey(detail)
    if (playerAdjacentState.detailKey == key) return
    playerAdjacentState.detailKey = key
    playerAdjacentState.generation++
    playerAdjacentState.warming.clear()
}

internal fun PhonePlayerActivity.adjacentSlotMatches(
    slot: PhonePlayerAdjacentSlot,
    detail: Detail,
    position: Int,
): Boolean {
    if (position !in detail.episodes.indices) return false
    return slot.index == position &&
        slot.episodeIndex == position &&
        slot.episodeId == detail.episodes[position] &&
        slot.detail?.series?.id == detail.series.id
}

/**
 * 取槽位前先按当前详情校验。旧播放页、换季或换剧后留下的槽位不能直接挂到新页面。
 */
internal fun PhonePlayerActivity.releaseStaleAdjacentSlot(
    position: Int,
    detail: Detail,
): Boolean {
    val slot = playerAdjacentState.slots[position] ?: return false
    if (adjacentSlotMatches(slot, detail, position)) return false
    android.util.Log.w(
        "HGTV-PHONE",
        "drop stale adjacent slot episode=${position + 1} " +
            "series=${slot.detail?.series?.id.orEmpty()} expected=${detail.series.id}",
    )
    releaseAdjacentSlot(position)
    return true
}

/**
 * 正式播放页的前后相邻集池。
 *
 * 当前集仍由 Activity 的 `player` 持有；这里只保留前后各一集。主方向下一集会在
 * 对应 ViewPager2 集页的独立 SurfaceView 上静音预渲染首帧，
 * 上一集则保留刚离开的那台播放器，下滑时重新挂回该集 Surface 即可继续。
 */
internal fun PhonePlayerActivity.scheduleAdjacentEpisodeWarmup() {
    if (!playerRootInitialized) return
    playerAdjacentState.warmRunnable?.let(root::removeCallbacks)
    playerAdjacentState.warmPreviousRunnable?.let(root::removeCallbacks)
    val nextTask = Runnable {
        playerAdjacentState.warmRunnable = null
        if (isFinishing || isDestroyed || !playerForeground) return@Runnable
        // 主方向优先：下一次上滑最可能用到，不能被当前 buffer 门槛挡住。
        ensureAdjacentEpisode(index + 1)
    }
    val previousTask = Runnable {
        playerAdjacentState.warmPreviousRunnable = null
        if (isFinishing || isDestroyed || !playerForeground) return@Runnable
        // 上一集让路给当前播放和下一集预热；带宽不足时跳过，等下一次调度。
        val exo = player
        if (exo?.isPlaying == true &&
            exo.bufferedPosition - exo.currentPosition < 1_500L
        ) {
            return@Runnable
        }
        ensureAdjacentEpisode(index - 1)
    }
    playerAdjacentState.warmRunnable = nextTask
    playerAdjacentState.warmPreviousRunnable = previousTask
    // 当前集首帧一到就预热下一集；上一集延后一点，避免同时抢带宽。
    // 首帧还没到（例如 `attach()` 刚挂源）时先等 300ms，避免和当前起播抢带宽；
    // `onRenderedFirstFrame` 会再次调度并把它提前。
    if (player?.hasRenderedFirstFrame() == true) {
        root.post(nextTask)
    } else {
        root.postDelayed(nextTask, 300L)
    }
    root.postDelayed(previousTask, 150L)
}

internal fun PhonePlayerActivity.ensureAdjacentEpisode(target: Int) {
    if (!playerForeground) return
    // MPV 是进程级单实例；相邻集再建一台只会失败并回落到 system。
    if (!PhoneServices.playbackRuntime.supportsConcurrentPlayers(this)) return
    val d = detail ?: return
    syncAdjacentDetail(d)
    if (target !in d.episodes.indices || target == index || abs(target - index) != 1) return
    if (playerAdjacentState.slots.containsKey(target) ||
        !playerAdjacentState.warming.add(target)
    ) return

    val seriesId = d.series.id
    val episodeId = d.episodes[target]
    val quality = playbackMaxQuality
    val anchorIndex = index
    val generation = playerAdjacentState.generation
    scope.launch {
        try {
            val prepared = withContext(Dispatchers.IO) {
                runCatching {
                    val queue = d.episodes.drop(target + 1).take(PhonePlayerActivity.playerModelQueueSize)
                    val info = playbackSource.stream(
                        episodeId,
                        quality,
                        d.playback,
                        queue,
                    )
                    if (target == anchorIndex + 1) {
                        playbackSource.warm(episodeId, info) { it.warm() }
                    } else {
                        playbackSource.prepare(episodeId, info)
                    }
                }.getOrNull()
            } ?: run {
                playerAdjacentState.warming.remove(target)
                return@launch
            }
            if (generation != playerAdjacentState.generation ||
                isFinishing || isDestroyed || detail?.series?.id != seriesId ||
                target !in d.episodes.indices || abs(target - index) != 1
            ) {
                prepared.close()
                playerAdjacentState.warming.remove(target)
                return@launch
            }

            runCatching {
                PhoneServices.playbackRuntime.newPlayerAsync(
                    this@ensureAdjacentEpisode,
                    playbackDecoderMode,
                    handleAudioFocus = false,
                ) { result ->
                    val exo = result.getOrNull()
                    if (exo == null) {
                        prepared.close()
                        playerAdjacentState.warming.remove(target)
                        return@newPlayerAsync
                    }
                    if (generation != playerAdjacentState.generation ||
                        isFinishing || isDestroyed || detail?.series?.id != seriesId ||
                        target !in d.episodes.indices || abs(target - index) != 1
                    ) {
                        prepared.close()
                        runCatching { exo.release() }
                        playerAdjacentState.warming.remove(target)
                        return@newPlayerAsync
                    }

                    exo.swapMediaItem(episodeId, prepared)
                    exo.setPlaybackSpeed(sessionUserSpeed)
                    exo.volume = 0f
                    exo.playWhenReady = false
                    val slot = PhonePlayerAdjacentSlot(target, episodeId, prepared, exo)
                    slot.detail = d
                    slot.episodeIndex = target
                    attachAdjacentPlayerListener(slot)
                    playerAdjacentState.slots[target] = slot
                    trimAdjacentSlots()
                    if (runCatching { exo.prepare() }.isFailure) {
                        releaseAdjacentSlot(target)
                    } else {
                        slot.preparedAt = SystemClock.elapsedRealtime()
                        attachAdjacentToPagerPage(target)
                        if (com.hgtv.star.shared.BuildConfig.DEBUG) {
                            android.util.Log.i(
                                "HGTV-PHONE",
                                "player adjacent ready index=${target + 1} current=${index + 1}",
                            )
                        }
                    }
                    playerAdjacentState.warming.remove(target)
                }
            }.onFailure { problem ->
                prepared.close()
                android.util.Log.w("HGTV-PHONE", "adjacent player creation failed", problem)
                playerAdjacentState.warming.remove(target)
            }
        } finally {
            // newPlayerAsync 回调负责最终释放 warming；这里不再提前清掉，避免回调期间重复建。
        }
    }
}

/**
 * 把下一季第 1 集放进相邻集播放器池。
 *
 * 它没有对应的当前季 ViewPager2 页面，因此只完成取地址、首块和 `prepare`；
 * 片尾激活时再把播放器挂到下一页并切换整页数据集。
 */
internal fun PhonePlayerActivity.ensureNextSeasonEpisode(targetDetail: Detail) {
    if (!playerForeground) return
    if (!PhoneServices.playbackRuntime.supportsConcurrentPlayers(this)) return
    val current = detail ?: return
    syncAdjacentDetail(current)
    if (index != current.episodes.lastIndex) return
    val episodeId = targetDetail.episodes.firstOrNull() ?: return
    val key = current.episodes.size
    if (playerAdjacentState.slots[key]?.detail?.series?.id == targetDetail.series.id) return
    if (!playerAdjacentState.warming.add(key)) return

    val currentSeriesId = current.series.id
    val currentEpisodeCount = current.episodes.size
    val quality = playbackMaxQuality
    val generation = playerAdjacentState.generation
    nextSeasonState.nextSeasonPoolLoading = true
    nextSeasonState.nextSeasonPoolFor = targetDetail.series.id
    scope.launch {
        try {
            val prepared = withContext(Dispatchers.IO) {
                runCatching {
                    val queue = targetDetail.episodes.drop(1).take(PhonePlayerActivity.playerModelQueueSize)
                    val info = playbackSource.stream(
                        episodeId,
                        quality,
                        targetDetail.playback,
                        queue,
                    )
                    playbackSource.warm(episodeId, info) { it.warm() }
                }.getOrNull()
            } ?: run {
                playerAdjacentState.warming.remove(key)
                nextSeasonState.nextSeasonPoolLoading = false
                return@launch
            }
            if (generation != playerAdjacentState.generation ||
                isFinishing || isDestroyed ||
                detail?.series?.id != currentSeriesId ||
                detail?.episodes?.size != currentEpisodeCount ||
                index != currentEpisodeCount - 1
            ) {
                prepared.close()
                playerAdjacentState.warming.remove(key)
                nextSeasonState.nextSeasonPoolLoading = false
                return@launch
            }

            playerAdjacentState.slots[key]?.let { old ->
                playerAdjacentState.slots.remove(key)
                old.listener?.let(old.player::removeListener)
                runCatching { old.player.release() }
                runCatching { old.remote.close() }
            }
            runCatching {
                PhoneServices.playbackRuntime.newPlayerAsync(
                    this@ensureNextSeasonEpisode,
                    playbackDecoderMode,
                    handleAudioFocus = false,
                ) { result ->
                    val exo = result.getOrNull()
                    if (exo == null) {
                        prepared.close()
                        playerAdjacentState.warming.remove(key)
                        nextSeasonState.nextSeasonPoolLoading = false
                        return@newPlayerAsync
                    }
                    if (generation != playerAdjacentState.generation ||
                        isFinishing || isDestroyed ||
                        detail?.series?.id != currentSeriesId ||
                        detail?.episodes?.size != currentEpisodeCount ||
                        index != currentEpisodeCount - 1
                    ) {
                        prepared.close()
                        runCatching { exo.release() }
                        playerAdjacentState.warming.remove(key)
                        nextSeasonState.nextSeasonPoolLoading = false
                        return@newPlayerAsync
                    }

                    exo.swapMediaItem(episodeId, prepared)
                    exo.setPlaybackSpeed(sessionUserSpeed)
                    exo.volume = 0f
                    exo.playWhenReady = false
                    val slot = PhonePlayerAdjacentSlot(key, episodeId, prepared, exo).apply {
                        detail = targetDetail
                        episodeIndex = 0
                    }
                    attachAdjacentPlayerListener(slot)
                    playerAdjacentState.slots[key] = slot
                    if (runCatching { exo.prepare() }.isFailure) {
                        releaseAdjacentSlot(key)
                    } else {
                        slot.preparedAt = SystemClock.elapsedRealtime()
                        android.util.Log.i(
                            "HGTV-PHONE",
                            "next season pooled series=${targetDetail.series.id} episode=${episodeId.takeLast(6)}",
                        )
                        if (nextSeasonState.autoNextSeasonPending &&
                            detail?.episodes?.lastIndex == index
                        ) {
                            activateNextSeasonPool(targetDetail)
                        }
                    }
                    playerAdjacentState.warming.remove(key)
                    nextSeasonState.nextSeasonPoolLoading = false
                }
            }.onFailure { problem ->
                prepared.close()
                android.util.Log.w("HGTV-PHONE", "next season player creation failed", problem)
                playerAdjacentState.warming.remove(key)
                nextSeasonState.nextSeasonPoolLoading = false
            }
        } finally {
            if (nextSeasonState.nextSeasonPoolFor == targetDetail.series.id) {
                // 回调还在路上时保持 loading；回调成功/失败都会收口。
            }
        }
    }
}

internal fun PhonePlayerActivity.releaseNextSeasonPoolSlot() {
    val current = detail ?: return
    val key = current.episodes.size
    val slot = playerAdjacentState.slots[key] ?: return
    if (slot.detail?.series?.id != current.series.id) releaseAdjacentSlot(key)
}

private fun PhonePlayerActivity.attachAdjacentPlayerListener(slot: PhonePlayerAdjacentSlot) {
    if (slot.listener != null) return
    val hook = object : Player.Listener {
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (playerLandscapeMode) return
            val page = playerEpisodePager.pageAt(slot.index) ?: return
            if (page.playerView.player !== slot.player) return
            page.setResizeMode(
                (library?.frameMode ?: VideoFrameMode.FIT)
                    .toFit()
                    .resizeMode()
            )
            page.updateVideoFrame(videoSize.width, videoSize.height)
        }

        override fun onRenderedFirstFrame() {
            slot.firstFrameRendered = true
            slot.preRendering = false
            if (!slot.previewPlaying && (player !== slot.player || index != slot.index)) {
                runCatching { slot.player.pause() }
            }
        }

        override fun onPlayerError(error: com.hgtv.star.player.api.PlaybackException) {
            android.util.Log.w(
                "HGTV-PHONE",
                "adjacent player error episode=${slot.index + 1} ${error.errorCodeName}",
            )
            releaseAdjacentSlot(slot.index)
        }
    }
    slot.listener = hook
    slot.player.addListener(hook)
}

/**
 * 把相邻集播放器挂到它对应的 ViewPager2 页面。
 *
 * 页面由 `offscreenPageLimit=1` 提前创建，因此这里在用户开始滑动之前就能把
 * 独立 `SurfaceView` 与独立 PlaybackPlayer 绑定，并以 0 音量完成首帧预渲染。
 */
internal fun PhonePlayerActivity.attachAdjacentToPagerPage(target: Int) {
    if (playerLandscapeMode) {
        attachAdjacentToLandscapePagerPage(target)
        return
    }
    val d = detail ?: return
    if (target !in d.episodes.indices || target == index) return
    val page = playerEpisodePager.pageAt(target) ?: run {
        ensureAdjacentEpisode(target)
        return
    }
    if (releaseStaleAdjacentSlot(target, d)) {
        ensureAdjacentEpisode(target)
        return
    }
    val slot = playerAdjacentState.slots[target] ?: run {
        ensureAdjacentEpisode(target)
        return
    }
    if (page.playerView.player === slot.player) {
        startAdjacentPreRender(slot)
        if (swipePlaybackPreviewIndex == target) playAdjacentPreview(slot)
        return
    }
    page.danmakuView.clear()
    page.bind(
        d.series,
        "第${target + 1}集",
        watchText = "选集 ${target + 1}/${d.episodes.size}",
    )
    page.setPlaybackLocked(playerControlsLocked)
    page.setChromeVisible(playerChromeVisible)
    page.setResizeMode(
        (library?.frameMode ?: VideoFrameMode.FIT)
            .toFit()
            .resizeMode()
    )
    page.setVideoScale(((library?.videoScale ?: 100f) / 100f).coerceIn(.1f, 1f))
    val width = slot.remote.info.videoWidth.takeIf { it > 0 } ?: 0
    val height = slot.remote.info.videoHeight.takeIf { it > 0 } ?: 0
    if (width > 0 && height > 0) page.updateVideoFrame(width, height)
    page.setVideoSurfaceVisible(true)
    if (page.playerView.player !== slot.player) {
        rebindAdjacentOutput(page.playerView, slot.player)
    }
    val duration = runCatching { slot.player.duration }.getOrDefault(0L)
    val position = runCatching { slot.player.currentPosition }.getOrDefault(0L)
    page.setProgress(if (duration > 0L) position.toFloat() / duration else 0f)
    startAdjacentPreRender(slot)
    if (swipePlaybackPreviewIndex == target) playAdjacentPreview(slot)
}

internal fun PhonePlayerActivity.attachAdjacentToLandscapePagerPage(target: Int) {
    if (!playerLandscapeMode) {
        attachAdjacentToPagerPage(target)
        return
    }
    val d = detail ?: return
    if (target !in d.episodes.indices || target == index) return
    val page = playerLandscapePager.pageAt(target) ?: run {
        ensureAdjacentEpisode(target)
        return
    }
    if (releaseStaleAdjacentSlot(target, d)) {
        ensureAdjacentEpisode(target)
        return
    }
    val slot = playerAdjacentState.slots[target] ?: run {
        ensureAdjacentEpisode(target)
        return
    }
    if (page.video.player === slot.player) {
        startAdjacentPreRender(slot)
        if (swipePlaybackPreviewIndex == target) playAdjacentPreview(slot)
        return
    }
    page.bind(d, target)
    applyDanmakuSettingsToView(page.danmaku)
    attachAdjacentPlayerListener(slot)
    page.setVideoSurfaceVisible(true)
    if (page.video.player !== slot.player) {
        rebindAdjacentOutput(page.video, slot.player)
    }
    startAdjacentPreRender(slot)
    if (swipePlaybackPreviewIndex == target) playAdjacentPreview(slot)
}

private fun PhonePlayerActivity.startAdjacentPreRender(slot: PhonePlayerAdjacentSlot) {
    val d = detail ?: return
    if (releaseStaleAdjacentSlot(slot.index, d)) return
    if (slot.index == index || !slot.sourcePrepared || slot.firstFrameRendered ||
        slot.preRendering || slot.previewPlaying
    ) return
    slot.preRendering = true
    slot.player.volume = 0f
    slot.player.playWhenReady = true
    val token = ++slot.preRenderToken
    root.postDelayed(
        {
            if (playerAdjacentState.slots[slot.index] !== slot ||
                slot.preRenderToken != token || !slot.preRendering ||
                slot.index == index || slot.previewPlaying
            ) return@postDelayed
            slot.preRendering = false
            runCatching { slot.player.pause() }
        },
        AppConfig.Playback.Preload.PHONE_PRE_RENDER_TIMEOUT_MS,
    )
}

internal fun PhonePlayerActivity.startAdjacentSwipePreview(target: Int): Boolean {
    val d = detail ?: return false
    if (releaseStaleAdjacentSlot(target, d)) return false
    val slot = playerAdjacentState.slots[target] ?: return false
    if (playerLandscapeMode) {
        val page = playerLandscapePager.pageAt(target) ?: return false
        if (page.video.player !== slot.player) {
            attachAdjacentToLandscapePagerPage(target)
            return slot.previewPlaying
        }
        if (playerLandscapePager.pageAt(target)?.video?.player !== slot.player) return false
    } else {
        val page = playerEpisodePager.pageAt(target) ?: return false
        if (page.playerView.player !== slot.player) {
            attachAdjacentToPagerPage(target)
            return slot.previewPlaying
        }
        if (playerEpisodePager.pageAt(target)?.playerView?.player !== slot.player) return false
    }
    if (slot.index == index || player === slot.player) return false
    return playAdjacentPreview(slot)
}

private fun PhonePlayerActivity.playAdjacentPreview(slot: PhonePlayerAdjacentSlot): Boolean {
    val d = detail ?: return false
    if (releaseStaleAdjacentSlot(slot.index, d)) return false
    if (slot.index == index || player === slot.player) return false
    // 预览真正开始时才停当前集；目标没准备好时当前集继续出声。
    pauseCurrentForSwipeImpl()
    slot.previewPlaying = true
    slot.preRendering = false
    slot.preRenderToken++
    slot.player.volume = 1f
    PhoneServices.playbackRuntime.enableAudioFocus(slot.player, true)
    slot.player.playWhenReady = true
    return true
}

internal fun PhonePlayerActivity.stopAdjacentSwipePreview(target: Int = swipePlaybackPreviewIndex) {
    if (target < 0) return
    val slot = playerAdjacentState.slots[target] ?: return
    if (player === slot.player) return
    slot.previewPlaying = false
    slot.player.volume = 0f
    slot.player.playWhenReady = false
    runCatching { slot.player.pause() }
    PhoneServices.playbackRuntime.enableAudioFocus(slot.player, false)
}

internal fun PhonePlayerActivity.restoreAdjacentGhostOffscreen() {
    attachAdjacentToPagerPage(index + 1)
}

internal fun PhonePlayerActivity.rebindAdjacentGhostForMode() {
    attachAdjacentToPagerPage(index + 1)
}

internal fun PhonePlayerActivity.hideAdjacentGhost() {
    detachAdjacentGhostOutput()
}

internal fun PhonePlayerActivity.activateAdjacentEpisode(
    target: Int,
    previousPosition: Long,
    previousDuration: Long,
): Boolean {
    val d = detail ?: return false
    if (target !in d.episodes.indices || abs(target - index) != 1) return false
    if (releaseStaleAdjacentSlot(target, d)) return false
    val slot = playerAdjacentState.slots.remove(target) ?: return false
    if (slot.preparedAt <= 0L) {
        playerAdjacentState.slots[target] = slot
        releaseAdjacentSlot(target)
        return false
    }
    val oldPlayer = player ?: return false
    val oldIndex = index
    val oldRemote = remote
    val oldEpisodeId = d.episodes.getOrNull(oldIndex).orEmpty()

    // 正式播放内部换集必须回到本页自己的画面层；继续借推荐页 Surface 会把新集
    // 输出到下层，过渡层/黑快门也会盖错地方。
    if (playerFeedUnderlay) dropUnderlay()
    playerListener?.let(oldPlayer::removeListener)
    playerListener = null
    oldPlayer.playWhenReady = false
    oldPlayer.volume = 0f
    PhoneServices.playbackRuntime.enableAudioFocus(oldPlayer, false)
    runCatching {
        val current = oldPlayer.currentMediaItemIndex.coerceAtLeast(0)
        if (oldPlayer.mediaItemCount > current + 1) {
            oldPlayer.removeMediaItems(current + 1, oldPlayer.mediaItemCount)
        }
    }
    queuedVideo?.let { runCatching { it.close() } }
    queuedVideo = null
    queuedEpisodeId = ""
    PhoneSession.nextQueued = false
    PhoneSession.clearNext()

    if (oldRemote != null && oldEpisodeId.isNotEmpty()) {
        PhonePlayerAdjacentSlot(
            index = oldIndex,
            episodeId = oldEpisodeId,
            remote = oldRemote,
            player = oldPlayer,
        ).also {
            it.detail = d
            it.episodeIndex = oldIndex
            it.firstFrameRendered = false
            it.preparedAt = SystemClock.elapsedRealtime()
            playerAdjacentState.slots[oldIndex] = it
        }
    } else {
        runCatching { oldPlayer.release() }
    }
    silenceAdjacentPlayers(except = oldPlayer)

    slot.listener?.let(slot.player::removeListener)
    slot.listener = null
    val firstFrameOnCurrentSurface = slot.firstFrameRendered
    slot.preRendering = false
    slot.previewPlaying = false
    slot.preRenderToken++
    val sourcePageView = if (firstFrameOnCurrentSurface) {
        if (playerLandscapeMode) {
            playerLandscapePager.pageAt(target)?.video
        } else {
            playerEpisodePager.pageAt(target)?.playerView
        }
    } else {
        null
    }
    var capturedHandoff = false
    if (sourcePageView != null) {
        playerSeamlessFrameHold.captureFromView(sourcePageView) {
            capturedHandoff = true
        }
    }
    PhoneServices.playbackRuntime.activate(slot.player)
    player = slot.player
    remote = slot.remote
    slot.player.setPlaybackSpeed(sessionUserSpeed)
    slot.player.volume = 1f
    PhoneServices.playbackRuntime.enableAudioFocus(slot.player, true)
    slot.player.playWhenReady = true
    listenerLastDuration = previousDuration
    attachCurrentPlayerOutput()
    if (capturedHandoff) {
        root.postDelayed({ if (player === slot.player) playerSeamlessFrameHold.clear() }, 120L)
    }

    queuedVideo = slot.remote
    onAdvanced(
        target,
        completedPrevious = false,
        previousPosition = previousPosition,
        clearDanmakuOnSwitch = true,
        closePreviousRemote = false,
    )
    attachPlayerListener(slot.player)
    runCatching { oldPlayer.pause() }
    if (firstFrameOnCurrentSurface) {
        completeFirstFrameAspectRatio()
        playerDanmakuLoader.onFrameRendered(slot.player.currentPosition)
        syncDanmakuClockNow()
    } else {
        // 不清 `playerBufferingMutedUntil`：换集后播放器必然短暂 BUFFERING，
        // 清掉压制窗口会让「正在缓冲…」盖在还留着的上一帧上——用户看到的就是
        // 「画面明明有了，提示还挂着，然后突然消失」。让无感切集的静默窗口生效。
        // 这一集**已经预渲染过首帧**时也不要挂「正在准备第N集…」：换到新输出面
        // 只是重新出帧，通常一两帧就完成；只有真没预渲染过（要现取地址）才提示。
        setBufferingLabel(
            if (slot.firstFrameRendered) null else "正在准备第${target + 1}集…"
        )
    }
    trimAdjacentSlots()
    android.util.Log.i("HGTV-PHONE", "adjacent activated episode=${target + 1}")
    return true
}

internal fun PhonePlayerActivity.attachCurrentPlayerOutput() {
    val exo = player ?: return
    if (playerLandscapeMode) {
        if (hostPortraitVideoInitialized) hostPortraitVideo.player = null
        scheduleCurrentLandscapeAttach()
    } else {
        if (playerLandscapeVideoInitialized) playerLandscapeVideo.player = null
        attachCurrentPlayerToPagerPage()
    }
}

/**
 * 播放设置变更（解码方式 / 播放内核）后清空相邻集槽位。
 *
 * 槽位播放器构建时烙着当时的 decoderMode / 内核 ID，进程级缓存跨集存活：
 * 不清掉的话，滑到下一集激活的仍是旧配置实例。热身任务一并撤销，避免
 * 清完立刻又被旧配置重建。
 */
internal fun PhonePlayerActivity.releaseAllAdjacentSlotsForRebuild() {
    playerAdjacentState.warmRunnable?.let(root::removeCallbacks)
    playerAdjacentState.warmPreviousRunnable?.let(root::removeCallbacks)
    playerAdjacentState.warmRunnable = null
    playerAdjacentState.warmPreviousRunnable = null
    playerAdjacentState.warming.clear()
    for (target in playerAdjacentState.slots.keys.toList()) {
        releaseAdjacentSlot(target)
    }
}

internal fun PhonePlayerActivity.releaseAdjacentSlot(target: Int) {
    val slot = playerAdjacentState.slots.remove(target) ?: return
    slot.listener?.let(slot.player::removeListener)
    slot.listener = null
    slot.preRendering = false
    slot.previewPlaying = false
    slot.preRenderToken++
    playerEpisodePager.pageAt(target)?.let { page ->
        if (page.playerView.player === slot.player) detachPlayerPagerPage(page)
    }
    playerLandscapePager.pageAt(target)?.let { page ->
        if (page.video.player === slot.player) detachLandscapePagerPage(page)
    }
    runCatching { slot.player.pause() }
    runCatching { slot.player.release() }
    if (PhoneServices.playbackRuntime.peekPlayer() === slot.player) PhoneServices.playbackRuntime.deactivate(slot.player)
    if (slot.remote !== PhoneSession.remote) {
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
            { runCatching { slot.remote.close() } },
            AppConfig.Playback.Preload.PHONE_CLOSE_DELAY_MS,
        )
    }
}

internal fun PhonePlayerActivity.releaseAllAdjacentPlayers() {
    playerAdjacentState.generation++
    playerAdjacentState.warmRunnable?.let(root::removeCallbacks)
    playerAdjacentState.warmRunnable = null
    playerAdjacentState.warmPreviousRunnable?.let(root::removeCallbacks)
    playerAdjacentState.warmPreviousRunnable = null
    playerAdjacentState.warming.clear()
    playerAdjacentState.slots.keys.toList().forEach(::releaseAdjacentSlot)
    hideAdjacentGhost()
}

internal fun PhonePlayerActivity.pauseAdjacentPlayers() {
    playerAdjacentState.generation++
    playerAdjacentState.warming.clear()
    playerAdjacentState.warmRunnable?.let(root::removeCallbacks)
    playerAdjacentState.warmRunnable = null
    playerAdjacentState.warmPreviousRunnable?.let(root::removeCallbacks)
    playerAdjacentState.warmPreviousRunnable = null
    playerAdjacentState.slots.values.forEach { slot ->
        slot.firstFrameRendered = false
        slot.preRendering = false
        slot.previewPlaying = false
        slot.preRenderToken++
        runCatching {
            slot.player.volume = 0f
            slot.player.playWhenReady = false
            slot.player.pause()
        }
        PhoneServices.playbackRuntime.enableAudioFocus(slot.player, false)
    }
    detachAdjacentGhostOutput()
}

internal fun PhonePlayerActivity.reconcileAdjacentSlots() {
    val d = detail ?: return
    syncAdjacentDetail(d)
    if (playerAdjacentState.slots.containsKey(index)) releaseAdjacentSlot(index)
    playerAdjacentState.slots.keys.toList().forEach { position ->
        // `episodes.size` 是下一季第一集的专用槽位，身份由 activateNextSeasonPool 单独校验。
        if (position != d.episodes.size) releaseStaleAdjacentSlot(position, d)
    }
    trimAdjacentSlots()
}

private fun PhonePlayerActivity.trimAdjacentSlots() {
    playerAdjacentState.slots.keys
        .filter { abs(it - index) > 1 }
        .toList()
        .forEach(::releaseAdjacentSlot)
}

private fun PhonePlayerActivity.silenceAdjacentPlayers(except: PlaybackPlayer?) {
    playerAdjacentState.slots.values.forEach { slot ->
        if (slot.player !== except) {
            slot.preRendering = false
            slot.previewPlaying = false
            slot.preRenderToken++
            runCatching {
                slot.player.volume = 0f
                slot.player.playWhenReady = false
                slot.player.pause()
            }
            PhoneServices.playbackRuntime.enableAudioFocus(slot.player, false)
        }
    }
}

internal fun PhonePlayerActivity.detachAdjacentGhostOutput() {
    if (playerEpisodePagerInitialized && !playerLandscapeMode) {
        detachPlayerPagerOutputsExcept(playerPage)
    }
    if (playerLandscapePagerInitialized) {
        detachLandscapePagerOutputsExcept(playerLandscapePager.pageAt(index))
    }
}

private fun detachAdjacentOutput(view: PlaybackView) {
    view.setKeepContentOnPlayerReset(false)
    view.player = null
    view.setKeepContentOnPlayerReset(true)
}

/**
 * 把相邻集的播放器换到这一页上，**不清掉画面**。
 *
 * 早先这里先走 [detachAdjacentOutput]：`keepContentOnPlayerReset=false` 再把
 * `player` 置空，`PlaybackView` 会立刻合上快门——翻页过半时用户看到的就是
 * 一次闪黑，然后才等新实例出首帧。
 *
 * 旧实例还活着时直接换实例即可：`PlaybackView` 会把它从输出面摘掉，但
 * `TextureView` 上最后一帧仍然保留，新实例首帧到达后自然覆盖，中间不黑。
 * 只有旧实例已经 release（播放线程都退了）时才需要先彻底摘掉，否则
 * 往死实例上解绑会抛异常。
 */
private fun rebindAdjacentOutput(view: PlaybackView, player: com.hgtv.star.player.api.PlaybackPlayer) {
    val old = view.player
    if (old is com.hgtv.star.player.api.PlaybackPlayer && !old.isFeedPlayerAlive()) {
        detachAdjacentOutput(view)
    }
    view.player = player
}
