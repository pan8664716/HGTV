// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.view.View
import com.hgtv.star.shared.content.uiContent
import com.hgtv.star.player.api.Player
import com.hgtv.star.core.DanmakuMode
import com.hgtv.star.shared.media.DanmakuSurfaceView
import com.hgtv.star.shared.architecture.fanout
import com.hgtv.star.shared.media.DanmakuMemoryCache

/** 播放稳定后预热相邻集弹幕；只用后台扇出道，不占用换集实时弹幕道。 */
internal fun PhonePlayerActivity.maybePrefetchAdjacentDanmaku(position: Long) {
    val d = detail ?: return
    val lib = library ?: return
    if (lib.danmakuMode == DanmakuMode.HIDDEN) return
    if (player?.isPlaying != true) return
    if (position < PhonePlayerActivity.prefetchStartMs) return
    val nextIndex = index + 1
    if (nextIndex > d.episodes.lastIndex) return
    val nextId = d.episodes[nextIndex]
    if (DanmakuMemoryCache.contains(d.series.platformId, d.series.id, nextId)) return
    val key = "${d.series.id}:$nextId"
    if (progressDanmakuPrefetchingFor == key) return
    progressDanmakuPrefetchingFor = key
    val platformId = d.series.platformId
    val seriesId = d.series.id
    val episodeId = nextId
    scope.fanout {
        try {
            DanmakuMemoryCache.preload(
                platformId = platformId,
                seriesId = seriesId,
                episodeId = episodeId,
                source = com.hgtv.star.shared.media.ContentDanmakuSource(),
            )
        } finally {
            progressDanmakuPrefetchingFor = ""
        }
    }
}

internal fun PhonePlayerActivity.danmakuTarget(): DanmakuSurfaceView? = when {
    playerLandscapeMode && playerLandDanmakuInitialized -> playerLandDanmaku
    playerPageInitialized -> playerPage.danmakuView
    else -> null
}

/**
 * 把本机偏好落到弹幕层上（显示方式 / 字号 / 透明度 / 速度 / 聚合）。
 *
 * 与 TV 的 MainActivityPlayer 建弹幕层那一段**逐项一致**：同一份落盘值、
 * 同一个弹幕内核，只是手机上字号按 density 走。
 */
internal fun PhonePlayerActivity.applyDanmakuSettings() {
    for (view in danmakuViews()) {
        applyDanmakuSettingsToView(view)
    }
    // 目标层换过（竖屏 ↔ 横屏、页面重建）就把已经拉到手的弹幕铺回去：
    // 只改设置不铺数据的话，新那一层会一直空着——用户读到的就是「转个屏弹幕就没了」。
    playerDanmakuLoader.reattach()
}

private fun PhonePlayerActivity.danmakuViews(): List<DanmakuSurfaceView> = buildList {
    if (playerEpisodePagerInitialized) {
        playerEpisodePager.pages().forEach { add(it.danmakuView) }
    } else if (playerPageInitialized) {
        add(playerPage.danmakuView)
    }
    if (playerLandscapePagerInitialized) {
        playerLandscapePager.pages().forEach { add(it.danmaku) }
    } else if (playerLandDanmakuInitialized) {
        add(playerLandDanmaku)
    }
}.distinct()

internal fun PhonePlayerActivity.applyDanmakuSettingsToView(
    view: DanmakuSurfaceView,
) {
    val lib = library ?: return
    // 横竖屏两层按**同一个基准**取字号（屏幕长边）：按各自视图高度算的话，
    // 竖屏 1920 与横屏 1080 会差 1.6 倍，切全屏字号明显跳一档。
    com.hgtv.star.shared.media.DanmakuMountSpec(sizeFollowsLongEdge = true).applyTo(view)
    com.hgtv.star.shared.media.DanmakuSettings.from(
        lib,
        textScale = PhoneDanmakuSize.renderScale(this),
        modeOverride = if (isInPictureInPictureNow()) DanmakuMode.HIDDEN else null,
    ).applyTo(view)
    // 0 行不能隐藏 SurfaceView：销毁独立 Surface 后，部分机型会留下黑色图层。
    // mode=HIDDEN 会停止绘制并提交透明帧，View 本身必须继续存活。
    view.visibility = View.VISIBLE
}

/**
 * 画中画只保留视频画面。
 *
 * 不能把弹幕层设成 GONE / INVISIBLE：独立 Surface 会被系统销毁，回到全屏时重建
 * 可能先露出黑底。这里保持 View 存活，只让渲染器提交透明帧并停止绘制。
 */
internal fun PhonePlayerActivity.setPictureInPictureDanmakuVisible(visible: Boolean) {
    if (visible) {
        for (view in danmakuViews()) applyDanmakuSettingsToView(view)
        playerDanmakuLoader.reattach()
        return
    }
    for (view in danmakuViews()) {
        view.mode = DanmakuMode.HIDDEN
        view.requestRedraw()
    }
}

/**
 * 播放设置面板打开时暂停弹幕渲染，关闭后恢复。
 *
 * 弹幕 Surface 是逐像素透明图层，有弹幕时渲染线程按屏幕刷新率持续重绘；
 * 这时再滚动设置面板，手机端会同时承担「面板 UI 重绘 + 透明弹幕层合成」，
 * 低端机就会出现面板滑动发涩。设置面板不是看弹幕的时机，这里主动停掉弹幕
 * 逐帧重绘，只保留一帧透明缓冲，面板滚动回到普通 View 的开销。
 */
internal fun PhonePlayerActivity.setDanmakuRenderSuspendedForSettings(suspended: Boolean) {
    if (isInPictureInPictureNow()) return
    val target = danmakuTarget() ?: return
    if (suspended) {
        playerDanmakuSuspendedForSettings = true
        target.pauseClock()
    } else {
        playerDanmakuSuspendedForSettings = false
        applyDanmakuSettingsToView(target)
        syncDanmakuClockNow()
    }
}

/**
 * 拉这一集的弹幕。
 *
 * 实现在 :shared 的 DanmakuLoader：与电视端、手机信息流
 * **同一份代码**（同一集不重拉、旧回包丢弃、隐藏时不发请求、边拉边画）。
 */
internal fun PhonePlayerActivity.loadDanmaku(
    episodeId: String,
    seriesId: String,
    platformId: String = uiContent.activeSourceId(),
    clearOnSwitch: Boolean = false,
) {
    // 主动换集立刻停住旧弹幕：load 是异步的，等它落地时缓冲期旧弹幕还在走。
    if (clearOnSwitch) playerDanmakuLoader.clear()
    // **不再等首帧再发请求**（原先是 StartupDeferredTasks，最长要等 30 秒）。
    // 请求走 IO 线程，不占渲染；等首帧才开始，等于把整个网络往返压到画面之后，
    // 表现就是「视频已经在播，弹幕迟迟不来」。是否上屏仍由弹幕层的首帧闸门管。
    val exo = player
    val sameMedia = exo?.currentMediaItem?.mediaId == episodeId
    val pictureAlreadyUp = sameMedia && exo?.playbackState == Player.STATE_READY
    playerDanmakuLoader.load(
        episodeId,
        seriesId,
        platformId = platformId,
        clearOnSwitch = clearOnSwitch,
        pictureAlreadyUp = pictureAlreadyUp,
    )
    if (isInPictureInPictureNow()) setPictureInPictureDanmakuVisible(false)
    if (exo?.playbackState == Player.STATE_READY && lastFrameAt > 0L) {
        playerDanmakuLoader.onFrameRendered(exo.currentPosition)
        syncDanmakuClockNow()
    }
}

/** 把播放位置 / 播放状态 / 倍速推给弹幕层（每帧只读，不回调播放器）。 */
internal fun PhonePlayerActivity.syncDanmakuClock(
    positionMs: Long,
    running: Boolean,
    speed: Float,
) {
    playerDanmakuLoader.syncClock(positionMs, running, speed)
}

/** 播放器事件到达时立刻采样，不等每秒 tick。 */
internal fun PhonePlayerActivity.syncDanmakuClockNow() {
    if (playerDanmakuSuspendedForSettings) return
    com.hgtv.star.shared.media.DanmakuClockSync.syncFromPlayer(
        player = player,
        loader = playerDanmakuLoader,
        view = danmakuTarget(),
    )
}

/**
 * 用户跳转：作废时钟去重基准，保证紧接着的 [syncDanmakuClockNow] 一定重新对齐。
 *
 * 只调 `resetCursor()` 不够：跳转后的采样值可能和上一次完全相同（比如连着两次拖到
 * 0 秒），`syncClock` 会把它当成「没变化」直接跳过，视图时钟就停在跳转前的位置，
 * 跳转点之前的弹幕被整段跳过——表现就是「拖回开头，弹幕空两三秒才出来」。
 */
internal fun PhonePlayerActivity.resyncDanmakuClock() {
    playerDanmakuLoader.resyncClock()
}

/**
 * 切形态后把这一集的弹幕接到新那一层上。
 *
 * 竖屏与全屏是两个独立的弹幕 SurfaceView，数据在视图内部；不重放的话，
 * 竖屏看着有弹幕、一点全屏就空了。位置 / 状态 / 倍速一并带过去，
 * 新那一层从当前进度接着滚，不是从头再放一遍。
 */
internal fun PhonePlayerActivity.replayDanmaku() {
    if (!playerDanmakuLoader.loaded) return
    val target = danmakuTarget() ?: return
    // 同一层不重复重放：applyMode 同步一次、布局完再补一次，两层都重排一遍没有意义。
    if (target === playerDanmakuReplayTarget) return
    val p = player ?: return
    playerDanmakuLoader.replay(p.currentPosition, p.isPlaying, p.playbackParameters.speed)
    playerDanmakuReplayTarget = target
    if (isInPictureInPictureNow()) target.mode = DanmakuMode.HIDDEN
}
