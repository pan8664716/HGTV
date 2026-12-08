// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.list

import android.content.Intent
import com.hgtv.star.shared.content.uiContent
import android.graphics.Typeface
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.hgtv.star.content.api.PageRequest
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.Series
import com.hgtv.star.core.shell.DetailModules
import com.hgtv.star.core.shell.ShellForm
import com.hgtv.star.shared.content.ContentService
import com.hgtv.star.shared.content.PluginActionOutcome
import com.hgtv.star.shared.content.PluginActionSpec
import com.hgtv.star.shared.content.PluginBlockSpec
import com.hgtv.star.shell.ShellConfigStore
import com.hgtv.star.tv.ButtonSize
import com.hgtv.star.tv.TAB_CATEGORY
import com.hgtv.star.tv.ToggleChip
import com.hgtv.star.tv.TvMainActivity
import com.hgtv.star.tv.TvStyle
import com.hgtv.star.tv.addButton
import com.hgtv.star.tv.base
import com.hgtv.star.tv.column
import com.hgtv.star.tv.dp
import com.hgtv.star.tv.focusBleed
import com.hgtv.star.tv.gapInto
import com.hgtv.star.tv.gridColumns
import com.hgtv.star.tv.hideCenterLoading
import com.hgtv.star.tv.invalidatePage
import com.hgtv.star.tv.loadCover
import com.hgtv.star.tv.lp
import com.hgtv.star.tv.openDetail
import com.hgtv.star.tv.pageBleed
import com.hgtv.star.tv.pageInset
import com.hgtv.star.tv.quickActions
import com.hgtv.star.tv.releaseCatalogViews
import com.hgtv.star.tv.roundCorners
import com.hgtv.star.tv.row
import com.hgtv.star.tv.showCenterLoading
import com.hgtv.star.tv.softPanel
import com.hgtv.star.tv.switchTab
import com.hgtv.star.tv.text
import com.hgtv.star.tv.tvScrollHost
import com.hgtv.star.tv.wireChipRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * TV 端插件自定义界面与详情扩展区渲染器。
 *
 * 严格沿用 [TvStyle]、[HomeScreen]、[ToggleChip] 与 [TvButton] 的暗色玻璃风格及 D-pad 焦点链。
 */
internal fun TvMainActivity.openPluginPage(
    platformId: String,
    pageId: String,
    title: String = "",
    params: Map<String, String> = emptyMap(),
) {
    val sourceId = platformId.ifBlank { uiContent.activeSourceId() }
    invalidatePage()
    releaseCatalogViews()
    screen = "plugin_page"
    val body = base(title.ifBlank { "专题页" })
    val scroll = ScrollView(this).focusBleed()
    val content = column().apply {
        clipChildren = false
        clipToPadding = false
        setPadding(0, dp(TvStyle.GAP_INLINE), 0, dp(TvStyle.GAP_BLOCK))
    }
    scroll.addView(content)
    body.addView(tvScrollHost(scroll), lp(-1, 0).apply { weight = 1f })
    showCenterLoading("正在加载…")

    val loadedBlocks = ArrayList<PluginBlockSpec>()
    var nextCursor = ""
    var hasMore = false
    var loading = false

    lateinit var reload: (Boolean) -> Unit
    fun handleAction(action: PluginActionSpec) {
        appScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                ContentService.dispatchPluginPageAction(sourceId, action)
            }
            if (isDestroyed || screen != "plugin_page") return@launch
            when (outcome) {
                is PluginActionOutcome.OpenDetail -> openDetail(
                    Series(
                        id = outcome.seriesId,
                        title = outcome.title,
                        platformId = outcome.platformId.ifBlank { sourceId },
                    ),
                    autoplay = false,
                )
                is PluginActionOutcome.PlayEpisode -> openDetail(
                    Series(
                        id = outcome.seriesId,
                        title = outcome.title,
                        platformId = outcome.platformId.ifBlank { sourceId },
                    ),
                    resume = true,
                    autoplay = true,
                )
                is PluginActionOutcome.OpenPage -> {
                    if (outcome.message.isNotBlank()) {
                        Toast.makeText(this@openPluginPage, outcome.message, Toast.LENGTH_SHORT).show()
                    }
                    openPluginPage(outcome.platformId, outcome.pageId, outcome.title, outcome.params)
                }
                is PluginActionOutcome.FilterCatalog -> switchTab(TAB_CATEGORY)
                is PluginActionOutcome.OpenUrl -> {
                    val uri = runCatching { Uri.parse(outcome.url) }.getOrNull()
                    val scheme = uri?.scheme?.lowercase()
                    if (scheme == "http" || scheme == "https") {
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    }
                }
                is PluginActionOutcome.CommandCompleted -> {
                    if (outcome.message.isNotBlank()) {
                        Toast.makeText(this@openPluginPage, outcome.message, Toast.LENGTH_SHORT).show()
                    }
                    if (outcome.reloadPage) reload(true)
                }
                PluginActionOutcome.Unhandled -> Unit
            }
        }
    }

    reload = { reset ->
        if (!loading || reset) {
            loading = true
            val cursor = if (reset) "" else nextCursor
            appScope.launch {
                val spec = withContext(Dispatchers.IO) {
                    ContentService.loadPluginPage(
                        sourceId = sourceId,
                        pageId = pageId,
                        formFactor = PageRequest.FORM_TV,
                        cursor = cursor,
                        params = params,
                    )
                }
                if (isDestroyed || screen != "plugin_page") return@launch
                loading = false
                hideCenterLoading()
                if (spec == null) {
                    if (reset && loadedBlocks.isEmpty()) {
                        content.removeAllViews()
                        content.addView(
                            text("该页面暂不可用或加载失败", AppConfig.Ui.Tv.TEXT_BODY, TvStyle.textDim)
                                .apply { setPadding(pageBleed(), dp(AppConfig.Ui.Tv.GAP_GROUP), pageBleed(), dp(AppConfig.Ui.Tv.GAP_INLINE)) },
                            lp(-1, -2),
                        )
                    }
                    return@launch
                }
                if (reset) loadedBlocks.clear()
                loadedBlocks += spec.blocks
                hasMore = spec.hasMore
                nextCursor = spec.nextCursor
                renderPluginBlocks(
                    container = content,
                    blocks = loadedBlocks,
                    currentSeriesId = "",
                    onAction = ::handleAction,
                )
                if (hasMore) {
                    val footer = row().apply {
                        setPadding(pageBleed(), dp(TvStyle.GAP_INLINE), pageBleed(), dp(TvStyle.GAP_INLINE))
                    }
                    addButton(footer, "加载更多", size = ButtonSize.COMPACT) {
                        if (hasMore && !loading) reload(false)
                    }
                    content.addView(footer, lp(-1, -2))
                }
            }
        }
    }
    reload(true)
}

internal fun TvMainActivity.renderPluginBlocks(
    container: LinearLayout,
    blocks: List<PluginBlockSpec>,
    currentSeriesId: String = "",
    insetHorizontal: Boolean = false,
    onAction: (PluginActionSpec) -> Unit,
) {
    if (!insetHorizontal) container.removeAllViews()
    if (blocks.isEmpty()) return
    val padH = if (insetHorizontal) pageInset() else pageBleed()
    val anchor = View(this)
    blocks.forEach { block ->
        when (block) {
            is PluginBlockSpec.Banner -> {
                val bannerRow = buildTvBannerBlock(block, padH, onAction)
                container.addView(bannerRow, lp(-1, -2).apply { bottomMargin = dp(TvStyle.GAP_INLINE) })
            }
            is PluginBlockSpec.Chips -> {
                if (block.title.isNotBlank()) {
                    container.addView(
                        text(block.title, AppConfig.Ui.Tv.TEXT_SUB, TvStyle.textDim).apply {
                            setPadding(padH, dp(AppConfig.Ui.Tv.PAD_XS), padH, dp(AppConfig.Ui.Tv.PAD_SM))
                        },
                        lp(-1, -2),
                    )
                }
                val chipRow = row().apply {
                    setPadding(padH, dp(AppConfig.Ui.Tv.PAD_XXS), padH, dp(AppConfig.Ui.Tv.GAP_TIGHT))
                }
                val chipViews = mutableListOf<View>()
                block.chips.forEach { chipSpec ->
                    val chipAction = chipSpec.action
                    val chip = ToggleChip(this, chipSpec.label, chipSpec.selected, ButtonSize.CHIP) {
                        chipAction?.let(onAction)
                    }
                    chipViews += chip
                    gapInto(chipRow, chip, lp(-2, -2), TvStyle.GAP_INLINE)
                }
                if (chipViews.isNotEmpty()) wireChipRow(chipViews, { chipViews[it] }, null)
                container.addView(
                    HorizontalScrollView(this).apply {
                        isHorizontalScrollBarEnabled = false
                        clipChildren = false
                        clipToPadding = false
                        addView(chipRow)
                    },
                    lp(-1, -2),
                )
            }
            is PluginBlockSpec.Carousel -> {
                val shelf = HomeScreen.Shelf(
                    block.id,
                    block.title.ifBlank { "推荐" },
                    block.cards.map { item ->
                        HomeScreen.Entry(
                            item,
                            if (item.id == currentSeriesId) "正在看" else if (item.upcoming) item.notice else "",
                        )
                    },
                )
                val shelfHost = HomeScreen(
                    this,
                    anchor,
                    padH,
                    ::loadCover,
                    { item, _ -> openDetail(item, autoplay = false) },
                    { item, cardAnchor, shelfView -> quickActions(item, cardAnchor, shelfView) },
                    {},
                    columns = gridColumns,
                )
                shelfHost.renderCompact(listOf(shelf), "", false)
                container.addView(shelfHost, lp(-1, -2).apply { bottomMargin = dp(TvStyle.GAP_INLINE) })
            }
            is PluginBlockSpec.Grid -> {
                val shelf = HomeScreen.Shelf(
                    block.id,
                    block.title.ifBlank { "列表" },
                    block.cards.map { item ->
                        HomeScreen.Entry(item, if (item.upcoming) item.notice else "")
                    },
                )
                val cols = if (block.columns > 0) block.columns else gridColumns
                val gridHost = HomeScreen(
                    this,
                    anchor,
                    padH,
                    ::loadCover,
                    { item, _ -> openDetail(item, autoplay = false) },
                    { item, cardAnchor, shelfView -> quickActions(item, cardAnchor, shelfView) },
                    {},
                    columns = cols,
                )
                gridHost.renderCompact(listOf(shelf), "", false)
                container.addView(gridHost, lp(-1, -2).apply { bottomMargin = dp(TvStyle.GAP_INLINE) })
            }
            is PluginBlockSpec.TextCard -> {
                val card = buildTvTextBlock(block, padH, onAction)
                container.addView(card, lp(-1, -2).apply { bottomMargin = dp(TvStyle.GAP_INLINE) })
            }
            is PluginBlockSpec.ActionRow -> {
                val actionRow = row().apply {
                    setPadding(padH, dp(AppConfig.Ui.Tv.PAD_XS), padH, dp(AppConfig.Ui.Tv.PAD_XS))
                    gravity = Gravity.CENTER_VERTICAL
                }
                val label = if (block.value.isNotBlank()) "${block.title} · ${block.value}" else block.title
                val rowAction = block.action
                addButton(actionRow, label, size = ButtonSize.COMPACT) {
                    rowAction?.let(onAction)
                }
                container.addView(actionRow, lp(-1, -2).apply { bottomMargin = dp(TvStyle.GAP_INLINE) })
            }
        }
    }
}

private fun TvMainActivity.buildTvBannerBlock(
    block: PluginBlockSpec.Banner,
    padH: Int,
    onAction: (PluginActionSpec) -> Unit,
): View {
    val wrap = row().apply {
        setPadding(padH, dp(AppConfig.Ui.Tv.PAD_XS), padH, dp(AppConfig.Ui.Tv.PAD_XS))
        gravity = Gravity.CENTER_VERTICAL
    }
    val bannerAction = block.action
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(
            dp(AppConfig.Ui.Tv.PAD_LG),
            dp(AppConfig.Ui.Tv.GAP_INLINE),
            dp(AppConfig.Ui.Tv.PAD_LG),
            dp(AppConfig.Ui.Tv.GAP_INLINE),
        )
        background = softPanel(TvStyle.surfaceHigh, TvStyle.RADIUS_CARD, depth = 1.15f)
        isFocusable = bannerAction != null
        isClickable = bannerAction != null
        if (bannerAction != null) setOnClickListener { onAction(bannerAction) }
    }
    if (block.coverUrl.isNotBlank()) {
        val cover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        roundCorners(cover, AppConfig.Ui.Tv.RADIUS_SM)
        loadCover(cover, block.coverUrl)
        card.addView(
            cover,
            lp(dp(AppConfig.Ui.Tv.BANNER_COVER_WIDTH), dp(AppConfig.Ui.Tv.BANNER_COVER_HEIGHT))
                .apply { rightMargin = dp(AppConfig.Ui.Tv.PAD_LG) },
        )
    }
    val meta = column().apply {
        if (block.badge.isNotBlank()) {
            addView(text(block.badge, AppConfig.Ui.Tv.TEXT_BADGE, TvStyle.accent))
        }
        addView(text(block.title, AppConfig.Ui.Tv.TEXT_SUBHEAD, TvStyle.text).apply {
            setTypeface(null, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        if (block.subtitle.isNotBlank()) {
            addView(text(block.subtitle, AppConfig.Ui.Tv.TEXT_META, TvStyle.textDim).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(AppConfig.Ui.Tv.PAD_XS), 0, 0)
            })
        }
    }
    card.addView(meta, lp(0, -2).apply { weight = 1f })
    wrap.addView(card, lp(-1, -2))
    return wrap
}

private fun TvMainActivity.buildTvTextBlock(
    block: PluginBlockSpec.TextCard,
    padH: Int,
    onAction: (PluginActionSpec) -> Unit,
): View {
    val cardAction = block.action
    val box = column().apply {
        setPadding(padH, dp(AppConfig.Ui.Tv.GAP_TIGHT), padH, dp(AppConfig.Ui.Tv.GAP_TIGHT))
        if (cardAction != null) {
            isFocusable = true
            isClickable = true
            setOnClickListener { onAction(cardAction) }
        }
    }
    if (block.title.isNotBlank()) {
        val heading = if (block.badge.isNotBlank()) "${block.title} · ${block.badge}" else block.title
        box.addView(text(heading, AppConfig.Ui.Tv.TEXT_SUB, TvStyle.text).apply { setTypeface(null, Typeface.BOLD) })
    }
    if (block.body.isNotBlank()) {
        box.addView(text(block.body, AppConfig.Ui.Tv.TEXT_CAPTION, TvStyle.textDim).apply { setPadding(0, dp(AppConfig.Ui.Tv.PAD_XS), 0, 0) })
    }
    return box
}

/** 详情页底部插件扩展区：若当前平台未声明或未返回任何扩展块则零占位跳过。 */
internal fun TvMainActivity.mountDetailPluginExtensions(
    bottom: LinearLayout,
    series: Series,
) {
    val visible = ShellConfigStore.get(this).moduleVisible(
        ShellForm.TV,
        DetailModules.PLUGIN_EXTENSIONS.key,
    )
    if (!visible) return
    val host = column().apply {
        clipChildren = false
        clipToPadding = false
        visibility = View.GONE
    }
    bottom.addView(host, lp(-1, -2))
    val targetSeriesId = series.id
    val targetPlatform = series.platformId.ifBlank { uiContent.activeSourceId() }
    appScope.launch {
        val blocks = withContext(Dispatchers.IO) {
            ContentService.detailExtensions(targetPlatform, targetSeriesId)
        }
        if (isDestroyed || screen != "detail" || detail?.series?.id != targetSeriesId) return@launch
        if (blocks.isEmpty()) return@launch
        host.visibility = View.VISIBLE
        renderPluginBlocks(
            container = host,
            blocks = blocks,
            currentSeriesId = targetSeriesId,
            insetHorizontal = true,
        ) { action ->
            appScope.launch {
                val outcome = withContext(Dispatchers.IO) {
                    ContentService.dispatchPluginPageAction(targetPlatform, action)
                }
                if (isDestroyed) return@launch
                when (outcome) {
                    is PluginActionOutcome.OpenDetail -> openDetail(
                        Series(id = outcome.seriesId, title = outcome.title, platformId = outcome.platformId),
                        autoplay = false,
                    )
                    is PluginActionOutcome.PlayEpisode -> openDetail(
                        Series(id = outcome.seriesId, title = outcome.title, platformId = outcome.platformId),
                        resume = true,
                        autoplay = true,
                    )
                    is PluginActionOutcome.OpenPage ->
                        openPluginPage(outcome.platformId, outcome.pageId, outcome.title, outcome.params)
                    is PluginActionOutcome.FilterCatalog -> switchTab(TAB_CATEGORY)
                    is PluginActionOutcome.CommandCompleted ->
                        if (outcome.message.isNotBlank()) {
                            Toast.makeText(this@mountDetailPluginExtensions, outcome.message, Toast.LENGTH_SHORT).show()
                        }
                    else -> Unit
                }
            }
        }
    }
}

/** 「我的」页签里的插件挂载界面入口行：无挂载页时完全不占布局。 */
internal fun TvMainActivity.renderProfilePluginShortcuts(container: LinearLayout) {
    val sourceId = uiContent.activeSourceId()
    val pages = ContentService.mountedPages(sourceId = sourceId, forTv = true)
    if (pages.isEmpty()) return
    val shortcutRow = row().apply {
        setPadding(pageBleed(), dp(AppConfig.Ui.Tv.PAD_XXS), pageBleed(), dp(AppConfig.Ui.Tv.PAD_SM))
    }
    val chipViews = mutableListOf<View>()
    pages.forEach { page ->
        val chip = ToggleChip(this, page.title, false, ButtonSize.CHIP) {
            openPluginPage(page.platformId, page.id, page.title)
        }
        chipViews += chip
        gapInto(shortcutRow, chip, lp(-2, -2), TvStyle.GAP_INLINE)
    }
    wireChipRow(chipViews, { chipViews[it] }, null)
    container.addView(shortcutRow, lp(-1, -2))
}
