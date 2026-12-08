// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.media

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.RectF
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.Danmaku
import com.hgtv.star.core.DanmakuMode
import com.hgtv.star.core.DanmakuSpeed
import com.hgtv.star.shared.compat.lowEndTv
import kotlin.math.roundToInt

/**
 * 弹幕层（SurfaceView 宿主）：独立图层 + 软件画布。
 *
 * **为什么电视端换 `SurfaceView`**：`TextureView` 的内容要先进应用窗口的缓冲区，
 * 再和整个窗口一起被 SurfaceFlinger 合成——1080p 的透明窗口每帧重合成一次，实测
 * 窗口图层只能跑到 20~30fps（应用 CPU 才 0.45 核，瓶颈在合成）。`SurfaceView` 是独立
 * 图层，合成面积就是这块 surface 自己；HWC 若能给它一个 plane，合成成本接近零。
 *
 * 电视端使用 media overlay；手机端视频仍是 TextureView，因此手机实例会把弹幕
 * Surface 放到窗口上方，并关闭自绘黑边，避免盖住控制层或从底部透出旧页面。
 *
 * 两个必须遵守的约束（这台 S905L3B 上验证过）：
 * * **不能用 `visibility=INVISIBLE/GONE` 隐藏**——系统会销毁 surface，再显示时重建，
 *   第一帧露黑底。保持 `VISIBLE`，用「提交一帧全透明 + 停帧」来隐藏。
 * * `alpha=0` 对独立图层不生效，所以透明度必须画进像素里（`setFormat(TRANSLUCENT)`），
 *   不能靠 View 的 alpha。
 */
class DanmakuSurfaceView(
    context: Context,
    zOrderOnTop: Boolean = false,
    paintLetterbox: Boolean = true,
) : SurfaceView(context),SurfaceHolder.Callback,DanmakuLayer {
    private val lowEnd=context.applicationContext.lowEndTv()
    private var unitScaleValue=0f
    @Volatile private var surfaceReady=false
    private var fixedWidth=0
    private var fixedHeight=0
    private val surfaceLock=Any()
    private val renderThreadLock=Any()
    private var renderThread: HandlerThread?=null
    private var renderHandler: Handler?=null
    private var renderChoreographer: Choreographer?=null

    private val renderer=DanmakuRenderer(
        lowEnd=lowEnd,
        densityProvider={ if(unitScaleValue>0f) unitScaleValue else resources.displayMetrics.density },
        requestRender={ delay -> requestFrame(delay) },
        clearSurface={ clearSurfaceNow() },
        renderStateChanged={ onRenderStateChangedListener?.invoke() },
    )
        .apply { this.paintLetterbox=paintLetterbox }

    private var frameScheduled=false
    private var scheduledDelayMs=0L
    private val frameCallback=object: Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled=false
            scheduledDelayMs=0L
            if(!surfaceReady || !renderer.isSurfaceActive) return
            drawSurfaceFrame(frameTimeNanos)
        }
    }

    init {
        // 独立图层 + 逐像素透明。TV 视频是另一个 SurfaceView，用 media overlay；
        // 手机视频是 TextureView，只能把弹幕 Surface 放到窗口上方再逐像素透明合成。
        holder.setFormat(PixelFormat.TRANSLUCENT)
        if(zOrderOnTop) {
            setZOrderMediaOverlay(false)
            setZOrderOnTop(true)
        } else {
            setZOrderMediaOverlay(true)
        }
        holder.addCallback(this)
        isFocusable=false
        isClickable=false
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override var unitScale: Float
        get()=unitScaleValue
        set(value) { unitScaleValue=value }

    override var onRenderStateChangedListener: (() -> Unit)?=null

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
    override fun requestRedraw() {
        requestFrame(0L)
        invalidate()
    }

    // ------------------------------------------------------------------
    // 生命周期与画布
    // ------------------------------------------------------------------

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ensureRenderThread()
        renderer.onHostAttached()
    }

    override fun onDetachedFromWindow() {
        cancelScheduledFrame()
        renderer.onHostDetached()
        stopRenderThread()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View,visibility: Int) {
        super.onVisibilityChanged(changedView,visibility)
        if(visibility!=VISIBLE) cancelScheduledFrame()
        renderer.onHostVisibility(visibility==VISIBLE)
    }

    override fun onSizeChanged(w: Int,h: Int,oldw: Int,oldh: Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        configureSurfaceBuffer(w,h)
        renderer.onSizeChanged(w,h)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        ensureRenderThread()
        surfaceReady=true
        renderer.onSurfaceAvailable()
    }

    override fun surfaceChanged(holder: SurfaceHolder,format: Int,width: Int,height: Int) {
        renderer.onSurfaceSizeChanged()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // 先拿 surfaceLock 等当前正在 renderThread 上执行的那一帧 unlockCanvasAndPost 完成，
        // 避免 surface 销毁后继续 lockCanvas/unlockCanvasAndPost。
        synchronized(surfaceLock) {
            surfaceReady=false
            renderer.onSurfaceDestroyed()
        }
        cancelScheduledFrame()
    }

    private fun ensureRenderThread(): Handler {
        synchronized(renderThreadLock) {
            renderHandler?.let { return it }
            val thread=HandlerThread("hgtv-danmaku-render").apply {
                priority=Thread.NORM_PRIORITY+1
                start()
            }
            val handler=Handler(thread.looper)
            renderThread=thread
            renderHandler=handler
            return handler
        }
    }

    private fun stopRenderThread() {
        synchronized(renderThreadLock) {
            val handler=renderHandler ?: return
            val thread=renderThread
            renderHandler=null
            renderThread=null
            handler.post {
                renderChoreographer?.removeFrameCallback(frameCallback)
                renderChoreographer=null
                frameScheduled=false
                scheduledDelayMs=0L
                thread?.quitSafely()
            }
        }
    }

    private fun activeChoreographer(): Choreographer =
        renderChoreographer ?: Choreographer.getInstance().also { renderChoreographer=it }

    private fun cancelScheduledFrame() {
        val handler=synchronized(renderThreadLock) { renderHandler } ?: return
        handler.post {
            renderChoreographer?.removeFrameCallback(frameCallback)
            frameScheduled=false
            scheduledDelayMs=0L
        }
    }

    private fun requestFrame(delayMs: Long=0L) {
        if(!surfaceReady || !renderer.isSurfaceActive) return
        val handler=if(Looper.myLooper()==synchronized(renderThreadLock) { renderThread?.looper }) {
            synchronized(renderThreadLock) { renderHandler } ?: return
        } else {
            ensureRenderThread()
        }
        val scheduleOnRender={
            if(surfaceReady && renderer.isSurfaceActive) {
                val choreographer=activeChoreographer()
                // 已挂载次帧零延迟回调时不反复撤除重排，降低 Choreographer 队列抖动
                if(!(frameScheduled && delayMs<=0L && scheduledDelayMs<=0L)) {
                    if(frameScheduled && delayMs<=0L) {
                        choreographer.removeFrameCallback(frameCallback)
                        frameScheduled=false
                    }
                    if(!frameScheduled) {
                        frameScheduled=true
                        scheduledDelayMs=delayMs.coerceAtLeast(0L)
                        if(delayMs<=0L) choreographer.postFrameCallback(frameCallback)
                        else choreographer.postFrameCallbackDelayed(frameCallback,delayMs)
                    }
                }
            }
        }
        if(Looper.myLooper()==handler.looper) scheduleOnRender() else handler.post(scheduleOnRender)
    }

    /**
     * **在独立渲染线程用软件画布绘制，不阻塞主 UI 线程，也不用 `lockHardwareCanvas()`。**
     *
     * 真机上试过硬件画布：`lockHardwareCanvas` 会为这块 surface 再建一个 EGL 上下文与
     * 硬件缓冲，S905L3B 上直接把 EGL 资源耗尽；现在保留软件光栅化并将 `lockCanvas/draw`
     * 移出主线程，避免主 UI 掉帧同时兼容所有低配电视硬件。
     */
    private fun drawSurfaceFrame(frameTimeNanos: Long=-1L) {
        synchronized(surfaceLock) {
            if(!surfaceReady || !renderer.isSurfaceActive) return
            val canvas=runCatching { holder.lockCanvas() }.getOrNull() ?: return
            try {
                renderer.draw(canvas,frameTimeNanos)
            } finally {
                runCatching { holder.unlockCanvasAndPost(canvas) }
            }
        }
    }

    private fun clearSurfaceNow() {
        val handler=synchronized(renderThreadLock) { renderHandler } ?: return
        handler.post {
            synchronized(surfaceLock) {
                if(!surfaceReady) return@synchronized
                val canvas=runCatching { holder.lockCanvas() }.getOrNull() ?: return@synchronized
                try {
                    canvas.drawColor(Color.TRANSPARENT,PorterDuff.Mode.CLEAR)
                } finally {
                    runCatching { holder.unlockCanvasAndPost(canvas) }
                }
            }
        }
    }

    /**
     * 低配电视把缓冲降到 720P：独立图层本来就要被合成器放大，
     * 内部少画一半像素，HWC / GPU 的混合面积也随之下降。
     */
    private fun configureSurfaceBuffer(viewWidth: Int,viewHeight: Int) {
        if(!lowEnd || viewWidth<=0 || viewHeight<=0) return
        val scale=minOf(
            1f,
            LOW_END_SURFACE_MAX_WIDTH.toFloat()/viewWidth,
            LOW_END_SURFACE_MAX_HEIGHT.toFloat()/viewHeight,
        )
        val width=(viewWidth*scale).roundToInt().coerceAtLeast(1)
        val height=(viewHeight*scale).roundToInt().coerceAtLeast(1)
        if(width==fixedWidth && height==fixedHeight) return
        fixedWidth=width
        fixedHeight=height
        runCatching { holder.setFixedSize(width,height) }
    }

    private companion object {
        const val LOW_END_SURFACE_MAX_WIDTH=AppConfig.Danmaku.LOW_END_SURFACE_MAX_WIDTH
        const val LOW_END_SURFACE_MAX_HEIGHT=AppConfig.Danmaku.LOW_END_SURFACE_MAX_HEIGHT
    }
}
