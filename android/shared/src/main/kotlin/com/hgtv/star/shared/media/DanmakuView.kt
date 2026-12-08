// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.media

import android.content.Context
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.view.Choreographer
import android.view.TextureView
import android.view.View
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.Danmaku
import com.hgtv.star.core.DanmakuMode
import com.hgtv.star.core.DanmakuSpeed
import com.hgtv.star.shared.compat.lowEndTv
import kotlin.math.roundToInt

/**
 * 弹幕层（TextureView 回退宿主）：软件画布。
 *
 * **为什么仍保留 `TextureView`**：`SurfaceView` 是独立图层，走
 * `composition type=DEVICE`（HWC 叠加层）合成，和 window 里的文字 / 按钮
 * 不在同一条更新路径上。放在 `ViewPager2` 这类滚动容器里时，翻页那一帧
 * 弹幕层会落后若干帧，表现为弹幕整体漂移、和画面错位；视频层换成
 * `TextureView` 后它还会被整块盖住（独立图层在 window 之下）。
 *
 * `TextureView` 是普通 View，与视频 / 文字同 buffer 合成，滚动时严格同帧。
 * 代价是每帧多一次 GPU 合成，`lockCanvas` 是软件画布。
 *
 * 绘制 / 排程 / 时钟全在 [DanmakuRenderer] 里，这里只负责画布与生命周期。
 * 电视旋转画面时，SurfaceView 的父级旋转无法作用到独立图层，因此回退到 TextureView。
 */
class DanmakuView(context: Context) : TextureView(context),TextureView.SurfaceTextureListener,DanmakuLayer {
    private val lowEnd=context.applicationContext.lowEndTv()
    private var unitScaleValue=0f

    /** 设备形态系数：大于 0 时用它当 density（电视按设计画布等比缩放）。 */
        override var unitScale: Float
        get()=unitScaleValue
        set(value) { unitScaleValue=value }

    private val renderer=DanmakuRenderer(
        lowEnd=lowEnd,
        densityProvider={ if(unitScaleValue>0f) unitScaleValue else resources.displayMetrics.density },
        requestRender={ delay -> requestFrame(delay) },
        clearSurface={ clearSurfaceNow() },
        renderStateChanged={ onRenderStateChangedListener?.invoke() },
    )

        override var onRenderStateChangedListener: (() -> Unit)?=null

    private val choreographer=Choreographer.getInstance()
    private var frameScheduled=false
    private var scheduledDelayMs=0L
    private var fixedSurfaceWidth=0
    private var fixedSurfaceHeight=0
    private val frameCallback=object: Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled=false
            scheduledDelayMs=0L
            if(!renderer.isSurfaceActive) return
            drawSurfaceFrame(frameTimeNanos)
        }
    }

    init {
        surfaceTextureListener=this
        // TextureView 默认不透明；弹幕层必须透明，否则会把下面的画面整块盖住。
        isOpaque=false
        isFocusable=false
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility=VISIBLE
        alpha=1f
    }

    // ------------------------------------------------------------------
    // 公开属性：全部转发给内核
    // ------------------------------------------------------------------

        override var mode: DanmakuMode
        get()=renderer.mode
        set(value) { renderer.mode=value }

        override var textScale: Float
        get()=renderer.textScale
        set(value) { renderer.textScale=value }

        override var minTextSizeDp: Float
        get()=renderer.minTextSizeDp
        set(value) { renderer.minTextSizeDp=value }

        override var sizeFollowsLongEdge: Boolean
        get()=renderer.sizeFollowsLongEdge
        set(value) { renderer.sizeFollowsLongEdge=value }

        override var mergeRepeats: Boolean
        get()=renderer.mergeRepeats
        set(value) { renderer.mergeRepeats=value }

        override var mergeMinCount: Int
        get()=renderer.mergeMinCount
        set(value) { renderer.mergeMinCount=value }

        override var effectsEnabled: Boolean
        get()=renderer.effectsEnabled
        set(value) { renderer.effectsEnabled=value }

        override var topInsetPx: Int
        get()=renderer.topInsetPx
        set(value) { renderer.topInsetPx=value }

        override var topGapDp: Float
        get()=renderer.topGapDp
        set(value) { renderer.topGapDp=value }

        override var topTextAnchorPx: Int?
        get()=renderer.topTextAnchorPx
        set(value) { renderer.topTextAnchorPx=value }

        override var textAlpha: Float
        get()=renderer.textAlpha
        set(value) { renderer.textAlpha=value }

        override var speed: DanmakuSpeed
        get()=renderer.speed
        set(value) { renderer.speed=value }

        override var letterboxRect: RectF?
        get()=renderer.letterboxRect
        set(value) { renderer.letterboxRect=value }

        override val isSurfaceReady: Boolean get()=renderer.isSurfaceReady
        override val isSurfaceActive: Boolean get()=renderer.isSurfaceActive
        override val isClockRunning: Boolean get()=renderer.isClockRunning

    // ------------------------------------------------------------------
    // 公开方法
    // ------------------------------------------------------------------

        override fun setDanmaku(items: List<Danmaku>)=renderer.setDanmaku(items)
        override fun appendDanmaku(items: List<Danmaku>)=renderer.appendDanmaku(items)
        override fun clear()=renderer.clear()
        override fun resetCursor()=renderer.resetCursor()

        override fun setClock(positionMs: Long,running: Boolean)=renderer.setClock(positionMs,running)

        override fun setClock(positionMs: Long,running: Boolean,speed: Float)=renderer.setClock(positionMs,running,speed)

        override fun nudgeClock(positionMs: Long,speed: Float)=renderer.nudgeClock(positionMs,speed)

        override fun markFrameRendered(positionMs: Long)=renderer.markFrameRendered(positionMs)
        override fun clockPositionMillis(): Long=renderer.clockPositionMillis()
        override fun pauseClock()=renderer.pauseClock()
    override fun beginTransition(
        allowTimeoutFallback: Boolean,
        pictureAlreadyUp: Boolean,
    )=renderer.beginTransition(allowTimeoutFallback,pictureAlreadyUp)
        override fun stopClock()=renderer.stopClock()
    override fun requestRedraw() { invalidate() }

    // ------------------------------------------------------------------
    // 生命周期与画布
    // ------------------------------------------------------------------

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        renderer.onHostAttached()
    }

    override fun onDetachedFromWindow() {
        choreographer.removeFrameCallback(frameCallback)
        frameScheduled=false
        scheduledDelayMs=0L
        renderer.onHostDetached()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View,visibility: Int) {
        super.onVisibilityChanged(changedView,visibility)
        if(visibility!=VISIBLE) {
            choreographer.removeFrameCallback(frameCallback)
            frameScheduled=false
            scheduledDelayMs=0L
        }
        renderer.onHostVisibility(visibility==VISIBLE)
    }

    override fun onSizeChanged(w: Int,h: Int,oldw: Int,oldh: Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        configureSurfaceBuffer(w,h)
        renderer.onSizeChanged(w,h)
    }

    private fun requestFrame(delayMs: Long=0L) {
        if(!renderer.isSurfaceActive) return
        if(frameScheduled) {
            if(delayMs>0L || scheduledDelayMs<=0L) return
            choreographer.removeFrameCallback(frameCallback)
        }
        frameScheduled=true
        scheduledDelayMs=delayMs.coerceAtLeast(0L)
        if(delayMs<=0L) choreographer.postFrameCallback(frameCallback)
        else choreographer.postFrameCallbackDelayed(frameCallback,delayMs)
    }

    private fun drawSurfaceFrame(frameTimeNanos: Long=-1L) {
        val canvas=runCatching { lockCanvas() }.getOrNull() ?: return
        try {
            renderer.draw(canvas,frameTimeNanos)
        } finally {
            runCatching { unlockCanvasAndPost(canvas) }
        }
    }

    /** 把画布擦成全透明（无内容时提交一帧透明，避免最后一帧残留）。 */
    private fun clearSurfaceNow() {
        val canvas=runCatching { lockCanvas() }.getOrNull() ?: return
        try {
            canvas.drawColor(Color.TRANSPARENT,PorterDuff.Mode.CLEAR)
        } finally {
            runCatching { unlockCanvasAndPost(canvas) }
        }
    }

    /**
     * 低配电视的透明弹幕层由 HWC 走 Client 合成，1080P 缓冲每帧都要额外清屏和整屏混合。
     * 内部降到 720P 后仍按视图坐标绘制，最终由 SurfaceFlinger 放大铺满画面；帧率不降。
     */
    private fun configureSurfaceBuffer(viewWidth: Int,viewHeight: Int) {
        if(!lowEnd || viewWidth<=0 || viewHeight<=0) return
        val scale=minOf(
            1f,
            LOW_END_SURFACE_MAX_WIDTH.toFloat()/viewWidth,
            LOW_END_SURFACE_MAX_HEIGHT.toFloat()/viewHeight,
        )
        val surfaceWidth=(viewWidth*scale).roundToInt().coerceAtLeast(1)
        val surfaceHeight=(viewHeight*scale).roundToInt().coerceAtLeast(1)
        if(surfaceWidth==fixedSurfaceWidth && surfaceHeight==fixedSurfaceHeight) return
        fixedSurfaceWidth=surfaceWidth
        fixedSurfaceHeight=surfaceHeight
        // TextureView 没有 `holder.setFixedSize`：降采样改走 SurfaceTexture 的
        // 默认缓冲尺寸，内核绘制时按实际画布尺寸再缩放一次。
        runCatching { surfaceTexture?.setDefaultBufferSize(surfaceWidth,surfaceHeight) }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture,width: Int,height: Int) {
        configureSurfaceBuffer(width,height)
        renderer.onSurfaceAvailable()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture,width: Int,height: Int) {
        renderer.onSurfaceSizeChanged()
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        renderer.onSurfaceDestroyed()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture)=Unit

    private companion object {
        const val LOW_END_SURFACE_MAX_WIDTH=AppConfig.Danmaku.LOW_END_SURFACE_MAX_WIDTH
        const val LOW_END_SURFACE_MAX_HEIGHT=AppConfig.Danmaku.LOW_END_SURFACE_MAX_HEIGHT
    }
}
