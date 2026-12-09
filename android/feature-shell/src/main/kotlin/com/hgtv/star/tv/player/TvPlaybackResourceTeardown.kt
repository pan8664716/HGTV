// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.player

import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.player.api.Player
import com.hgtv.star.tv.*

/**
 * 起播前一次资源交接的结果。
 *
 * `video/http` 是本轮要交给当前播放状态的资源；`queuedResource` 只用于保留
 * 原来的「队列命中但片源为空」这一种中间态，避免决策副作用散回主函数。
 */
internal data class TvPlaybackResourceHandoff(
    val video: RemoteVideo?,
    val http: okhttp3.OkHttpClient?,
    val queuedResource: TvPlaybackResource?,
)

/**
 * 新一集开始前，回收旧播放资源并完成预热 / 队列资源交接。
 *
 * 这里只做「资源的所有权与关闭时机」；会话、播放器创建和媒体源应用放在后面的编排层。
 */
internal fun TvMainActivity.teardownPlaybackResources(
    plan: TvPlaybackStartPlan,
    positionMs: Long,
    recovering: Boolean,
    prepared: RemoteVideo?,
): TvPlaybackResourceHandoff {
    val targetId = plan.targetId
    val reuse = plan.reuse
    val keep = plan.keep
    val fromQueue = plan.fromQueue
    val softSwitch = plan.softSwitch
    val recommendEntry = plan.recommendEntry

    val queuedResource = if (fromQueue) playbackResources.takeQueuedIf(targetId) else null
    if (fromQueue) TvCastRuntime.promoteNext()

    val prefetched = when {
        keep -> video
        positionMs != 0L || recovering -> null
        fromQueue -> queuedResource?.video
        else -> prepared ?: preparedNext.take(preparedKeyFor(targetId))
    }
    if (prefetched != null && !keep) TvCastRuntime.promoteNext()
    val claimedHttp = when {
        keep -> playbackHttp
        prefetched == null -> null
        fromQueue -> queuedResource?.http
        prepared != null -> null
        else -> prefetchHttp.also { prefetchHttp = null }
    }
    if (prepared != null && prefetched !== prepared) runCatching { prepared.close() }
    if (softSwitch && prefetched == null) player?.pause()

    // 队列里还挂着别的下一集（换清晰度、跳集）：先摘掉，别让它跟着新源一起进播放器。
    if (!fromQueue) dropQueuedEpisode()
    if (softSwitch || keep) suppressBufferingUi() else restoreBufferingUi()

    // 上一次切集留下的尾巴（正常情况为空：新源出画面时就收掉了，见 [retirePreviousEpisode]）。
    // 这里用强制版：下面马上要整条替换播放列表（setMediaSource / clearMediaItems），
    // 旧项不可能再被读；不强制的话，连续切集会把它顶掉、漏掉一次关闭。
    forceRetirePrevious()
    saveProgress()
    library.flush()
    invalidatePage()
    favoriteMonitor.stop()
    releaseCatalogViews()
    dismissPlaybackMenu()

    if (reuse) {
        cancelRecovery()
        cancelPrefetch()
        tvTools.close()
        episodePanel?.dismiss()
        episodePanel = null
        speedDialog?.dismiss()
        speedDialog = null
        // 错误恢复 / 同档重建才 `stop()`：它卸载媒体、释放 MediaCodec，正是 4001 / 4003 要的。
        //
        // 列表**不清**（同档重建时）：下面 `setMediaSource` 内部第一件事就是
        // `removeMediaSourceHolders(0, size)`（PlaybackPlayer 2.19 `setMediaSourcesInternal`），
        // 显式 `clearMediaItems()` 只是把同一件事做两遍，中间还多一次空列表的 BUFFERING。
        // 其它路径照旧清：那条路上旧项与 `video` 都要一起放掉。
        if (!softSwitch) {
            // 推荐换作在进入这里之前已经 stop + clear，此时播放器为空且已 IDLE。
            // 不再重复走同一条释放链，避免无意义的渲染器状态切换。
            val p = player
            if (p != null && (p.mediaItemCount > 0 || p.playbackState != Player.STATE_IDLE)) {
                p.stop()
                if (!keep && p.mediaItemCount > 0) p.clearMediaItems()
            }
        }
        // 旧一集的视频与传输先记下来：无感切集不当场关（旧源可能还在收尾，当场关会让它读到
        // 一个已经关闭的视频而报错），等新源出画面再收；非无感路径下面紧接着就收掉。
        //
        // 同档重建例外（`keep`）：`video` / `playbackHttp` **还是这一集的**，
        // 记成「旧一集」会被 `forceRetirePrevious()` 当场 `close()`——
        // 索引与首块白读一遍，改法也就白改了。
        if (!keep) {
            playbackResources.retire(video, playbackHttp)
            video = null
            playbackHttp = null
        }
        // 非无感路径刚刚 stop + clearMediaItems，旧项已不可能再被读，直接收。
        if (!softSwitch) forceRetirePrevious()
        else if (prefetched != null) scheduleRetire()
        cancelOverlayAutoHide()
        main.removeCallbacks(seekRunnable)
        pendingSeek = null
    } else {
        // `keepSession=true`：这里**不是**离开播放页，而是**重新起播这一集/这一部**。
        // 会话层（有效上限 / 预算 / 手动建议）必须活着穿过这次重建——
        // `replayWithPlan` 刚写进去的降档上限就在里面，`applyDecoderMode` 写进去的
        // 软解档位也在里面。真正离开播放页（`returnToDetail` / 进推荐页 / 换剧）
        // 走的是不带这个参数的默认值。
        detachPlayerSurface(keepSession = true)
        // 重建播放层会清掉旧的过渡黑场；推荐换作必须在新 Surface 挂上之前重新盖黑，
        // 否则新 Surface 在视频尺寸回调前会先按整屏显示一帧。
        if (recommendEntry) showRecommendCover()
    }

    return TvPlaybackResourceHandoff(prefetched, claimedHttp, queuedResource)
}
