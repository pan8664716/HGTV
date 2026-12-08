// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.media

import android.graphics.RectF
import com.hgtv.star.core.Danmaku
import com.hgtv.star.core.DanmakuMode
import com.hgtv.star.core.DanmakuSpeed

/**
 * 弹幕层对外暴露的全部能力。
 *
 * 两个宿主都实现它：
 * * [DanmakuSurfaceView] —— `SurfaceView`，手机与电视默认使用；电视走 media overlay，
 *   手机视频仍是 TextureView，因此手机实例置顶到窗口之上并逐像素透明合成。
 * * [DanmakuView] —— `TextureView`，只保留给电视旋转画面的回退路径。
 *
 * 播放页、加载器、设置页只依赖这个接口，不关心底下是哪种 View。
 */
interface DanmakuLayer {
    var mode: DanmakuMode
    var textScale: Float
    var textAlpha: Float
    var speed: DanmakuSpeed
    var mergeRepeats: Boolean
    var mergeMinCount: Int
    var effectsEnabled: Boolean
    var topInsetPx: Int
    var topGapDp: Float
    var topTextAnchorPx: Int?
    var sizeFollowsLongEdge: Boolean
    var minTextSizeDp: Float
    var unitScale: Float
    var letterboxRect: RectF?
    var onRenderStateChangedListener: (() -> Unit)?

    val isSurfaceReady: Boolean
    val isSurfaceActive: Boolean
    /** 时钟是否在走。宿主重建 / 换层后用它判断要不要重新落一次时钟。 */
    val isClockRunning: Boolean

    fun setDanmaku(items: List<Danmaku>)
    fun appendDanmaku(items: List<Danmaku>)
    fun clear()
    fun resetCursor()

    fun setClock(positionMs: Long, running: Boolean)
    fun setClock(positionMs: Long, running: Boolean, speed: Float)
    /** 连续播放中的无感漂移微调：优先以细微速率收敛偏差，避免单帧硬跳造成弹幕顿挫。 */
    fun nudgeClock(positionMs: Long, speed: Float) = setClock(positionMs, true, speed)

    fun markFrameRendered(positionMs: Long)
    fun clockPositionMillis(): Long
    fun pauseClock()
    fun beginTransition(
        allowTimeoutFallback: Boolean = true,
        pictureAlreadyUp: Boolean = false,
    )
    fun stopClock()

    /** 让宿主重画一帧（设置变化后没有新数据也要刷新）。 */
    fun requestRedraw()
}
