// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.ui

import com.hgtv.star.shared.ui.UiText
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.EpisodePaging
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.shared.ui.SoftStyle
import com.hgtv.star.shared.feature.catalog.EpisodeGridState

/**
 * 选集网格（**带分页**，做法照 TV 端的 `EpisodeGrid`）。
 *
 * 短剧动辄上百集，一屏铺不下；TV 端的解法是「固定列数 × 每页集数 + 一枚一枚的分页芯片」，
 * 手机上沿用同一套：
 *
 * ```
 * 选集 · 正在看第 3 集 · 共 85 集
 * 第 1—20 集
 * [1-20] [21-40] [41-60] [61-80] [81-85]      ← 分页芯片，当前页高亮
 *  1   2   3   4   5
 *  6   7   8   9  10
 * 11  12  13  14  15
 * 16  17  18  19  20
 * ```
 *
 * 为什么不是一条长滚动列表：一屏 20 集是「扫一眼就能定位」的上限；再多就得靠滑，
 * 而滑到第 60 集之后想回第 3 集要滑回去——分页把这件事变成一次点击。
 *
 * 列数按方向统一：竖屏 5 个、横屏 10 个。一页几行由设置页的「选集每页」决定
 * （20 / 30 / 50 / 80 / 100 集 → 2 / 3 / 5 / 8 / 10 行）。简介页与播放页浮层
 * 共用这一份实现，因此两处的翻页节奏与按钮尺寸完全一致。
 */
class PhoneEpisodeGrid(
    context: Context,
    private val count: Int,
    private val current: Int,
    /**
     * 一页多少集（设置页「选集每页」：20 / 30 / 50 / 80 / 100）。
     *
     * 列数由 [columns] 决定：竖屏 5 个、横屏 10 个；行数 = 一页集数 ÷ 列数。
     * 简介页与播放页浮层共用这一份实现，因此两处翻页的节奏完全一致。
     */
    pageSize: Int,
    /** 横屏：格子略矮、字号略小，避免底部浮层占用过高。 */
    private val compact: Boolean,
    /** 0 = 按方向自动选择：竖屏 5 列，横屏 10 列。 */
    columns: Int = 0,
    /** 网格区域的最大高度（像素）：超过就内部滚动，不把浮层顶出屏幕。 */
    private val maxGridHeight: Int,
    /**
     * 选集页面边缘翻页（设置 → 内容管理与来源，与 TV 同一份落盘值）。
     *
     * 电视上是「在最右一列再按右 → 下一页」。手机没有方向键，等价动作就是**在网格上左右滑**：
     * 打开时滑一下就翻一页，关掉时只能点上面的分页芯片。
     */
    private val edgeTurn: Boolean = true,
    /** 播放页选集浮层：无论设置如何，都允许在网格上左右滑翻页。 */
    private val swipePages: Boolean = false,
    /** 横屏使用 TV 端同一套标题、10 列、动态格高与分页样式。 */
    private val tvStyle: Boolean = false,
    /** TV 样式下由本组件补出的左右内容线（dp）；外层已有边距时传剩余部分。 */
    private val tvSideInsetDp: Number = AppConfig.Ui.Phone.PAD_14_DP,
    private val onPick: (Int) -> Unit,
) : LinearLayout(context) {

    /** 列数：竖屏 5 个、横屏 10 个；调用方也可以显式指定。 */
    private val columns = columns.takeIf { it > 0 }?.coerceIn(1, 10)
        ?: if (context.resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        ) 10 else 5
    /** 一页集数：按列数的整数倍归一，最小一行、最大 100。 */
    private val paging = EpisodeGridState(
        count,
        current,
        if(tvStyle) pageSize.coerceIn(10,50) else pageSize,
        columns,
    )
    private val perPage: Int get() = paging.perPage
    private val rowsPerPage: Int get() = (perPage / columns).coerceAtLeast(1)
    private var page: Int
        get() = paging.page
        set(value) { paging.page = value }

    /**
     * 网格容器：**竖向 LinearLayout**，每一行再是横向 LinearLayout。
     *
     * 这里曾经写成 `GridLayout(columnCount = 5)` 却往里面塞「整行」的 LinearLayout：
     * GridLayout 会把每一行当成**一个格子**排进 5 列，于是 5 行并排挤在 1/5 宽度里、
     * 行内的 5 个集数再被压成零宽——表现就是「只看到 5 个，其余全不见」。
     * 分列已经在行内用 weight 做完了，容器只需要竖向堆叠。
     */
    private val grid = LinearLayout(context).apply {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    /** 网格的滚动外壳：一页 100 集 = 20 行，必须能滚。 */
    private val gridScroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipChildren = false
        clipToPadding = false
        addView(grid, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
    }
    /** 翻页动画期间铺在目标方向上的下一页 / 上一页。 */
    private val previewGrid = LinearLayout(context).apply {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val previewScroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipChildren = false
        clipToPadding = false
        visibility = View.GONE
        addView(previewGrid, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
    }
    private val gridArea = FrameLayout(context).apply {
        clipChildren = false
        clipToPadding = false
    }
    private val range = TextView(context).apply {
        setTextColor(PhoneStyle.textDim)
        phoneSize(if (tvStyle) AppConfig.Ui.Phone.TEXT_BODY_DP else if (compact) AppConfig.Ui.Phone.TEXT_MICRO_DP else AppConfig.Ui.Phone.TEXT_CAPTION_DP)
    }
    private val pagerLine = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val pagerScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipChildren = false
        clipToPadding = false
        addView(pagerLine, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
    }
    private val chips = ArrayList<TextView>()
    /** 右侧的「第 1/5 页」读数：分页芯片被滚出视口时，用户仍然知道现在在第几页。 */
    private val pageLabel = TextView(context).apply {
        setTextColor(PhoneStyle.textFaint)
        phoneSize(if (compact) AppConfig.Ui.Phone.TEXT_MICRO_LANDSCAPE_DP else AppConfig.Ui.Phone.TEXT_MICRO_DP)
        setPadding(context.dp(PhoneDimen.GAP_MD), 0, 0, 0)
    }
    private lateinit var pagerRow: LinearLayout
    private val rowLines = mutableListOf<LinearLayout>()
    private var fittedTvWidth = -1

    init {
        orientation = VERTICAL
        if(tvStyle) {
            val side=dp(tvSideInsetDp)
            setPadding(side,dp(AppConfig.Ui.Phone.PAD_9_DP),side,dp(PhoneDimen.GAP_SM))
            val head=LinearLayout(context).apply {
                orientation=HORIZONTAL
                gravity=Gravity.CENTER_VERTICAL
            }
            head.addView(TextView(context).apply {
                text=UiText.get(com.hgtv.star.shared.R.string.ui_0253)
                setTextColor(PhoneStyle.text)
                phoneSize(AppConfig.Ui.Phone.TEXT_DISPLAY_DP)
                setTypeface(typeface,android.graphics.Typeface.BOLD)
            })
            head.addView(TextView(context).apply {
                text=UiText.get(com.hgtv.star.shared.R.string.ui_0156, current + 1, count)
                setTextColor(PhoneStyle.textDim)
                phoneSize(AppConfig.Ui.Phone.TEXT_BODY_DP)
            },LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                leftMargin=dp(AppConfig.Ui.Phone.PAD_7_DP)
            })
            head.addView(View(context),LayoutParams(0,1,1f))
            range.setPadding(dp(AppConfig.Ui.Phone.PAD_7_DP),0,0,0)
            head.addView(range,LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
            addView(head,LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }

        // 第一行：分段读数（TV 端同一处位置）
        if(!tvStyle) {
            addView(range, LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = context.dp(if (compact) PhoneDimen.GAP_SM else PhoneDimen.GAP_MD) })
        }

        // 第二行：分页芯片。**永远显示**——只有一页时也留一枚（`1-N`），
        // 否则用户会以为「分页功能又没了」（一页 100 集、全剧 85 集时就是这种情形）。
        pagerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pagerRow.addView(pagerScroll, LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ))
        if(!tvStyle) {
            pagerRow.addView(pageLabel, LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        addView(pagerRow, LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = context.dp(if(tvStyle) 3 else 6) })

        gridArea.addView(gridScroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        gridArea.addView(previewScroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        addView(gridArea, LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = context.dp(if(tvStyle) 4 else 8) })

        render()
    }

    private fun dp(value: Number): Int = context.dp(value)

    private var downX = 0f
    private var downY = 0f
    private var interceptingSwipe = false
    private var swipeAllowed = false
    /** 0 = 未定性，1 = 纵向，2 = 横向。 */
    private var axis = 0
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private val minimumFlingVelocity =
        PhonePagerMotion.minimumFlingVelocityPxPerSecond(context).toFloat()
    private var velocityTracker: VelocityTracker? = null
    /** 翻页动画进行中：这一小段时间不再接新手势，避免两段动画叠在一起把位移算歪。 */
    private var animating = false
    /** 滑出动画期间已经确定、但还没渲染的目标页。连续操作时先提交它，再计算下一页。 */
    private var pendingPage = -1
    /** 当前预览层对应的目标页；-1 表示没有预览。 */
    private var previewPage = -1
    private var previewDirection = 0

    /** 一页的宽度：跟手位移与滑出距离都以它为基准。 */
    private fun pageWidth(): Float =
        width.toFloat().takeIf { it > 0f } ?: resources.displayMetrics.widthPixels.toFloat()

    /**
     * 拖动 / 翻页动画期间把网格转成**硬件层**。
     *
     * 一页最多 100 个格子（20 行 × 5 列），`translationX` 每变一次都要把整块内容重新光栅化；
     * 播放页里同时还跑着视频解码与弹幕绘制，低端机上就是明显的掉帧。
     * 挂上硬件层之后，平移只改一次纹理的变换矩阵，拖动期间不再逐帧重绘。
     * 动画一结束立刻摘掉（见 [endDragLayer]）：长期挂着会占一块和网格等大的显存。
     */
    private fun beginDragLayer() {
        if (gridScroll.layerType != View.LAYER_TYPE_HARDWARE) {
            gridScroll.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }
        if (previewScroll.visibility == View.VISIBLE &&
            previewScroll.layerType != View.LAYER_TYPE_HARDWARE
        ) {
            previewScroll.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }
    }

    private fun endDragLayer() {
        if (gridScroll.layerType != View.LAYER_TYPE_NONE) {
            gridScroll.setLayerType(View.LAYER_TYPE_NONE, null)
        }
        if (previewScroll.layerType != View.LAYER_TYPE_NONE) {
            previewScroll.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    /**
     * 左右滑翻页：在分发阶段识别「横向为主」的手势。
     *
     * 选集网格外面通常还套着一层竖向 `ScrollView`（播放浮层 / 简介页），
     * 只靠 `onInterceptTouchEvent` 时，外层滚动容器或集数格会先吃掉一部分事件。
     * 这里在网格自身分发事件时锁定横轴：纵向手势继续交给子 ScrollView，
     * 确认横向后才接管整段手势。
     */
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (!edgeTurn && !swipePages) return super.dispatchTouchEvent(ev)
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                // 上一段翻页动画还没走完就再按下来：立刻收掉它，让新手势接管。
                // 否则用户连着滑两下，第二下会被动画挡掉，读起来就是「卡了一下」。
                if (animating) cancelRunningAnimation()
                downX = ev.x
                downY = ev.y
                interceptingSwipe = false
                axis = 0
                // 分页芯片那一行本身要能横向滚动，左右翻页只从网格区域起手。
                swipeAllowed = isGridTouch(ev)
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also {
                    addVelocitySample(it, ev)
                }
                return super.dispatchTouchEvent(ev)
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                velocityTracker?.let { addVelocitySample(it, ev) }
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (axis == 0 && (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop)) {
                    if (!swipeAllowed || kotlin.math.abs(dx) <= kotlin.math.abs(dy)) {
                        axis = 1
                        velocityTracker?.recycle()
                        velocityTracker = null
                        return super.dispatchTouchEvent(ev)
                    }
                    axis = 2
                    interceptingSwipe = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    beginDragLayer()
                }
                if (axis == 2) {
                    applyDrag(dx)
                    return true
                }
                return super.dispatchTouchEvent(ev)
            }
            android.view.MotionEvent.ACTION_UP -> {
                if (!interceptingSwipe) {
                    resetGesture()
                    return super.dispatchTouchEvent(ev)
                }
                velocityTracker?.let { tracker ->
                    addVelocitySample(tracker, ev)
                    tracker.computeCurrentVelocity(1_000)
                }
                val dx = ev.x - downX
                val velocity = velocityTracker?.xVelocity ?: 0f
                velocityTracker?.recycle()
                velocityTracker = null
                parent?.requestDisallowInterceptTouchEvent(false)
                interceptingSwipe = false
                swipeAllowed = false
                axis = 0
                settleDrag(dx, velocity)
                return true
            }
            android.view.MotionEvent.ACTION_CANCEL -> {
                if (!interceptingSwipe) {
                    resetGesture()
                    return super.dispatchTouchEvent(ev)
                }
                velocityTracker?.recycle()
                velocityTracker = null
                parent?.requestDisallowInterceptTouchEvent(false)
                interceptingSwipe = false
                swipeAllowed = false
                axis = 0
                animateBack()
                return true
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun cancelRunningAnimation() {
        gridScroll.animate().cancel()
        previewScroll.animate().cancel()
        if (pendingPage >= 0) {
            page = pendingPage
            pendingPage = -1
            render()
        }
        gridScroll.scrollTo(0, 0)
        gridScroll.translationX = 0f
        removePreview()
        animating = false
        endDragLayer()
    }

    private fun resetGesture() {
        velocityTracker?.recycle()
        velocityTracker = null
        interceptingSwipe = false
        swipeAllowed = false
        axis = 0
    }

    /** 触摸是否从网格区域开始；分页芯片行不参与左右翻页。 */
    private fun isGridTouch(ev: android.view.MotionEvent): Boolean {
        if (gridScroll.width <= 0 || gridScroll.height <= 0) return true
        val location = IntArray(2)
        gridScroll.getLocationOnScreen(location)
        val x = ev.rawX
        val y = ev.rawY
        return x >= location[0] && x <= location[0] + gridScroll.width &&
            y >= location[1] && y <= location[1] + gridScroll.height
    }

    /** 手指拖动时只有网格那一块跟手；到页边界后不再位移，与推荐页关闭 overScroll 的行为一致。 */
    private fun applyDrag(dx: Float) {
        val w = pageWidth()
        val direction = if (dx < 0f) 1 else -1
        val movable = paging.canMove(direction)
        if (movable) showPreview(direction) else removePreview()
        gridScroll.translationX = if (movable) dx.coerceIn(-w, w) else 0f
        previewScroll.translationX = if (movable) direction * w + dx else direction * w
    }

    /** 把目标页铺到预览层；连续拖动同一方向时复用，不重复构建 100 个格子。 */
    private fun showPreview(direction: Int, target: Int = page + direction) {
        if (target !in 0 until pageCount() || previewPage == target &&
            previewScroll.visibility == View.VISIBLE
        ) return
        previewPage = target
        previewDirection = direction
        val height = fillGrid(previewGrid, target, interactive = false)
        updateScrollHeight(previewScroll, height)
        previewScroll.scrollTo(0, 0)
        previewScroll.translationX = direction * pageWidth()
        previewScroll.visibility = View.VISIBLE
        gridArea.bringChildToFront(previewScroll)
        beginDragLayer()
    }

    private fun commitPreview(target: Int) {
        page = target
        pendingPage = -1
        render()
        gridScroll.scrollTo(0, 0)
        gridScroll.translationX = 0f
        removePreview()
        animating = false
        endDragLayer()
    }

    private fun removePreview() {
        previewScroll.animate().cancel()
        previewScroll.visibility = View.GONE
        previewScroll.translationX = 0f
        previewPage = -1
        previewDirection = 0
    }

    /**
     * 松手结算：过阈值就翻页，否则弹回。
     *
     * 松手后按原翻页手感吸附；顶部焦点由主页面在翻页动画后段处理。
     */
    private fun settleDrag(dx: Float, velocity: Float) {
        val w = pageWidth()
        val dir = PhonePagerMotion.commitDirection(
            distancePx = dx,
            velocityPxPerSecond = velocity,
            viewportPx = w.toInt(),
            minimumFlingVelocityPxPerSecond = minimumFlingVelocity,
        )
        if (paging.canMove(dir)) {
            val nextPage = page + dir
            pendingPage = nextPage
            animating = true
            val target = -dir * w
            val duration = PhonePagerMotion.duration(
                distancePx = kotlin.math.abs(target - gridScroll.translationX),
                viewportPx = w.toInt(),
            )
            showPreview(dir)
            if (previewPage == nextPage) {
                gridScroll.animate().translationX(target).setDuration(duration)
                    .setInterpolator(PhonePagerMotion.interpolator).start()
                previewScroll.animate().translationX(0f).setDuration(duration)
                    .setInterpolator(PhonePagerMotion.interpolator).withEndAction {
                        commitPreview(nextPage)
                    }.start()
            } else {
                gridScroll.animate().translationX(target).setDuration(duration)
                    .setInterpolator(PhonePagerMotion.interpolator).withEndAction {
                        page = nextPage
                        pendingPage = -1
                        render()
                        gridScroll.scrollTo(0, 0)
                        gridScroll.translationX = dir * w
                        val enterDuration = PhonePagerMotion.duration(w, w.toInt())
                        gridScroll.animate().translationX(0f).setDuration(enterDuration)
                            .setInterpolator(PhonePagerMotion.interpolator)
                            .withEndAction {
                                animating = false
                                endDragLayer()
                            }.start()
                    }.start()
            }
        } else {
            animateBack()
        }
    }

    /** 没到阈值 / 手势取消：滑回原位。 */
    private fun animateBack() {
        if (gridScroll.translationX == 0f) { animating = false; endDragLayer(); return }
        animating = true
        val duration = PhonePagerMotion.duration(
            distancePx = kotlin.math.abs(gridScroll.translationX),
            viewportPx = pageWidth().toInt(),
        )
        gridScroll.animate().translationX(0f).setDuration(duration)
            .setInterpolator(PhonePagerMotion.interpolator).start()
        if (previewPage >= 0) {
            previewScroll.animate().translationX(previewDirection * pageWidth())
                .setDuration(duration).setInterpolator(PhonePagerMotion.interpolator)
                .withEndAction {
                    removePreview()
                    animating = false
                    endDragLayer()
                }.start()
        } else {
            gridScroll.animate().withEndAction {
                animating = false
                endDragLayer()
            }.start()
        }
    }

    /** 页数与区间文案走 `:core`（`EpisodePaging`，电视端同一份）：两端读起来必须逐字相同。 */
    private fun pageCount(): Int = paging.pageCount

    private fun render() {
        // 「第 A—B 集 · 共 N 集」「第 3/5 页」由 `:core` 算，不在这一层各写一遍。
        range.text = paging.rangeText

        // 分页芯片：页数变了才重建，翻页只改高亮。
        val pages = pageCount()
        pageLabel.text = paging.pageText
        pagerRow.visibility=if(tvStyle && pages<=1) View.GONE else View.VISIBLE
        if (chips.size != pages) {
            pagerLine.removeAllViews()
            chips.clear()
            for (p in 0 until pages) {
                val chip = TextView(context).apply {
                    text = paging.chipText(p)
                    gravity = Gravity.CENTER
                    phoneSize(if (tvStyle) AppConfig.Ui.Phone.TEXT_BODY_SM_DP else if (compact) AppConfig.Ui.Phone.TEXT_MICRO_DP else AppConfig.Ui.Phone.TEXT_CAPTION_DP)
                    if(tvStyle) {
                        minHeight=dp(AppConfig.Ui.Phone.Player.EPISODE_TV_CHIP_MIN_H_DP)
                        setPadding(dp(AppConfig.Ui.Phone.PAD_7_DP),dp(AppConfig.Ui.Phone.PAD_2_DP),dp(AppConfig.Ui.Phone.PAD_7_DP),dp(AppConfig.Ui.Phone.PAD_2_DP))
                    } else {
                        setPadding(dp(AppConfig.Ui.Phone.PAD_11_DP),dp(AppConfig.Ui.Phone.PAD_5_DP),dp(AppConfig.Ui.Phone.PAD_11_DP),dp(AppConfig.Ui.Phone.PAD_5_DP))
                    }
                    applySoft(
                        style = SoftStyle.RAISED,
                        fill = PhoneStyle.surface,
                        radiusDp = if (tvStyle) AppConfig.Ui.Phone.Player.EPISODE_TV_CHIP_RADIUS_DP else AppConfig.Ui.Phone.RADIUS_ACTION_CARD_DP,
                        bandDp = PhoneStyle.SOFT_BAND_COMPACT,
                    )
                    com.hgtv.star.phone.ui.PhoneSoft.run {
                        attachSoftPress(
                            restFill = { if (p == page) PhoneStyle.well else PhoneStyle.surface },
                            pressedFill = { PhoneStyle.well },
                            restStyle = { if (p == page) SoftStyle.INSET else SoftStyle.RAISED },
                        )
                    }
                    setOnClickListener { jump(p) }
                }
                chips += chip
                pagerLine.addView(chip, LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { if (p > 0) leftMargin = dp(PhoneDimen.GAP_XS) })
            }
        }
        chips.forEachIndexed { p, chip ->
            val on = p == page
            chip.setTextColor(if (on) PhoneStyle.accent else PhoneStyle.textDim)
            chip.setTypeface(
                chip.typeface,
                if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL,
            )
            com.hgtv.star.phone.ui.PhoneSoft.run {
                chip.restyleSoft(
                    style = if (on) SoftStyle.INSET else SoftStyle.RAISED,
                    fill = if (on) PhoneStyle.well else PhoneStyle.surface,
                )
            }
        }

        // 网格：按本页**实际**集数铺行，缺的位置用空格子补满，半行里的格子不会被拉宽。
        // 区间同样来自 `:core`：页码 → 集号只有一个算法。
        rowLines.clear()
        updateScrollHeight(gridScroll, fillGrid(grid, page, interactive = true))
        if(tvStyle) gridScroll.post { fitTvCellHeights() }

        // 当前页那一枚芯片滚进可视区（翻页时焦点不一定在芯片上）。
        pagerScroll.post {
            val chip = chips.getOrNull(page) ?: return@post
            if (chip.width <= 0 || pagerScroll.width <= 0) return@post
            val margin = dp(PhoneDimen.GAP_MD)
            when {
                chip.left - margin < pagerScroll.scrollX ->
                    pagerScroll.smoothScrollTo((chip.left - margin).coerceAtLeast(0), 0)
                chip.right + margin > pagerScroll.scrollX + pagerScroll.width ->
                    pagerScroll.smoothScrollTo(chip.right + margin - pagerScroll.width, 0)
            }
        }
    }

    /**
     * 把指定页铺进网格容器，返回网格外壳应有的高度。
     *
     * 主网格和翻页预览共用这一份布局，保证翻页中途看到的下一页与松手后完全一致。
     */
    private fun fillGrid(
        target: LinearLayout,
        targetPage: Int,
        interactive: Boolean,
    ): Int {
        target.removeAllViews()
        val cellRange = EpisodePaging.range(count, perPage, targetPage)
        val start = cellRange.first
        val end = if (cellRange.isEmpty()) 0 else cellRange.last + 1
        // 格子高度按 50% 字阶定：12 号字落成 18px，28dp 的格子上下各留 6dp，
        // 仍是一根能点准的按钮（38dp 的旧值在缩字之后会变成四个字悬在一大块空白里）。
        val lines = ((end - start + columns - 1) / columns).coerceAtLeast(1)
        val cellH = if(tvStyle) tvCellHeight(lines) else
            dp(if (columns >= 10) AppConfig.Ui.Phone.Player.EPISODE_CELL_10COL_HEIGHT_DP else if (compact) AppConfig.Ui.Phone.Player.EPISODE_CELL_COMPACT_HEIGHT_DP else AppConfig.Ui.Phone.Player.EPISODE_CELL_PORTRAIT_HEIGHT_DP)
        // 10 列时把格距再收一档，横屏简介页和播放浮层都能完整铺开。
        val gap = dp(if (columns >= 10) AppConfig.Ui.Phone.PAD_3_DP else PhoneDimen.GAP_XS)
        val rowGap = if(tvStyle) dp(AppConfig.Ui.Phone.PAD_5_DP) else gap
        for (r in 0 until lines) {
            val line = LinearLayout(context).apply {
                orientation = HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            for (c in 0 until columns) {
                val i = start + r * columns + c
                if (i < end) {
                    line.addView(cell(i, interactive), LayoutParams(0, cellH, 1f).apply {
                        if (c < columns - 1) rightMargin = gap
                    })
                } else {
                    line.addView(View(context), LayoutParams(0, cellH, 1f).apply {
                        if (c < columns - 1) rightMargin = gap
                    })
                }
            }
            target.addView(line, LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { if (r > 0) topMargin = rowGap })
            if (target === grid) rowLines += line
        }
        val natural = lines * cellH + (lines - 1) * rowGap
        return natural.coerceAtMost(maxGridHeight.coerceAtLeast(cellH))
    }

    private fun updateScrollHeight(scroll: ScrollView, height: Int) {
        val lp = scroll.layoutParams as? FrameLayout.LayoutParams ?: return
        if (lp.height == height) return
        lp.height = height
        scroll.layoutParams = lp
    }

    private fun addVelocitySample(tracker: VelocityTracker, event: android.view.MotionEvent) {
        val copy = android.view.MotionEvent.obtain(event)
        copy.offsetLocation(event.rawX - event.x, event.rawY - event.y)
        tracker.addMovement(copy)
        copy.recycle()
    }

    /** 一个集数格：当前集高亮，点一下切集。 */
    private fun cell(i: Int, interactive: Boolean = true): TextView {
        val on = i == current
        return TextView(context).apply {
            text = "${i + 1}"
            gravity = Gravity.CENTER
            phoneSize(if(tvStyle) 16 else if (columns >= 10) 10 else if (compact) 12 else 14)
            // 集数最多三位（100 集/页）：不许换行、不许省略，否则窄抽屉里会变成「1…」。
            maxLines = 1
            ellipsize = null
            includeFontPadding = false
            setTextColor(if (on) PhoneStyle.accent else PhoneStyle.text)
            setTypeface(
                typeface,
                if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL,
            )
            applySoft(
                style = if (on) SoftStyle.INSET else SoftStyle.RAISED,
                fill = if (on) PhoneStyle.well else PhoneStyle.surface,
                radiusDp = if (tvStyle) 11f else 10f,
                bandDp = if (columns >= 10) 2.2f else 3f,
                depth = if (on) 1.1f else 1f,
            )
            if (interactive) {
                com.hgtv.star.phone.ui.PhoneSoft.run {
                    attachSoftPress(
                        restFill = { if (on) PhoneStyle.well else PhoneStyle.surface },
                        pressedFill = { PhoneStyle.well },
                        restStyle = { if (on) SoftStyle.INSET else SoftStyle.RAISED },
                    )
                }
            }
            contentDescription = UiText.get(com.hgtv.star.shared.R.string.ui_0201, i + 1) + if (on) UiText.get(com.hgtv.star.shared.R.string.ui_0282) else ""
            if (interactive) setOnClickListener { onPick(i) }
        }
    }

    /** TV 端同一套高宽比：一行最高 30dp（TV 60dp 的一半），五行约 26dp。 */
    private fun tvCellHeight(lines: Int): Int {
        val measured=gridScroll.width.takeIf { it>0 }
            ?: (resources.displayMetrics.widthPixels-2*dp(tvSideInsetDp))
        val cellWidth=((measured-dp(AppConfig.Ui.Phone.PAD_2_DP)*columns).toFloat()/columns).coerceAtLeast(1f)
        val span=(rowsPerPage-1).coerceIn(0,4)
        val ratio=1f-0.133f*span
        return (cellWidth*ratio).toInt().coerceIn(
            dp(AppConfig.Ui.Phone.Player.EPISODE_TV_MIN_HEIGHT_DP),
            dp(AppConfig.Ui.Phone.Player.EPISODE_TV_MAX_HEIGHT_DP),
        )
    }

    /** 布局完成后按真实可用宽度再对一次 TV 格高，避免首帧与稳定态不一致。 */
    private fun fitTvCellHeights() {
        if(!tvStyle || rowLines.isEmpty()) return
        val width=gridScroll.width
        if(width<=0 || width==fittedTvWidth) return
        fittedTvWidth=width
        val height=tvCellHeight(rowLines.size)
        rowLines.forEach { line ->
            for(index in 0 until line.childCount) {
                val params=line.getChildAt(index).layoutParams as? LayoutParams ?: continue
                if(params.height!=height) {
                    params.height=height
                    line.getChildAt(index).layoutParams=params
                }
            }
        }
        val natural=rowLines.size*height+(rowLines.size-1)*dp(PhoneDimen.GAP_XS)
        val params=gridScroll.layoutParams as? FrameLayout.LayoutParams ?: return
        val want=natural.coerceAtMost(maxGridHeight.coerceAtLeast(height))
        if(params.height!=want) {
            params.height=want
            gridScroll.layoutParams=params
        }
    }

    /**
     * 翻到第 [target] 页（点分页芯片）。
     *
     * 点芯片与手势翻页共用双页动画：当前页向翻页方向滑出，目标页从另一侧同步进入。
     */
    private fun jump(target: Int) {
        if (target !in 0 until pageCount() || target == page) return
        if (animating) cancelRunningAnimation()
        if (target == page) return
        val dir = if (target > page) 1 else -1
        showPreview(dir, target)
        animating = true
        beginDragLayer()
        val w = pageWidth()
        if (previewPage == target) {
            gridScroll.translationX = 0f
            val duration = PhonePagerMotion.duration(w, w.toInt())
            gridScroll.animate().translationX(-dir * w).setDuration(duration)
                .setInterpolator(PhonePagerMotion.interpolator).start()
            previewScroll.animate().translationX(0f).setDuration(duration)
                .setInterpolator(PhonePagerMotion.interpolator).withEndAction {
                    commitPreview(target)
                }.start()
        } else {
            page = target
            render()
            gridScroll.scrollTo(0, 0)
            gridScroll.translationX = dir * w * PhonePagerMotion.SNAP_DISTANCE_RATIO
            val duration = PhonePagerMotion.duration(
                distancePx = kotlin.math.abs(gridScroll.translationX),
                viewportPx = w.toInt(),
            )
            gridScroll.animate().translationX(0f).setDuration(duration)
                .setInterpolator(PhonePagerMotion.interpolator)
                .withEndAction {
                    animating = false
                    endDragLayer()
                }.start()
        }
    }
}
