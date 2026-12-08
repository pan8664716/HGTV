// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.core.DetailCache
import com.hgtv.star.core.PlaybackProfile
import com.hgtv.star.core.throwIfV5
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 与电视端同一套「快速划过 / 划走 / 看过」判定。 */
internal fun PhoneFeedView.settleRecommendWatch() {
    val played = runCatching { feedPlayer?.currentPosition ?: 0L }.getOrDefault(0L)
    runCatching { feedRecommendPlayback.settleWatch(played) }
}

internal fun PhoneFeedView.reportRecommendImpression(index: Int) {
    if (index != feedPlayingIndex) return
    val series = feedItems.getOrNull(index) ?: return
    runCatching {
        val exposureSeries=series.copy(
            contentType=series.contentType.takeIf { it>0 }
                ?: feedPlayingDetail?.playback?.contentType
                ?: 0,
        )
        feedRecommendPlayback.reportImpression(exposureSeries)
        feedRecommendPlayback.reportPlayStart(
            series,
            episodeId=feedCurrentEpisodeIds[index].orEmpty(),
            episodeIndex=feedCurrentEpisodeIndex[index] ?: -1,
            positionMs=runCatching { feedPlayer?.currentPosition ?: 0L }.getOrDefault(0L),
            durationMs=runCatching { feedPlayer?.duration ?: 0L }.getOrDefault(0L),
        )
    }
}

/**
 * 推荐页出画面后，用一次批量接口预取 20 个模型：
 * 当前剧下一集 + 后面 19 部不同推荐剧的首集；消耗 10 条后再补下一批。
 */
internal fun PhoneFeedView.scheduleRecommendBatchModels(anchor: Int) {
    if (feedHidden || anchor != feedPlayingIndex) return
    val data = feedPlayingDetail ?: return
    val current = feedCurrentEpisodeIndex[anchor] ?: return
    if (!feedPlaybackBatchState.shouldSchedule(anchor)) return
    val nextId = data.episodes.getOrNull(current + 1).orEmpty()
    val candidates = (anchor + 1 until feedItems.size)
        .mapNotNull(feedItems::getOrNull)
        .filter { it.id != data.series.id }
        .distinctBy { it.id }
        .take(com.hgtv.star.core.AppConfig.Recommend.BATCH_MODEL_SIZE)
    val key = "${data.series.id}:$nextId:${candidates.joinToString(",") { it.id }}"
    if (feedRecommendBatchKey == key && feedRecommendBatchJob?.isActive == true) return
    feedRecommendBatchJob?.cancel()
    feedRecommendBatchKey = key
    val token = feedPlayToken
    val view=this
    feedRecommendBatchJob = feedScope.launch {
        delay(feedFirstFrameDelay())
        if (feedHidden || anchor != feedPlayingIndex || token != feedPlayToken) return@launch
        val models = linkedMapOf<PlaybackProfile, MutableList<String>>()
        fun addModel(id: String, playback: PlaybackProfile) {
            if (id.isBlank()) return
            models.getOrPut(playback) { mutableListOf() }.add(id)
        }
        addModel(nextId, data.playback)
        val target = com.hgtv.star.core.AppConfig.Recommend.BATCH_MODEL_SIZE
        withContext(Dispatchers.IO) {
            val missingDetails=candidates.filter { series ->
                DetailCache.load(series.id, series.platformId)==null
            }.map { it.id }
            if(missingDetails.isNotEmpty()) {
                runCatching {
                    com.hgtv.star.shared.content.ContentService.prefetchDetails(
                        candidates.firstOrNull()?.platformId
                            ?: com.hgtv.star.shared.content.ContentService.activeSourceId(),
                        missingDetails,
                    )
                }
                    .onFailure { it.throwIfV5() }
            }
            for (series in candidates) {
                if (models.values.sumOf { it.size } >= target) break
                val item = runCatching { DetailCache.load(series.id, series.platformId) }.getOrNull()
                    ?: runCatching {
                        com.hgtv.star.shared.content.ContentService.detail(
                            series.platformId, series.id, includeAuthor = false,
                        )
                    }
                        .onFailure { it.throwIfV5() }
                        .getOrNull()
                    ?: continue
                val first = item.episodes.firstOrNull() ?: continue
                if (models.values.none { first in it }) {
                    addModel(first, item.playback)
                }
            }
            models.forEach { (playback, ids) ->
                if (ids.isNotEmpty()) {
                    runCatching {
                        com.hgtv.star.shared.content.ContentService.prefetchModels(
                            sourceId = candidates.firstOrNull()?.platformId
                                ?: com.hgtv.star.shared.content.ContentService.activeSourceId(),
                            episodeIds = ids.distinct(),
                            playbackExtras = mapOf(
                                "contentType" to playback.contentType.toString(),
                                "videoPlatform" to playback.videoPlatform.toString(),
                            ),
                        )
                    }
                }
            }
        }
        if (com.hgtv.star.shared.BuildConfig.DEBUG) {
            android.util.Log.i(
                "HGTV-PHONE",
                "recommend batch models=${models.values.sumOf { it.size }} anchor=$anchor",
            )
        }
        if (feedRecommendBatchKey == key) {
            feedRecommendBatchKey = ""
            feedRecommendBatchJob = null
        }
    }
}
