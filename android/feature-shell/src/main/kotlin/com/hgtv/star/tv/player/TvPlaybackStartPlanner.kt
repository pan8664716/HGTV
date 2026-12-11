// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import com.hgtv.star.core.VideoDecoderMode

/**
 * 起播决策的输入。这里只放“结果决定”需要的事实，不放 Activity 引用。
 */
internal data class TvPlaybackStartInput(
    val screen: String,
    val sessionSeriesId: String,
    val seriesId: String,
    val requestedIndex: Int,
    val episodeIds: List<String>,
    val positionMs: Long,
    val recovering: Boolean,
    val keepMedia: Boolean,
    val direct: Boolean,
    val queuedEpisodeId: String?,
    val hasPlayer: Boolean,
    val hasPlayerView: Boolean,
    val playError: Boolean,
    val currentVideoReusable: Boolean,
    /** 当前实例实际使用的解码方式；null = 还没有播放器实例。 */
    val builtDecoderMode: VideoDecoderMode?,
    /** 本次起播请求的解码方式。 */
    val requestedDecoderMode: VideoDecoderMode,
    /** 当前实例实际使用的内核 id；null = 还没有播放器实例。 */
    val builtKernelId: String?,
    /** 本次起播请求的内核 id。 */
    val requestedKernelId: String,
    /** 当前实例实际使用的缓冲档位；null = 还没有播放器实例或不适用。 */
    val builtBufferProfile: TvBufferProfile?,
    /** 本次起播请求的缓冲档位。 */
    val requestedBufferProfile: TvBufferProfile,
)

/**
 * 一次起播的复用 / 重建 / 队列接管决策。
 *
 * 这些字段必须一起变化：`softSwitch` 依赖 `reuse + keep`，`fromQueue` 依赖目标集，
 * `modelQueue` 依赖推荐入口与 direct。把决策集中在这里，避免它们散在
 * `playEpisode` 的巨型函数里。
 */
internal data class TvPlaybackStartPlan(
    val selectedIndex: Int,
    val targetId: String,
    val recommendEntry: Boolean,
    val sameSeriesEntry: Boolean,
    val directRequest: Boolean,
    val reuse: Boolean,
    val keep: Boolean,
    val fromQueue: Boolean,
    val softSwitch: Boolean,
    val modelQueue: List<String>,
    val resumeAtMs: Long,
    /**
     * 解码方式 / 内核 / 缓冲档位三者任何一个与当前实例不匹配，都必须整台放掉重建。
     * 这个决策由 Planner 统一输出，Activity 只执行释放，不再在 Planner 前做隐式释放。
     */
    val rebuildPlayer: Boolean,
) {
    val holdFirstFrameAspectRatio: Boolean
        get() = (screenIsPlayer || recommendEntry) && reuse && !keep

    val screenIsPlayer: Boolean
        get() = !recommendEntry

    val clearQueuedEpisode: Boolean
        get() = !fromQueue

    val suppressBufferingUi: Boolean
        get() = softSwitch || keep
}

/**
 * `playEpisode` 的纯决策层。
 *
 * 没有 Activity、View、内核或网络依赖；Activity 在拿到 Plan 后只执行副作用和资源交接。
 */
internal object TvPlaybackStartPlanner {
    fun resolve(input: TvPlaybackStartInput): TvPlaybackStartPlan {
        if (input.episodeIds.isEmpty()) {
            throw IllegalArgumentException("episodeIds must not be empty")
        }
        val selectedIndex = input.requestedIndex.coerceIn(0, input.episodeIds.lastIndex)
        val targetId = input.episodeIds[selectedIndex]
        val recommendEntry = input.screen == "recommend"
        val sameSeriesEntry = input.sessionSeriesId == input.seriesId
        val directRequest = input.direct && !input.recovering
        // 推荐流内冻结缓冲档位：EWMA 跨档不能因为预取频繁而重建整个播放器。
        val bufferMismatch = !recommendEntry &&
            input.builtBufferProfile != null &&
            input.builtBufferProfile != input.requestedBufferProfile
        val rebuildPlayer = input.builtDecoderMode != null && (
            input.builtDecoderMode != input.requestedDecoderMode ||
            input.builtKernelId != input.requestedKernelId ||
            bufferMismatch
        )
        val reuse = !rebuildPlayer &&
            (input.screen == "player" || recommendEntry) &&
            input.hasPlayer &&
            input.hasPlayerView &&
            (!input.recovering || input.keepMedia) &&
            !input.playError
        val keep = input.keepMedia && input.currentVideoReusable
        val fromQueue = input.queuedEpisodeId == targetId &&
            input.positionMs == 0L &&
            !input.recovering
        val softSwitch = reuse && !recommendEntry && !keep
        val modelQueue = if (recommendEntry || directRequest) {
            emptyList()
        } else {
            input.episodeIds.drop(selectedIndex + 1).take(5)
        }
        return TvPlaybackStartPlan(
            selectedIndex = selectedIndex,
            targetId = targetId,
            recommendEntry = recommendEntry,
            sameSeriesEntry = sameSeriesEntry,
            directRequest = directRequest,
            reuse = reuse,
            keep = keep,
            fromQueue = fromQueue,
            softSwitch = softSwitch,
            modelQueue = modelQueue,
            resumeAtMs = input.positionMs.coerceAtLeast(0),
            rebuildPlayer = rebuildPlayer,
        )
    }
}
