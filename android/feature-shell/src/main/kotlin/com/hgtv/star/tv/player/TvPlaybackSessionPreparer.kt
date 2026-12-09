// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.player

import com.hgtv.star.core.*
import com.hgtv.star.shell.BuildConfig
import com.hgtv.star.shared.debug.DebugFaults
import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.tv.*

/**
 * 打开一次播放会话，并清空上一集遗留的恢复、诊断和自动连播状态。
 *
 * 必须在资源回收之后调用：`detachPlayerSurface()` 会在资源重建路径里作废旧会话回调。
 */
internal fun TvMainActivity.preparePlaybackSession(
    plan: TvPlaybackStartPlan,
    data: Detail,
    positionMs: Long,
    autoplay: Boolean,
    recovering: Boolean,
    resources: TvPlaybackResourceHandoff,
): Int {
    // 会话号必须在 `detachPlayerSurface()` **之后**取：那条路自己也会自增（作废旧回调），
    // 先取再调会让本次监听器的 `active()` 永远不成立——表现就是首次进播放页
    // 一直「正在缓冲」、进度条拖不动，切一集才恢复。
    //
    // 这一下同时把**状态机**推进到 `PREPARING`（见 `PlaybackMachine`）：会话号、剧集、
    // 起播位置、是否无感切集一次性落地，之后播放器回调只带会话号回来即可。
    val session = playbackCoordinator.open(
        seriesId = detail?.series?.id.orEmpty(),
        episodeId = plan.targetId,
        episodeIndex = episodeIndex,
        resumeAtMs = positionMs.coerceAtLeast(0),
        autoplay = autoplay,
        seamless = plan.softSwitch,
        resetEpisode = !recovering,
    ).toInt()
    playbackHttp = resources.http
    video = resources.video

    autoRecovery = false
    readySince = 0
    lastEpisodeDuration = 0
    advancedAt = 0
    startPosition = positionMs.coerceAtLeast(0)
    requestedAutoplay = autoplay
    if (autoplay) sleepStopped = false
    screen = if (plan.recommendEntry) "recommend" else "player"
    episodeIndex = plan.selectedIndex
    // 诊断现场：换集就重置。之后解码器名 / 视频格式由 [playbackDiagnostics] 填，
    // 失败时 [reportPlaybackFailure] 原样带走——正式包里 `Log.i` 已被 R8 删掉，这里是唯一证据。
    // 调试注入开关只有一处：出帧的三条证据链（Player 监听 / Analytics 监听 / 逐帧心跳）
    // 全都看它（见 [PlaybackDiag.injectedNoFrame]），注入「有声音无画面」才测得准。
    PlaybackDiag.injectedNoFrame = BuildConfig.DEBUG &&
        DebugFaults.mode(this) == DebugFaults.Mode.STALL_FRAME
    // 起播前就确定「本机没有 HEVC 硬解」：**只提示，不改设置**。
    // 需求口径是「优先硬解，不支持硬解时提示用户换成软解」——替用户静默改档，
    // 用户会以为硬解在跑，而软解也放不动时界面上没有任何线索。
    if (playbackDecoderMode == VideoDecoderMode.HARDWARE && !hardwareHevcAvailable) {
        if (playbackToasts.shown("${plan.targetId}:hevc-hw")) {
            runCatching {
                tvTools.toast(UiText.get(com.hgtv.star.shared.R.string.ui_0140))
            }
        }
    }
    // 面板「解码」一栏记**实际生效**的那一档（[playerDecoderMode]）：本机没有视频硬解时
    // 用户设置里的「硬件解码」并没有生效，面板照抄设置会让人以为硬解真的在跑。
    PlaybackDiag.begin(
        session,
        data.series.title,
        plan.targetId,
        plan.selectedIndex,
        data.episodes.size,
        playbackDecoderLabel,
        "${playbackMaxQuality}P",
    )
    panel = false
    playError = false
    playbackReady = false
    quality = ""
    pausedForLifecycle = !autoplay
    // 片源尺寸属于「上一集」：新一集要知道自己的尺寸之后才能决定要不要自动全屏，
    // 不清掉的话第一帧出来之前会沿用上一集的比例（竖屏剧之后接横屏剧会先闪一下裁切）。
    videoWidth = 0
    videoHeight = 0
    player?.playWhenReady = requestedAutoplay
    prefetchAttempts = 0
    prefetchAttemptAt = 0
    // 常亮由状态推导（`autoplay=false` 的续播不该钉住屏幕），见 [syncKeepScreenOn]。
    syncKeepScreenOn()
    return session
}
