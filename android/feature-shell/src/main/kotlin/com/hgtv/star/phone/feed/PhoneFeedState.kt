// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.FeedProgressCache
import com.hgtv.star.core.Series

/**
 * 信息流单部剧的回看状态。
 *
 * 只存在内存与 `FeedProgressCache`，**不写 `Library` 历史**；信息流仍然是
 * 「随便看看」，但池被淘汰、切 tab、进程重建后能回到同一集的同一秒。
 */
internal data class FeedItemState(
    val platformId: String,
    val seriesId: String,
    val episodeId: String,
    val episodeIndex: Int,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
)

private fun stateKey(series: Series): String =
    "${series.platformId.ifBlank { Series.PLATFORM_HONGGUO }}:${series.id}"

private fun FeedItemState.expired(now: Long = System.currentTimeMillis()): Boolean =
    updatedAt <= 0L ||
        now - updatedAt > AppConfig.Recommend.FEED_PROGRESS_TTL_MS

private fun FeedProgressCache.Entry.toItemState() = FeedItemState(
    platformId = platformId,
    seriesId = seriesId,
    episodeId = episodeId,
    episodeIndex = episodeIndex,
    positionMs = positionMs,
    durationMs = durationMs,
    updatedAt = updatedAt,
)

private fun FeedItemState.toCacheEntry() = FeedProgressCache.Entry(
    platformId = platformId,
    seriesId = seriesId,
    episodeId = episodeId,
    episodeIndex = episodeIndex,
    positionMs = positionMs,
    durationMs = durationMs,
    updatedAt = updatedAt,
)

/**
 * 这一部有没有可接的回看状态。
 *
 * 先查内存，再查独立进度缓存；过期或集号对不上都按没有处理。
 */
internal fun PhoneFeedView.feedResumeState(series: Series): FeedItemState? {
    val key = stateKey(series)
    val cached = feedItemStatesSlot[key]
    if (cached != null && !cached.expired()) return cached
    if (cached != null) feedItemStatesSlot.remove(key)
    val disk = FeedProgressCache.load(series.platformId, series.id) ?: return null
    if (disk.seriesId != series.id) return null
    val state = disk.toItemState()
    if (state.expired()) return null
    feedItemStatesSlot[key] = state
    if (com.hgtv.star.shared.BuildConfig.DEBUG) {
        android.util.Log.i(
            "HGTV-PHONE",
            "feed resume hit series=${series.id} episode=${state.episodeId} " +
                "pos=${state.positionMs} age=${System.currentTimeMillis() - state.updatedAt}ms",
        )
    }
    return state
}

/**
 * 把当前这一屏的位置写进内存与回看缓存。
 *
 * [persist] 为 false 时只在内存里更新，落盘由 15 秒节拍控制；换页、隐藏、
 * 回收池槽时必须传 true，否则进程被杀前最后几秒会丢。
 */
internal fun PhoneFeedView.rememberCurrentFeedPosition(
    index: Int = feedPlayingIndex,
    persist: Boolean = false,
) {
    // 正式播放页可能正拿着这台实例在放另一集；这时 currentPosition 不属于
    // 信息流这一屏，写进去就是串集。只在本页真的拥有会话时记。
    if (PhoneSession.owner != PhoneSession.Owner.FEED ||
        !feedSessionBelongsToThisFeed()
    ) return
    if (index < 0 || index !in feedItems.indices) return
    val series = feedItems.getOrNull(index) ?: return
    val player = feedPlayer ?: return
    if (!player.isFeedPlayerAlive()) return
    val position = runCatching { player.currentPosition }.getOrDefault(-1L)
    if (position < 0L) return
    val duration = runCatching { player.duration }.getOrDefault(0L)
    val episodeId = feedCurrentEpisodeIds[index].orEmpty()
    val episodeIndex = feedCurrentEpisodeIndex[index] ?: -1
    if (episodeId.isEmpty() || episodeIndex < 0) return
    feedPooledPlayers[index]?.let { slot ->
        if (slot.player === player) {
            slot.everActivated = true
            slot.lastKnownPosition = position
            slot.lastKnownDuration = duration
        }
    }
    rememberFeedPosition(
        series = series,
        episodeId = episodeId,
        episodeIndex = episodeIndex,
        positionMs = position,
        durationMs = duration,
        persist = persist,
    )
}

internal fun PhoneFeedView.rememberFeedPosition(
    series: Series,
    episodeId: String,
    episodeIndex: Int,
    positionMs: Long,
    durationMs: Long,
    persist: Boolean = true,
) {
    if (series.id.isEmpty() || episodeId.isEmpty() || episodeIndex < 0) return
    val now = System.currentTimeMillis()
    val state = FeedItemState(
        platformId = series.platformId.ifBlank { Series.PLATFORM_HONGGUO },
        seriesId = series.id,
        episodeId = episodeId,
        episodeIndex = episodeIndex,
        positionMs = positionMs.coerceAtLeast(0L),
        durationMs = durationMs.coerceAtLeast(0L),
        updatedAt = now,
    )
    feedItemStatesSlot[stateKey(series)] = state
    trimFeedItemStates()
    val due = persist ||
        now - feedProgressSavedAt >= AppConfig.Playback.PROGRESS_SAVE_INTERVAL_MS
    if (!due) return
    feedProgressSavedAt = now
    FeedProgressCache.save(state.toCacheEntry())
}

private fun PhoneFeedView.trimFeedItemStates() {
    val states = feedItemStatesSlot
    val max = AppConfig.Recommend.FEED_PROGRESS_MAX_ENTRIES.coerceAtLeast(1)
    if (states.size <= max) return
    states.entries
        .sortedBy { it.value.updatedAt }
        .take(states.size - max)
        .map { it.key }
        .forEach(states::remove)
}
