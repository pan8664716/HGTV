// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

/**
 * 上下滑换集优先推进 PlaybackPlayer 已经挂好的下一项。
 *
 * 自动连播之所以无感，是因为它没有重新设置媒体源；手动上滑如果仍走 [play]，
 * 即使地址已经预热，也会 stop / setMediaSource / prepare 一遍，用户看到的
 * 就是「先加载再播放」。这里直接 seek 到队列里的下一项，复用同一条播放链路。
 *
 * 只有下一项确实已在播放列表里才走这条快路；否则仍由 [play] 走常规兜底。
 */
internal fun PhonePlayerActivity.playSwipeTarget(target: Int) {
    com.hgtv.star.shared.player.ui.SeamlessFrameHold.cancelPendingAdvance(player)
    playerSeamlessFrameHold.clear()
    cancelAutoRetry()
    cancelPlaybackRequest()
    clearSwipePauseForSwitchImpl()
    prepareSwipePreviewForCommit(target)
    val previousPosition = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
    val previousDuration = player?.duration?.coerceAtLeast(0L) ?: listenerLastDuration
    if (activateAdjacentEpisode(target, previousPosition, previousDuration)) return
    if (target == index + 1 && seekToQueuedNext(target)) return
    stopAdjacentSwipePreview(target)
    // 相邻槽位没准备好时，旧页的声音必须先停。否则快速连翻期间新页还在取源，
    // 用户会一边看到目标页封面/黑底，一边继续听到上一集。
    player?.pause()
    playerBufferingMutedUntil = 0L
    play(target, clearDanmakuOnSwitch = true)
}

private fun PhonePlayerActivity.seekToQueuedNext(target: Int): Boolean {
    if (!PhoneSession.nextQueued) return false
    if (queuedVideo == null) return false
    if (queuedEpisodeId.isEmpty()) return false
    val exo = player ?: return false
    val current = exo.currentMediaItemIndex
    if (current < 0 || exo.mediaItemCount <= current + 1) return false
    holdFirstFrameAspectRatio()
    selectPlayerPagerEpisode(target)
    if (!bindQueuedNextOutput()) return false
    listenerManualNextTarget = target
    listenerManualNextPosition = exo.currentPosition.coerceAtLeast(0L)
    exo.playWhenReady = true
    val issued = (exo as? com.hgtv.star.shared.player.session.SessionPlaybackPlayer)
        ?.seekToNextMediaItemChecked()
        ?: run {
            exo.seekToNextMediaItem()
            true
        }
    if (!issued) {
        listenerManualNextTarget = -1
        listenerManualNextPosition = 0L
        return false
    }
    // `onMediaItemTransition` 正常会先到；这里只做一次兜底，避免个别设备不回调时
    // 画面已经切过去、标题与集数却还停在上一集。兜底必须先确认播放器真的换了媒体项，
    // 否则队列在检查与 seek 之间被清掉时会把 UI 推到一集没在播的内容上。
    root.postDelayed({
        if (listenerManualNextTarget == target) {
            listenerManualNextTarget = -1
            val expectedId = detail?.episodes?.getOrNull(target)
            if (expectedId != null && exo.currentMediaItem?.mediaId == expectedId) {
                onAdvanced(
                    target,
                    completedPrevious = false,
                    previousPosition = listenerManualNextPosition,
                    clearDanmakuOnSwitch = true,
                )
            } else {
                play(target, clearDanmakuOnSwitch = true)
            }
            listenerManualNextPosition = 0L
        }
    }, 120L)
    return true
}

/**
 * 把进程播放器接到翻页后的当前画面层。
 *
 * 竖屏换集时两页会交换引用，旧页的 PlaybackView 在动画结束时已经解绑。快路径只
 * `seekToNextMediaItem()`，不像 [play] 那样会重新 `attach()`；漏掉这一步时音频与
 * 进度会继续走，但新页没有视频 Surface，表现就是一直停在封面或上一帧。
 */
private fun PhonePlayerActivity.bindQueuedNextOutput(): Boolean {
    val exo = player ?: return false
    if (playerLandscapeMode) {
        attachCurrentPlayerToLandscapePagerPage()
        return playerLandscapeVideo.player === exo
    }
    // 正式播放内部换集不再借推荐页 Surface，否则新页自己的 PlaybackView 会保持隐藏。
    if (playerFeedUnderlay) dropUnderlay()
    attachCurrentPlayerToPagerPage()
    return (if (hostPortraitVideoInitialized) hostPortraitVideo else playerPage.playerView).player === exo
}
