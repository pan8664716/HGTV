// SPDX-License-Identifier: GPL-3.0-only
@file:JvmName("MainActivityPlaybackKt")
@file:JvmMultifileClass
package com.hgtv.star.tv

import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.shared.content.uiContent
import com.hgtv.star.shared.compat.hasInternet
import com.hgtv.star.shared.compat.isMeteredConnection

import android.app.Activity
import android.view.*
import android.widget.*
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.PlaybackException
import com.hgtv.star.player.api.Player
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.shared.player.ui.PlaybackView
import com.hgtv.star.core.*
import com.hgtv.star.shared.data.WatchProgress
import com.hgtv.star.shared.data.PlaybackCapability
import com.hgtv.star.shared.data.AppRuntime
import com.hgtv.star.shared.compat.setVectorIcon
import com.hgtv.star.tv.player.PlaybackMenu
import com.hgtv.star.shared.media.MediaSessionHost
import com.hgtv.star.tv.TvDialog
import com.hgtv.star.shared.compat.attachedToWindow
import com.hgtv.star.shared.architecture.network
import com.hgtv.star.shared.debug.NetSpeed
import com.hgtv.star.shell.R
fun TvMainActivity.networkAvailable(): Boolean = connectivity.hasInternet()
/**
 * 网络刚恢复，而起播正卡在「正在获取播放地址…」：把在途那一发作废，按原位置立刻重取。
 *
 * ## 为什么必须由网络回调来推一把
 *
 * 取地址跑在 [work] 的 io 线程上，卡住时界面上一个字都不变，唯一的出口是那一发自己超时。
 * 现场（2026-10-30，小米 TV，1.2.9.1(67)）：**断网 → 按下一集 → 两秒后联网**，
 * 界面停在「正在获取播放地址…」整整 **49.6 秒**——
 * `net POST … failed after 45001ms / InterruptedIOException: timeout`，
 * 而网络其实在第 2 秒就回来了。用户的感受是「网络已经好了，它还在转圈」。
 *
 * 现在有两道闸：
 * 1. 取地址每条实际链接 20 秒超时（见 `ContentRepository.ADDRESS_ATTEMPT_TIMEOUT_MS`）——**兜底**；
 * 2. 这一条：网络恢复的那一刻就把在途那一发作废重来——**不再等兜底**。
 *
 * ## 作废为什么用 `generation++` + [cancelWork]
 *
 * [work] 的两个回调都按提交那一刻的 `generation` 丢弃结果，因此旧那一发晚回来的
 * 成功 / 失败都不会再落到界面上。失败尤其不能落：那会把一次「用户什么都没做」的等待
 * 记成一次起播失败，白白烧掉一次自动重试额度（3 次用完就只剩错误页）。
 *
 * 旧那一发的 `finally` 也不会把 [playbackFetching] 抹掉（那里比的是
 * [playbackFetchSeq]，新一发已经把它推走了），所以这一发重取期间下一集预热仍然让路。
 */
fun TvMainActivity.refetchAddressOnNetwork() {
    if(isDestroyed || screen!="player" || !playbackFetching || playError) return
    if(detail==null || !networkAvailable()) return
    android.util.Log.i(
        "HGTV",
        "Network restored while fetching address; refetching episode=${episodeIndex+1} at=${startPosition}ms"
    )
    generation++; cancelWork()
    playEpisode(episodeIndex,startPosition.coerceAtLeast(0),requestedAutoplay,direct=false)
}
fun TvMainActivity.currentPosition(): Long = pendingSeek ?: player?.currentPosition?.takeIf { playbackReady } ?: startPosition
fun TvMainActivity.cancelRecovery() {
    main.removeCallbacks(retryRunnable)
    retryPending=false
    autoRecovery=false
    retryEpisodeId=""
}
fun TvMainActivity.scheduleRecovery() {
    if(!foreground || !playError || !autoRecovery || retryPending) return
    if(!playbackCoordinator.autoRetryAvailable) { autoRecovery=false; playbackText.text=UiText.get(com.hgtv.star.shared.R.string.ui_0082); return }
    if(!networkAvailable()) { playbackText.text=UiText.get(com.hgtv.star.shared.R.string.ui_0206, episodeIndex+1, formatTime(retryPosition)); return }
    val delay=playbackCoordinator.autoRetryDelayMs ?: 0L
    if(delay>0L) {
        retryPending=true
        main.postDelayed(retryRunnable,delay)
        return
    }
    if(playbackCoordinator.consumeAutoRetry()) {
        prepareFreshPlaybackRetry()
        playEpisode(episodeIndex,retryPosition,retryAutoplay,recovering=true)
    }
}
/**
 * 这次失败落在**哪条轨**上。
 *
 * 判断本体已经收进 `:shared` 的 [com.hgtv.star.shared.media.PlaybackFailures]：
 * 手机端也要用同一份（音频失败不该被当成「视频能力不足」去降清晰度），
 * 两端各写一份迟早会分叉。这里保留同名函数只是为了不动调用点。
 */
fun playbackMediaKind(problem: Throwable?): MediaKind =
    com.hgtv.star.shared.media.PlaybackFailures.mediaKind(problem)


/**
 * 把这一次失败整理成策略能吃的归因。
 *
 * 档位与编码来自**这一次真正取到的流**（[com.hgtv.star.core.StreamInfo]），不是用户设置：
 * 用户设 1080、CDN 只给 480 时，失败的其实是 480 那条，降档目标也只能从 480 往下找。
 *
 * [failedQueued]：这一次失败属于**队列里那一集**（片尾预热挂进去的下一集）。那时
 * [video] 是当前这一集的流，用它会得出错误的 `currentQuality` 与 `available`，
 * 于是降档从错误的一档开始、还可能把「当前这一档其实没问题」的结论压进会话层。
 * 判据与 [playerFailure] 里那段队列分支同源，调用方在 `dropQueuedEpisode()` **之前**
 * 把那一份 `StreamInfo` 抄出来传进来。
 */
fun TvMainActivity.playbackAttribution(
    problem: Throwable?,
    code: Int,
    failedQueued: StreamInfo? = null
): FailureAttribution {
    val info=failedQueued ?: video?.info ?: playbackResources.queuedVideo?.info
    // 归因本体在 `:shared`（手机端同一份）：档位来自这一次真正取到的流，不是用户设置；
    // 解码方式用**实际生效**的那一档（用户可能自己点过「软件解码」）。
    return com.hgtv.star.shared.media.PlaybackFailures.attribution(
        problem=problem,
        code=code,
        info=info,
        fallbackQuality=playbackMaxQuality,
        mode=playerDecoderMode(),
    )
}

/**
 * 用户主动发起的一次**全新尝试**：把按集计的全部额度与账本一起还给这一集。
 *
 * 两半都要还，而且必须**同时**还：
 *
 * * `SessionPlaybackPolicy` 管自动降级（同档重建一次 / 降档两次），
 *   它自己带「归还次数」上限（`MANUAL_RETRY_LIMIT`）；
 * * `PlaybackAttemptLedger` 管自动重试 3 次 / 画面重建一次 / 队列项重开两次，
 *   这三份过去归零条件都挂在 `recovering=false` 上，而错误页那几颗按钮都带
 *   `recovering=true`，所以它们从来不会被还——「立即重试」点下去只是闪回同一句提示。
 *
 * 归还必须是**一次性的**：策略那边拒绝归还（连点第三次）时，这里整体停下。
 * 早先只挡了策略那一半，下面三份照样重置，于是连点按钮可以无限批次地重来。
 */
internal fun TvMainActivity.resetBudgetsForManualRetry() {
    playbackCoordinator.onManualRetry()
}

/**
 * 重试前把这一集所有清晰度的地址与当前索引一起作废。
 *
 * `stream()` 会先命中内存 / 落盘 URL 缓存；不先作废就会拿到同一条失败地址。
 * 预取槽也要清掉，避免又接回失败前准备好的旧流。
 */
internal fun TvMainActivity.prepareFreshPlaybackRetry() {
    val episodeId=detail?.episodes?.getOrNull(episodeIndex)
    val staleInfo=video?.info
    cancelPrefetch()
    if(episodeId!=null) {
        playbackSource.forSeries(detail?.series).invalidate(episodeId, staleInfo)
    } else {
        runCatching { uiContent.clearModelCaches() }
    }
}
/**
 * 从这一集切到**另一集**去重来（片尾没接上 / 队首那一集坏了）。
 *
 * `recovering=true` 的语义只有一条：**同一集的同一次起播重来**，因此它刻意不去清
 * 按集计的额度——那正是「自动降级不会无限循环」的前提。可一旦目标集换了，
 * 这几份不按集做键的账本（自动重试 / 画面重建 / 手动建议 / 队列重开）就全部张冠李戴：
 * 新一集开播时没有任何自动重试机会、画面一停就直接落错误页，错误页上还顶着
 * **上一集**的「请切换为软件解码」。
 *
 * 档位上限（[SessionPlaybackPolicy.effectiveMaxQuality]）**照旧沿用**：那是
 * 「这台机器放不了这一档」的结论，与具体哪一集无关。
 */
private fun TvMainActivity.restartAnotherEpisode(index: Int,at: Long,autoplay: Boolean) {
    // 按**新一集**重来一遍预算；连播链的失败计数不清，避免无限自动推进。
    detail?.episodes?.getOrNull(index)?.let { playbackCoordinator.onEpisodeSwitch(it) }
    playEpisode(index,at,autoplay,recovering=true)
}
/**
 * 执行一次降级重试：**按计划重新起播 + 断点续播**，参数由 [PlaybackRetryPlan] 决定。
 *
 * 两种计划，都只改一件事：
 *
 * * [DegradationKind.SAME_QUALITY_REBUILD]（`maxQuality==null`）：什么参数都不改，只是把
 *   解码器放掉重开。走的是 `keepMedia=true` 那条窄路——**播放层不重建、这一集的
 *   `RemoteVideo` 原地留着**，所以地址 / 索引 / 首块都不重取（一次 Range 都不发，
 *   也不重读盘），只剩下「放掉解码器 + 首帧」这一段；
 *   早先它也走 `recovering=true` 的整条重建：摘掉整个播放层重新 inflate、再走一遍取地址
 *   （命中缓存）与 `prepare()`（读盘上的索引 + 首块）——为「重开一颗解码器」付了整页的钱。
 * * [DegradationKind.QUALITY_DOWN]：换一档上限，自然换一条地址（新档位的缓存键本来就是空的）。
 *
 * 「切软解」不在这条路上：那是用户点按钮 → [applyDecoderMode]。
 *
 * 现场先收干净再重来：看门狗、自动重试、预取、队列项都作废——它们都是按**上一次起播**排的，
 * 留着只会在新一次起播时抢解码器或往旧目标上推进。
 */
fun TvMainActivity.replayWithPlan(plan: PlaybackRetryPlan) {
    // 断点位置直接问播放器：出错时 `playbackReady` 可能已被清掉，[currentPosition] 会退回
    // [startPosition]（本集开头），表现为「降级一次就从头播」。播放器在错误态下
    // `currentPosition` 仍然是有效的（它就是失败那一刻的位置），取它更准。
    val live=runCatching { player?.currentPosition ?: -1L }.getOrDefault(-1L)
    val at=(if(live>0) live else currentPosition()).coerceAtLeast(0)
    val play=requestedAutoplay && !sleepStopped
    // 上限先落进会话层，再记留痕：`noteDegrade` 会打出 `cap=`，那一刻读到的必须已经是**新的**上限。
    playbackCoordinator.applyRetryPlan(plan)
    // 提示一次就够：同一个 (集, 理由, 目标档位) 在一次播放里只弹一条（见 `ToastDeduper`）。
    //
    // 键里**必须**带目标档位：1080 → 720 与 720 → 480 是同一次播放里连着发生的两次降档，
    // 早先两处共用一个「集 + 理由」的键，第二次被去重吞掉——用户眼前是「已降为 720P」，
    // 实际放的是 480，于是「清晰度自己变低了」这条反馈永远查不出来。
    plan.toast?.let { text ->
        val key="${detail?.episodes?.getOrNull(episodeIndex) ?: episodeIndex}:${plan.reason}:${plan.maxQuality ?: 0}"
        if(playbackToasts.shown(key)) runCatching { tvTools.toast(text) }
    }
    // 降级本身必须留痕（见 [noteDegrade]）：本集被标成「这一次起播失败过」，于是真的出画面时
    // `PlaybackDiag.takeRecovered()` 能记下一条「救回来了」的正样本。
    // 早先这条路直接 return、什么标记都不留，于是「降级救回率」永远是 0 条样本——
    // `QUALITY_DOWN_LIMIT` 够不够、`softwareQuality` 的 720 是保守还是过头，全都无从校准。
    noteDegrade(plan)
    disarmPlaybackWatchdog(); disarmFrameStallWatchdog()
    cancelRecovery(); cancelPrefetch(); dropQueuedEpisode()
    restoreBufferingUi(); retirePreviousEpisode()
    // 降档**不**去 `forgetStream`：地址按「集 + 上限 + device_level」做键，上限一变就是
    // 另一个键、必然重取一条新地址，旧那条留着下次切回高档还能用。
    // 早先这里无条件清一次，清的是**新**上限那个（原本就空的）键，什么也没删掉，
    // 代价却是 `forgetStream` 尾部把 `video_model` 缓存一起打掉——
    // 白付一次 500~1100ms 的 POST，而坏的东西明明是本机解码器，与身份无关。
    // 同档重建走窄路（`keepMedia`）：视图与这一集的 `RemoteVideo` 原地留着，
    // 只 `stop()` 放掉解码器。降档必须回到整条重建——上限变了就是另一条地址、
    // 另一份索引，留着的这一份用不上。
    playEpisode(episodeIndex,at,play,recovering=true,keepMedia=plan.maxQuality==null)
}

fun TvMainActivity.playerFailure(problem: Throwable) {
    handleUnifiedPlaybackFailure(problem, RecoveryLayer.PLAYER)
}

/**
 * 插件内核在播放期失败时切回内置 Exo，只切一次。
 *
 * 与手机端同一条判据（[com.hgtv.star.shared.player.session.KernelFallback]）：
 * 解码器全灭 / 插件内部异常 / 插件打开片源超时，继续在原内核上降档只会重复同一张
 * 错误页。网络、地址、容器类错误不换内核。
 */
private fun TvMainActivity.tryFallbackToBuiltInKernel(problem: Throwable): Boolean {
    val id=builtPlayerKernel?.id ?: return false
    val error=problem as? PlaybackException
    if(!com.hgtv.star.shared.player.session.KernelFallback.shouldFallBackToBuiltIn(
            id,error,kernelFallbackUsed)) return false
    kernelFallbackUsed=true
    // 与正常失败路径共用同一个去重窗：重建期间旧监听再报一次也不会多弹一张卡。
    failureHandledSession=playbackSession
    failureHandledEpisode=detail?.episodes?.getOrNull(episodeIndex).orEmpty()
    failureHandledAt=android.os.SystemClock.elapsedRealtime()
    val at=runCatching { player?.currentPosition ?: startPosition }.getOrDefault(startPosition)
        .coerceAtLeast(0)
    android.util.Log.i(
        "HGTV-RECOVER",
        "kernel $id failed (${error?.canonicalCode()}); fallback to built-in exo",
    )
    // 引擎锁不允许错误恢复自动换内核；只能停在当前内核并提示用户显式终止会话。
    showPassivePlaybackHint(
        message="当前播放内核异常，请退出播放后在设置中更换内核",
        onRetry={ clearPassivePlaybackHint() },
    )
    return true
}

/**
 * 两端共用的失败入口在电视端的执行适配。
 *
 * 所有动作顺序、错误码分类和每层 3 次额度都在 `:core` 的
 * [UnifiedPlaybackRecoveryPolicy]；这里只做 TV 的播放器 / Surface / CDN 操作。
 */
fun TvMainActivity.handleUnifiedPlaybackFailure(problem: Throwable, layer: RecoveryLayer) {
    if(isDestroyed) return
    if(layer==RecoveryLayer.PLAYER && tryFallbackToBuiltInKernel(problem)) return
    // 出错时上一集的最后一帧盖层必须立刻撤掉：错误页要能看见，且不能挡住重试后的画面。
    cancelSeamlessAdvance()
    clearSeamlessFrame()
    val now=android.os.SystemClock.elapsedRealtime()
    val currentEpisode=detail?.episodes?.getOrNull(episodeIndex).orEmpty()
    if(layer==RecoveryLayer.PLAYER &&
        failureHandledSession==playbackSession &&
        failureHandledEpisode==currentEpisode &&
        now-failureHandledAt in 0..1500 &&
        player?.playbackState!=Player.STATE_READY &&
        player?.playbackState!=Player.STATE_BUFFERING
    ) return
    if(layer==RecoveryLayer.PLAYER) {
        failureHandledSession=playbackSession
        failureHandledEpisode=currentEpisode
        failureHandledAt=now
    }
    val queued=playbackResources.queuedEpisodeId!=null
    val duration=player?.duration?.coerceAtLeast(0) ?: 0
    val queuedNearEnd=queued && duration>0 &&
        (player?.currentPosition ?: 0)>=duration-2_000
    val info=if(queued) playbackResources.queuedVideo?.info else video?.info
    val surface=if(screen=="recommend") RecoverySurface.RECOMMEND else RecoverySurface.FORMAL
    val recommendFailures = if (surface == RecoverySurface.RECOMMEND) {
        recommendPlaybackFailures++
        recommendPlaybackFailures
    } else 0
    val request=com.hgtv.star.shared.media.PlaybackFailures.recoveryRequest(
        problem=problem,
        layer=layer,
        surface=surface,
        info=info,
        fallbackQuality=playbackMaxQuality,
        mode=playerDecoderMode(),
        networkAvailable=networkAvailable(),
        queued=queued,
        queuedNearEnd=queuedNearEnd,
        recommendFailures=recommendFailures,
    )
    val decision=playbackCoordinator.decideRecovery(request)
    android.util.Log.i(
        "HGTV-RECOVER",
        "layer=${decision.layer} kind=${decision.kind} action=${decision.action::class.simpleName}"+
            " attempt=${decision.attempt}/${decision.maxAttempts} episode=${episodeIndex+1}"+
            " quality=${request.currentQuality} mode=${request.currentMode}",
    )
    val at=runCatching { player?.currentPosition ?: startPosition }.getOrDefault(startPosition)
        .coerceAtLeast(0)
    val autoplay=requestedAutoplay && !sleepStopped
    when(val action=decision.action) {
        RecoveryAction.RefetchAddress,
        RecoveryAction.RetryPrepare,
        is RecoveryAction.RefetchStream -> {
            if(queued) dropQueuedEpisode()
            if(action is RecoveryAction.RefetchStream) {
                // P1-04：RefetchStream 带参数——丢传输缓存 / 清过期地址。
                if(action.dropTransport) {
                    val hosts=linkedSetOf<String>()
                    video?.host?.takeIf { it.isNotEmpty() }?.let(hosts::add)
                    playbackResources.queuedVideo?.host?.takeIf { it.isNotEmpty() }?.let(hosts::add)
                    com.hgtv.star.shared.media.PlaybackFailures.dropTransportCaches(hosts)
                }
                playbackSource.invalidate(
                    detail?.episodes?.getOrNull(episodeIndex+action.episodeOffset).orEmpty(),
                    if(action.episodeOffset!=0) playbackResources.queuedVideo?.info else video?.info,
                )
            }
            prepareFreshPlaybackRetry()
            val targetIndex = episodeIndex + ((action as? RecoveryAction.RefetchStream)?.episodeOffset ?: 0)
            val targetAt = if ((action as? RecoveryAction.RefetchStream)?.fromStart == true) 0L else at
            playEpisode(targetIndex,targetAt,autoplay,recovering=true)
        }
        RecoveryAction.RebuildPlayer -> {
            if(queued) dropQueuedEpisode()
            playEpisode(episodeIndex,at,autoplay,recovering=true)
        }
        is RecoveryAction.SwitchSoftware -> {
            playbackCoordinator.setEffectiveDecoderMode(VideoDecoderMode.SOFTWARE)
            action.maxQuality?.let(playbackCoordinator::setMaxQuality)
            // 系统内核的软解档由 `effectiveEngineKernel` 落到内置 Exo 软件选择器，
            // 不需要再把用户的内核选择改成 Exo。
            applyDecoderMode(at,autoplay)
        }
        is RecoveryAction.LowerQuality -> {
            if(queued) dropQueuedEpisode()
            playbackCoordinator.setMaxQuality(action.targetQuality)
            prepareFreshPlaybackRetry()
            playEpisode(episodeIndex,at,autoplay,recovering=true)
        }
        RecoveryAction.SwitchHostAndRefetch -> {
            dropDeadTransport()
            hostSwitchPending=true
            prepareFreshPlaybackRetry()
            playEpisode(episodeIndex,at,autoplay,recovering=true)
        }
        RecoveryAction.RecoverQueuedCurrent -> {
            dropQueuedEpisode()
            playEpisode(episodeIndex,at,autoplay,recovering=true)
        }
        RecoveryAction.WaitForNetwork -> {
            showPassivePlaybackHint(
                message="等待网络恢复…",
                onRetry={ retryAfterPassiveHint(problem,layer,at,autoplay) },
            )
        }
        RecoveryAction.ShowPassiveHint -> {
            val facts=FailureFacts(
                errorCode=request.errorCode,
                stage=request.stage,
                media=request.media,
                retryable=request.retryable,
                streamExpired=request.streamExpired,
                videoChanged=request.videoChanged,
                hostUnresolved=request.hostUnresolved,
                transportDead=request.transportDead,
                queued=request.queued,
                queuedNearEnd=request.queuedNearEnd,
            )
            showPassivePlaybackHint(
                message=FailurePresentation.message(facts,playbackCoordinator.manualHint,hardwareHevcAvailable),
                onRetry={ retryAfterPassiveHint(problem,layer,at,autoplay) },
            )
        }
        is RecoveryAction.ReplayWithPlan -> {
            // P1-04：ReplayWithPlan 目前只从旧决策桥过来，走 PlaybackRecovery 已有的降档路径。
            action.plan.maxQuality?.let(playbackCoordinator::setMaxQuality)
            applyDecoderMode(at,autoplay)
        }
        is RecoveryAction.ShowError -> {
            // P1-04：ShowError 从旧决策桥过来时走 passive hint 兜底（错误页绘制仍在 playerFailure）。
            showPassivePlaybackHint(
                message=action.reason?.let { GiveUpReasonExplanation.explain(it) } ?: "播放失败，请重试",
                onRetry={ retryAfterPassiveHint(problem,layer,at,autoplay) },
            )
        }
        RecoveryAction.SkipRecommend -> {
            // P1-04：推荐页失败跳到下一部（与旧路径 SkipRecommend 对齐）。
            // 计数只在真正 READY / 出帧时清零（见 TvPlaybackListener），
            // 这里清零会让 GiveUpRecommend 永远达不到上限。
            playRecommendAt(recommendIndex+1)
        }
        RecoveryAction.GiveUpRecommend -> {
            // P1-04：推荐页连续失败停在提示。
            showRecommendMessage("这一部暂时无法播放\n按确定键重试，按返回键回主页面")
        }
    }
}

private object GiveUpReasonExplanation {
    fun explain(reason: com.hgtv.star.core.GiveUpReason): String = when(reason) {
        com.hgtv.star.core.GiveUpReason.AUDIO_NO_RECOVERY -> "音频播放失败，本机没有可换的修复方式"
        com.hgtv.star.core.GiveUpReason.NO_LOWER_TIER -> "已经是最低清晰度，仍无法播放"
        com.hgtv.star.core.GiveUpReason.BUDGET_EXHAUSTED -> "自动修复次数已用完，请手动重试"
    }
}

private fun TvMainActivity.retryAfterPassiveHint(
    problem: Throwable,
    layer: RecoveryLayer,
    position: Long,
    autoplay: Boolean,
) {
    clearPassivePlaybackHint()
    playbackCoordinator.onManualRetry()
    playbackCoordinator.resetRecoveryForManualRetry()
    prepareFreshPlaybackRetry()
    playEpisode(episodeIndex,position,autoplay,recovering=true)
}

/**
 * 最终兜底提示：只占播放状态行和一小排按钮，不设置 `playError`，因此菜单、选集、
 * 返回和方向键仍然可用。
 */
fun TvMainActivity.showPassivePlaybackHint(message: String,onRetry: ()->Unit) {
    if(playback.failed) playbackSessionState.recover()
    recoveryHintActive=true
    recoveryRetry=onRetry
    player?.pause()
    syncBufferingDots()
    progressBar.visibility=View.GONE
    hud.visibility=View.VISIBLE
    controls.removeAllViews()
    controls.visibility=View.VISIBLE
    panel=true
    playbackText.text=message
    val actions=row()
    controls.addView(actions)
    addButton(actions,"重试") { onRetry() }
    syncMediaSession()
}

fun TvMainActivity.clearPassivePlaybackHint() {
    recoveryHintActive=false
    recoveryRetry=null
    if(!playError) {
        controls.removeAllViews()
        controls.visibility=View.GONE
    }
}

/**
 * 画面已经真的上屏，但错误页还挂着：把这次误报撤掉。
 *
 * 动态内核的 `currentPosition` / 首帧回调不总是可靠，起播看门狗可能先判了
 * `playback_stall_frame` 并把 `playError` 置真、暂停播放器；等首帧/位置心跳追上后，
 * 视频其实已经正常。这里撤掉错误页，恢复进度条与按键，让自动连播继续。
 */
fun TvMainActivity.clearFalsePlaybackError() {
    if(!playError || !pictureUpNow()) return
    playbackSessionState.recover()
    recoveryHintActive=false
    recoveryRetry=null
    panel=false
    controls.removeAllViews()
    controls.visibility=View.GONE
    hud.visibility=View.GONE
    progressBar.visibility=View.VISIBLE
    playbackText.text=""
    restoreBufferingUi()
    syncKeepScreenOn()
    syncPlaybackInfo()
    updatePlaybackText()
    android.util.Log.i("HGTV-RECOVER","cleared false playback error: picture is up")
}

/**
 * 队列里那一集出错之后，把**当前这一集**原地接回来（同档、静默、不动预算）。
 *
 * ## 为什么必须做
 *
 * PlaybackPlayer 对**队列里那一集**（片尾预热挂进去的下一集）的加载 / 解码失败，同样报成致命
 * `PlayerError`，而 2.19 的 `ExoPlayerImpl` 收到错误的第一件事就是
 * `PlaybackInfo.copyWithPlaybackState(1)`——整台播放器落到 `STATE_IDLE`，**当前这一集的画面
 * 同时停住**（`isPlaying` 也是 false，没有任何「还在正常播」的状态可读）。
 * 于是「下一集那条流坏了」在用户眼里是「这一集播到一半黑掉了」。
 *
 * 早先这里直接往后落到降级决策：消费**当前集**的预算、把 `effectiveMaxQuality` 压下一档
 * （跨集沿用）、最后弹错误页。用户看到的后果是「第 7 集放不了，之后整部剧都变糊了」——
 * 而当前这一集根本没坏。
 *
 * ## 为什么代价可以接受
 *
 * 当前这一集的播放地址 / moov 索引 / 首块全部命中缓存（见 `PlaybackCache` 与
 * `RemoteVideo`），重开一次**一个 Range 都不发**，代价只是一次换源黑屏。
 * 相比「把用户扔到错误页 + 永久压一档」，这个交换明显划算。
 *
 * ## 三条硬边界
 *
 * 1. 不消费 `SessionPlaybackPolicy` 的预算、不写档位上限——这不是「这台机器放不了这一档」
 *    的结论，坏的是隔壁那一集；
 * 2. 不弹提示、不进错误页、不写观看历史（`saveProgress` 在 `playError` 之前不会被走到，
 *    而这里连 `playError` 都不置位）；
 * 3. **有界**：[QUEUED_RECOVERY_LIMIT] 次都救不回来，说明坏的是当前这一集自己或者本机
 *    解码器，这才让位给正常的降级 / 错误页路径（那里的归因已经指向队列那一集，
 *    见 `playerFailure` 里的 `failedQueuedInfo`）。
 *
 * 次数按「集 + 当前上限」计：换集（非 `recovering`）归零，见 [playEpisode]。
 */
private const val QUEUED_RECOVERY_LIMIT=com.hgtv.star.core.AppConfig.Playback.TV_QUEUED_RECOVERY_LIMIT

private fun TvMainActivity.recoverQueuedCurrent(): Boolean {
    val key="${detail?.episodes?.getOrNull(episodeIndex).orEmpty()}:${playbackMaxQuality}"
    val used=playbackCoordinator.queuedRecoveryCount(key)
    if(used>=QUEUED_RECOVERY_LIMIT) return false
    // 位置直接问播放器：`STATE_IDLE` 下它仍然保留失败那一刻的读数（错误不会把位置清零），
    // 而 [currentPosition] 会看 `pendingSeek` / `playbackReady`，在出错态下不可靠。
    val live=runCatching { player?.currentPosition ?: -1L }.getOrDefault(-1L)
    val at=(if(live>0) live else startPosition).coerceAtLeast(0)
    playbackCoordinator.noteQueuedRecovery(key)
    // 队列那一集已经确认坏过一次：片尾不再对它做「同档重切一次」的那次尝试
    //（见 `playerFailure` 里 `atEnd` 分支的 `ledger.autoNextFailures<1`）——重来只会再黑一次。
    playbackCoordinator.noteAutoNextFailure()
    // 片尾预热窗口的计数一并归零：这一集要重新挂下一集，得从头数它自己的重发次数。
    prefetchAttempts=0; prefetchAttemptAt=0
    android.util.Log.w(
        "HGTV",
        "Queued episode failed mid-episode; reopening current=${episodeIndex+1} at=${at}ms"+
            " try=${used+1}/$QUEUED_RECOVERY_LIMIT quality=${playbackMaxQuality}P"
    )
    playEpisode(episodeIndex,at,requestedAutoplay && !sleepStopped,recovering=true)
    return true
}

/**
 * 错误页那枚短码：没有数字错误码时显示什么。
 *
 * **只返回稳定常量**，绝不返回 `javaClass.simpleName`：正式包里类名被 R8 混淆成
 * `y1` / `a1` 这种两三个字符的短码，页面就成了「播放失败 · Y1」——用户报这串字母，
 * 谁都查不出是哪条路径。这里按「用户能看懂、我们能对上阶段」来分：
 *
 * | 短码 | 含义 | 对应阶段 |
 * | --- | --- | --- |
 * | 取流失败 | 取播放地址 / 拉视频字节失败（网络、网关空响应） | `playback_io` |
 * | 本地准备失败 | 地址拿到了，但容器 / 索引 / 加密头读不出来 | `playback_prepare` |
 * | 地址过期 | 缓存下来的地址被服务端提前作废（重取一次仍失败） | `playback_io` |
 * | 资源已变化 | 这一集的文件换过了，旧索引对不上（重取一次仍失败） | `playback_io` |
 * | 内存不足 | `OutOfMemoryError` 被兜住 | `playback_oom` |
 */
fun playbackFailureTag(problem: Throwable?): String = PlaybackFailureLabels.tag(problem)
/**
 * 这一串异常里那句**能落到具体判断**的原因，没有就返回 null。
 *
 * 只收「短、单行、消息本身是给人看的」那种：`视频索引不在文件开头`、`没有可用清晰度`。
 * 长度上限 20：再长就会把错误页那一行顶出屏幕，而看不到的那半句对定位没有帮助
 *（真要长消息，日志里有完整一条）。深度上限 8，与 [streamExpiredOf] 一致。
 */
fun playbackFailureReason(problem: Throwable?): String? {
    return PlaybackFailureLabels.reason(problem)
}
/** 顺着 cause 链找某个类型，深度上限 8（与 [streamExpiredOf] 同因：防环形 cause）。 */
inline fun <reified T: Throwable> hasCauseOf(problem: Throwable?): Boolean {
    var current=problem
    var depth=0
    while(current!=null && depth<8) {
        if(current is T) return true
        current=current.cause
        depth++
    }
    return false
}
/**
 * 这一串异常里有没有「网络层就没通」，有就返回一句给用户看的话。
 *
 * 与 [playbackFailureReason] 分开，是因为它要**优先于**类型判断：同一个
 * `UnknownHostException` 可能被 `PlaybackPrepareException`、`HttpDataSourceException`
 * 或 [PlaybackException] 包上一层两层，只看最外层的类型永远归错类。
 */
fun networkFailureOf(problem: Throwable?): String? {
    return PlaybackFailureLabels.networkOf(problem)
}
/**
 * 这一串异常里有没有「这一集的文件换过了」。
 *
 * 判断本体已收进 `:shared` 的 `PlaybackFailures.videoChanged`（手机端同一份）：
 * 地址过期 / 文件换过 / 域名解析失败 / 连接层假死这四条判据两端必须完全一致，
 * 否则同一个故障在电视上自己救回来了、在手机上直接死掉。
 */
fun videoChangedOf(problem: Throwable?): Boolean =
    com.hgtv.star.shared.media.PlaybackFailures.videoChanged(problem)
/**
 * 这一串异常里有没有「名字解析出来了，但连接层就没通」。
 *
 * 判断本体见 `:shared` 的 `PlaybackFailures.transportDead`（与手机端同一份）。
 */
fun transportDeadOf(problem: Throwable?): Boolean =
    com.hgtv.star.shared.media.PlaybackFailures.transportDead(problem)
/**
 * 自愈前把「连接层缓存」一起清掉：视频域名的解析结果 + 进程级连接池。
 *
 * 清法收在 `:shared` 的 `PlaybackFailures.dropTransportCaches`（手机端同一份）；
 * 这里只负责按优先级收集「这一次可能涉及的 host」——`prepare()` 失败时 [TvMainActivity.video]
 * 还是上一集的（见该字段的注释），拿它清等于清错对象，因此要带上 [TvMainActivity.lastStreamHost]。
 */
fun TvMainActivity.dropDeadTransport() {
    val hosts=LinkedHashSet<String>(4)
    lastStreamHost.takeIf { it.isNotEmpty() }?.let(hosts::add)
    video?.host?.takeIf { it.isNotEmpty() }?.let(hosts::add)
    playbackResources.queuedVideo?.host?.takeIf { it.isNotEmpty() }?.let(hosts::add)
    com.hgtv.star.shared.media.PlaybackFailures.dropTransportCaches(hosts)
    if(hosts.isNotEmpty()) android.util.Log.w("HGTV","Transport cache cleared hosts=$hosts pool=evicted")
}
/**
 * 这一串异常里有没有「播放地址已失效」。
 *
 * 判断本体见 `:shared` 的 `PlaybackFailures.expired`（与手机端同一份）。
 */
fun streamExpiredOf(problem: Throwable?): Boolean =
    com.hgtv.star.shared.media.PlaybackFailures.expired(problem)
