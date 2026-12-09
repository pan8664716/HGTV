// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

internal fun PhonePlayerActivity.handlePlayerResume() {
    if (isInPictureInPictureNow()) {
        PhoneSession.playerForeground = false
        playerForeground = false
        syncKeepScreenOn()
        syncMediaSession()
        setChromeVisible(false)
        syncPictureInPictureParams()
        return
    }
    // 设置页可能刚换过内核：进程级实例已经被 invalidate，这里手里的还是旧实例。
    // 不重建的话，回到播放页会继续用旧内核（用户看到的就是「设置没生效」）。
    if (applyPendingKernelChange()) return
    // 回到前台先撤掉后台听剧：关闭前台服务并恢复视频轨，播放位置与 playWhenReady 不动。
    leaveBackgroundListening()
    PhoneSession.playerForeground = true
    playerForeground = true
    // 网络恢复时立刻重取地址（与电视端 refetchAddressOnNetwork 同一条）：
    // 手机切 Wi-Fi / 5G 比电视频繁，断网那一下正在取地址的话不该干等退避计时。
    watchNetwork()
    // 上面又压了一层播放页（相关剧集）时，那一层会把自己的视频层挂到同一台播放器上，
    // 借来的这块 Surface 就不是输出端了。回到本页必须把输出抢回来，否则是一片黑。
    restoreUnderlayIfNeeded()
    // 设置页可能刚改过弹幕：回到本页重刷一次，不等下一次换集。
    applyDanmakuSettings()
    // 每秒对齐一次弹幕时钟（见 danmakuTick）。
    root.removeCallbacks(playerDanmakuTick)
    root.post(playerDanmakuTick)
    // 播放显示四项也可能刚在设置页改过：回到本页立刻按新开关重排顶部信息。
    syncPlayInfoForLifecycle()
    // 回到前台：重新装看门狗（暂停过的那一段不该计入「等画面」的时间）。
    if (!isFinishing && !isDestroyed) armPictureWatchdog()
    // 回到前台：把会话重新激活并立刻对一次状态，锁屏上那一条不会停在「已暂停」。
    syncMediaSession()
    syncDebugOverlayForLifecycle()
    syncKeepScreenOn()
    scheduleAdjacentEpisodeWarmup()
    rebindAdjacentGhostForMode()
    if (playerChromeVisible) scheduleChromeHide()
    syncPictureInPictureParams()
}

/**
 * 回到播放页时对齐内核设置。
 *
 * `PhoneServices.playbackRuntime.invalidateKernel()` 只放掉了进程级实例，Activity 手里的 `player`
 * 仍然指向旧内核（已释放）。这里按当前设置重建一次，位置由 [play] 续上。
 */
private fun PhonePlayerActivity.applyPendingKernelChange(): Boolean {
    val exo = player ?: return false
    val current = (exo as? com.hgtv.star.shared.player.session.SessionPlaybackPlayer)
        ?.kernelId ?: return false
    val wanted = PhoneServices.playbackRuntime.desiredKernelId(this, playbackDecoderMode)
    if (current == wanted) return false
    val at = runCatching { exo.currentPosition }.getOrDefault(0L).coerceAtLeast(0L)
    android.util.Log.i(
        "HGTV-PHONE",
        "kernel changed $current -> $wanted; rebuilding on resume",
    )
    play(index, at)
    return true
}
