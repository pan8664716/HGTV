// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.media
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.TextureView
import android.view.View
import java.util.concurrent.Executors
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.Danmaku
import com.hgtv.star.core.DanmakuHighlight
import com.hgtv.star.core.DanmakuHighlightRound
import com.hgtv.star.core.DANMAKU_MERGE_MIN_RANGE
import com.hgtv.star.core.DanmakuMode
import com.hgtv.star.core.DanmakuRepeat
import com.hgtv.star.core.DanmakuSpeed
import com.hgtv.star.core.planHighlights
import com.hgtv.star.core.repeatGroups
import com.hgtv.star.shared.compat.lowEndTv
import kotlin.math.roundToInt

/**
 * 弹幕渲染内核：数据、排程、时钟、绘制、文字图集全在这里，**与 View 无关**。
 *
 * 为什么要抽出来：手机端必须用 `TextureView`（在 `ViewPager2` 里翻页时独立图层会
 * 落后几帧），而电视端没有滚动容器、用 `SurfaceView` 才能拿到 HWC 叠加层。
 * 两种宿主共用同一份内核，避免把这一千多行逻辑维护两遍。
 *
 * 宿主只负责三件事：提供画布（[draw]）、报尺寸（[onSizeChanged]）、
 * 报生命周期（[onSurfaceAvailable] / [onHostAttached] / [onHostVisibility]）。
 */
class DanmakuRenderer(
    private val lowEnd: Boolean,
    private val densityProvider: () -> Float,
    /** 请求宿主在 [delayMs] 毫秒后回调 [draw]。去重与真正的帧调度由宿主负责。 */
    private val requestRender: (delayMs: Long) -> Unit,
    /** 请求宿主把画布擦成全透明（无内容时提交一帧透明，避免最后一帧残留）。 */
    private val clearSurface: () -> Unit,
    /** 可绘制状态变化（surface 就绪 / 隐藏 / 可见性），宿主据此刷新黑边遮罩等。 */
    private val renderStateChanged: () -> Unit,
) {
    private val renderLock=Any()

    /** 宿主视图尺寸。由 [onSizeChanged] 写入。 */
    var width=0
    var height=0

    private companion object {
        const val BASE_SCROLL_SECONDS=AppConfig.Danmaku.BASE_SCROLL_SECONDS
        const val BOTTOM_INSET_DP=AppConfig.Danmaku.BOTTOM_INSET_DP
        const val LANE_GAP_TEXT=AppConfig.Danmaku.LANE_GAP_TEXT
        const val LANE_GAP_VERTICAL=AppConfig.Danmaku.LANE_GAP_VERTICAL
        const val LANE_MIN_GAP_DP=AppConfig.Danmaku.LANE_MIN_GAP_DP
        const val MAX_DELAY_MS=AppConfig.Danmaku.MAX_DELAY_MS
        const val HIGHLIGHT_SCALE=AppConfig.Danmaku.HIGHLIGHT_SCALE
        const val HIGHLIGHT_PAD_DP=AppConfig.Danmaku.HIGHLIGHT_PAD_DP
        const val HIGHLIGHT_COUNTER_FULL_COUNT=AppConfig.Danmaku.HIGHLIGHT_COUNTER_FULL_COUNT
        const val HIGHLIGHT_COUNTER_MAX_SCALE=AppConfig.Danmaku.HIGHLIGHT_COUNTER_MAX_SCALE
        const val HIGHLIGHT_COUNTER_WARM_COLOR=AppConfig.Danmaku.HIGHLIGHT_COUNTER_WARM_COLOR
        const val HIGHLIGHT_COUNTER_HOT_COLOR=AppConfig.Danmaku.HIGHLIGHT_COUNTER_HOT_COLOR
        const val HIGHLIGHT_COUNTER_PULSE_MIN_COUNT=AppConfig.Danmaku.HIGHLIGHT_COUNTER_PULSE_MIN_COUNT
        const val HIGHLIGHT_COUNTER_PULSE_DURATION_MS=AppConfig.Danmaku.HIGHLIGHT_COUNTER_PULSE_DURATION_MS
        const val HIGHLIGHT_COUNTER_PULSE_MAX_SCALE=AppConfig.Danmaku.HIGHLIGHT_COUNTER_PULSE_MAX_SCALE
        const val SPRITE_AHEAD_MS=AppConfig.Danmaku.SPRITE_AHEAD_MS
        const val SPRITE_REFRESH_MS=AppConfig.Danmaku.SPRITE_REFRESH_MS
        const val SEEK_BACK_TOLERANCE_MS=AppConfig.Danmaku.SEEK_BACK_TOLERANCE_MS
        const val LINE_POOL_LIMIT=AppConfig.Danmaku.LINE_POOL_LIMIT
        const val LOW_END_SURFACE_MAX_WIDTH=AppConfig.Danmaku.LOW_END_SURFACE_MAX_WIDTH
        const val LOW_END_SURFACE_MAX_HEIGHT=AppConfig.Danmaku.LOW_END_SURFACE_MAX_HEIGHT
        /** 挂起弹幕等开播的最长时间：超时（长缓冲 / 暂停播放）也铺开，避免永远空白。 */
        const val TRANSITION_RELEASE_TIMEOUT_MS=5_000L
        /**
         * 播放时钟向前跳超过这个值就重建当前窗口。
         *
         * 横坐标由时钟推算，跳转本身不会算错；但若不重建，`nextGroupIndex` 需要从旧位置
         * 一路扫到新位置——快进十分钟要遍历几千条弹幕并逐条测量文字，主线程直接卡死。
         */
        const val SEEK_FORWARD_TOLERANCE_MS=2_000L
        /** 跳转重建时回看的历史窗口：要覆盖最慢的一条弹幕横穿屏幕的时长。 */
        const val MAX_TRAVERSE_MS=18_000L
        /**
         * 轨道速度区间（相对标准速度）。
         *
         * 每条轨道取一个固定系数：同轨内所有弹幕同速（永不追尾），相邻轨道速度不同，
         * 屏幕上才会看到快慢错落——这是「每条轨道速度都一样」那一条问题的正解。
         */
        const val LANE_SPEED_MIN=0.86f
        const val LANE_SPEED_MAX=1.14f
        /** 每条轨道允许同时存在的弹幕上限：超过说明这一轨已经过载。 */
        const val MAX_LINES_PER_LANE=4
        /** 挤不上轨道的弹幕最多排队几条（再多就丢弃，宁可少一条也不叠字）。 */
        const val PENDING_PER_LANE=3
        /** 每帧最多吸收 6% 帧间隔的时钟漂移，避免单帧硬跳造成弹幕顿挫。 */
        const val DRIFT_STEER_RATIO=0.06
        /** Choreographer VSync 时间戳与系统单调钟最大允许偏离，防止异常驱动污染外推。 */
        const val VSYNC_SANITY_WINDOW_NANOS=500_000_000L
        /**
         * 分组重建线程：进程内共用一条。
         *
         * 每个弹幕层各起一条线程在手机上是纯浪费（竖屏、横屏、信息流相邻页各一个 View），
         * 而分组重建本身很短，串行足够。
         */
        private val groupExecutor=Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable,"hgtv-danmaku-groups").apply {
                isDaemon=true
                priority=Thread.NORM_PRIORITY-1
            }
        }
    }

    /**
     * 一条正在屏幕上滚动的弹幕。
     *
     * **横坐标只由 [bornMs]（进入右边缘的播放时间）与 [speedPx] 推算**，不做逐帧累加：
     * `x = viewWidth - (now - bornMs) * speedPx`。暂停时 now 不动，画面自然冻结；
     * 拖动进度条时同一时刻算出来的位置永远相同，不会出现「先消失再凭空冒出来」。
     */
    private class Line {
        var bornMs=0L
        var durationMs=0L
        var width=0f
        var x=0f
        /** 本条的移动速度，px/ms。同轨同速，跨轨不同。 */
        var speedPx=0f
        var lane=0
        var groupKey=""
        /**
         * 这一条要画的文字（也是图集的 key）。
         *
         * 表情标签在解析阶段就被剥掉了（见 `stripDanmakuTags`），因此每条弹幕都是
         * 一段纯文本：要么整条贴一张图集，要么整条 `drawText`，不再有「文字+图片」
         * 混排的逐帧路径。
         */
        var text: String=""

        val endMs get()=bornMs+durationMs
        /** 右侧边缘的横坐标：轨道「尾巴」按它比较。 */
        val rightEdge get()=x+width

        fun bind(
            bornMs: Long,
            durationMs: Long,
            width: Float,
            lane: Int,
            groupKey: String,
            text: String,
        ) {
            this.bornMs=bornMs
            this.durationMs=durationMs
            this.width=width
            this.x=0f
            this.speedPx=0f
            this.lane=lane
            this.groupKey=groupKey
            this.text=text
        }

        fun clear() {
            bornMs=0L
            durationMs=0L
            width=0f
            x=0f
            speedPx=0f
            lane=0
            groupKey=""
            text=""
        }
    }

    private val fill=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color=Color.WHITE
        typeface=Typeface.DEFAULT_BOLD
        isSubpixelText=true
    }
    private val edge=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color=0xB3000000.toInt()
        style=Paint.Style.STROKE
        typeface=Typeface.DEFAULT_BOLD
        strokeJoin=Paint.Join.ROUND
        isSubpixelText=true
    }
    private val hlFill=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color=Color.WHITE
        typeface=Typeface.DEFAULT_BOLD
        isSubpixelText=true
    }
    private val hlEdge=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color=0xCC000000.toInt()
        style=Paint.Style.STROKE
        typeface=Typeface.DEFAULT_BOLD
        strokeJoin=Paint.Join.ROUND
        isSubpixelText=true
    }
    private val counterFill=Paint(Paint.ANTI_ALIAS_FLAG)
    private val counterEdge=Paint(Paint.ANTI_ALIAS_FLAG)
    private val plate=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color=0x99000000.toInt()
        style=Paint.Style.FILL
    }
    private val letterboxPaint=Paint().apply {
        color=Color.BLACK
        isAntiAlias=false
    }
    private val spritePaint=Paint(Paint.FILTER_BITMAP_FLAG)
    private val spriteDst=RectF()
    private val plateRect=RectF()
    private val fillMetrics=Paint.FontMetrics()
    private val hlMetrics=Paint.FontMetrics()
    private val counterMetrics=Paint.FontMetrics()
    /**
     * 文字图集尺寸。
     *
     * 只备「屏上 + 未来 [SPRITE_AHEAD_MS]」的文字，用不到 2048×1024 那么大：
     * 那块 8MB 位图是手机端多页面并存时的主要内存开销。低配电视再降一档。
     */
    private val spriteAtlasWidth=if(lowEnd) 1024 else 1280
    private val spriteAtlasHeight=if(lowEnd) 512 else 768
    private var spriteAtlas: DanmakuSpriteAtlas?=null
    private var nextSpriteRefreshAt=0L
    private val density: Float get()=densityProvider()

    // 参照 ByteDance DanmakuRenderEngine 的分层与缓冲思路：
    // 滚动层只保留播放点附近的数据，高亮层独立排程；行对象循环复用，避免重排时整集分配。
    private val activeLines=mutableListOf<Line>()
    private val linePool=java.util.ArrayDeque<Line>(64)
    /**
     * 挤不上轨道、暂时没地方放的弹幕（引擎里的 LayerBuffer）。
     *
     * 有界：满了就丢弃最旧的。宁可少一条，也不要把两条叠在同一行同一时刻——
     * 那正是「弹幕多的时候互相覆盖」的来源。
     */
    private val pendingLines=java.util.ArrayDeque<Line>(16)
    /** 每轨最右一条：碰撞只看它，不必遍历整条轨道。 */
    private var laneTails=arrayOfNulls<Line>(0)
    private val maxLiveLines: Int get()=laneCount*MAX_LINES_PER_LANE
    private var raw: List<Danmaku> = emptyList()
    /** 已经收进来的条目指纹：追加窗口时用它去重，不再整表重建。 */
    private val rawKeys=mutableSetOf<String>()
    private var groups: List<DanmakuRepeat> = emptyList()
    private var highlights: List<DanmakuHighlightRound> = emptyList()
    private var highlightedKeys: Set<String> = emptySet()
    private val hlKeys=Array(DanmakuHighlight.MAX_SLOTS){""}
    private val hlWidths=FloatArray(DanmakuHighlight.MAX_SLOTS)
    private var highlightCursor=0
    /** 上一帧的播放时钟：只用来识别跳转，横坐标不靠它累加。 */
    private var lastTickMs=-1L
    /** 已经排到时间轴的哪一点：分组在后台重建后按它把游标放回原位。 */
    private var lastScheduledMs=-1L
    private var nextGroupIndex=0
    private val scheduledGroupKeys=mutableSetOf<String>()
    private var scheduleDirty=true
    private val main=Handler(Looper.getMainLooper())
    /** 分组重建的代次：回主线程时凭它丢弃已经过期的结果。 */
    @Volatile private var groupGeneration=0
    private var laneCount=0
    private var laneHeight=0f
    private var laneTop=0f
    private var laneGap=0f
    private var baseTextSize=0f
    private var highlightSize=0f
    private val edgeAlpha=0xB3

    var mode: DanmakuMode=DanmakuMode.DEFAULT
        get()=synchronized(renderLock) { field }
        set(value) {
            synchronized(renderLock) {
                if(field==value) return
                field=value
                reconfigureMode()
            }
        }

    var textScale: Float=1f
        get()=synchronized(renderLock) { field }
        set(value) {
            synchronized(renderLock) {
                if(field==value) return
                field=value
                applyTextMetrics()
                reconfigureVisual()
            }
        }

    var minTextSizeDp: Float=10f
        get()=synchronized(renderLock) { field }
        set(value) {
            synchronized(renderLock) {
                val next=value.coerceIn(1f,72f)
                if(field==next) return
                field=next
                applyTextMetrics()
                reconfigureVisual()
            }
        }

    var sizeFollowsLongEdge: Boolean=false
        get()=synchronized(renderLock) { field }
        set(value) {
            synchronized(renderLock) {
                if(field==value) return
                field=value
                if(width>0 && height>0) {
                    baseTextSize=baseSizeFor(width,height)
                    applyTextMetrics()
                    reconfigureVisual()
                }
            }
        }

    var mergeRepeats: Boolean=true
        get()=synchronized(renderLock) { field }
        set(value) {
            synchronized(renderLock) {
                if(field==value) return
                field=value
                relayout()
            }
        }

    var mergeMinCount: Int=2
        get()=synchronized(renderLock) { field }
        set(value) {
            synchronized(renderLock) {
                val next=value.coerceIn(DANMAKU_MERGE_MIN_RANGE)
                if(field==next) return
                field=next
                relayout()
            }
        }

    var effectsEnabled: Boolean=true
        get()=synchronized(renderLock) { field }
        set(value) {
            synchronized(renderLock) {
                if(field==value) return
                field=value
                requestFrame()
            }
        }

    var topInsetPx: Int=0
        get()=synchronized(renderLock) { field }
        set(value) {
            synchronized(renderLock) {
                if(field==value) return
                field=value
                reconfigureVisual()
            }
        }

    /**
     * 平台追加的顶部间距。
     *
     * TV 与手机竖屏显式设置为 16dp；手机横屏保持 0，沿用原有的动态 topInset。
     */
    var topGapDp: Float=0f
        get()=synchronized(renderLock) { field }
        set(value) {
            synchronized(renderLock) {
                val next=value.coerceAtLeast(0f)
                if(field==next) return
                field=next
                reconfigureVisual()
            }
        }

    /**
     * 可选的首行文字顶边锚点。
     *
     * [topInsetPx] 对齐的是轨道框顶边，文字还会因字体基线和行内间距向下偏移。
     * 需要紧贴宿主覆盖层时设置本项，按文字实际绘制边界对齐。
     */
    var topTextAnchorPx: Int?=null
        get()=synchronized(renderLock) { field }
        set(value) {
            synchronized(renderLock) {
                val next=value?.coerceAtLeast(0)
                if(field==next) return
                field=next
                reconfigureVisual()
            }
        }

    var textAlpha: Float=1f
        get()=synchronized(renderLock) { field }
        set(value) {
            synchronized(renderLock) {
                if(field==value) return
                field=value
                applyTextMetrics()
                requestFrame()
            }
        }

    var speed: DanmakuSpeed=DanmakuSpeed.NORMAL
        get()=synchronized(renderLock) { field }
        set(value) {
            synchronized(renderLock) {
                if(field==value) return
                field=value
                reconfigureVisual()
            }
        }

    private val highlightSlots: Int
        get() = DanmakuHighlight.slotsForLines(mode.lineLimit)

    private var clockBaseMs=0.0
    private var clockBaseNanos=System.nanoTime()
    private var driftRemainingMs=0.0
    private var lastDriftStepNanos=clockBaseNanos
    private var clockSpeed=1f
    private var clockRunning=false
    private var transitionHold=false
    private var transitionTimeoutFallback=true
    private var transitionBaseMs=0.0
    private var transitionBaseNanos=clockBaseNanos
    private var transitionBaseAt=0L
    private var transitionSpeed=1f
    private var transitionRunning=false
    private var pendingDanmaku: List<Danmaku>?=null
    private var transitionClockReady=false
    private var transitionTimeoutPosted=false
    private val clearBandHeights=IntArray(3) { -1 }
    private var activeBandBottomPx=0f
    var letterboxRect: RectF?=null
        get()=synchronized(renderLock) { field }
        set(value) {
            synchronized(renderLock) {
                field=value?.let(::RectF)
                resetClearBands()
                requestFrame()
            }
        }
    /** 是否由弹幕 Surface 自己画 FIT 黑边；手机端关闭，交给播放器窗口兜底。 */
    var paintLetterbox: Boolean=true
    val isSurfaceReady: Boolean get()=synchronized(renderLock) { surfaceReady }
    val isSurfaceActive: Boolean get()=synchronized(renderLock) { canDraw }
    val isClockRunning: Boolean get()=synchronized(renderLock) { clockRunning }
    private var surfaceReady=false
    private var hostAttached=false
    private var hostVisible=true
    /** 能不能往画布上画：surface 就绪 + 没被隐藏 + 宿主可见且挂在窗口上。 */
    private val canDraw: Boolean get()=surfaceReady && !surfaceHidden && hostVisible && hostAttached

    /**
     * 本集视频是否已经真正出过首帧。弹幕首批就等这个信号——比 STATE_READY 可靠：
     * 真机上出现过 READY 1ms 后又回 BUFFERING、6 秒后才真正出帧的情况，
     * 若认 READY 弹幕会提前铺开、出帧后再重排，看起来就是「先跑出来又清空重跑」。
     */
    private var frameRendered=false

    /** 不改速度档：沿用当前速度。 */
    fun setClock(positionMs: Long,running: Boolean) {
        synchronized(renderLock) {
            setClock(positionMs,running,clockSpeed)
        }
    }

    fun setClock(positionMs: Long,running: Boolean,speed: Float) {
        synchronized(renderLock) {
            val nowNanos=System.nanoTime()
            clockBaseMs=positionMs.coerceAtLeast(0L).toDouble()
            clockBaseNanos=nowNanos
            lastDriftStepNanos=nowNanos
            driftRemainingMs=0.0
            clockSpeed=speed.coerceIn(0.25f,4f)
            clockRunning=running
            tryReleaseTransition()
            requestFrame()
        }
    }

    /** 连续播放下按细微速率逐步收敛时钟偏差，不在单帧里硬跳坐标。 */
    fun nudgeClock(positionMs: Long,speed: Float) {
        synchronized(renderLock) {
            val nowNanos=System.nanoTime()
            val nextSpeed=speed.coerceIn(0.25f,4f)
            if(!clockRunning || transitionHold) {
                setClock(positionMs,true,nextSpeed)
                return
            }
            val current=clockPositionDoubleLocked(nowNanos)
            val target=positionMs.coerceAtLeast(0L).toDouble()
            val diff=target-current
            if(kotlin.math.abs(diff)>DanmakuClockSync.DRIFT_HARD_SNAP_MS) {
                setClock(positionMs,true,nextSpeed)
                return
            }
            if(nextSpeed!=clockSpeed) {
                clockBaseMs=current
                clockBaseNanos=nowNanos
                lastDriftStepNanos=nowNanos
                clockSpeed=nextSpeed
            }
            driftRemainingMs=if(kotlin.math.abs(diff)<=DanmakuClockSync.DRIFT_IGNORE_MS) 0.0 else diff
        }
    }

    /**
     * 视频真正出了首帧：此时才放行挂起的弹幕。
     * [positionMs] 用首帧那一刻的播放位置对齐，避免弹幕从 0 开始而画面已经走到别处。
     */
    fun markFrameRendered(positionMs: Long) {
        synchronized(renderLock) {
            frameRendered=true
            removeTransitionTimeout()
            if(positionMs>=0L) {
                val nowNanos=System.nanoTime()
                clockBaseMs=positionMs.toDouble()
                clockBaseNanos=nowNanos
                lastDriftStepNanos=nowNanos
                driftRemainingMs=0.0
            }
            tryReleaseTransition()
            requestFrame()
        }
    }

    /** 挂起的弹幕在「已出首帧」或「超时兜底」后铺开。 */
    private fun tryReleaseTransition(forceTimeout: Boolean=false) {
        if(!transitionHold) return
        // 过渡开始时画面已经在播（transitionRunning 为真）：说明画面早就在了，
        // 这一集不会再有新的 onRenderedFirstFrame 回调。继续等下去就是
        // 「进了播放页 / 转了个屏，弹幕一直不出现」——开屏不立即响应的根因之一。
        if(!frameRendered && transitionRunning) frameRendered=true
        if(!frameRendered) {
            if(!forceTimeout) {
                if(!transitionTimeoutFallback) return
                val timedOut=SystemClock.elapsedRealtime()-transitionBaseAt>=TRANSITION_RELEASE_TIMEOUT_MS
                if(!timedOut) return
            }
            if(pendingDanmaku==null) {
                // 没等到首帧也没有弹幕：结束过渡，别让时钟一直停在过去。
                transitionHold=false
                transitionClockReady=false
                removeTransitionTimeout()
                requestFrame()
                return
            }
        }
        val items=pendingDanmaku
        pendingDanmaku=null
        transitionHold=false
        transitionClockReady=false
        removeTransitionTimeout()
        // 首帧已出但这一集可能压根没弹幕（pending 为空）：也要结束过渡，
        // 否则 clockPositionMillis 会一直走 transition 分支，时钟停在过去。
        if(items!=null) replaceDanmaku(items)
    }

    private fun clockPositionDoubleLocked(sampleNanos: Long): Double {
        if(transitionHold) {
            if(!transitionRunning) return transitionBaseMs
            val elapsedMs=(sampleNanos-transitionBaseNanos).coerceAtLeast(0L)/1_000_000.0
            return transitionBaseMs+elapsedMs*transitionSpeed
        }
        if(!clockRunning) return clockBaseMs
        val elapsedMs=(sampleNanos-clockBaseNanos).coerceAtLeast(0L)/1_000_000.0
        return clockBaseMs+elapsedMs*clockSpeed
    }

    fun clockPositionMillis(): Long = synchronized(renderLock) {
        clockPositionDoubleLocked(System.nanoTime()).toLong()
    }

    fun pauseClock() {
        synchronized(renderLock) {
            if(!clockRunning) return
            val nowNanos=System.nanoTime()
            clockBaseMs=clockPositionDoubleLocked(nowNanos)
            clockBaseNanos=nowNanos
            lastDriftStepNanos=nowNanos
            driftRemainingMs=0.0
            clockRunning=false
            requestFrame()
        }
    }

    fun beginTransition(
        allowTimeoutFallback: Boolean=true,
        pictureAlreadyUp: Boolean=false,
    ) {
        synchronized(renderLock) {
            if(transitionHold) return
            val nowNanos=System.nanoTime()
            transitionTimeoutFallback=allowTimeoutFallback
            transitionBaseMs=clockPositionDoubleLocked(nowNanos)
            transitionBaseNanos=nowNanos
            transitionBaseAt=SystemClock.elapsedRealtime()
            transitionSpeed=clockSpeed
            // 宿主在 beginTransition 之前往往已经 clear() 停过时钟。换集 / 接手播放器时
            // 画面其实已经在走，只靠 clockRunning 会把这条信号丢掉，于是首批弹幕一直
            // 挂在闸门后面等一个永远不会再来的 onRenderedFirstFrame。
            transitionRunning=clockRunning || pictureAlreadyUp
            transitionHold=true
            transitionClockReady=false
            pendingDanmaku=null
            removeTransitionTimeout()
            // 新的一集要重新等它自己的首帧；不能继承上一集的 frameRendered。
            frameRendered=false
            scheduleTransitionTimeout()
            requestFrame()
        }
    }

    /**
     * 超时兜底必须由计时器主动触发。
     *
     * 只在 [setClock] / [markFrameRendered] 里检查超时是不够的：弹幕数据晚于首帧到达时，
     * 播放器可能不再回调任何事件，挂起的那份就永远等不到放行——用户看到的是
     * 「刚开播没有弹幕，拖一下进度条才出来」。这里按过渡开始时间补一个定时器。
     */
    private val transitionTimeout=Runnable {
        synchronized(renderLock) {
            transitionTimeoutPosted=false
            if(!transitionHold) return@Runnable
            if(!frameRendered && !transitionTimeoutFallback) return@Runnable
            tryReleaseTransition(forceTimeout=true)
        }
    }

    private fun scheduleTransitionTimeout() {
        if(!transitionHold || frameRendered || !transitionTimeoutFallback || transitionTimeoutPosted) return
        transitionTimeoutPosted=true
        main.postDelayed(transitionTimeout,TRANSITION_RELEASE_TIMEOUT_MS)
    }

    private fun removeTransitionTimeout() {
        if(!transitionTimeoutPosted) return
        transitionTimeoutPosted=false
        main.removeCallbacks(transitionTimeout)
    }

    fun stopClock() {
        synchronized(renderLock) {
            val nowNanos=System.nanoTime()
            clockRunning=false
            clockBaseMs=0.0
            clockBaseNanos=nowNanos
            lastDriftStepNanos=nowNanos
            driftRemainingMs=0.0
        }
    }
    /**
     * 弹幕层是否处于「无内容」状态。
     *
     * 保持 VISIBLE + alpha=1，用 [clearSurfaceNow] 提交一帧全透明来「隐藏」。
     * 绘制循环在 surfaceHidden 时不再排帧，画布上就停在那一帧透明画面上。
     * SurfaceView 与 TextureView 都沿用这条规则：清一帧透明再停帧，
     * 避免最后一帧残留在画面上。
     */
    private var surfaceHidden=true

    private fun setSurfaceShown(show: Boolean) {
        val changed=surfaceHidden==show
        if(!show && !surfaceHidden) clearSurface()
        surfaceHidden=!show
        if(show) requestFrame()
        if(changed) renderStateChanged()
    }

    fun setDanmaku(items: List<Danmaku>) {
        synchronized(renderLock) {
            // 首帧还没出：挂起等 markFrameRendered 放行。
            // 首帧已出但弹幕晚到（网络慢于画面）：直接铺开，此时不会再有第二次首帧回调。
            if(transitionHold && !transitionClockReady && !frameRendered) {
                pendingDanmaku=items
                scheduleTransitionTimeout()
                return
            }
            transitionHold=false
            transitionClockReady=false
            pendingDanmaku=null
            replaceDanmaku(items)
        }
    }

    /**
     * 追加后台线程陆续取到的弹幕。
     *
     * 只更新数据缓冲并排入当前播放点之后的新内容，不清空已上屏的行，也不重排它们。
     */
    fun appendDanmaku(items: List<Danmaku>) {
        if(items.isEmpty()) return
        synchronized(renderLock) {
            // 挂起期间（等视频开播）后续窗口也不能绕过闸门显示，否则弹幕会先跑出来；
            // 合并进 pendingDanmaku，等 setClock 落地时和首包一起铺开。
            if(transitionHold && !frameRendered) {
                pendingDanmaku=(pendingDanmaku.orEmpty()+items).distinctBy(::fingerprint)
                scheduleTransitionTimeout()
                return
            }
            // 追加窗口按时间递增到达：直接接在尾部即可，只有乱序回包（罕见）才重排一次。
            // 旧实现每次都重建整张 LinkedHashMap 去重，一集四十个窗口就是四十次全量
            // 字符串分配——主线程周期性卡顿、开屏迟迟不见弹幕，都有它一份。
            val fresh=ArrayList<Danmaku>(items.size)
            for(item in items) if(rawKeys.add(fingerprint(item))) fresh+=item
            if(fresh.isEmpty()) return
            val lastOffset=raw.lastOrNull()?.offsetMs ?: Long.MIN_VALUE
            raw=if(fresh.first().offsetMs>=lastOffset) raw+fresh
                else (raw+fresh).sortedBy { it.offsetMs }
            rebuildGroupsAsync()
            if(mode==DanmakuMode.HIDDEN) {
                setSurfaceShown(false)
                return
            }
            setSurfaceShown(true)
            requestFrame()
        }
    }

    private fun fingerprint(item: Danmaku)="${item.offsetMs}:${item.text}"

    fun clear() {
        synchronized(renderLock) {
            stopClock()
            removeTransitionTimeout()
            transitionHold=false
            transitionClockReady=false
            pendingDanmaku=null
            frameRendered=false
            resetClearBands()
            groupGeneration++
            raw=emptyList()
            rawKeys.clear()
            highlights=emptyList()
            highlightCursor=0
            releaseSpriteAtlas()
            nextSpriteRefreshAt=0L
            clearHighlightMetrics()
            relayout()
        }
    }

    /** 宿主挂到窗口上。图集不在这里分配：没有弹幕要画时不该先占一块位图。 */
    fun onHostAttached() {
        synchronized(renderLock) {
            hostAttached=true
            nextSpriteRefreshAt=0L
            // 页面在过渡期间被回收再挂回来时，超时定时器已经随 onHostDetached 撤掉。
            // 不补这一次，挂起的首批弹幕会一直等下去（换页后「要拖一下进度条才出弹幕」）。
            if(transitionHold) tryReleaseTransition()
            if(transitionHold) scheduleTransitionTimeout()
            refreshSpriteAtlas(clockPositionMillis())
            requestFrame()
        }
    }

    fun onHostDetached() {
        synchronized(renderLock) {
            hostAttached=false
            surfaceReady=false
            removeTransitionTimeout()
            releaseSpriteAtlas()
        }
    }

    /** 宿主可见性变化（不可见时停帧）。 */
    fun onHostVisibility(visible: Boolean) {
        synchronized(renderLock) {
            hostVisible=visible
            renderStateChanged()
            if(visible) requestFrame()
        }
    }

    private fun replaceDanmaku(items: List<Danmaku>) {
        raw=items.sortedBy { it.offsetMs }
        rawKeys.clear()
        raw.forEach { rawKeys.add(fingerprint(it)) }
        relayout()
    }

    /**
     * 数据 / 字号 / 轨道容量变化后的整体重排。
     *
     * 走**无缝重建**：不清空屏幕，而是按当前时钟把仍该留在屏上的弹幕重新摆回原位
     *（[rebaseScrollSchedule]）。用户看到的画面是连续的，不会闪一下再冒出来。
     */
    private fun relayout() {
        groupGeneration++
        groups=buildGroups(raw)
        val nowMs=clockPositionMillis()
        layoutLanes()
        refreshHighlights(nowMs)
        nextSpriteRefreshAt=0L
        scheduleDirty=true
        setSurfaceShown(mode!=DanmakuMode.HIDDEN && raw.isNotEmpty())
        scheduleScrollWindow(nowMs)
        refreshSpriteAtlas(nowMs)
        requestFrame()
    }

    private fun buildGroups(items: List<Danmaku>): List<DanmakuRepeat> =
        if(mergeRepeats) repeatGroups(items,minCount=mergeMinCount)
        else items.map { DanmakuRepeat(it.text,listOf(it.offsetMs)) }

    /**
     * 后台重建分组，回主线程再换上去。
     *
     * `repeatGroups` 要做归一化加五次正则，一集三千条约几十毫秒。放在主线程上，
     * 每收到一个补页窗口就卡一次——开屏拖沓、滚动周期性顿一下，都有它一份。
     * 计算只读 [raw] 的快照，换列表是引用赋值，不会撕裂。
     */
    private fun rebuildGroupsAsync() {
        val snapshot=raw
        val merge=mergeRepeats
        val threshold=mergeMinCount
        val generation=++groupGeneration
        groupExecutor.execute {
            val next=runCatching {
                if(merge) repeatGroups(snapshot,minCount=threshold)
                else snapshot.map { DanmakuRepeat(it.text,listOf(it.offsetMs)) }
            }.getOrNull() ?: return@execute
            main.post {
                synchronized(renderLock) {
                    if(generation!=groupGeneration || !hostAttached) return@post
                    groups=next
                    // 游标按「已经排到哪一点」放回去。已排过的 key 仍被 scheduledGroupKeys
                    // 挡着，所以新数据插进来也不会让同一句再上一次屏。
                    nextGroupIndex=lowerBound(lastScheduledMs)
                    // 后续窗口是边播边追加的；这里必须跟着重排聚合，否则首批没达到
                    // 阈值时 highlights 会一直是空的，后面明明已经聚合够数也不上屏。
                    refreshHighlights(clockPositionMillis())
                    requestFrame()
                }
            }
        }
    }

    private fun lowerBound(ms: Long): Int {
        var low=0
        var high=groups.size
        while(low<high) {
            val mid=(low+high) ushr 1
            if(groups[mid].firstMs<ms) low=mid+1 else high=mid
        }
        return low
    }

    /**
     * 行数 / 字号 / 速度变化：重排轨道与高亮，已上屏的内容按当前时钟重新落位。
     *
     * 不再「保留旧横坐标、只排未来的行」——那套写法要求全屏同速，一旦轨道速度不同，
     * 旧行的位置和排程表就对不上，密集时必然叠字。
     */
    private fun reconfigureMode() {
        // 0 行时整层不画，图集那几 MB 位图没有存在意义：直接还给系统。
        if(mode==DanmakuMode.HIDDEN) releaseSpriteAtlas()
        rebuildDynamicSchedule(clockPositionMillis())
    }

    private fun reconfigureVisual()=rebuildDynamicSchedule(clockPositionMillis())

    private fun rebuildDynamicSchedule(nowMs: Long) {
        layoutLanes()
        refreshHighlights(nowMs)
        nextSpriteRefreshAt=0L
        scheduleDirty=true
        setSurfaceShown(mode!=DanmakuMode.HIDDEN && raw.isNotEmpty())
        scheduleScrollWindow(nowMs)
        requestFrame()
    }

    /**
     * 按当前分组重建中央聚合排程。
     *
     * 增量窗口重建 `groups` 后也必须走这里：`planHighlights` 用 [highlights] 承接
     * 正在展示的轮次，聚合中的计数与结束时间才不会被一次重建打断。
     */
    private fun refreshHighlights(nowMs: Long) {
        highlights=if(mode==DanmakuMode.HIDDEN) emptyList()
        else planHighlights(
            groups,
            highlights,
            highlightSlots,
            mergeMinCount,
            nowMs,
        )
        highlightedKeys=highlights.mapTo(HashSet()) { it.group.key }
        highlightCursor=0
        while(highlightCursor<highlights.size && highlights[highlightCursor].endMs<=nowMs) {
            highlightCursor++
        }
    }

    private fun clearScrollLayer() {
        activeLines.forEach { recycleLine(it) }
        activeLines.clear()
        pendingLines.forEach { recycleLine(it) }
        pendingLines.clear()
        for(index in laneTails.indices) laneTails[index]=null
    }

    private fun obtainLine(): Line =
        if(linePool.isEmpty()) Line() else linePool.removeLast()

    private fun recycleLine(line: Line) {
        line.clear()
        if(linePool.size<LINE_POOL_LIMIT) linePool.addLast(line)
    }

    /**
     * `laneTails` 必须与 `laneCount` 等长。
     *
     * `layoutLanes()` 只负责算轨道数，而紧接着的 `rebaseScrollSchedule()` 会**按新轨道数
     * 直接索引** `laneTails[lane]`。两边不同步就会 `ArrayIndexOutOfBoundsException`
     * （切行数 1 → 2 时必现，崩在主线程）。所以扩缩容跟着 `laneCount` 一起做。
     */
    private fun ensureLaneTails() {
        if(laneTails.size!=laneCount) laneTails=arrayOfNulls(laneCount)
    }

    /** 每轨的「尾巴」= 该轨最右的一条。碰撞判定只跟它比，不必遍历整条轨道。 */
    private fun rebuildLaneTails() {
        ensureLaneTails()
        for(index in laneTails.indices) laneTails[index]=null
        for(line in activeLines) {
            val lane=line.lane
            if(lane !in laneTails.indices) continue
            val tail=laneTails[lane]
            if(tail==null || line.rightEdge>tail.rightEdge) laneTails[lane]=line
        }
    }

    /**
     * 滚动层主循环（参照 DanmakuRenderEngine 的 `ScrollLayer` / `ScrollLine`）。
     *
     * 1. 横坐标由时钟推算，不做逐帧累加：暂停 / 倍速 / 跳转都不会累积漂移；
     * 2. 出屏即回收，屏上最多 `轨道数 × 4` 条，内存有界；
     * 3. 新弹幕只在「本轨尾巴右边还有安全间距」时入场，挤不上就排队、超时丢弃，
     *    绝不把两条叠在同一行同一时刻；
     * 4. 时钟大跨度跳转只回看 [MAX_TRAVERSE_MS] 的历史窗口重建，不扫整集。
     */
    private fun scheduleScrollWindow(nowMs: Long, nowExactMs: Double=nowMs.toDouble()) {
        if(laneCount<=0) {
            if(activeLines.isNotEmpty() || pendingLines.isNotEmpty()) clearScrollLayer()
            return
        }
        val viewWidth=width.toFloat()
        if(viewWidth<=0f) return
        val jumped=scheduleDirty || lastTickMs<0L ||
            nowMs<lastTickMs-SEEK_BACK_TOLERANCE_MS ||
            nowMs>lastTickMs+SEEK_FORWARD_TOLERANCE_MS
        lastTickMs=nowMs
        if(jumped) {
            rebaseScrollSchedule(nowMs,nowExactMs)
            return
        }
        advanceActiveLines(nowExactMs,viewWidth)
        rebuildLaneTails()
        retryPending(nowMs,viewWidth)
        enqueueGroups(nowMs,viewWidth)
        lastScheduledMs=nowMs
        rebuildLaneTails()
    }

    /** 按出生时间与轨道速度把每一条摆到该在的位置；出屏的立即回收。 */
    private fun advanceActiveLines(nowExactMs: Double,viewWidth: Float) {
        for(index in activeLines.lastIndex downTo 0) {
            val line=activeLines[index]
            line.x=viewWidth-((nowExactMs-line.bornMs).coerceAtLeast(0.0)*line.speedPx).toFloat()
            if(line.rightEdge<=-laneGap) recycleLine(activeLines.removeAt(index))
        }
    }

    /**
     * 时钟跳转后重建当前窗口。
     *
     * 只回放 `now - MAX_TRAVERSE_MS` 之后出发的弹幕——那是唯一可能还留在屏幕上的部分。
     * 每一条都按「出生时间 + 本轨速度」直接算横坐标，因此重建前后的画面是连续的，
     * 不会出现「弹幕先消失、过一会儿又凭空冒出来」。
     */
    private fun rebaseScrollSchedule(nowMs: Long, nowExactMs: Double=nowMs.toDouble()) {
        clearScrollLayer()
        scheduledGroupKeys.clear()
        scheduleDirty=false
        lastTickMs=nowMs
        lastScheduledMs=nowMs
        highlightCursor=0
        nextSpriteRefreshAt=0L
        val historyStart=(nowMs-MAX_TRAVERSE_MS).coerceAtLeast(0L)
        // **游标必须先落到历史窗口，再看能不能画。** 宽度还没量出来时（刚换层、刚布局）
        // 会直接返回；若那时游标仍停在跳转前的位置，后续每一帧都会从旧位置继续排，
        // 跳转点之后的弹幕就一直不出来——用户读到的就是「拖回开头，半天没有弹幕」。
        nextGroupIndex=lowerBound(historyStart)
        val viewWidth=width.toFloat()
        if(viewWidth<=0f) return
        var index=nextGroupIndex
        while(index<groups.size && groups[index].firstMs<=nowMs) {
            val group=groups[index++]
            if(!scheduledGroupKeys.add(group.key)) continue
            if(group.key in highlightedKeys) continue
            val line=newLine(group)
            if(!placeHistoryLine(line,group.firstMs,nowExactMs,viewWidth)) recycleLine(line)
        }
        nextGroupIndex=index
        setSurfaceShown(mode!=DanmakuMode.HIDDEN && raw.isNotEmpty())
        rebuildLaneTails()
        requestFrame()
    }

    /** 取分段与测量宽度，装出一条待上屏的行（未定位）。 */
    private fun newLine(group: DanmakuRepeat): Line {
        val text=group.label
        val textWidth=fill.measureText(text)
        return obtainLine().apply {
            bind(group.firstMs,0L,textWidth,0,group.key,text)
        }
    }

    private fun placeHistoryLine(line: Line,bornMs: Long,nowExactMs: Double,viewWidth: Float): Boolean {
        if(activeLines.size>=maxLiveLines) return false
        val elapsed=(nowExactMs-bornMs).coerceAtLeast(0.0)
        // 上界取两者较小值：真出现失配时宁可少上一行，也不能让弹幕层把播放页崩掉。
        for(lane in 0 until minOf(laneCount,laneTails.size)) {
            val speed=laneSpeedPx(lane,viewWidth)
            val x=viewWidth-(elapsed*speed).toFloat()
            if(x+line.width<=-laneGap) continue
            if(!fitsBehind(laneTails[lane],x,speed)) continue
            enterLine(line,lane,speed,bornMs,x,viewWidth)
            return true
        }
        return false
    }

    /** 把到点的弹幕放进轨道；放不下就排队。 */
    private fun enqueueGroups(nowMs: Long,viewWidth: Float) {
        while(nextGroupIndex<groups.size && groups[nextGroupIndex].firstMs<=nowMs) {
            val group=groups[nextGroupIndex++]
            if(!scheduledGroupKeys.add(group.key)) continue
            if(group.key in highlightedKeys) continue
            val line=newLine(group)
            if(tryEnter(line,nowMs,viewWidth)) continue
            // 挤不上：排队等某条轨道空出来。超时或队列过深就丢弃——
            // 宁可少显示一条，也不要把两条叠在一起让用户看不清。
            if(nowMs-group.firstMs>MAX_DELAY_MS || pendingLines.size>=laneCount*PENDING_PER_LANE) {
                recycleLine(line)
            } else {
                pendingLines.addLast(line)
            }
        }
    }

    private fun retryPending(nowMs: Long,viewWidth: Float) {
        if(pendingLines.isEmpty()) return
        val iterator=pendingLines.iterator()
        while(iterator.hasNext()) {
            val line=iterator.next()
            if(nowMs-line.bornMs>MAX_DELAY_MS) {
                iterator.remove()
                recycleLine(line)
                continue
            }
            if(tryEnter(line,nowMs,viewWidth)) iterator.remove()
        }
    }

    /** 从右边缘入场：挑一条尾巴后面还有安全间距的轨道。 */
    private fun tryEnter(line: Line,nowMs: Long,viewWidth: Float): Boolean {
        if(activeLines.size>=maxLiveLines) return false
        for(lane in 0 until minOf(laneCount,laneTails.size)) {
            val speed=laneSpeedPx(lane,viewWidth)
            if(!fitsBehind(laneTails[lane],viewWidth,speed)) continue
            enterLine(line,lane,speed,nowMs,viewWidth,viewWidth)
            return true
        }
        return false
    }

    private fun enterLine(line: Line,lane: Int,speed: Float,bornMs: Long,x: Float,viewWidth: Float) {
        line.lane=lane
        line.speedPx=speed
        line.bornMs=bornMs
        line.x=x
        line.durationMs=(((viewWidth+line.width)/speed)).toLong().coerceAtLeast(1L)
        activeLines+=line
        laneTails[lane]=line
    }

    /**
     * 后一条能不能放在前一条后面。
     *
     * 同轨同速（速度只按轨道分），正常情况下不会追尾；这里仍保留追尾判断，
     * 是为了速度档位切换的那一瞬间——那时两条速度可能不同，新的一条要等前一条走远。
     */
    private fun fitsBehind(tail: Line?,newX: Float,newSpeed: Float): Boolean {
        if(tail==null) return true
        val tailRight=tail.rightEdge
        if(tailRight<=-laneGap) return true
        val space=newX-tailRight
        if(space<laneGap) return false
        if(tail.speedPx>=newSpeed) return true
        val catchUpMs=(space-laneGap)/(newSpeed-tail.speedPx)
        val exitMs=tailRight.coerceAtLeast(0f)/tail.speedPx
        return catchUpMs>=exitMs
    }

    /**
     * 本轨移动速度（px/ms）。
     *
     * 基础速度按「标准档横穿一屏用 [BASE_SCROLL_SECONDS] 秒」算，再乘一个**只与轨道号
     * 有关**的固定系数：同轨恒定、相邻轨不同，屏幕上的速度才有层次。
     * 系数用算式而不是随机数——重排、跳转、换字号都要得到同一个值，否则每次重建
     * 轨道速度都会变，看起来像弹幕在抽筋。
     */
    private fun laneSpeedPx(lane: Int,viewWidth: Float): Float {
        val base=viewWidth/BASE_SCROLL_SECONDS*speed.factor/1000f
        val unit=((lane*37+11)%23)/23f
        val factor=LANE_SPEED_MIN+(LANE_SPEED_MAX-LANE_SPEED_MIN)*unit
        return (base*factor).coerceAtLeast(0.001f)
    }

    /** 宿主尺寸变化。降采样缓冲是宿主自己的事（见 DanmakuView.configureSurfaceBuffer）。 */
    fun onSizeChanged(w: Int,h: Int) {
        synchronized(renderLock) {
            width=w
            height=h
            resetClearBands()
            baseTextSize=baseSizeFor(w,h)
            applyTextMetrics()
            relayout()
        }
    }

    private fun baseSizeFor(w: Int,h: Int): Float {
        val basis = if(sizeFollowsLongEdge) maxOf(w,h) else h
        return (basis*0.034f).coerceIn(density*18f,density*34f)
    }

    private fun applyTextMetrics() {
        val size=(baseTextSize*textScale).coerceIn(density*minTextSizeDp,density*72f)
        val alpha=textAlpha.coerceIn(0f,1f)
        if(size!=fill.textSize) {
            fill.textSize=size
            edge.textSize=size
            edge.strokeWidth=size*0.14f
            fill.getFontMetrics(fillMetrics)
            highlightSize=(size*HIGHLIGHT_SCALE).coerceAtMost(density*72f)
            hlFill.textSize=highlightSize
            hlEdge.textSize=highlightSize
            hlEdge.strokeWidth=highlightSize*0.16f
            hlFill.getFontMetrics(hlMetrics)
            spriteAtlas?.setStyle(size,edge.strokeWidth)
            clearHighlightMetrics()
        }
        fill.alpha=(255*alpha).toInt().coerceIn(0,255)
        edge.alpha=(edgeAlpha*alpha).toInt().coerceIn(0,255)
        hlFill.alpha=(255*alpha).toInt().coerceIn(0,255)
        hlEdge.alpha=(0xCC*alpha).toInt().coerceIn(0,255)
        plate.alpha=(0x99*alpha).toInt().coerceIn(0,255)
        spritePaint.alpha=fill.alpha
    }

    private fun clearHighlightMetrics() {
        hlKeys.fill("")
        hlWidths.fill(0f)
    }

    private fun layoutLanes() {
        val textBox=(fillMetrics.descent-fillMetrics.ascent)+fill.strokeWidth
        // 间距要覆盖**实际绘制宽度**：纯文本走图集贴图，贴图宽度含描边外扩，
        // 比 `measureText` 宽出几个像素。只按字号算间距，弹幕一密这点差就被吃掉，
        // 表现为同一行前后压字。
        laneGap=fill.textSize*LANE_GAP_TEXT+edge.strokeWidth*2f
        val verticalGap=maxOf(fill.textSize*LANE_GAP_VERTICAL,density*LANE_MIN_GAP_DP)
        laneHeight=textBox+verticalGap
        if(mode==DanmakuMode.HIDDEN || laneHeight<=0f) {
            laneCount=0
            ensureLaneTails()
            return
        }
        val anchor=topTextAnchorPx
        laneTop=if(anchor!=null) {
            val textTopOffset=laneHeight-fill.textSize*0.28f+fillMetrics.ascent-edge.strokeWidth*0.5f
            (anchor-textTopOffset).coerceAtLeast(0f)
        } else {
            topInsetPx.coerceAtLeast(0)+density*topGapDp
        }
        val bottom=height-BOTTOM_INSET_DP*density
        val byHeight=((bottom-laneTop).coerceAtLeast(0f)/laneHeight).toInt().coerceIn(0,24)
        laneCount=minOf(mode.lineLimit,byHeight)
        ensureLaneTails()
    }

    private fun resetClearBands() {
        clearBandHeights.fill(-1)
        activeBandBottomPx=0f
    }

    private fun stepDriftSteeringLocked(vsyncNanos: Long) {
        if(clockRunning && !transitionHold && driftRemainingMs!=0.0) {
            val stepDtMs=(vsyncNanos-lastDriftStepNanos).coerceIn(0L,100_000_000L)/1_000_000.0
            val maxStep=stepDtMs*DRIFT_STEER_RATIO
            val adjust=driftRemainingMs.coerceIn(-maxStep,maxStep)
            clockBaseMs+=adjust
            driftRemainingMs-=adjust
        }
        lastDriftStepNanos=vsyncNanos
    }

    /** 计算本帧实际占用画布底边（逻辑像素），只清空覆盖三缓冲历史最大弹幕带区域。 */
    private fun computeContentBottomLogical(nowMs: Long): Float {
        if(mode==DanmakuMode.HIDDEN || laneCount<=0) return 0f
        var maxBottom=0f
        if(activeLines.isNotEmpty()) {
            var maxLane=0
            for(line in activeLines) if(line.lane>maxLane) maxLane=line.lane
            val laneBottom=laneTop+(maxLane+1)*laneHeight+edge.strokeWidth*2f+4f
            if(laneBottom>maxBottom) maxBottom=laneBottom
        }
        if(highlights.isNotEmpty()) {
            var index=highlightCursor
            var maxSlot=-1
            var scanned=0
            while(index<highlights.size && scanned<32) {
                val round=highlights[index]
                if(round.startMs>nowMs) break
                if(nowMs<round.endMs) {
                    val slot=round.slot.coerceIn(0,DanmakuHighlight.MAX_SLOTS-1)
                    if(slot>maxSlot) maxSlot=slot
                }
                index++
                scanned++
            }
            if(maxSlot>=0) {
                val hlBottom=highlightCenterY(maxSlot)+highlightRowHeight()*0.6f+density*8f
                if(hlBottom>maxBottom) maxBottom=hlBottom
            }
        }
        return maxBottom
    }

    /**
     * 把当前一帧画到宿主给的画布上。
     *
     * 使用 Choreographer VSync 的 [frameTimeNanos]（与 System.nanoTime 同源单调钟）
     * 进行亚毫秒位置推算，消除线程唤醒抖动，并按三缓冲最大弹幕带做局部清屏。
     */
    fun draw(canvas: Canvas,frameTimeNanos: Long=-1L) {
        synchronized(renderLock) {
            val rawNanos=System.nanoTime()
            val vsyncNanos=if(
                frameTimeNanos>0L &&
                kotlin.math.abs(rawNanos-frameTimeNanos)<VSYNC_SANITY_WINDOW_NANOS
            ) frameTimeNanos else rawNanos
            stepDriftSteeringLocked(vsyncNanos)
            val nowExact=clockPositionDoubleLocked(vsyncNanos)
            val nowMs=nowExact.toLong()
            val active=mode!=DanmakuMode.HIDDEN && laneCount>0
            if(active) {
                scheduleScrollWindow(nowMs,nowExact)
                if(nowMs>=nextSpriteRefreshAt) refreshSpriteAtlas(nowMs)
            }
            val needsFullClear=(paintLetterbox && letterboxRect!=null) ||
                clearBandHeights.any { it<0 }
            if(needsFullClear) {
                canvas.drawColor(Color.TRANSPARENT,PorterDuff.Mode.CLEAR)
                clearBandHeights[2]=clearBandHeights[1]
                clearBandHeights[1]=clearBandHeights[0]
                clearBandHeights[0]=canvas.height
            } else {
                val scaleY=canvas.height.toFloat()/height.coerceAtLeast(1)
                val requiredPx=if(!active) 0 else {
                    kotlin.math.ceil(computeContentBottomLogical(nowMs)*scaleY)
                        .toInt()
                        .coerceIn(0,canvas.height)
                }
                val clearHeight=maxOf(
                    requiredPx,
                    clearBandHeights[0],
                    clearBandHeights[1],
                    clearBandHeights[2],
                )
                clearBandHeights[2]=clearBandHeights[1]
                clearBandHeights[1]=clearBandHeights[0]
                clearBandHeights[0]=requiredPx
                if(clearHeight>0) {
                    canvas.save()
                    canvas.clipRect(0,0,canvas.width,clearHeight)
                    canvas.drawColor(Color.TRANSPARENT,PorterDuff.Mode.CLEAR)
                    canvas.restore()
                }
            }
            if(canvas.width!=width || canvas.height!=height) {
                canvas.save()
                canvas.scale(
                    canvas.width.toFloat()/width.coerceAtLeast(1),
                    canvas.height.toFloat()/height.coerceAtLeast(1),
                )
                drawLetterbox(canvas)
                if(active) drawFrame(canvas,nowMs)
                canvas.restore()
            } else {
                drawLetterbox(canvas)
                if(active) drawFrame(canvas,nowMs)
            }
        }
    }

    private fun drawLetterbox(canvas: Canvas) {
        if(!paintLetterbox) return
        val picture=letterboxRect ?: return
        val left=picture.left.coerceIn(0f,width.toFloat())
        val top=picture.top.coerceIn(0f,height.toFloat())
        val right=picture.right.coerceIn(0f,width.toFloat())
        val bottom=picture.bottom.coerceIn(0f,height.toFloat())
        if(left>0f) canvas.drawRect(0f,0f,left,height.toFloat(),letterboxPaint)
        if(right<width) canvas.drawRect(right,0f,width.toFloat(),height.toFloat(),letterboxPaint)
        if(top>0f) canvas.drawRect(0f,0f,width.toFloat(),top,letterboxPaint)
        if(bottom<height) canvas.drawRect(0f,bottom,width.toFloat(),height.toFloat(),letterboxPaint)
    }

    private fun drawFrame(canvas: Canvas,now: Long) {
        val atlas=spriteAtlas
        var drawn=0
        for(line in activeLines) {
            if(line.x>=width || line.rightEdge<=-laneGap) continue
            val baseline=normalLaneBaseline(line.lane)
            val sprite=atlas?.get(line.text)
            if(sprite==null) {
                // 图集还没画好这一条：先用字形顶上（只发生在图集重建的那一两帧）。
                canvas.drawText(line.text,line.x,baseline,edge)
                canvas.drawText(line.text,line.x,baseline,fill)
            } else {
                atlas.draw(canvas,sprite,line.x,baseline,spritePaint,spriteDst)
            }
            drawn++
        }
        val highlightDrawn=drawHighlights(canvas,now)
        // 排队等轨道的弹幕也要继续排帧，否则它们会一直卡在队列里。
        scheduleNextFrame(now,drawn>0 || highlightDrawn>0 || pendingLines.isNotEmpty())
    }

    /**
     * 有弹幕时跟随屏幕刷新率；没有活动弹幕时停到下一批弹幕的起播点。
     * 低配电视同样保持 60fps，空闲期不再持续做透明层重绘。
     */
    private fun scheduleNextFrame(nowMs: Long,hasActive: Boolean) {
        if(!clockRunning || !canDraw) return
        if(hasActive) {
            requestFrame()
            return
        }
        val nextMs=nextEventMs(nowMs) ?: return
        val playbackDelay=(nextMs-nowMs).coerceAtLeast(1L)
        val wallDelay=(playbackDelay/clockSpeed).toLong().coerceAtLeast(1L)
        if(wallDelay<=16L) requestFrame() else requestFrame(wallDelay)
    }

    private fun nextEventMs(nowMs: Long): Long? {
        var next: Long?=null
        var index=highlightCursor
        while(index<highlights.size && highlights[index].endMs<=nowMs) index++
        while(index<highlights.size) {
            val round=highlights[index++]
            if(round.startMs<=nowMs) continue
            if(next==null || round.startMs<next) next=round.startMs
            break
        }
        if(next==null) {
            var cursor=nextGroupIndex
            while(cursor<groups.size && groups[cursor].key in scheduledGroupKeys) cursor++
            if(cursor<groups.size) next=groups[cursor].firstMs
        }
        return next
    }

    private fun drawHighlights(canvas: Canvas,nowMs: Long): Int {
        if(mode==DanmakuMode.HIDDEN || highlights.isEmpty()) return 0
        while(highlightCursor<highlights.size && highlights[highlightCursor].endMs<=nowMs) highlightCursor++
        var index=highlightCursor
        var scanned=0
        var drawn=0
        while(index<highlights.size && scanned<32) {
            val round=highlights[index]
            if(round.startMs>nowMs) break
            if(nowMs<round.endMs) {
                drawHighlightRound(canvas,round,nowMs)
                drawn++
            }
            index++
            scanned++
        }
        return drawn
    }

    private fun drawHighlightRound(canvas: Canvas,round: DanmakuHighlightRound,nowMs: Long) {
        val slot=round.slot.coerceIn(0,DanmakuHighlight.MAX_SLOTS-1)
        val count=round.group.countUpTo(nowMs).coerceAtLeast(DanmakuHighlight.MIN_COUNT)
        val counter=" ×$count"
        val heat=if(effectsEnabled) {
            ((count-DanmakuHighlight.MIN_COUNT).toFloat() /
                (HIGHLIGHT_COUNTER_FULL_COUNT-DanmakuHighlight.MIN_COUNT)).coerceIn(0f,1f)
        } else 0f
        val counterScale=if(effectsEnabled) {
            1f+heat*(HIGHLIGHT_COUNTER_MAX_SCALE-1f)
        } else 1f
        counterFill.set(hlFill)
        val counterAlpha=counterFill.alpha
        counterFill.color=when {
            !effectsEnabled -> Color.WHITE
            heat<=0.5f -> blendColor(Color.WHITE,HIGHLIGHT_COUNTER_WARM_COLOR,heat*2f)
            else -> blendColor(HIGHLIGHT_COUNTER_WARM_COLOR,HIGHLIGHT_COUNTER_HOT_COLOR,(heat-0.5f)*2f)
        }
        counterFill.alpha=counterAlpha
        counterFill.textSize=highlightSize*counterScale
        counterEdge.set(hlEdge)
        counterEdge.textSize=counterFill.textSize
        counterEdge.strokeWidth=counterFill.textSize*0.16f
        val bodyWidth=highlightWidth(round,slot)
        val counterWidth=counterFill.measureText(counter)
        val total=bodyWidth+counterWidth
        val centerY=highlightCenterY(slot)
        val left=((width-total)/2f).coerceAtLeast(density*8f)
        val padX=HIGHLIGHT_PAD_DP*density
        val padY=HIGHLIGHT_PAD_DP*density*0.5f
        counterFill.getFontMetrics(counterMetrics)
        val counterHeight=counterMetrics.descent-counterMetrics.ascent
        val box=maxOf(highlightSize*0.95f,counterHeight)
        plateRect.set(left-padX,centerY-box/2f-padY,left+total+padX,centerY+box/2f+padY)
        canvas.drawRoundRect(plateRect,density*10f,density*10f,plate)
        val lastOffset=round.group.offsets[count-1]
        val pulseElapsed=nowMs-lastOffset
        val pulsing=effectsEnabled && count>=HIGHLIGHT_COUNTER_PULSE_MIN_COUNT &&
            pulseElapsed in 0 until HIGHLIGHT_COUNTER_PULSE_DURATION_MS
        val pulseProgress=if(pulsing) {
            pulseElapsed.toFloat()/HIGHLIGHT_COUNTER_PULSE_DURATION_MS
        } else 1f
        val pulseScale=if(pulsing) {
            val attack=0.18f
            val shape=if(pulseProgress<attack) {
                pulseProgress/attack
            } else {
                (1f-pulseProgress)/(1f-attack)
            }.coerceIn(0f,1f)
            val eased=shape*shape*(3f-2f*shape)
            1f+(HIGHLIGHT_COUNTER_PULSE_MAX_SCALE-1f)*eased
        } else 1f
        val baseline=centerY-(hlMetrics.ascent+hlMetrics.descent)/2f
        val atlas=spriteAtlas
        val sprite=atlas?.get(round.group.text)
        if(sprite!=null) {
            atlas.draw(
                canvas,
                sprite,
                left,
                baseline,
                spritePaint,
                spriteDst,
                highlightSize/fill.textSize.coerceAtLeast(1f),
            )
        } else {
            canvas.drawText(round.group.text,left,baseline,hlEdge)
            canvas.drawText(round.group.text,left,baseline,hlFill)
        }
        val counterBaseline=centerY-(counterMetrics.ascent+counterMetrics.descent)/2f
        val counterLeft=left+bodyWidth
        val counterCenterX=counterLeft+counterWidth/2f
        canvas.save()
        canvas.scale(pulseScale,pulseScale,counterCenterX,centerY)
        canvas.drawText(counter,counterLeft,counterBaseline,counterEdge)
        canvas.drawText(counter,counterLeft,counterBaseline,counterFill)
        canvas.restore()
    }

    private fun blendColor(from: Int,to: Int,progress: Float): Int {
        val value=progress.coerceIn(0f,1f)
        fun channel(shift: Int): Int {
            val start=(from ushr shift) and 0xFF
            val end=(to ushr shift) and 0xFF
            return Math.round(start+(end-start)*value)
        }
        return Color.rgb(channel(16),channel(8),channel(0))
    }

    private fun highlightCenterY(slot: Int): Float {
        // 聚合弹幕的第一行和普通弹幕的第一行共用同一个文本中心；
        // 后续聚合槽位再按聚合框自身高度向下排，避免互相压住。
        return normalLaneCenterY(0)+slot.coerceAtLeast(0)*highlightRowHeight()
    }

    /**
     * 相邻两条聚合弹幕的行距 = plate 的真实高度 + 一道薄间隔。
     *
     * plate 的 box 是 `max(highlightSize*0.95, counterHeight)`，而 counterHeight 按
     * `counterFill.textSize = highlightSize*counterScale`（常态上限 [HIGHLIGHT_COUNTER_MAX_SCALE]）
     * 实测。脉冲的 [HIGHLIGHT_COUNTER_PULSE_MAX_SCALE] 只是 `canvas.scale()` 对计数文字做瞬时
     * 放大，plate 本身不变；早先拿它算行距把三条聚合撑得过开。plate 总高 = box + PAD*density
     *（上下各 padY = PAD*0.5），所以行距取 maxBox + PAD*density 已不重叠，再留一点缝即可。
     */
    private fun highlightRowHeight(): Float {
        val saved=counterFill.textSize
        counterFill.textSize=highlightSize*HIGHLIGHT_COUNTER_MAX_SCALE
        counterFill.getFontMetrics(counterMetrics)
        counterFill.textSize=saved
        val maxCounterHeight=counterMetrics.descent-counterMetrics.ascent
        val maxBox=maxOf(highlightSize*0.95f,maxCounterHeight)
        return maxBox+HIGHLIGHT_PAD_DP*density+density*2f
    }

    private fun normalLaneBaseline(lane: Int): Float =
        laneTop+(lane+1)*laneHeight-fill.textSize*0.28f

    private fun normalLaneCenterY(lane: Int): Float =
        normalLaneBaseline(lane)+(fillMetrics.ascent+fillMetrics.descent)/2f

    /** 聚合弹幕正文宽度（按当前高亮字号测量，带一格缓存）。 */
    private fun highlightWidth(round: DanmakuHighlightRound,slot: Int): Float {
        val key="${round.group.key}@$highlightSize"
        if(key==hlKeys[slot]) return hlWidths[slot]
        val width=hlFill.measureText(round.group.text)
        hlKeys[slot]=key; hlWidths[slot]=width
        return width
    }

    /**
     * 文字图集按需创建：没有要画的文字就不占这块位图。
     *
     * 一张 ARGB_8888 图集是实打实的内存。手机上竖屏页、横屏页、信息流相邻页各有一个
     * 弹幕层，按旧的 2048×1024 算，四个层就是 32MB——「内存占用过大」主要是它。
     * 现在按「屏上 + 未来几秒」的文字量定尺寸，只有真正要画时才分配。
     */
    private fun ensureSpriteAtlas(): DanmakuSpriteAtlas? {
        spriteAtlas?.let { return it }
        if(!hostAttached) return null
        return DanmakuSpriteAtlas(
            spriteAtlasWidth,
            spriteAtlasHeight,
            renderLock,
            onReady = { synchronized(renderLock) { requestFrame() } },
        ).also {
            spriteAtlas=it
            it.setStyle(fill.textSize,edge.strokeWidth)
        }
    }

    private fun releaseSpriteAtlas() {
        spriteAtlas?.close()
        spriteAtlas=null
    }

    /**
     * 图集只备「屏上 + 接下来几秒」的文字。
     *
     * 触发条件收紧成「屏上确实有文字在图集里找不到」：只有这种情况才值得重建整张图集。
     * 否则每一帧文字进出都会触发一次全量重绘，CPU 比不用图集还高。
     */
    private fun refreshSpriteAtlas(nowMs: Long) {
        if((activeLines.isEmpty() && highlights.isEmpty()) || width<=0 || height<=0) return
        nextSpriteRefreshAt=nowMs+SPRITE_REFRESH_MS
        val atlas=spriteAtlas
        var missing=false
        for(line in activeLines) {
            if(atlas==null || atlas.get(line.text)==null) { missing=true; break }
        }
        if(!missing) {
            for(round in highlights) {
                if(nowMs>=round.endMs) continue
                if(atlas==null || atlas.get(round.group.text)==null) { missing=true; break }
            }
        }
        if(!missing) return
        val wanted=LinkedHashSet<String>()
        for(line in activeLines) wanted+=line.text
        for(round in highlights) {
            if(nowMs<round.endMs) wanted+=round.group.text
        }
        // 顺带把接下来几秒要上屏的文字也画进去，避免每来一条就重建一次图集。
        val until=nowMs+SPRITE_AHEAD_MS
        var index=lowerBound(nowMs)
        while(index<groups.size && groups[index].firstMs<=until) {
            wanted+=groups[index].label
            index++
        }
        if(wanted.isNotEmpty()) ensureSpriteAtlas()?.request(wanted)
    }

    fun resetCursor() {
        synchronized(renderLock) {
            scheduleDirty=true
            // 连「上一帧时钟」也作废：跳转后时钟可能被冻结在旧位置，只靠标脏会让重建
            // 发生在旧时间点上（屏幕按旧位置重排，然后才被新时钟再重排一次）。
            lastTickMs=-1L
            highlightCursor=0
            nextSpriteRefreshAt=0L
            requestFrame()
        }
    }

    private fun requestFrame(delayMs: Long=0L) {
        if(!canDraw) return
        requestRender(delayMs)
    }

    fun onSurfaceAvailable() {
        synchronized(renderLock) {
            surfaceReady=true
            resetClearBands()
            renderStateChanged()
            nextSpriteRefreshAt=0L
            refreshSpriteAtlas(clockPositionMillis())
            if(surfaceHidden) clearSurface() else requestFrame()
        }
    }

    fun onSurfaceSizeChanged() {
        synchronized(renderLock) {
            resetClearBands()
            if(surfaceHidden) clearSurface() else requestFrame()
        }
    }

    fun onSurfaceDestroyed() {
        synchronized(renderLock) {
            surfaceReady=false
            resetClearBands()
            renderStateChanged()
        }
    }
}
