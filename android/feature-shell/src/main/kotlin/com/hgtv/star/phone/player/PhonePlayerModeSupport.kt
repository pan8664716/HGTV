// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.view.View
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.player.api.Player
import com.hgtv.star.core.VideoFrameMode
import com.hgtv.star.core.toFit
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.resizeMode
import com.hgtv.star.shared.media.DanmakuLayer

internal const val PHONE_PORTRAIT_DANMAKU_TOP_GAP_DP=16f

/**
 * 横竖屏切换后的输出面交接。
 *
 * 旧 `SurfaceView` 的销毁和新页面布局不一定在同一帧完成。立即挂载时可能碰到：
 * 新页还没有 ViewHolder、Surface 尚未创建，或 `PlaybackView.player` / PlaybackPlayer 的
 * Surface 已指向同一实例而重挂被短路。结果就是继续出声，但实际输出面为空。
 *
 * 这里等新形态完成布局后强制重挂；若重挂后短时间内仍没有新视频帧，再强制一次。
 * 不改媒体源、不 seek、不暂停音频。
 */
internal fun PhonePlayerActivity.scheduleCurrentPlayerSurfaceRebind(
    baselineFrameAt: Long = lastFrameAt,
    attempts: Int = 12,
) {
    if (!playerRootInitialized) return
    val exo = player ?: return
    val token = ++playerSurfaceRebindToken
    android.util.Log.i(
        "HGTV-PHONE",
        "surface rebind armed attempts=$attempts player=${System.identityHashCode(exo)}",
    )

    fun attachCurrent(): Boolean = if (playerLandscapeMode) {
        attachCurrentPlayerToLandscapePagerPage(force = true)
    } else {
        attachCurrentPlayerToPagerPage(force = true).also { attached ->
            if (attached) reconcilePlayerPagerWindow()
        }
    }

    fun tick(remaining: Int) {
        root.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            if (token != playerSurfaceRebindToken || player !== exo) return@postDelayed
            if (playerLandscapeMode) {
                if (
                    playerLandscapePagerInitialized &&
                    playerLandscapePager.currentItem != index
                ) {
                    playerLandscapePager.setCurrentItem(index, false)
                }
            } else if (
                playerEpisodePagerInitialized &&
                playerEpisodePager.currentItem != index
            ) {
                playerEpisodePager.setCurrentItem(index, false)
            }
            if (remaining <= 0) {
                android.util.Log.i(
                    "HGTV-PHONE",
                    "surface rebind exhausted player=${System.identityHashCode(exo)} " +
                        "lastFrame=$lastFrameAt baseline=$baselineFrameAt",
                )
                return@postDelayed
            }
            // 解码 / 寻址进行中禁止强制重挂：IJK 在 prepare 与 accurate-seek
            // 期间被二次 setSurface 会重置 vout，把 pending 的视频帧全部丢弃
            // ——本集画面冻结、音频照走，直到下一集（真机 17:58 时间线实证，
            // 只有带断点续播寻址的重建路径会命中）。非 READY 只等待不重挂，
            // READY 后仍无帧才视为输出面真的坏了去强制重挂。
            if (exo.playbackState != Player.STATE_READY) {
                tick(remaining - 1)
                return@postDelayed
            }
            // 视图已持有该播放器时**绝不重绑**：对已连接窗口的 IJK 再
            // setSurface 会触发 reconfigure_codec，窗口连接竞争时
            // nativeWindowConnect 直接 -22 失败，解码线程进入 dequeue
            // 异常死循环（真机 18:36 configure failed 实证）。绑定但无帧
            // 属于解码层故障，交给看门狗，不做视图层手术。
            if (isPlayerOnVisibleOutput(exo)) {
                return@postDelayed
            }
            // 重建的新实例必须绑到可见面（旧实例已先释放/不持窗）。
            attachCurrent()
            val boundAt = android.os.SystemClock.elapsedRealtime()
            root.postDelayed({
                if (isFinishing || isDestroyed) return@postDelayed
                if (token != playerSurfaceRebindToken || player !== exo) return@postDelayed
                if (!exo.playWhenReady) return@postDelayed
                // 绑定后帧继续流动 → 收工；无新帧 → 再绑（真自愈）。
                if (lastFrameAt > boundAt) return@postDelayed
                if (remaining > 0) tick(remaining - 1)
            }, 500L)
            // 首跳必须快：激活后 400ms 无绑定动作会让可见页短暂无人渲染
            // （旧实现 48ms 即绑）。首跳 60ms，其余 400ms 慢循环盯帧。
        }, if (remaining == attempts) 60L else 400L)
    }

    tick(attempts)
}

/**
 * 当前可见输出面是否已经持有该播放器。
 *
 * 重挂循环以它决定是否动手：视图已持有同一实例时绝不再 setSurface——
 * IJK 硬解对已连接窗口做 reconfigure 会 nativeWindowConnect -22，
 * 解码线程进入 dequeue 异常死循环（真机实证）。
 */
internal fun PhonePlayerActivity.isPlayerOnVisibleOutput(exo: PlaybackPlayer): Boolean =
    if (playerLandscapeMode) {
        (playerLandscapeVideoInitialized && playerLandscapeVideo.player === exo) ||
            playerLandscapePager.pageAt(index)?.video?.player === exo
    } else {
        (hostPortraitVideoInitialized && hostPortraitVideo.player === exo) ||
            playerEpisodePager.pageAt(index)?.playerView?.player === exo ||
            playerPage.playerView.player === exo
    }

/**
 * 手机竖屏“顶部信息栏”和弹幕共用的落点。
 *
 * 正式播放页与推荐流顶部栏高度相同，但过去推荐流用文字锚点、正式页用
 * `topInset + topGap`，两边首行位置不一致。统一走这一处后：
 * 轨道顶边 = 顶栏底边 + 8dp，文字再吃弹幕层自己的 16dp 呼吸位。
 */
internal fun DanmakuLayer.alignBelowPhonePortraitChrome(bottomPx: Int, infoGapPx: Int) {
    topTextAnchorPx=null
    topGapDp=PHONE_PORTRAIT_DANMAKU_TOP_GAP_DP
    topInsetPx=bottomPx.coerceAtLeast(0)+infoGapPx.coerceAtLeast(0)
}

/**
 * 新形态那一层的入场过渡：淡入 + 从 97% 放到原尺寸。
 *
 * 为什么需要它：播放页声明了 `configChanges=orientation`，转屏**不重建 Activity**，
 * 系统因此也不给任何窗口转场——applyMode() 一执行，竖屏那一整套就换成横屏那一整套，
 * 中间一帧过渡都没有，读起来就是「啪」一下。
 *
 * 为什么缩放只给 3%：横屏那一层里是 PlaybackView（SurfaceView），放大倍数一大，
 * 边缘会露出黑边、部分机型上还会闪一下。这里靠淡入撑过渡，缩放只做一点点「推进感」。
 */
internal fun PhonePlayerActivity.animateModeEnter(view: View) {
    view.animate().cancel()
    view.alpha = 0f
    view.scaleX = 0.97f
    view.scaleY = 0.97f
    view.animate().alpha(1f).scaleX(1f).scaleY(1f)
        .setDuration(PhonePlayerActivity.MODE_TRANSITION_MS)
        .setInterpolator(android.view.animation.DecelerateInterpolator())
        .start()
}

/**
 * 手机弹幕从顶部播放信息下方开始；电视不设置动态避让，使用共享层的统一顶部呼吸位。
 */
internal fun PhonePlayerActivity.syncDanmakuTopInset() {
    if (!playerPageInitialized) return
    if (playerLandscapeMode) {
        if (!playerLandInfoRowInitialized || !playerLandDanmakuInitialized) return
        if (playerLandInfoRowBottom > 0) {
            playerLandDanmaku.topInsetPx = playerLandInfoRowBottom + dp(2)
            if (playerLandscapePagerInitialized) {
                playerLandscapePager.pages().forEach {
                    it.danmaku.topInsetPx = playerLandInfoRowBottom + dp(2)
                }
            }
        }
        return
    }
    if (playerPortraitTopBottom <= 0) return
    val pages = if (playerEpisodePagerInitialized) {
        playerEpisodePager.pages()
    } else {
        listOf(playerPage)
    }
    pages.forEach { page ->
        page.danmakuView.alignBelowPhonePortraitChrome(
            bottomPx=playerPortraitTopBottom,
            infoGapPx=dp(8),
        )
    }
}

/** 横屏也按用户的「画面模式」落画面，不按片源方向强制放大。 */
internal fun PhonePlayerActivity.applyLandscapeResize() {
    // 竖屏片源不再因为方向被强制 ZOOM：那会把 9:16 的画面裁成中间一条，
    // 换集时尤其明显。用户想铺满可以自己选「等比铺满」。
    playerLandscapeVideo.resizeMode =
        (library?.frameMode ?: VideoFrameMode.FIT).toFit().resizeMode()
    syncLandscapeLetterboxImpl()
}
