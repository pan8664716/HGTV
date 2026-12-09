// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import android.view.View
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.shared.player.session.PlaybackBinding
import com.hgtv.star.shell.BuildConfig

/**
 * 媒体源应用阶段的上下文。
 *
 * `playEpisode` 在网络任务完成前就已确定这些值；把它们打包，可以让
 * “创建 / 换内核” 与 “绑定播放器 / 挂媒体源” 两段逻辑分开。
 */
internal data class TvPlaybackSourceApplyContext(
    val ticket: Int,
    val session: Int,
    val requestedId: String,
    val positionMs: Long,
    val autoplay: Boolean,
    val recommendEntry: Boolean,
    val prefetched: Boolean,
    val reuse: Boolean,
    val softSwitch: Boolean,
    val playbackStarted: Long,
)

/**
 * 将已准备好的片源挂到播放器。
 *
 * 只做主线程操作：配置播放器、建立稳定监听、冻结首帧比例、挂媒体源、
 * 重新武装起播 / 停帧看门狗。内核不匹配时的旧实例释放仍由调用方负责。
 */
internal fun TvMainActivity.applyEpisodeSource(
    remote: RemoteVideo,
    player: PlaybackPlayer,
    context: TvPlaybackSourceApplyContext,
    stage: (String) -> Unit,
) {
    // 构造后的配置（音频属性 / 诊断监听 / 逐帧心跳）只能在主线程做，且是幂等的：
    // 预热线程那边 post 过来的那次可能还没跑到（见 [configurePlayer]）。
    configurePlayer(player)
    // 复用那条路不重建播放器，也不重建 PlaybackView。推荐换作期间绑定关系保持不动，
    // 只让黑色快门遮住旧内容，等这一部真实首帧后再恢复 keep-content。
    // 这里的 attach 只服务首次进入、重建播放层或解码器换档，正常换作不会走到。
    playerView?.setKeepContentOnPlayerReset(!context.recommendEntry)
    playerView?.visibility = View.VISIBLE
    if (playerView?.player !== player) attachPlayerView(player)
    player.setPlaybackSpeed(library.playbackSpeed)
    stage("player")
    ensureStablePlayerListener(player)

    val bound = PlaybackBinding(
        player = player,
        generation = context.ticket,
        session = context.session,
        mediaId = context.requestedId,
        recommendEntry = context.recommendEntry,
        playbackStarted = context.playbackStarted,
        prefetched = context.prefetched,
        reuse = context.reuse,
    )
    playbackBinding = bound
    playerView?.setFirstFrameAspectRatioAppliedListener {
        if (screen == "recommend") playbackBinding?.let(::revealRecommendWhenReady)
    }

    val source = castMediaItem(remote, context.requestedId)
    // 正式播放换集：PlaybackView 先冻结旧比例，等新首帧真的上屏后再应用新比例。
    if (screen == "player" || screen == "recommend") {
        if (BuildConfig.DEBUG) {
            android.util.Log.i(
                "HGTV-RATIO",
                "sourceSet screen=$screen episode=${episodeIndex + 1} reuse=${context.reuse} " +
                    "soft=${context.softSwitch} view=${playerView?.javaClass?.simpleName} " +
                    "source=${remote.info.videoWidth}x${remote.info.videoHeight}",
            )
        }
        playerView?.holdFirstFrameAspectRatio()
    }

    // 起点一次设定：`setMediaItem(source, startPositionMs)` 内部先摘空旧项、
    // 再按给定位置掩码时间线，等价于「`setMediaItem` + `seekTo`」，少一次
    // `onPositionDiscontinuity`（那条回调会连带刷新媒体会话与弹幕指针）。
    // 旧帧心跳清到 0，并以这一刻作为新片源首帧的下限；否则 READY 兜底可能提前揭黑。
    // 尺寸也在这里重新归零：监听器已经挂上，旧片源的迟到尺寸回调不能算到新片源。
    videoWidth = 0
    videoHeight = 0
    bound.videoSizeReady = false
    bound.firstFrameRendered = false
    PlaybackDiag.lastFrameAt = 0L
    bound.sourceSetAt = android.os.SystemClock.elapsedRealtime()
    if (context.softSwitch && !context.prefetched) scheduleRetire()
    player.setMediaItem(source, context.positionMs.coerceAtLeast(0))
    player.prepare()
    player.playWhenReady = foreground && requestedAutoplay && !pausedForLifecycle
    stage("sourceSet")

    if (BuildConfig.DEBUG && recommendSwitchStartedAt > 0L) {
        android.util.Log.i(
            "HGTV-SWITCH",
            "source-set +${android.os.SystemClock.elapsedRealtime() - recommendSwitchStartedAt}ms " +
                "episode=${episodeIndex + 1}",
        )
    }

    // 起播看门狗：兜住「READY 了但一帧都没出」的黑屏——那条路不抛异常，
    // 进不了 `playerFailure`。
    if (context.autoplay) armPlaybackWatchdog(context.session)
    // 停帧看门狗：起播正常、播着播着不再出帧（自动连播几集后最常见的那种黑屏）。
    armFrameStallWatchdog(context.session)
    syncDanmakuClock()
}
