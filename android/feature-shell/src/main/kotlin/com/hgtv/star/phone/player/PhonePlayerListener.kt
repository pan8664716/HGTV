// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.shell.BuildConfig
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.Player
import com.hgtv.star.player.api.VideoSize
import com.hgtv.star.core.VideoFrameMode
import com.hgtv.star.core.toFit
import com.hgtv.star.phone.ui.resizeMode
import com.hgtv.star.shared.debug.PlaybackStartupTrace

/** 挂播放器监听（换集时先摘旧的：进程单例上不能越积越多）。 */
internal fun PhonePlayerActivity.attachPlayerListener(exo: PlaybackPlayer) {
    detachPlayerListener()
    val hook = object : Player.Listener {
        /**
         * 片尾。
         *
         * * 播放列表里还挂着下一集 → PlaybackPlayer 自己会无感推进，这里什么都不做
         *   （界面由 [onAdvanced] 接手）；
         * * 没有下一集 → 最后一集播完，走老路。
         */
        override fun onPlaybackStateChanged(state: Int) {
            if (player !== exo) return
            player?.let { playbackSessionState.onPlayerState(state, it.playWhenReady) }
            syncKeepScreenOnForListener()
            syncDanmakuClockNowForListener()
            syncProgressBarsNowForListener()
            // 真的能放了：重试窗口结束、错误页收起（与电视端「出第一帧」同一职责）。
            syncBufferingUiForListener(state)
            if (state == Player.STATE_READY) {
                watchdog.onReady()
                notePlaybackHealthy()
                reconcileEpisodeFromPlayer(exo)
            }
            if (state == Player.STATE_ENDED) {
                val hasNextItem = runCatching {
                    val exo = player ?: return@runCatching false
                    val current = exo.currentMediaItemIndex.coerceAtLeast(0)
                    exo.mediaItemCount > current + 1
                }.getOrDefault(false)
                if (hasNextItem) {
                    // 队列里还有下一集却收到 ENDED：说明内核的无缝推进没接上
                    //（mpv 的 playlist 在片尾被拆掉 / 加载失败）。直接 return 会停在
                    // 最后一帧，用户看到的就是「到本集末尾就停了」；退回普通换集。
                    android.util.Log.w(
                        "HGTV-PHONE",
                        "ended with queued item; advancing without seamless",
                    )
                    PhoneSession.nextQueued = false
                    next()
                    return
                }
                PhoneSession.nextQueued = false
                syncBackgroundPlaybackState()
                next()
            }
            syncPictureInPictureParams()
        }

        /** 无感换集：自动推进或手动 seek 到队列下一项时回调。 */
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (player !== exo) return
            val nextIndex = detail?.episodes?.indexOf(mediaItem?.mediaId).takeIf { it != null && it >= 0 }
                ?: (index + 1)
            val manual = reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK &&
                listenerManualNextTarget == nextIndex
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && !manual) return
            if (manual) listenerManualNextTarget = -1
            if (manual) {
                onAdvanced(
                    nextIndex,
                    completedPrevious = false,
                    previousPosition = listenerManualNextPosition,
                    clearDanmakuOnSwitch = true,
                )
                listenerManualNextPosition = 0L
            } else {
                // 旧版手机端的无感链路：不抓帧、不重建播放器、不换解码器。
                // 播放器继续用同一颗解码器推进队列，界面只把标题 / 集号 / 记录跟上。
                onAdvanced(nextIndex)
            }
        }

        // 只同步底部那颗按钮的图标。中心图标**不跟着 isPlaying 走**：
        // 缓冲卡一下、片尾、切集都会让 isPlaying 变 false，那时冒出一个暂停图标
        // 会让人以为「自己按了暂停」。中心图标只在用户明确操作时出现。
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (player !== exo) return
            syncPlayGlyphForListener()
            syncDanmakuClockNowForListener()
            syncProgressBarsNowForListener()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (player !== exo) return
            // 播放 / 暂停图标跟的是 `playWhenReady`（意图），必须在这里刷新：
            // 只看 `onIsPlayingChanged` 时，缓冲中按暂停不会触发 `isPlaying` 变化，
            // 图标就停在旧状态——用户读到的就是「明明是暂停，图标还是播放」。
            syncPlayGlyphForListener()
            syncKeepScreenOnForListener()
            syncDanmakuClockNowForListener()
            syncBackgroundPlaybackState()
            syncPictureInPictureParams()
        }

        override fun onPlaybackParametersChanged(parameters: com.hgtv.star.player.api.PlaybackParameters) {
            if (player !== exo) return
            syncDanmakuClockNowForListener()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (player !== exo) return
            // 先作废时钟去重基准：跳转后的采样值可能和上一次相同，不去重就会漏掉这次对齐。
            resyncDanmakuClockForListener()
            danmakuTargetForListener()?.resetCursor()
            syncDanmakuClockNowForListener()
            syncProgressBarsNowForListener()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (player !== exo) return
            playbackSessionState.onVideoSize(videoSize.width, videoSize.height)
            listenerDebugVideo = "${videoSize.width}x${videoSize.height}"
            // 画面模式按用户选择走，**不按片源方向强制 ZOOM**：
            // 竖屏短剧在竖屏里等比铺满会裁掉左右，换集后突然放大就是从这里来的。
            val target = (library?.frameMode ?: VideoFrameMode.FIT).toFit().resizeMode()
            if (hostPortraitVideoInitialized) hostPortraitVideo.resizeMode = target
            playerPage.setResizeMode(target)
            if (playerLandscapeMode) {
                playerLandscapeVideo.resizeMode = target
                syncLandscapeLetterboxImpl()
            }
            if (playerFeedUnderlay) PhoneSession.setFeedVideoResize(target)
            playerPage.updateVideoFrame(videoSize.width, videoSize.height)
            updateLandscapeVideoFrameForListener(videoSize.width, videoSize.height)
            if (listenerPendingFullscreen) root.post { enterPendingFullscreenForListener() }
        }

        override fun onRenderedFirstFrame() {
            if (player !== exo) return
            playerSeamlessFrameHold.clear()
            // 部分设备只回调首帧、不走逐帧心跳；首帧同样是画面已经上屏的硬证据。
            lastSurfaceFirstFrameAt = android.os.SystemClock.elapsedRealtime()
            watchdog.onFrame()
            completeFirstFrameAspectRatio()
            setBufferingLabel(null)
            // 首帧后才开始预热下一集：此刻解码器与当前缓冲已经稳定。
            scheduleAdjacentEpisodeWarmup()
            PlaybackStartupTrace.firstFrame("phone.player")
            // 画面真的上屏才放行弹幕；STATE_READY 后还可能回 buffering，
            // 那时放行会让弹幕先跑、出帧后再清空重排（与 TV 端同一闸门）。
            playerDanmakuLoader.onFrameRendered(player?.currentPosition ?: 0L)
            // 放行之后立刻把播放时钟落到视图。只放行不启动的话，滚动弹幕会全部
            // 停在右边缘，屏幕上只剩聚合弹幕。
            syncDanmakuClockNow()
            root.postDelayed({
                if (player === exo && exo.isPlaying) {
                    playbackSessionState.markStablePlayback()
                }
            }, com.hgtv.star.core.AppConfig.Playback.RECOVERY_STABLE_MS)
        }

        override fun onPlayerError(error: com.hgtv.star.player.api.PlaybackException) {
            if (player !== exo) return
            // 调试面板要把错误码留下：用户报「花屏 / 有声无画」时，这一行就是结论。
            listenerDebugError = "${error.errorCodeName}(${error.errorCode})"
            syncDebugOverlayForListener()
            // 自愈：同档重建 / 降档 / 退避重试 / 错误页，决策全在 `:core`（见 PhonePlaybackRecovery）。
            handlePlayerFailure(error)
            syncBackgroundPlaybackState()
            syncPictureInPictureParams()
        }
    }
    playerListener = hook
    playerListenerPlayer = exo
    exo.addListener(hook)
    applyBackgroundAudioTrackSelection(exo)
    // 「画面还在走」的唯一硬证据是逐帧回调：播放位置在走、声音在响，都可能只是音频在动。
    // 回调在播放线程上、每帧一次，因此这里只写一个 volatile 字段，不碰任何 View。
    exo.setVideoFrameMetadataListener { _, _, _, _ ->
        if (player !== exo) return@setVideoFrameMetadataListener
        // 解码 ≠ 渲染：ijk / system 的内核探针按「解码帧数推进」上报帧回调，
        // 解码器实例被占满、视频轨静默失败时解码照走、画面全黑——这时不能把
        // 帧回调喂给看门狗（喂了它就永远看不见黑屏）。只有首帧确实上过屏，
        // 后续逐帧回调才是画面证据（首帧本身在 onRenderedFirstFrame 里单独喂）。
        if (!exo.hasRenderedFirstFrame()) return@setVideoFrameMetadataListener
        // 调试包注入「有声音无画面」（`DebugFaults.STALL_FRAME`）：故意不记账，
        // 让看门狗那条链路能在开发机上按需复现。正式包里 BuildConfig.DEBUG 是常量 false。
        if (!com.hgtv.star.shared.BuildConfig.DEBUG ||
            com.hgtv.star.shared.debug.DebugFaults.mode(this) !=
            com.hgtv.star.shared.debug.DebugFaults.Mode.STALL_FRAME
        ) {
            lastFrameAt = android.os.SystemClock.elapsedRealtime()
            watchdog.onFrame()
        }
    }
}

/**
 * 从**监听器实际挂着的那个播放器**上摘除。
 *
 * 早先各处直接 `player?.removeListener(listener)`：换集时 `player` 可能已经指向
 * 新实例，旧实例上的监听器永远摘不掉；推荐页播放器池复用旧实例时会出现重复回调。
 */
internal fun PhonePlayerActivity.detachPlayerListener(expected: PlaybackPlayer? = null) {
    val target = expected ?: playerListenerPlayer
    val hook = playerListener
    if (target != null && hook != null) {
        runCatching { target.removeListener(hook) }
    }
    playerListener = null
    playerListenerPlayer = null
}

/** READY 时以播放器当前 mediaId 为准补一次集号：动态内核的 transition 回调偶尔会漏。 */
private fun PhonePlayerActivity.reconcileEpisodeFromPlayer(exo: PlaybackPlayer) {
    val d = detail ?: return
    val mediaId = exo.currentMediaItem?.mediaId ?: return
    val actual = d.episodes.indexOf(mediaId)
    if (actual < 0 || actual == index) return
    if (queuedEpisodeId == mediaId || PhoneSession.nextQueued) {
        onAdvanced(actual, completedPrevious = true)
    } else {
        // 队列资源已经不在（例如动态内核自己 append 切集）：只把读数与弹幕追上，
        // 不重设媒体源，避免把正在播的画面打断。
        index = actual
        bindEpisodeUiForListener(d, actual, clearDanmakuOnSwitch = false)
        syncPlayInfoForProgress()
        syncMediaSessionForProgress()
        android.util.Log.i(
            "HGTV-PHONE",
            "Reconciled episode index to ${actual + 1} from player media item",
        )
    }
}

/**
 * 无感换集：PlaybackPlayer 已经把下一集的 period 推上屏了，这里只把**界面与记录**跟上。
 *
 * 与 TV 的 `onEpisodeAdvanced` 同一套职责划分：
 *
 * * 播完那一集按 `completed` 落盘（此时 `duration` 已经是新一集的了，必须用旧值）；
 * * 集号、标题、选集按钮、会话全部换到新一集；
 * * **不重设媒体源**——重设就会黑屏重来，那正是要避免的。
 */
internal fun PhonePlayerActivity.onAdvanced(
    nextIndex: Int,
    completedPrevious: Boolean = true,
    previousPosition: Long = 0L,
    clearDanmakuOnSwitch: Boolean = false,
    closePreviousRemote: Boolean = true,
) {
    val d = detail ?: return
    if (nextIndex !in d.episodes.indices) return
    // 自动 transition 与 READY 兜底可能先后到达；第二次不再重复落盘 / 切 UI。
    if (nextIndex == index) return
    finishAdvanced(
        nextData = d,
        nextIndex = nextIndex,
        previousData = d,
        previousPosition = previousPosition,
        previousDuration = listenerLastDuration,
        completedPrevious = completedPrevious,
        clearDanmakuOnSwitch = clearDanmakuOnSwitch,
        closePreviousRemote = closePreviousRemote,
    )
}

internal fun PhonePlayerActivity.finishAdvanced(
    nextData: com.hgtv.star.core.Detail,
    nextIndex: Int,
    previousData: com.hgtv.star.core.Detail,
    previousPosition: Long,
    previousDuration: Long,
    completedPrevious: Boolean,
    clearDanmakuOnSwitch: Boolean,
    closePreviousRemote: Boolean,
) {
    if (nextIndex !in nextData.episodes.indices) return
    val previous = index
    // 无感换集也必须结束“借用推荐页 Surface”的交接状态。继续借会把下层页面
    // 留在透明播放页背后，横竖片源比例切换时正好从新黑边里透出来。
    if (playerFeedUnderlay) {
        dropUnderlay()
    }

    reportRecommendEvent(
        if(completedPrevious) com.hgtv.star.core.RecommendBehavior.Event.PLAY_COMPLETE
        else com.hgtv.star.core.RecommendBehavior.Event.SKIPPED,
        positionMs=previousPosition,
        durationMs=previousDuration,
    )

    // 播完那一集：写 completed（用切走之前记下的时长）。
    val lib = library
    if (lib != null && previous in previousData.episodes.indices && previousDuration > 0) {
        // 自动推进才是「整集看完」；手动上滑是中途换集，只保存当前续播点。
        val done = playbackSessionState.progress.snapshot(
            series = previousData.series,
            episodeId = previousData.episodes[previous],
            episodeIndex = previous,
            position = previousPosition,
            duration = previousDuration,
            completed = completedPrevious,
        )
        runCatching { lib.save(done) }
        // 账号侧也要跟着走（与 TV 的 `syncProgress` 同一条路）：不推的话，
        // 在手机上看完的这几集换到电视上还是「没看过」。
        runCatching { PhoneAccountSync.progress(this, done, previousData.episodes.size) }
    }

    detail = nextData
    index = nextIndex
    selectPlayerPagerEpisode(nextIndex)
    attachCurrentPlayerToPagerPage()
    reconcileAdjacentSlots()
    PhoneSession.nextQueued = false
    PhoneSession.clearNext()
    // 新一集必须先清掉上一集的帧证据，弹幕加载才不会把旧首帧误判成新集已出画面。
    lastFrameAt = 0L
    lastSurfaceFirstFrameAt = 0L
    bindEpisodeUiForListener(nextData, nextIndex, clearDanmakuOnSwitch)
    // 手动上下滑换集会清屏并挂起首批弹幕；无感换集不会重建输出面，部分机型
    // 也不会再回调 onRenderedFirstFrame。画面其实已经在走，这里直接放行，
    // 否则要等用户拖一下进度条才出现。片尾自动连播仍保留旧画面，不在这里提前清。
    if (clearDanmakuOnSwitch && player?.isPlaying == true) {
        playerDanmakuLoader.onFrameRendered(player?.currentPosition ?: 0L)
        syncDanmakuClockNow()
    }
    syncChipsForListener()
    listenerLastDuration = 0
    listenerPrefetchAt = 0
    // 无感切集没有走 `attach()`：上一集出帧后看门狗已经撤掉，这里必须按新一集重挂。
    // 否则音频继续走、视频停在上一帧时，没有任何恢复路径会被触发。
    armPictureWatchdog()
    // 会话换成**这一集**的 RemoteVideo：它在挂队列时就被 `queuedVideo` 记下了。
    // 用 `PhoneSession.remote` 会把上一集的引用写回去——那一份马上要关，
    // 信息流接手时会拿到一个已关闭的传输。
    val video = queuedVideo
    queuedVideo = null
    queuedEpisodeId = ""
    if (video != null) {
        remote = video
        PhoneSession.publish(
            nextData,
            nextIndex,
            video,
            video.info.quality,
            PhoneSession.Owner.PLAYER,
            closePrevious = closePreviousRemote,
        )
    }
    reportRecommendEvent(
        com.hgtv.star.core.RecommendBehavior.Event.PLAY_START,
        positionMs=0,
        durationMs=0,
        episodeIndexOverride=nextIndex,
    )
    prepareNextSeasonIfNeeded(nextData)
    scheduleAdjacentEpisodeWarmup()
    muteBufferingUiForListener()
    android.util.Log.i(
        "HGTV-PHONE",
        "advanced seamlessly series=${nextData.series.id} episode=${nextIndex + 1}",
    )
}
