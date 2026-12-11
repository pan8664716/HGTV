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
import com.hgtv.star.tv.player.resetPlaybackStartContext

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
    if(!recovering) hostSwitchPending=false
    // 用户主动换集 / 手动重来会开启新一轮起播；上一轮排着的自动重试必须先作废。
    // 已经进入取地址阶段的旧请求由下面的 work() 统一 cancelWork() 取消。
    if(!recovering) cancelRecovery()
    nextSeasonFinishedFor=""
    val playbackStarted=android.os.SystemClock.elapsedRealtime()
    // Planner 要看到本轮之前的剧 ID，才能判断这是「换剧」还是「同剧换集 / 换清晰度 / 重试」。
    val sessionSeriesIdBeforeStart=sessionSeriesId
    // 推荐页也用这套播放内核：进来时记下「当前是不是推荐」，下面写 `screen` 时原样还回去，
    // 否则一换剧就变成正式播放（返回键会去详情页、上下键会变成选集）。
    val recommendEntry=screen=="recommend"
    // `keepMedia`（同档重建）也要保住播放层：这一趟只为把解码器放掉重开，画面 / 弹幕 /
    // 控制层一个都不用换（见 [replayWithPlan]）。它和 `recovering` 是两件事——
    // 后者还包含降档、网络自愈、手动重试，那些真的需要重来一遍。
    val startInput=TvPlaybackStartInput(
        screen=screen,
        sessionSeriesId=sessionSeriesIdBeforeStart,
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
        builtDecoderMode=builtPlayerDecoderMode,
        requestedDecoderMode=playbackDecoderMode,
        builtKernelId=builtPlayerKernel?.id,
        requestedKernelId=effectiveEngineKernel().id,
        builtBufferProfile=builtPlayerBufferProfile,
        requestedBufferProfile=resolveTvBufferProfile(),
    )
    val startPlan=TvPlaybackStartPlanner.resolve(startInput)
    // Planner 统一输出 rebuildPlayer：解码 / 内核 / 缓冲档位三者任何一个不匹配，
    // 整台放掉重建。释放放在 Plan 之后做，不再在 Planner 前做隐式释放。
    if(startPlan.rebuildPlayer) {
        releasePlayerForDecoderMismatch()
        releasePlayerForKernelMismatch()
        releasePlayerForBufferMismatch()
    }
    resetPlaybackStartContext(
        data=data,
        plan=startPlan,
    )
    val resourceHandoff=teardownPlaybackResources(
        plan=startPlan,
        positionMs=position,
        recovering=recovering,
        prepared=prepared,
    )
    val prefetched=resourceHandoff.video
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
