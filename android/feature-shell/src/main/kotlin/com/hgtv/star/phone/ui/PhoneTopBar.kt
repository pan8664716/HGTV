// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.ui

import com.hgtv.star.core.AppConfig
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.attachSoftPress
import com.hgtv.star.phone.ui.PhoneSoft.restyleSoft
import com.hgtv.star.shared.ui.SoftStyle
import com.hgtv.star.shared.ui.UiText
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

internal const val PHONE_TOP_BAR_IMMERSIVE_TOP_DP = AppConfig.Ui.Phone.PAD_10_DP
internal const val PHONE_TOP_BAR_PORTRAIT_ROW_HEIGHT_DP =
    com.hgtv.star.core.AppConfig.Ui.Phone.HEADER_HEIGHT_DP.toInt()
internal const val PHONE_TOP_BAR_LANDSCAPE_ROW_HEIGHT_DP =
    com.hgtv.star.core.AppConfig.Ui.Phone.HEADER_HEIGHT_LANDSCAPE_DP.toInt()

/**
 * 手机端统一的页面顶部栏。
 *
 * 四个主页面（推荐 / 分类 / 榜单 / 我的）都是同一套结构：
 *
 * ```
 * 状态栏留白
 * ├── 主行：[标题 或 大分类 tab]                    右侧：动作按钮（默认搜索）
 * └── 副行（可选）：小分类 chips
 * ```
 *
 * 动作按钮固定在右上角，默认是搜索；「我的」页把它换成设置。与 TV 端导航栏里
 * 对应的圆形入口是同一个角色，只是位置从顶部导航栏挪到了页面右上角。
 *
 * 主行用 [setTitle] / [setTabs]，副行用 [setChips]。两者互不干扰：
 * 分类页要「大类 tab + 小类 chips」两层，推荐页与榜单页只有一层。
 */
class PhoneTopBar(context: Context) : LinearLayout(context) {

    private val compact = context.resources.configuration.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE

    /** 默认搜索动作；调用 [setAction] 后由自定义动作接管。 */
    var onSearch: (() -> Unit)? = null

    private var customAction: (() -> Unit)? = null

    private val mainRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val mainSlot = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    /**
     * tab 行可横向滑动。
     *
     * 字号调到最大档之后，四五个 tab 的总宽会超过屏宽；直接塞进 `weight=1` 的容器里，
     * `LinearLayout` 会把每个 TextView 压窄，中文就按字换行——用户看到的是「两个字竖排」。
     * 套一层横向滚动之后，每个 tab 保持自己的宽度，挤不下就滑。
     */
    private val tabScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipChildren = true
        clipToPadding = true
        addView(mainSlot, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }
    private var overlayMode = false
    private val actionBandDp = PhoneStyle.SOFT_BAND_COMPACT
    private val actionSizeDp = if (compact) 22f else 26f
    private val actionGlyph = PhoneGlyph(context, PhoneGlyph.Kind.SEARCH).apply {
        tint = PhoneStyle.text
        contentDescription = UiText.get(com.hgtv.star.shared.R.string.ui_0112)
    }
    private val actionDot = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(PhoneStyle.danger)
        }
        visibility = View.GONE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val actionBox = FrameLayout(context).apply {
        foregroundGravity = Gravity.CENTER
        setPadding(0, 0, 0, 0)
        addView(actionGlyph, FrameLayout.LayoutParams(
            context.dp(if (compact) 10 else 12),
            context.dp(if (compact) 10 else 12),
            Gravity.CENTER,
        ))
        val dotInset = context.dp(actionBandDp + 1f)
        addView(actionDot, FrameLayout.LayoutParams(context.dp(AppConfig.Ui.Phone.PAD_5_DP), context.dp(AppConfig.Ui.Phone.PAD_5_DP), Gravity.END or Gravity.TOP).apply {
            topMargin = dotInset
            rightMargin = dotInset
        })
        contentDescription = UiText.get(com.hgtv.star.shared.R.string.ui_0112)
        setOnClickListener { (customAction ?: onSearch)?.invoke() }
    }
    private val extraActions = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val actionRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val chipRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val chipScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        clipChildren = false
        clipToPadding = false
        addView(chipRow)
    }

    private val mainCells = ArrayList<TextView>()
    private val chips = ArrayList<TextView>()
    private var tabDescriptions: List<String> = emptyList()
    private var activeTabSuffix: String = ""
    private var selectedTab = 0
    private var selectedChip = 0

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        val actionSize = context.dp(actionSizeDp)
        val rowHeight = context.dp(
            if (compact) PHONE_TOP_BAR_LANDSCAPE_ROW_HEIGHT_DP else PHONE_TOP_BAR_PORTRAIT_ROW_HEIGHT_DP
        )
        actionBox.applySoft(
            style = SoftStyle.RAISED,
            fill = PhoneStyle.surface,
            radiusDp = actionSizeDp / 2f,
            bandDp = actionBandDp,
        )
        actionBox.attachSoftPress(
            restFill = { if (overlayMode) PhoneStyle.overlaySurface else PhoneStyle.surface },
            pressedFill = { if (overlayMode) PhoneStyle.overlayPressed else PhoneStyle.well },
        )
        val insetH = context.dp(PhoneDimen.pageInset(compact))
        setPadding(
            insetH,
            if (compact) 0 else statusBar(context) + context.dp(PhoneDimen.GAP_XS),
            insetH,
            if (compact) 0 else context.dp(PhoneDimen.GAP_XS),
        )

        actionRow.addView(extraActions, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, actionSize
        ))
        actionRow.addView(actionBox, LinearLayout.LayoutParams(actionSize, actionSize))
        mainRow.addView(
            tabScroll,
            LinearLayout.LayoutParams(0, rowHeight, 1f),
        )
        mainRow.addView(actionRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, actionSize
        ))
        addView(mainRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            rowHeight,
        ))

        addView(chipScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = context.dp(if (compact) AppConfig.Ui.Phone.PAD_2_DP else PhoneDimen.GAP_XS) })
        chipScroll.visibility = GONE
    }

    private fun statusBar(context: Context): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else context.dp(AppConfig.Ui.Phone.STATUS_BAR_FALLBACK_DP)
    }

    /**
     * 把底部的 2dp 留白收掉。
     *
     * 分类页的筛选行（子分类）紧贴在体裁 tab（主分类）下面，两段留白叠在一起
     * （顶栏底部 2dp + 网格顶部 4dp + tab 行的居中留白）就是用户读到的「空隙太大」。
     * 其它页面没有紧贴的内容，保持原样。
     */
    fun tightenBottom() {
        if (paddingBottom == 0) return
        setPadding(paddingLeft, paddingTop, paddingRight, 0)
    }

    /**
     * 自定义账号头部专用：状态栏安全区保留，把它下面那一段页面留白缩到 20%。
     */
    fun tightenLeadingTop() {
        val top = if (compact) 0 else statusBar(context) + context.dp(PhoneDimen.GAP_XS) / 5
        if (paddingTop == top) return
        setPadding(paddingLeft, top, paddingRight, paddingBottom)
    }

    /**
     * 沉浸式：状态栏不显示时，顶栏不再为它留白。
     *
     * 推荐页整屏都是视频、状态栏是藏起来的（见 `PhoneMainActivity.applyStatusBarFor`），
     * 不收这段留白的话，体裁标签与右上角搜索会凭空下移一条状态栏的高度，
     * 视频明明已经铺到顶部，控件却还悬在下面。
     */
    fun setImmersive(on: Boolean) {
        val top = if (compact) {
            0
        } else if (on) {
            context.dp(PHONE_TOP_BAR_IMMERSIVE_TOP_DP)
        } else {
            statusBar(context) + context.dp(PhoneDimen.GAP_XS)
        }
        if (paddingTop == top) return
        setPadding(paddingLeft, top, paddingRight, paddingBottom)
    }

    /** 换掉右上角动作：图标、无障碍名称与点击行为一起换。 */
    fun setAction(kind: PhoneGlyph.Kind, description: String, onClick: () -> Unit) {
        actionGlyph.kind = kind
        actionGlyph.contentDescription = description
        actionBox.contentDescription = description
        customAction = onClick
    }

    /** 设置入口的新版红点；只有「我的」页的设置动作会用到。 */
    fun setActionBadge(show: Boolean) {
        actionDot.visibility = if (show) View.VISIBLE else View.GONE
    }

    /** 隐藏右侧动作区（用于设置页等纯顶部页签页面）。 */
    fun hideAction() {
        actionRow.visibility = GONE
    }

    /** 主动作左侧追加一枚图标：右侧动作较多时仍保持固定尺寸，不挤压标题区。 */
    fun setExtraActions(actions: List<Triple<PhoneGlyph.Kind, String, () -> Unit>>) {
        extraActions.removeAllViews()
        val size = context.dp(actionSizeDp)
        val glyphSize = context.dp(if (compact) 10 else 12)
        actions.forEach { (kind, description, onClick) ->
            extraActions.addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER
                contentDescription = description
                applySoft(
                    style = SoftStyle.RAISED,
                    fill = if (overlayMode) PhoneStyle.overlaySurface else PhoneStyle.surface,
                    radiusDp = actionSizeDp / 2f,
                    bandDp = actionBandDp,
                )
                attachSoftPress(
                    restFill = { if (overlayMode) PhoneStyle.overlaySurface else PhoneStyle.surface },
                    pressedFill = { if (overlayMode) PhoneStyle.overlayPressed else PhoneStyle.well },
                )
                setOnClickListener { onClick() }
                addView(PhoneGlyph(context, kind).apply {
                    tint = if (overlayMode) PhoneStyle.playerText else PhoneStyle.text
                    contentDescription = description
                }, LinearLayout.LayoutParams(glyphSize, glyphSize))
            }, LinearLayout.LayoutParams(size, size).apply {
                rightMargin = context.dp(if (compact) 4 else 6)
            })
        }
    }

    /** 单行标题。 */
    fun setTitle(text: String) {
        mainSlot.removeAllViews()
        mainCells.clear()
        mainSlot.addView(TextView(context).apply {
            this.text = text
            setTextColor(PhoneStyle.text)
            phoneSize(PhoneType.display(compact))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            // 单行 + 省略：标题再长也不许换行（换行会把 34dp 的行撑高）。
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
    }

    /**
     * 用自定义入口替代左侧标题，例如「我的」页顶部的账号头像。
     *
     * [rowHeight] 非空时同时调整主行高度；「我的」页的账号区比普通标题高，
     * 不调整会把头像和副标题裁在 34dp 的主行里。其它页面仍使用默认高度。
     */
    fun setLeadingView(
        view: View,
        rowHeight: Int? = null,
        fillWidth: Boolean = false,
    ) {
        mainSlot.removeAllViews()
        mainCells.clear()
        // 普通标题按内容测量；账号区可选择铺满顶栏剩余宽度，让内部文字列按权重自适应。
        tabScroll.isFillViewport = fillWidth
        mainSlot.layoutParams = FrameLayout.LayoutParams(
            if (fillWidth) ViewGroup.LayoutParams.MATCH_PARENT
            else ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        mainSlot.addView(view, LinearLayout.LayoutParams(
            if (fillWidth) ViewGroup.LayoutParams.MATCH_PARENT
            else ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        if (rowHeight != null) {
            val height = rowHeight.coerceAtLeast(0)
            (mainRow.layoutParams as? LinearLayout.LayoutParams)?.height = height
            (tabScroll.layoutParams as? LinearLayout.LayoutParams)?.height = height
            (actionRow.layoutParams as? LinearLayout.LayoutParams)?.height = height
            mainRow.requestLayout()
            tabScroll.requestLayout()
            actionRow.requestLayout()
        }
    }

    /**
     * 主行的大分类 tab（推荐页的 漫剧/真人/AI，榜单页的八个榜单，分类页的三个大类，设置页的四个分区）。
     *
     * 选中项用主文字色 + 加粗，其余用次级色——与 TV 端顶部芯片的选中规则一致。
     */
    fun setTabs(
        labels: List<String>,
        selected: Int,
        descriptions: List<String> = emptyList(),
        activeSuffix: String = "",
        onSelect: (Int) -> Unit,
    ) {
        tabDescriptions = descriptions
        activeTabSuffix = activeSuffix
        mainSlot.removeAllViews()
        mainCells.clear()
        val padH = context.dp(if (compact) 6 else 8)
        val padV = context.dp(if (compact) 2 else 4)
        val bandDp = PhoneStyle.SOFT_BAND_COMPACT
        labels.forEachIndexed { index, label ->
            val cell = TextView(context).apply {
                text = label
                phoneSize(PhoneType.subtitle(compact))
                gravity = Gravity.CENTER
                setPadding(padH, padV, padH, padV)
                // 绝不换行：字号最大档时一行放不下就由外层 `tabScroll` 横向滑动，
                // 而不是把「分类」压成上下两个字。
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                applySoft(
                    style = SoftStyle.RAISED,
                    fill = android.graphics.Color.TRANSPARENT,
                    radiusDp = PhoneStyle.RADIUS_PILL,
                    bandDp = bandDp,
                )
                attachSoftPress(
                    restFill = { tabFill(index == selectedTab) },
                    pressedFill = { if (overlayMode) PhoneStyle.overlayPressed else PhoneStyle.well },
                    restStyle = { if (index == selectedTab) SoftStyle.INSET else SoftStyle.RAISED },
                )
                setOnClickListener { onSelect(index) }
            }
            mainCells += cell
            mainSlot.addView(cell, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = context.dp(if (compact) 2 else 3)
            })
        }
        applyTabSelection(selected)
    }

    private fun tabFill(on: Boolean): Int = when {
        !on -> android.graphics.Color.TRANSPARENT
        overlayMode -> PhoneStyle.well
        else -> PhoneStyle.well
    }

    fun applyTabSelection(selected: Int) {
        selectedTab = selected
        mainCells.forEachIndexed { index, cell ->
            val on = index == selected
            cell.restyleSoft(
                style = if (on) SoftStyle.INSET else SoftStyle.RAISED,
                fill = tabFill(on),
            )
            cell.setTextColor(
                when {
                    on && overlayMode -> PhoneStyle.playerText
                    on -> PhoneStyle.text
                    overlayMode -> PhoneStyle.playerDim
                    else -> PhoneStyle.textDim
                }
            )
            cell.setTypeface(
                cell.typeface,
                if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
            )
            val baseDesc = tabDescriptions.getOrNull(index)
            if (!baseDesc.isNullOrBlank()) {
                cell.contentDescription = if (on) baseDesc + activeTabSuffix else baseDesc
            }
        }
        // 选中项滚进可视区：字号大时整排 tab 超出屏宽，切换后不滚的话
        // 用户会看到「点了没反应」（其实选中项在屏幕外）。
        tabScroll.post {
            val cell = mainCells.getOrNull(selected) ?: return@post
            if (cell.width <= 0 || tabScroll.width <= 0) return@post
            val margin = context.dp(PhoneDimen.GAP_LG)
            when {
                cell.left - margin < tabScroll.scrollX ->
                    tabScroll.smoothScrollTo((cell.left - margin).coerceAtLeast(0), 0)
                cell.right + margin > tabScroll.scrollX + tabScroll.width ->
                    tabScroll.smoothScrollTo(cell.right + margin - tabScroll.width, 0)
            }
        }
    }

    /** 副行的小分类 chips（分类页的题材）。 */
    fun setChips(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
        chipRow.removeAllViews()
        chips.clear()
        val padH = context.dp(if (compact) 6 else 8)
        val padV = context.dp(if (compact) 2 else 3)
        val bandDp = PhoneStyle.SOFT_BAND_COMPACT
        labels.forEachIndexed { index, label ->
            val chip = TextView(context).apply {
                text = label
                phoneSize(PhoneType.caption(compact))
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(padH, padV, padH, padV)
                applySoft(
                    style = SoftStyle.RAISED,
                    fill = android.graphics.Color.TRANSPARENT,
                    radiusDp = PhoneStyle.RADIUS_PILL,
                    bandDp = bandDp,
                )
                attachSoftPress(
                    restFill = { if (index == selectedChip) PhoneStyle.well else android.graphics.Color.TRANSPARENT },
                    pressedFill = { PhoneStyle.well },
                    restStyle = { if (index == selectedChip) SoftStyle.INSET else SoftStyle.RAISED },
                )
                setOnClickListener { onSelect(index) }
            }
            chips += chip
            chipRow.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = context.dp(if (compact) 2 else 3) })
        }
        chipScroll.visibility = VISIBLE
        applyChipSelection(selected)
    }

    fun applyChipSelection(selected: Int) {
        selectedChip = selected
        chips.forEachIndexed { index, chip ->
            val on = index == selected
            chip.restyleSoft(
                style = if (on) SoftStyle.INSET else SoftStyle.RAISED,
                fill = if (on) PhoneStyle.well else android.graphics.Color.TRANSPARENT,
            )
            chip.setTextColor(if (on) PhoneStyle.text else PhoneStyle.textDim)
            chip.setTypeface(
                chip.typeface,
                if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL,
            )
        }
    }

    fun hideChips() {
        chipScroll.visibility = GONE
    }

    /** 压在视频上时用透明底 + 顶部渐变（推荐页）。 */
    fun makeOverlay() {
        overlayMode = true
        background = topScrim(170)
        actionGlyph.tint = PhoneStyle.playerText
        actionBox.restyleSoft(style = SoftStyle.RAISED, fill = PhoneStyle.overlaySurface)
        applyTabSelection(selectedTab)
    }
}
