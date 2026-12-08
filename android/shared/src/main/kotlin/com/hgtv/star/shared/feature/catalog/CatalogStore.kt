// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.feature.catalog

import com.hgtv.star.content.api.PlatformCapabilities
import com.hgtv.star.core.CatalogFilter
import com.hgtv.star.core.CatalogPage
import com.hgtv.star.core.CatalogPageCache
import com.hgtv.star.core.CategoryPanel
import com.hgtv.star.core.CategoryPanelCache
import com.hgtv.star.core.CategorySelection
import com.hgtv.star.shared.content.CatalogTabInfo
import com.hgtv.star.shared.content.ContentService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

interface CatalogBackend {
    fun activeSourceId(): String
    fun catalogTabs(sourceId: String): List<CatalogTabInfo>
    fun supportsFilters(sourceId: String): Boolean
    fun cachedPanel(genre: String?, sourceId: String): CategoryPanel?
    fun savePanel(genre: String?, panel: CategoryPanel, sourceId: String)
    fun loadFilters(sourceId: String, catalogId: String): CategoryPanel?
    fun cachedPage(selection: CategorySelection, sourceId: String): CatalogPage?
    fun savePage(selection: CategorySelection, page: CatalogPage, sourceId: String)
    fun fetchPage(sourceId: String, selection: CategorySelection, page: Int, cursor: String): CatalogPage
    fun filterVisible(page: CatalogPage): CatalogPage
}

class ServiceCatalogBackend(
    private val hiddenProvider: () -> Set<String> = { emptySet() },
) : CatalogBackend {
    override fun activeSourceId(): String = ContentService.activeSourceId()
    override fun catalogTabs(sourceId: String): List<CatalogTabInfo> = ContentService.catalogTabs(sourceId)
    override fun supportsFilters(sourceId: String): Boolean =
        ContentService.supports(sourceId, PlatformCapabilities.FILTERS)

    override fun cachedPanel(genre: String?, sourceId: String): CategoryPanel? =
        CategoryPanelCache.load(genre, sourceId)

    override fun savePanel(genre: String?, panel: CategoryPanel, sourceId: String) {
        CategoryPanelCache.save(genre, panel, sourceId)
    }

    override fun loadFilters(sourceId: String, catalogId: String): CategoryPanel? =
        runCatching { ContentService.filters(sourceId, catalogId) }
            .getOrNull()
            ?.takeIf { it.rows.isNotEmpty() }

    override fun cachedPage(selection: CategorySelection, sourceId: String): CatalogPage? =
        CatalogPageCache.load(selection, sourceId)

    override fun savePage(selection: CategorySelection, page: CatalogPage, sourceId: String) {
        if (page.items.isNotEmpty()) {
            CatalogPageCache.save(selection, page, sourceId)
        }
    }

    override fun fetchPage(
        sourceId: String,
        selection: CategorySelection,
        page: Int,
        cursor: String,
    ): CatalogPage = if (ContentService.supports(sourceId, PlatformCapabilities.CATALOG)) {
        ContentService.catalog(
            sourceId = sourceId,
            catalogId = selection.genre.orEmpty(),
            page = page,
            cursor = cursor,
            filters = selection.toCatalogFilters(),
        )
    } else {
        val home = ContentService.home(page = page)
        CatalogPage(home.shelves.flatMap { it.value.items }, false)
    }

    override fun filterVisible(page: CatalogPage): CatalogPage =
        CatalogFilter.visible(page, hiddenProvider())
}

/**
 * 分类页共享状态仓库（TV / 手机共用）。
 *
 * 统一「体裁页签 + 细分筛选面板缓存与补拉 + 列表缓存 / 分页 + 代次保护」，
 * 保持 TV 端和手机端各自现有的渲染与焦点样式不变。
 */
class CatalogStore(
    private val scope: CoroutineScope,
    private val backend: CatalogBackend = ServiceCatalogBackend(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    data class State(
        val sourceId: String = "",
        val tabs: List<CatalogTabInfo> = emptyList(),
        val selectedTabIndex: Int = 0,
        val selection: CategorySelection = CategorySelection(),
        val panel: CategoryPanel? = null,
        val currentPage: CatalogPage? = null,
        val loading: Boolean = false,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<State> = _state.asStateFlow()

    private var generation = 0L
    private var activeJob: Job? = null

    private fun initialState(): State {
        val sourceId = backend.activeSourceId()
        val tabs = backend.catalogTabs(sourceId)
        val firstGenre = tabs.firstOrNull()?.catalogId?.ifBlank { null }
        val selection = CategorySelection.initialFor(sourceId, firstGenre)
        val panel = backend.cachedPanel(selection.genre, sourceId)
        val cachedPage = backend.cachedPage(selection, sourceId)?.let(backend::filterVisible)
        return State(
            sourceId = sourceId,
            tabs = tabs,
            selectedTabIndex = 0,
            selection = selection,
            panel = panel,
            currentPage = cachedPage,
        )
    }

    fun selectTab(index: Int, forceReload: Boolean = false) {
        val tabs = _state.value.tabs
        if (index !in tabs.indices) return
        val nextGenre = tabs[index].catalogId.ifBlank { null }
        val nextSelection = _state.value.selection.newGenre(nextGenre)
        val sourceId = _state.value.sourceId
        val panel = backend.cachedPanel(nextSelection.genre, sourceId)
        val cached = backend.cachedPage(nextSelection, sourceId)?.let(backend::filterVisible)
        _state.update {
            it.copy(
                selectedTabIndex = index,
                selection = nextSelection,
                panel = panel,
                currentPage = cached,
                error = null,
            )
        }
        if (forceReload || cached == null || panel == null) {
            load(nextSelection, reset = true)
        }
    }

    fun selectFilter(type: String, target: String?) {
        val nextSelection = if (type == CategorySelection.TYPE_GENRE) {
            _state.value.selection.newGenre(target)
        } else {
            _state.value.selection.with(type, target)
        }
        val sourceId = _state.value.sourceId
        val cached = backend.cachedPage(nextSelection, sourceId)?.let(backend::filterVisible)
        _state.update {
            it.copy(
                selection = nextSelection,
                currentPage = cached,
                error = null,
            )
        }
        load(nextSelection, reset = true)
    }

    fun load(
        targetSelection: CategorySelection = _state.value.selection,
        reset: Boolean = true,
        cursor: String = "",
        pageNumber: Int = 1,
    ) {
        val sourceId = _state.value.sourceId
        if (sourceId.isBlank() || _state.value.tabs.isEmpty()) return
        activeJob?.cancel()
        val ticket = ++generation
        _state.update { it.copy(loading = true, error = null) }
        activeJob = scope.launch {
            try {
                val (panel, rawPage) = withContext(ioDispatcher) {
                    val ensuredPanel = backend.cachedPanel(targetSelection.genre, sourceId)
                        ?: if (backend.supportsFilters(sourceId)) {
                            backend.loadFilters(sourceId, targetSelection.genre.orEmpty())?.also {
                                backend.savePanel(targetSelection.genre, it, sourceId)
                            }
                        } else {
                            null
                        }
                    val fetched = backend.fetchPage(sourceId, targetSelection, pageNumber, cursor)
                    if (reset && fetched.items.isNotEmpty()) {
                        backend.savePage(targetSelection, fetched, sourceId)
                    }
                    ensuredPanel to fetched
                }
                if (ticket != generation) return@launch
                val visible = backend.filterVisible(rawPage)
                _state.update { state ->
                    val merged = if (reset || state.currentPage == null) {
                        visible
                    } else {
                        CatalogPage(
                            items = state.currentPage.items + visible.items,
                            hasMore = visible.hasMore,
                            ranking = visible.ranking ?: state.currentPage.ranking,
                        )
                    }
                    state.copy(
                        panel = panel ?: state.panel,
                        currentPage = merged,
                        loading = false,
                        error = null,
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (t: Throwable) {
                if (ticket != generation) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        error = t.message.orEmpty().ifBlank { "分类加载失败" },
                    )
                }
            }
        }
    }

    /** 跨页 / 横向预热使用的通用单页抓取接口（同步写入目录缓存）。 */
    fun fetchAndCachePage(
        sourceId: String,
        selection: CategorySelection,
        page: Int,
        cursor: String = "",
    ): CatalogPage {
        val fetched = backend.fetchPage(sourceId, selection, page, cursor)
        if (page == 1 && fetched.items.isNotEmpty()) {
            backend.savePage(selection, fetched, sourceId)
        }
        return backend.filterVisible(fetched)
    }

    /** 若当前选区面板缺失且平台支持筛选，则拉取并写入缓存。 */
    fun ensurePanel(sourceId: String, genre: String?): CategoryPanel? {
        backend.cachedPanel(genre, sourceId)?.let { return it }
        if (!backend.supportsFilters(sourceId)) return null
        return backend.loadFilters(sourceId, genre.orEmpty())?.also {
            backend.savePanel(genre, it, sourceId)
        }
    }

    fun refreshTabs() {
        activeJob?.cancel()
        generation++
        _state.value = initialState()
    }
}
