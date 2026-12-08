// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.hgtv.star.core.AppConfig
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.restyleSoft
import com.hgtv.star.shared.ui.SoftStyle

/**
 * 手机底部导航：透明底座 + 主导航和搜索等宽排列。
 *
 * 底座与页面左右留白对齐并悬浮在系统导航条上方；
 * 未选中按键带一层半透明底，当前选中/按下按键压入凹槽（INSET）并使用主题强调色图标。
 */
class PhoneTabBar(
    context: Context,
    compact: Boolean = false,
    visiblePages: List<Int> = listOf(0, 1, 2, 3),
    labels: Map<Int, String> = emptyMap(),
) : FrameLayout(context) {

    enum class Icon { HOME, GRID, RANK, MINE, SEARCH }

    private data class Item(val page: Int, val label: String, val icon: Icon)

    private val allItems = listOf(
        Item(0, "推荐", Icon.HOME),
        Item(1, "分类", Icon.GRID),
        Item(2, "榜单", Icon.RANK),
        Item(3, "我的", Icon.MINE),
    )
    private var visiblePages: List<Int> = visiblePages
    private var labels: Map<Int, String> = labels
    private var items: List<Item> = buildItems()

    private fun buildItems(): List<Item> = visiblePages.mapNotNull { page ->
        allItems.firstOrNull { it.page == page }?.let { item ->
            item.copy(label = labels[page] ?: item.label)
        }
    } + Item(-1, "搜索", Icon.SEARCH)
    private val cells = ArrayList<Cell>()
    private var selected = -1
    private var compact = compact

    var onSelect: ((Int) -> Unit)? = null
    var onSearch: (() -> Unit)? = null

    init {
        minimumHeight = context.phoneTabBarHeightPx()
        setBackgroundColor(Color.TRANSPARENT)
        clipChildren = false
        clipToPadding = false
        isClickable = true
        setOnClickListener { }
        buildCells()
    }

    private fun buildCells() {
        removeAllViews()
        cells.clear()
        val barDp = if (compact) PhoneColor.TAB_BAR_LANDSCAPE_DP else PhoneColor.TAB_BAR_DP
        val dockLiftDp = if (compact) AppConfig.Ui.Phone.PAD_1_DP else AppConfig.Ui.Phone.PAD_2_DP
        val dockBandDp = PhoneStyle.SOFT_BAND_COMPACT
        val insetH = context.dp(PhoneDimen.pageInset(compact))
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setPadding(context.dp(PhoneDimen.GAP_XS), 0, context.dp(PhoneDimen.GAP_XS), 0)
            setBackgroundColor(Color.TRANSPARENT)
        }
        addView(
            panel,
            LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                context.dp(barDp),
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply {
                leftMargin = insetH
                rightMargin = insetH
                bottomMargin = context.dp(dockLiftDp)
            },
        )

        items.forEachIndexed { index, item ->
            val cell = Cell(context, item, compact, dockBandDp)
            if (item.page < 0) {
                cell.setOnClickListener { onSearch?.invoke() }
            } else {
                cell.setOnClickListener {
                    select(index)
                    onSelect?.invoke(index)
                }
            }
            cells += cell
            panel.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        if (selected < 0) {
            applySelected(0)
        } else {
            cells.forEachIndexed { index, cell -> cell.applySelected(index == selected) }
        }
    }

    /** 未选中按键的半透明底色；底栏本身保持透明，只让按键区域有玻璃感。 */
    private fun unselectedFill(): Int = Color.argb(
        120,
        Color.red(PhoneStyle.surface),
        Color.green(PhoneStyle.surface),
        Color.blue(PhoneStyle.surface),
    )

    /** 配置变化后换一组页（顺序、名称、显隐）；调用方随后用 [setSelected] 对齐当前页。 */
    fun setPages(pages: List<Int>, labels: Map<Int, String> = emptyMap()) {
        visiblePages = pages
        this.labels = labels
        items = buildItems()
        selected = -1
        buildCells()
    }

    /** 横竖屏切换时只重建底栏自身，保留宿主 Activity 与视频 Surface。 */
    fun setCompact(value: Boolean) {
        if (compact == value) return
        compact = value
        minimumHeight = context.phoneTabBarHeightPx()
        buildCells()
    }

    fun select(index: Int) = applySelected(index)

    /** 宿主切页后同步选中态，不触发业务回调。 */
    fun setSelected(index: Int) = applySelected(index)

    private fun applySelected(index: Int) {
        if (index !in cells.indices || index == selected) return
        selected = index
        cells.forEachIndexed { i, cell -> cell.applySelected(i == index) }
    }

    private inner class Cell(
        context: Context,
        private val item: Item,
        compact: Boolean,
        dockBandDp: Float,
    ) : FrameLayout(context) {

        private val barDp = if (compact) PhoneColor.TAB_BAR_LANDSCAPE_DP else PhoneColor.TAB_BAR_DP
        private val innerHeightDp = barDp - dockBandDp * 2f
        private val circleDp = innerHeightDp * if (compact) .86f else .84f
        private val circleSize = context.dp(circleDp)
        private val iconSize = context.dp(innerHeightDp * if (compact) .44f else .42f)
        private val softBandDp = PhoneStyle.SOFT_BAND_COMPACT
        private val iconView = Glyph(context, item.icon)
        private val circle = FrameLayout(context)

        init {
            isClickable = true
            isFocusable = true
            clipChildren = false
            clipToPadding = false
            contentDescription = item.label
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> styleCircle(selected = true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> styleCircle(isSelected)
                }
                false
            }

            circle.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            circle.addView(
                iconView,
                LayoutParams(iconSize, iconSize, Gravity.CENTER),
            )
            addView(
                circle,
                LayoutParams(circleSize, circleSize, Gravity.CENTER),
            )
            circle.applySoft(
                style = SoftStyle.RAISED,
                fill = unselectedFill(),
                radiusDp = circleDp / 2f,
                bandDp = softBandDp,
                depth = .9f,
            )
            iconView.tint = PhoneStyle.textDim
        }

        fun applySelected(selected: Boolean) {
            isSelected = selected
            styleCircle(selected)
            iconView.tint = if (selected) PhoneStyle.accent else PhoneStyle.textDim
        }

        private fun styleCircle(selected: Boolean) {
            circle.restyleSoft(
                style = if (selected) SoftStyle.INSET else SoftStyle.RAISED,
                fill = if (selected) PhoneStyle.well else unselectedFill(),
                depth = 1f,
            )
        }
    }

    private class Glyph(context: Context, private val icon: Icon) : View(context) {
        var tint: Int = PhoneStyle.textDim
            set(value) {
                field = value
                invalidate()
            }

        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = context.dp(1.3f).toFloat()
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            fill.color = tint
            stroke.color = tint
            val w = width.toFloat()
            val h = height.toFloat()
            when (icon) {
                Icon.HOME -> {
                    path.reset()
                    path.moveTo(w * .18f, h * .48f)
                    path.lineTo(w * .5f, h * .2f)
                    path.lineTo(w * .82f, h * .48f)
                    canvas.drawPath(path, stroke)
                    rect.set(w * .26f, h * .46f, w * .74f, h * .82f)
                    canvas.drawRoundRect(rect, w * .06f, w * .06f, stroke)
                }
                Icon.RANK -> {
                    val column = w / 3f
                    val base = h * .84f
                    val heights = floatArrayOf(h * .34f, h * .56f, h * .24f)
                    for (i in 0..2) {
                        rect.set(
                            column * i + column * .18f,
                            base - heights[i],
                            column * i + column * .82f,
                            base,
                        )
                        canvas.drawRoundRect(rect, w * .04f, w * .04f, fill)
                    }
                }
                Icon.SEARCH -> {
                    path.reset()
                    path.addCircle(w * .42f, h * .42f, w * .22f, Path.Direction.CW)
                    canvas.drawPath(path, stroke)
                    path.reset()
                    path.moveTo(w * .58f, h * .58f)
                    path.lineTo(w * .82f, h * .82f)
                    canvas.drawPath(path, stroke)
                }
                Icon.GRID -> {
                    val pad = w * .18f
                    val cell = (w - pad * 2) / 2f
                    val gap = cell * .16f
                    for (row in 0..1) {
                        for (column in 0..1) {
                            rect.set(
                                pad + column * (cell + gap),
                                pad + row * (cell + gap),
                                pad + column * (cell + gap) + cell - gap,
                                pad + row * (cell + gap) + cell - gap,
                            )
                            canvas.drawRoundRect(rect, gap, gap, fill)
                        }
                    }
                }
                Icon.MINE -> {
                    canvas.drawCircle(w * .5f, h * .33f, w * .15f, fill)
                    path.reset()
                    rect.set(w * .22f, h * .52f, w * .78f, h)
                    path.addArc(rect, 180f, 180f)
                    canvas.drawPath(path, stroke)
                }
            }
        }
    }
}
