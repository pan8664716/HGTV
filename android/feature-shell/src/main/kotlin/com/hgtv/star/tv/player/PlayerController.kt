// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import com.hgtv.star.shell.BuildConfig
import com.hgtv.star.shared.player.uiKernel
import com.hgtv.star.shared.content.uiContent
import com.hgtv.star.shared.ui.UiText
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.view.*
import android.widget.*
import android.text.TextUtils
import com.hgtv.star.player.api.AudioAttributes
import com.hgtv.star.player.api.C
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.PlaybackException
import com.hgtv.star.player.api.PlaybackParameters
import com.hgtv.star.player.api.Player
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.player.api.AnalyticsListener
import com.hgtv.star.shared.player.ui.PlaybackView
import com.hgtv.star.core.*
import com.hgtv.star.shared.compat.setVectorIcon
import com.hgtv.star.shared.compat.lowEndTv
import com.hgtv.star.shared.media.DanmakuView
import com.hgtv.star.player.api.PlayerKernelCapabilities
import com.hgtv.star.shared.player.PlayerKernels
import com.hgtv.star.tv.SeekIndicator
import com.hgtv.star.tv.TvStyle
import com.hgtv.star.shared.data.PlaybackCapability
import com.hgtv.star.shared.architecture.danmaku
import com.hgtv.star.shared.architecture.player
import com.hgtv.star.shared.debug.Diagnostics
import com.hgtv.star.shared.debug.DebugFaults
import com.hgtv.star.shared.debug.PlaybackStartupTrace
import com.hgtv.star.shared.debug.StartupBudgets
import com.hgtv.star.shared.debug.StartupDeferredTasks
import com.hgtv.star.shell.R
import com.hgtv.star.shared.player.session.PlaybackBinding
import com.hgtv.star.tv.player.teardownPlaybackResources
import com.hgtv.star.tv.player.preparePlaybackUi
import com.hgtv.star.tv.player.preparePlaybackSession
import com.hgtv.star.tv.player.launchPlaybackSource
import com.hgtv.star.tv.player.TvPlaybackSourceLaunchInput

// 本文件是从 TvMainActivity.kt 拆出来的「播放内核：起播、切集、弹幕加载」这一块。
// 这些成员仍然属于 TvMainActivity，只是以扩展成员（TvMainActivity.xxx）的形式放在这里，
// 逻辑与拆之前逐行一致；改这里等于改 Activity 本体。

fun TvMainActivity.loadDanmaku(
    episodeId: String,
    seriesId: String,
    platformId: String = detail?.series?.platformId?.ifBlank {
        uiContent.activeSourceId()
    } ?: uiContent.activeSourceId(),
    clearOnSwitch: Boolean = false,
) {
    // 加载内核在 `:shared`（`DanmakuLoader`）：手机播放页与手机信息流用的是同一份，
    // 三处「同一集不重拉 / 旧回包丢弃 / 隐藏时不发请求」的规则只写一次。
    // 主动换集要立刻停住旧弹幕：旧弹幕时钟还在走，用户会看到"上一集弹幕又跑一下"。
    if(clearOnSwitch) danmakuLoader.clear()
    val currentPlayer=player
    val sameMedia=currentPlayer?.currentMediaItem?.mediaId==episodeId
    // 无缝换集 / 接手正在播的实例：播放器已经在这一集上出过画面，不会再回调首帧。
    val pictureAlreadyUp=sameMedia && currentPlayer?.playbackState==Player.STATE_READY
    // 换集时上一集的首帧时间不能算到这一集头上；否则下面会把旧帧当成新集已出帧。
    if(clearOnSwitch && !sameMedia) PlaybackDiag.lastFrameAt=0L
    // **不再等首帧再发请求**：请求是网络 + IO，不占渲染主线程；等首帧才开始，
    // 等于把网络往返整个压到画面出来之后，用户看到的是「视频播了，弹幕还没影」。
    // 真正的闸门在 DanmakuView 里：数据先挂起，视频出首帧才铺开。
    danmakuLoader.load(
        episodeId,
        seriesId,
        platformId = platformId,
        clearOnSwitch=clearOnSwitch,
        pictureAlreadyUp=pictureAlreadyUp,
    )
    // 同一集重进 / 换清晰度时画面可能早就出帧了，不会再有 onRenderedFirstFrame；
    // 这里补一次放行，避免首批弹幕一直挂在闸门后面等用户拖进度条。
    if(currentPlayer!=null && currentPlayer.playbackState==Player.STATE_READY &&
        (PlaybackDiag.lastFrameAt>0L || pictureAlreadyUp) && (sameMedia || !clearOnSwitch)
    ) {
        danmakuLoader.onFrameRendered(currentPlayer.currentPosition)
        syncDanmakuClock()
    }
}

/**
 * 推荐页的相邻详情、批量模型和补页都等真正的首帧。
 *
 * READY 只表示轨道已经解出来；在低配电视上它可能比画面早几百毫秒。
 * [StartupDeferredTasks.scheduleLatestOnMain] 同时提供首帧前等待、首帧后执行和
 * 无首帧时的兜底；页面用本轮标记保证 READY 与真正首帧回调只执行一次，换剧后重置。
 */
internal fun TvMainActivity.scheduleRecommendAfterFirstFrame() {
    if(recommendAfterFirstFrameScheduled) return
    recommendAfterFirstFrameScheduled=true
    StartupDeferredTasks.scheduleLatestOnMain(
        "recommend.afterFirstFrame-${System.identityHashCode(this)}",
        30_000L,
    ) {
        main.post {
            if(isDestroyed || screen!="recommend") return@post
            scheduleRecommendPreload(slideCache.firstFrameDelay(),"first-frame")
            scheduleRecommendDwell()
            main.postDelayed({
                if(!isDestroyed && screen=="recommend") prefetchRecommendBatchModels()
            },if(runCatching { lowEndTv() }.getOrDefault(true)) 8_000L else RECOMMEND_BATCH_MODEL_DELAY_MS)
            fireRecommendFeed()
        }
    }
}

fun TvMainActivity.playEpisode(
    index: Int,
    position: Long=0,
    autoplay: Boolean=true,
    recovering: Boolean=false,
    prepared: RemoteVideo?=null,
    keepMedia: Boolean=false,
    clearDanmakuOnSwitch: Boolean=false,
    direct: Boolean=true,
) {
    val data=detail ?: return
    // 先记下这一轮要用的用户内核：起播要经过取地址，期间 tick 不能因为
    // 「设置还没落到 builtPlayerKernel」再触发一次重建。
    appliedUserKernelId=effectivePlayerKernel().id
    // 手动换集 / 换清晰度 / 换解码方式：上一集的无感盖层不能带进新一轮起播。
    cancelSeamlessAdvance()
    clearSeamlessFrame()
    val directRequest=direct && !recovering
    if(!recovering) hostSwitchPending=false
    // 用户主动换集 / 手动重来会开启新一轮起播；上一轮排着的自动重试必须先作废。
    // 已经进入取地址阶段的旧请求由下面的 work() 统一 cancelWork() 取消。
    if(!recovering) cancelRecovery()
    nextSeasonFinishedFor=""
    val playbackStarted=android.os.SystemClock.elapsedRealtime()
    // 换了一部剧：上一次的降级结论（有效上限 / 预算 / 手动建议）与提示去重全部作废——
    // 那是「上一部片在这台机器上放不了」的结论，与这一部无关。
    //
    // 判据按**剧**而不是按「有没有重建播放层」：同一部剧换集、换清晰度、重试、换解码方式
    // 都要沿用已经降下来的上限（否则每次重来都先撞一次 1080，白付一次失败）。
    // 进这个函数之前是不是**已经在播这一部**。
    //
    // 用来区分「首次进正片」和「正片内部换集」：
    // * 首次进正片：下层可能是详情页 / 推荐页，必须用封面或黑场盖住旧帧；
    // * 正片内部换集：同一部剧的画面应当连续，盖一层「换台黑」再淡出，
    //   用户读到的就是「选集先黑一下屏」。
    val sameSeriesEntry=sessionSeriesId==data.series.id
    if(!sameSeriesEntry) {
        sessionSeriesId=data.series.id
        playbackSessionState.onUserManualChange()
        playbackToasts.clear()
    }
    // 推荐页也用这套播放内核：进来时记下「当前是不是推荐」，下面写 `screen` 时原样还回去，
    // 否则一换剧就变成正式播放（返回键会去详情页、上下键会变成选集）。
    val recommendEntry=screen=="recommend"
    // 从详情页 / 首页 / 搜索结果进的正片：返回键回原来的页面，不是「推荐那条路」。
    // 只有「推荐页确定 / 自动连播」进来的那一次才置位（见 [enterFormalPlayback]）；
    // 在正片内部换集 / 重试 / 换清晰度时 `screen` 已经是 `player`，标记原样保留。
    if(!recommendEntry && screen!="player") playbackFromRecommend=false
    // 设置页改档不会经过 [applyDecoderMode]；进播放前发现实例档位不一致就先放掉。
    releasePlayerForDecoderMismatch()
    // 首帧 EWMA 更新后，下一次起播按新的缓冲档位重建；当前这一集不打断。
    // 推荐流内冻结缓冲档位：这里换作频繁，不能因为 EWMA 跨档而重建整个播放器。
    if(!recommendEntry) releasePlayerForBufferMismatch()
    // `keepMedia`（同档重建）也要保住播放层：这一趟只为把解码器放掉重开，画面 / 弹幕 /
    // 控制层一个都不用换（见 [replayWithPlan]）。它和 `recovering` 是两件事——
    // 后者还包含降档、网络自愈、手动重试，那些真的需要重来一遍。
    val startInput=TvPlaybackStartInput(
        screen=screen,
        sessionSeriesId=sessionSeriesId,
        seriesId=data.series.id,
        requestedIndex=index,
        episodeIds=data.episodes,
        positionMs=position,
        recovering=recovering,
        keepMedia=keepMedia,
        direct=direct,
        queuedEpisodeId=playbackResources.queuedEpisodeId,
        hasPlayer=player!=null,
        hasPlayerView=playerView!=null,
        playError=playError,
        currentVideoReusable=video?.isReusable == true,
    )
    val startPlan=TvPlaybackStartPlanner.resolve(startInput)
    val selectedIndex=startPlan.selectedIndex
    val targetId=startPlan.targetId
    val reuse=startPlan.reuse
    val keep=startPlan.keep
    val fromQueue=startPlan.fromQueue
    val softSwitch=startPlan.softSwitch
    val modelQueue=startPlan.modelQueue
    val resourceHandoff=teardownPlaybackResources(
        plan=startPlan,
        positionMs=position,
        recovering=recovering,
        prepared=prepared,
    )
    val prefetched=resourceHandoff.video
    val claimedHttp=resourceHandoff.http
    val session=preparePlaybackSession(
        plan=startPlan,
        data=data,
        positionMs=position,
        autoplay=autoplay,
        recovering=recovering,
        resources=resourceHandoff,
    )
    preparePlaybackUi(
        plan=startPlan,
        data=data,
        clearDanmakuOnSwitch=clearDanmakuOnSwitch,
    )
    launchPlaybackSource(
        TvPlaybackSourceLaunchInput(
            data=data,
            plan=startPlan,
            session=session,
            positionMs=position,
            autoplay=autoplay,
            prefetched=prefetched,
            playbackStarted=playbackStarted,
        )
    )
}
