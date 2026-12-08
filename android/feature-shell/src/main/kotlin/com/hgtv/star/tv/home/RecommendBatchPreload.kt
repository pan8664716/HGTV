// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import com.hgtv.star.shell.BuildConfig
import com.hgtv.star.core.lruPut
import com.hgtv.star.core.libraryKey
import com.hgtv.star.core.DetailCache
import com.hgtv.star.core.PlaybackProfile

/** 相邻一部的详情 / 地址优先；播放模型批量预取晚一点再跑。 */
internal const val RECOMMEND_BATCH_MODEL_DELAY_MS=com.hgtv.star.core.AppConfig.Recommend.BATCH_MODEL_DELAY_MS

/**
 * 把推荐列表里当前这一部**前后相邻的几部**预热起来。
 *
 * 分两步：
 * 1. 详情（分集表）：一部几百毫秒，先取回来放进 [recommendDetails]；
 * 2. 首集播放地址：详情到手后只取地址写入缓存，不解析索引、不读取首块。
 *
 * ## 为什么按方向、而且不止一部
 *
 * 遥控器的节奏是「按住 → 一秒一下」，预热 ±1 就够：每换一部，新邻居刚好被上一次预热覆盖。
 * 手机 / 平板是**一划一部、一秒能划两三部**：只预热 ±1 时，第二下就落在没有预热的条目上，
 * 于是「每一次切换都在等网络」——观感就是「手机上特别卡」。
 * 因此顺序是「正在走的方向两步 → 反方向一步」，在途上限见 [warmRecommendDetail]。
 */
fun TvMainActivity.prefetchRecommendNeighbors(index: Int,direction: Int=recommendPrefetchDir) {
    if(screen!="recommend") return
    // 窗口与派发顺序由 [SlideCacheManager] 决定，这里只按它给的清单取详情和地址。
    applyRecommendPlan(slideCache.neighborWindow(index,slideCache.direction),"window")
}

/** 换剧 / 进正片时作废上一部还没发完的推荐批量预取。 */
fun TvMainActivity.cancelRecommendBatchModels(resetWindow: Boolean = true) {
    recommendBatchJob?.cancel(true)
    recommendBatchJob=null
    recommendBatchKey=""
    if(resetWindow) recommendPlaybackBatchState.reset()
}

/**
 * 推荐页起播后预取 20 个播放模型：
 * 当前剧的下一集 + 后面 19 部不同推荐剧的首集；消耗 10 条后再补下一批。
 */
fun TvMainActivity.prefetchRecommendBatchModels() {
    if(screen!="recommend") return
    if(TvCastRuntime.isEnabled(this)) return
    val data=detail ?: return
    if(!recommendPlaybackBatchState.shouldSchedule(recommendIndex)) return
    val currentNext=data.episodes.getOrNull(episodeIndex+1).orEmpty()
    val candidates=(recommendIndex+1 until recommendItems.size)
        .mapNotNull { recommendItems.getOrNull(it) }
        .filter { it.id!=data.series.id }
        .distinctBy { it.id }
        .take(com.hgtv.star.core.AppConfig.Recommend.BATCH_MODEL_SIZE)
    val key="${data.series.id}:$currentNext:${candidates.joinToString(",") { it.id }}"
    if(recommendBatchKey==key && recommendBatchJob?.isDone==false) return
    recommendBatchJob?.cancel(true)
    recommendBatchKey=key
    // 主线程先取一份详情快照，后台线程不再直接读写这个 LRU。
    val known=buildMap {
        for(series in candidates) recommendDetails[series.libraryKey()]?.let { put(series.libraryKey(),it) }
    }
    recommendBatchJob=recommendWarmWorker.submit {
        val models=linkedMapOf<PlaybackProfile,MutableList<String>>()
        fun addModel(id: String,playback: PlaybackProfile) {
            if(id.isBlank()) return
            models.getOrPut(playback) { mutableListOf() }.add(id)
        }
        addModel(currentNext,data.playback)
        try {
            if(!library.deviceRegistered()) registerDeviceOnce()
            val target=com.hgtv.star.core.AppConfig.Recommend.BATCH_MODEL_SIZE
            val missingDetails=candidates.filter { series ->
                known[series.libraryKey()]==null && DetailCache.load(series.id, series.platformId)==null
            }.map { it.id }
            if(missingDetails.isNotEmpty()) {
                // 批量详情只做后台加速；失败时下面的单条详情仍是兼容兜底。
                runCatching {
                    com.hgtv.star.shared.content.ContentService.prefetchDetails(
                        candidates.firstOrNull()?.platformId ?: com.hgtv.star.shared.content.ContentService.activeSourceId(),
                        missingDetails,
                    )
                }
            }
            for(series in candidates) {
                if(models.values.sumOf { it.size }>=target) break
                val key=series.libraryKey()
                val item=known[key]
                    ?: DetailCache.load(series.id, series.platformId)
                    ?: runCatching {
                        com.hgtv.star.shared.content.ContentService.detail(
                            series.platformId, series.id, includeAuthor = false,
                        )
                    }.getOrNull()
                    ?: continue
                val first=item.episodes.firstOrNull() ?: continue
                if(models.values.none { first in it }) {
                    addModel(first,item.playback)
                }
                if(known[key]==null) {
                    main.post { if(!isDestroyed) recommendDetails.lruPut(RECOMMEND_DETAIL_LIMIT,key,item) }
                }
            }
            models.forEach { (playback,ids) ->
                if(ids.isNotEmpty()) com.hgtv.star.shared.content.ContentService.prefetchModels(
                    sourceId = candidates.firstOrNull()?.platformId
                        ?: com.hgtv.star.shared.content.ContentService.activeSourceId(),
                    episodeIds = ids.distinct(),
                    playbackExtras = mapOf(
                        "contentType" to playback.contentType.toString(),
                        "videoPlatform" to playback.videoPlatform.toString(),
                    ),
                )
            }
            if(BuildConfig.DEBUG) {
                val count=models.values.sumOf { it.size }
                android.util.Log.i("HGTV-PERF","recommend batch models=$count currentNext=${currentNext.isNotEmpty()}")
            }
        } catch(_: Exception) {
            // 批量模型是后台加速，不影响当前推荐起播。
        } finally {
            main.post {
                if(recommendBatchKey==key) {
                    recommendBatchJob=null
                    recommendBatchKey=""
                }
            }
        }
    }
}

/** 正式播放首帧稳定后，用 preload 在后台补当前剧后 6 集。 */
fun TvMainActivity.prefetchFormalBatchModels() {
    if(screen!="player") return
    if(TvCastRuntime.isEnabled(this)) return
    val data=detail ?: return
    // 给 preload 一个更宽窗口；仓库会跳过 player 已缓存的当前 6 集，只补后面的 6 集。
    val ids=data.episodes.drop(episodeIndex+1).take(12)
    if(ids.isEmpty()) return
    val key="${data.series.id}:$episodeIndex:${ids.joinToString(",")}"
    if(formalBatchKey==key && formalBatchJob?.isDone==false) return
    formalBatchJob?.cancel(true)
    formalBatchKey=key
    formalBatchJob=recommendWarmWorker.submit {
        try {
            if(!library.deviceRegistered()) registerDeviceOnce()
            com.hgtv.star.shared.content.ContentService.prefetchModels(
                sourceId = data.series.platformId,
                episodeIds = ids,
                playbackExtras = mapOf(
                    "contentType" to data.playback.contentType.toString(),
                    "videoPlatform" to data.playback.videoPlatform.toString(),
                ),
            )
            if(BuildConfig.DEBUG) android.util.Log.i("HGTV-PERF","formal batch models=${ids.size}")
        } catch(_: Exception) {
            // 批量预取失败时，起播仍可走单集兼容兜底。
        } finally {
            main.post {
                if(formalBatchKey==key) {
                    formalBatchJob=null
                    formalBatchKey=""
                }
            }
        }
    }
}
