// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

/**
 * 把播放器的当前状态采样给弹幕层（委托共享 [com.hgtv.star.shared.media.DanmakuClockSync]）。
 *
 * **绘制线程不读播放器**：读位置只发生在这里（主线程，每秒一次，外加播放状态 / 跳转 /
 * 倍速变化），弹幕层自己按系统时钟外推。这样即使 PlaybackPlayer 内部状态异常，
 * 也最多让弹幕停在上一帧，不会在 `onDraw` 里抛异常把进程带走。
 *
 * 采样本身也包在 [runCatching] 里：线上那条 `PlaybackInfo.timeline` 为 null 的崩溃
 * 就是从 `currentPosition` 抛出来的；这里失败时按「暂停在当前位置」处理。
 */
fun TvMainActivity.syncDanmakuClock() {
    com.hgtv.star.shared.media.DanmakuClockSync.syncFromPlayer(
        player = player,
        loader = danmakuLoader,
        view = danmakuView,
        allowRunning = foreground && !pausedForLifecycle,
    )
}
