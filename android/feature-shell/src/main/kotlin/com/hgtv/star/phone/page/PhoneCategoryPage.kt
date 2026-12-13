// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.page

import android.content.Context
import com.hgtv.star.shared.content.uiContent
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.hgtv.star.content.api.PlatformCapabilities
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.CategoryFilterRow
import com.hgtv.star.core.CategoryPanel
import com.hgtv.star.core.CategoryPanelCache
import com.hgtv.star.core.CategorySelection
import com.hgtv.star.core.CatalogPage
import com.hgtv.star.core.CatalogPageCache
import com.hgtv.star.core.CatalogPaging
import com.hgtv.star.phone.PhonePlayerActivity
import com.hgtv.star.phone.PhoneServices
import com.hgtv.star.phone.phoneNav
import com.hgtv.star.shared.nav.Route
import com.hgtv.star.shared.content.CatalogTabInfo
import com.hgtv.star.shared.content.ContentService
import com.hgtv.star.phone.ui.PhonePosterFeed
import com.hgtv.star.phone.ui.PhoneCardMenu
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneMainTabSwipeTarget
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.attachSoftPress
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneTabSwipeHost
import com.hgtv.star.phone.ui.PhoneTopBar
import com.hgtv.star.phone.ui.PhoneType
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.phone.ui.tabBarInset
import com.hgtv.star.shared.ui.SoftStyle
import com.hgtv.star.shared.ui.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 分类页：**完全按 TV 端的两层筛选结构**。
 *
 * ```
 * ① 体裁（常驻）：由当前内容平台的 catalogTabs() 声明
 * ② 细分筛选行：主题 / 设定 / 背景 / 推荐 / 受众 / 时间 / 状态
 *                                               ← 接口 selector_rows（need_selector_panel=true）
 * ③ 三列海报
 * ```
 *
 * 与 TV 一致的三条规则：
 *
 * * 体裁顺序来自插件声明，壳层不写死；
 * * 细分行**随体裁变化**：换体裁时清掉 theme / role / epoch / creationStatus，
 *   并读取对应面板（首次请求接口，之后直接使用分类缓存）；
 * * 每行开头都有「全部」，语义是「不传这个维度」。
 *
 * 顶栏固定；子分类筛选行是网格的第一项，和海报一起滚动。
 */
class PhoneCategoryPage(
    context: Context,
    initialState: State? = null,
) : LinearLayout(context), PhoneMainTabSwipeTarget {

    data class State(
        val selection: CategorySelection,
        val genreIndex: Int,
        val panel: CategoryPanel?,
        val feed: PhonePosterFeed.Snapshot,
        val feeds: Map<String, PhonePosterFeed.Snapshot> = emptyMap(),
    )

    private val topBar = PhoneTopBar(context)
    /** 子分类筛选：作为列表头部随海报一起滚动，不自动收起。 */
    private val filterBox = LinearLayout(context).apply {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        setPadding(0, 0, 0, context.dp(PhoneDimen.GAP_XS))
    }
    private val feed = PhonePosterFeed(context)
    private val swipeHost = PhoneTabSwipeHost(context)
    private val sourceId = uiContent.activeSourceId()
    /** 清单 category.tabs 声明优先（协议 §3.3）；无声明回退插件 catalogTabs()。 */
    private val tabs: List<CatalogTabInfo> = runCatching {
        com.hgtv.star.shared.shell.ShellLayoutRuntime.manifestPage(
            context,
            com.hgtv.star.core.shell.ShellForm.PHONE_PORTRAIT,
            "category",
        )?.tabs?.takeIf { it.isNotEmpty() }?.map { tab ->
            CatalogTabInfo(
                id = tab.key,
                label = tab.title,
                catalogId = tab.source.params["catalogId"].orEmpty(),
                sourceId = sourceId,
            )
        } ?: uiContent.catalogTabs(sourceId)
    }.getOrDefault(uiContent.catalogTabs(sourceId))
    override var canSwipeToMainTab: ((Int) -> Boolean)? = null
    override var onSwipeToMainTab: ((Int) -> Unit)? = null
    private var scope = newScope()
    private val catalogStore by lazy {
        com.hgtv.star.shared.feature.catalog.CatalogStore(
            scope = scope,
            backend = com.hgtv.star.shared.feature.catalog.ServiceCatalogBackend {
                runCatching { PhoneServices.library(context).hidden() }.getOrDefault(emptySet())
            },
        )
    }
    private var panelJob: Job? = null
    private var panelLoadingKey = ""
    private var panelGeneration = 0
    private val prefetchJobs = linkedMapOf<String, Job>()

    private var genreIndex = (initialState?.genreIndex ?: 0).coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
    private var selection = initialState?.selection
        ?: CategorySelection.initialFor(sourceId, tabs.getOrNull(genreIndex)?.catalogId)
    private var panel: CategoryPanel? =
        initialState?.panel ?: CategoryPanelCache.load(selection.genre, sourceId)
    private val feedCache = linkedMapOf<String, PhonePosterFeed.Snapshot>().apply {
        putAll(initialState?.feeds.orEmpty())
    }

    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun ensureScope() {
        if (scope.coroutineContext[Job]?.isActive != true) scope = newScope()
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(PhoneStyle.background)

        // 顶栏固定；筛选行交给网格当第一项，滚动时和列表一起自然移出屏幕。
        feed.setHeader(filterBox)
        swipeHost.setContent(feed)
        swipeHost.canSwipe = { direction ->
            genreIndex + direction in tabs.indices
        }
        swipeHost.onSwipe = { direction ->
            selectGenre((genreIndex + direction).coerceIn(tabs.indices))
        }
        swipeHost.onFocusDirection = { direction ->
            topBar.applyTabSelection(
                (genreIndex + direction).coerceIn(tabs.indices),
            )
        }
        swipeHost.previewProvider = ::previewFor
        swipeHost.previewReleaser = { (it.tag as? PhonePosterFeed)?.release() }
        swipeHost.canHandOffSwipe = { direction ->
            onSwipeToMainTab != null && canSwipeToMainTab?.invoke(direction) == true
        }
        swipeHost.onHandOffSwipe = { direction -> onSwipeToMainTab?.invoke(direction) }
        swipeHost.refreshSwipeSetting()
        addView(topBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(swipeHost, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        // 列数跟着设置：竖屏 1–3，横屏映射为 4–6；书库未就绪时先用出厂值。
        feed.applyColumnsFromSettings()
        applySystemBottomInset(0)
        // 点海报先进详情页（与 TV 一致）：收藏 / 挑集 / 相关推荐都在那一页。
        feed.onOpen = { series ->
            context.phoneNav().open(Route.Detail(series.id, series.title, series.platformId))
        }
        // 长按海报 = 电视端的「菜单键」：继续观看 / 收藏 / 稍后看 / 详情（见 PhoneCardMenu）。
        // 分类页不是历史、也不是热播榜，因此只有那四项。
        feed.onLongPress = { series -> PhoneCardMenu.show(feed, series) }

        topBar.setTabs(
            tabs.map { it.label },
            genreIndex,
        ) { index -> selectGenre(index) }
        // 子分类紧贴主分类：顶栏底部的 2dp 与网格顶部的 4dp 一起收掉，
        // 否则两段留白叠起来就是用户读到的「空隙太大」。
        topBar.tightenBottom()
        feed.gridTopInset = 0
        topBar.hideAction()

        val restored = initialState?.feed
        if (tabs.isEmpty()) {
            feed.restore(
                PhonePosterFeed.Snapshot(
                    items = emptyList(),
                    page = 1,
                    ended = true,
                    heatBy = emptyMap(),
                    emptyVisible = true,
                    emptyText = if (uiContent.needsOnboarding()) {
                        "尚未安装内容平台，请前往「我的 → 设置 → 内容平台管理」安装或添加源"
                    } else {
                        "当前内容来源暂不支持分类"
                    },
                    loaded = true,
                ),
            )
        } else if (restored?.loaded == true) {
            feedCache[selection.key()] = restored
            renderFilters()
            feed.restore(restored,loaderFor(selection))
            prefetchNeighbors()
        } else {
            // 面板已落盘时先画出来，不再等列表接口回来才显示子分类。
            renderFilters()
            showCachedOrLoad()
        }
    }

    internal fun applySystemBottomInset(@Suppress("UNUSED_PARAMETER") bottomInsetPx: Int) {
        feed.bottomInset = context.tabBarInset() + context.dp(AppConfig.Ui.Phone.GAP_MD_DP)
    }

    fun snapshotState(): State = State(
        selection = selection,
        genreIndex = genreIndex,
        panel = panel,
        feed = feed.snapshot(),
        feeds = feedCache.toMap(),
    )

    // ---------------------------------------------------------------- 体裁

    private fun selectGenre(index: Int) {
        if (index == genreIndex || index !in tabs.indices) return
        rememberCurrentFeed()
        genreIndex = index
        topBar.applyTabSelection(index)
        selection = selection.newGenre(tabs[index].catalogId.ifBlank { null })
        panel = CategoryPanelCache.load(selection.genre, sourceId)
        renderFilters()
        showSelectedFeed()
        prefetchNeighbors()
    }

    /**
     * 取筛选面板与第一页内容（全平台统一走通用网关与按平台隔离的缓存）。
     */
    private fun loadPanel(showLoading: Boolean = true) {
        ensureScope()
        val snapshot = selection
        val key = snapshot.key()
        if (panelJob?.isActive == true && panelLoadingKey == key) return
        panelJob?.cancel()
        val generation = ++panelGeneration
        panelLoadingKey = key
        val needPanel = panel == null
        if(showLoading) feed.showLoading()
        panelJob = scope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    runCatching {
                        var loadedPanel = if (needPanel) {
                            CategoryPanelCache.load(snapshot.genre, sourceId)
                        } else null
                        if (needPanel && loadedPanel == null &&
                            uiContent.supports(sourceId, PlatformCapabilities.FILTERS)
                        ) {
                            loadedPanel = runCatching {
                                uiContent.filters(sourceId, snapshot.genre.orEmpty())
                                    .takeIf { it.rows.isNotEmpty() }
                            }.getOrNull()?.also { fetched ->
                                CategoryPanelCache.save(snapshot.genre, fetched, sourceId)
                            } ?: CategoryPanelCache.load(snapshot.genre, sourceId)
                        }
                        val page = catalogPage(snapshot, 1)
                        if (page.items.isNotEmpty()) {
                            CatalogPageCache.save(snapshot, page, sourceId)
                        }
                        page to loadedPanel
                    }
                }
                val failure = outcome.exceptionOrNull()
                if (failure is CancellationException) throw failure
                if (snapshot != selection) return@launch
                val result = outcome.getOrNull()
                if (result == null) {
                    if (showLoading) {
                        feed.showError(UiText.get(com.hgtv.star.shared.R.string.ui_0044)) {
                            loadPanel(showLoading = true)
                        }
                    }
                    return@launch
                }
                result.second?.let { panel = it }
                renderFilters()
                feed.loadFirstPage(visible(result.first),loaderFor(snapshot))
                rememberCurrentFeed()
                prefetchNeighbors()
            } finally {
                if (generation == panelGeneration) {
                    panelJob = null
                    panelLoadingKey = ""
                }
            }
        }
    }

    private fun showSelectedFeed() {
        val cached = feedCache[selection.key()]
        if (cached != null) {
            feed.restore(cached,loaderFor(selection))
            prefetchNeighbors()
            return
        }
        showCachedOrLoad()
    }

    private fun showCachedOrLoad() {
        val cached = CatalogPageCache.load(selection, sourceId)
        if(cached!=null) {
            val snapshot=snapshotOf(visible(cached))
            feedCache[selection.key()]=snapshot
            feed.restore(snapshot,loaderFor(selection))
            if(panel==null) loadPanel(showLoading=false)
            return
        }
        loadPanel()
    }

    private fun snapshotOf(page: CatalogPage): PhonePosterFeed.Snapshot =
        PhonePosterFeed.Snapshot(
            items=page.items,
            page=CatalogPaging.nextPageForRestored(page.items.size,page.hasMore),
            ended=!page.hasMore,
            heatBy=page.ranking?.positions?.mapValues { it.value.heat }.orEmpty(),
            emptyVisible=page.items.isEmpty(),
            emptyText=if(page.items.isEmpty()) "暂无内容" else "",
            loaded=true,
        )

    private fun loaderFor(
        snapshot: CategorySelection,
    ): suspend (Int) -> CatalogPage? {
        return { page ->
            catalogStore.fetchAndCachePage(sourceId, snapshot, page)
        }
    }

    private fun previewFor(direction: Int): View? {
        val index = genreIndex + direction
        if (index !in tabs.indices) return null
        val previewSelection = selection.newGenre(tabs[index].catalogId.ifBlank { null })
        val previewFilters = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(0, 0, 0, 0)
        }
        val preview = PhonePosterFeed(context).apply {
            applyColumnsFromSettings()
            gridTopInset = 0
            bottomInset = context.tabBarInset() + context.dp(AppConfig.Ui.Phone.GAP_MD_DP)
            setHeader(previewFilters)
        }
        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setBackgroundColor(PhoneStyle.background)
            tag = preview
            addView(preview, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
        val loader = loaderFor(previewSelection)
        val cachedFeed = feedCache[previewSelection.key()]
        val previewPanel = CategoryPanelCache.load(previewSelection.genre, sourceId)
        if (previewPanel != null) {
            renderFilterRows(previewFilters, previewSelection, previewPanel, interactive = false)
            if (cachedFeed?.loaded == true) {
                preview.restore(cachedFeed, loader)
            } else {
                loadPreviewContent(preview, previewSelection, loader)
            }
            return root
        }
        previewFilters.visibility = View.GONE
        preview.showLoading()
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val fetchedPanel = catalogStore.ensurePanel(sourceId, previewSelection.genre)
                    val visiblePage = catalogStore.fetchAndCachePage(sourceId, previewSelection, 1)
                    visiblePage to fetchedPanel
                }.getOrNull()
            }
            if (result == null) {
                if (root.isAttachedToWindow) preview.showError()
                return@launch
            }
            val visiblePage = result.first
            if (feedCache[previewSelection.key()]?.loaded != true) {
                feedCache[previewSelection.key()] = snapshotOf(visiblePage)
            }
            if (root.isAttachedToWindow) {
                renderFilterRows(previewFilters, previewSelection, result.second, interactive = false)
                preview.refreshHeader()
                preview.loadFirstPage(visiblePage, loader)
            }
        }
        return root
    }

    /**
     * 优先调用插件分类接口；未声明分类能力的插件退回首页剧架兜底。
     */
    private fun catalogPage(snapshot: CategorySelection, page: Int): CatalogPage =
        if (uiContent.supports(sourceId, PlatformCapabilities.CATALOG)) {
            uiContent.catalog(
                sourceId = sourceId,
                catalogId = snapshot.genre.orEmpty(),
                page = page,
                filters = snapshot.toCatalogFilters(),
            )
        } else {
            val home = uiContent.home(page = page)
            CatalogPage(home.shelves.flatMap { it.value.items }, false)
        }

    private fun loadPreviewContent(
        preview: PhonePosterFeed,
        previewSelection: CategorySelection,
        loader: suspend (Int) -> CatalogPage?,
    ) {
        val cachedPage = CatalogPageCache.load(previewSelection, sourceId)
        if (cachedPage != null) {
            preview.restore(snapshotOf(visible(cachedPage)), loader)
        } else {
            preview.load { page, _ -> loader(page) }
        }
    }

    private fun prefetchNeighbors() {
        if (tabs.size <= 1) return
        ensureScope()
        listOf(genreIndex - 1, genreIndex + 1).forEach { index ->
            if (index !in tabs.indices) return@forEach
            val target = selection.newGenre(tabs[index].catalogId.ifBlank { null })
            val key = target.key()
            if (feedCache[key]?.loaded == true && CategoryPanelCache.load(target.genre, sourceId) != null) {
                return@forEach
            }
            if (prefetchJobs[key]?.isActive == true) return@forEach
            prefetchJobs[key] = scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            catalogStore.ensurePanel(sourceId, target.genre)
                            catalogStore.fetchAndCachePage(sourceId, target, 1)
                        }.getOrNull()
                    } ?: return@launch
                    if (feedCache[key]?.loaded != true) {
                        feedCache[key] = snapshotOf(result)
                    }
                    while (feedCache.size > 16) {
                        feedCache.remove(feedCache.keys.firstOrNull() ?: break)
                    }
                } finally {
                    prefetchJobs.remove(key)
                }
            }
        }
    }

    private fun rememberCurrentFeed() {
        val snapshot = feed.snapshot()
        if (!snapshot.loaded) return
        feedCache.remove(selection.key())
        feedCache[selection.key()] = snapshot
        while (feedCache.size > 16) {
            feedCache.remove(feedCache.keys.firstOrNull() ?: break)
        }
    }

    /** 长按菜单隐藏过的剧不出现在分类里（与 TV 的 `SeriesGrid` 同一条规则）。 */
    private fun visible(page: com.hgtv.star.core.CatalogPage): com.hgtv.star.core.CatalogPage {
        val hidden = runCatching { PhoneServices.library(context).hidden() }.getOrDefault(emptySet())
        return com.hgtv.star.core.CatalogFilter.visible(page, hidden)
    }

    // ---------------------------------------------------------------- 筛选行

    private fun renderFilters() {
        renderFilterRows(filterBox, selection, panel, interactive = true)
        feed.refreshHeader()
    }

    private fun renderFilterRows(
        container: LinearLayout,
        selected: CategorySelection,
        source: CategoryPanel?,
        interactive: Boolean,
    ) {
        container.removeAllViews()
        val rows = source?.visibleRows().orEmpty()
        if (rows.isEmpty()) {
            container.visibility = View.GONE
            return
        }
        container.visibility = View.VISIBLE
        rows.forEach { row ->
            container.addView(buildRow(row, selected, interactive))
        }
    }

    /**
     * 一行筛选：左边固定宽度的标签（「主题」「设定」…），右边可横滑的 chips。
     *
     * 与 TV 的排版同构：标签只说明这一栏管什么、不参与选择；chips 的第一个是「全部」。
     */
    private fun buildRow(
        row: CategoryFilterRow,
        selected: CategorySelection,
        interactive: Boolean,
    ): View {
        val compact = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val line = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(context.dp(PhoneDimen.pageInset(compact)), 0, context.dp(PhoneDimen.GAP_SM), 0)
            minimumHeight = 0
        }
        val label = row.title.removePrefix("全部").ifBlank { row.title }
        line.addView(TextView(context).apply {
            text = label
            setTextColor(PhoneStyle.textDim)
            phoneSize(PhoneType.caption(compact))
            includeFontPadding = false
            maxLines = 1
        }, LayoutParams(context.dp(if (compact) 28 else 32), LayoutParams.WRAP_CONTENT))

        val chips = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val selectedId = selected.valueOf(row.type)
        // 「全部」排第一：语义是「不传这个维度」，接口返回的 options 里通常没有它。
        val options = listOf<Pair<String?, String>>(null to "全部") +
            row.options.map { it.id to it.label }
        options.forEach { (id, text) ->
            val on = id == selectedId
            chips.addView(TextView(context).apply {
                this.text = text
                phoneSize(PhoneType.caption(compact))
                includeFontPadding = false
                gravity = Gravity.CENTER
                maxLines = 1
                setTextColor(if (on) PhoneStyle.text else PhoneStyle.textDim)
                setTypeface(
                    typeface,
                    if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL,
                )
                setPadding(
                    context.dp(if (compact) 7 else 9),
                    context.dp(if (compact) 1 else 2),
                    context.dp(if (compact) 7 else 9),
                    context.dp(if (compact) 1 else 2),
                )
                applySoft(
                    style = if (on) SoftStyle.INSET else SoftStyle.RAISED,
                    fill = if (on) PhoneStyle.well else android.graphics.Color.TRANSPARENT,
                    radiusDp = PhoneStyle.RADIUS_PILL,
                    bandDp = if (compact) 1.5f else 2f,
                )
                if (interactive) {
                    attachSoftPress(
                        restFill = { if (on) PhoneStyle.well else android.graphics.Color.TRANSPARENT },
                        pressedFill = { PhoneStyle.well },
                        restStyle = { if (on) SoftStyle.INSET else SoftStyle.RAISED },
                    )
                    setOnClickListener {
                        rememberCurrentFeed()
                        selection = selection.with(row.type, id)
                        renderFilters()
                        showSelectedFeed()
                    }
                }
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                rightMargin = context.dp(PhoneDimen.GAP_XS)
            })
        }
        line.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            addView(chips)
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        return line
    }

    fun scrollToTop() = feed.scrollToTop()

    fun applyColumnsFromSettings() {
        feed.applyColumnsFromSettings()
        swipeHost.refreshSwipeSetting()
    }

    /** 从设置页返回时重新对齐「列表每行」。 */
    fun onShown() {
        applyColumnsFromSettings()
        feed.refreshVisibleCovers()
        // 切到别的 tab 时页面会 detach，正在拉的小分类请求会被取消。
        // 回到分类页时如果面板还没落地，必须补一次，否则小分类会永久消失。
        if (panel == null) {
            loadPanel(showLoading = feed.snapshot().items.isEmpty())
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ensureScope()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        release()
    }

    /** 释放页面任务；预加载但从未 attach 的分类页也由宿主在销毁时调用。 */
    fun release() {
        swipeHost.cancelSwipe()
        panelGeneration++
        panelJob = null
        panelLoadingKey = ""
        prefetchJobs.values.forEach { it.cancel() }
        prefetchJobs.clear()
        scope.cancel()
    }
}
