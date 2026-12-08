// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.feature.search

import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.CatalogPage
import com.hgtv.star.core.SearchDiag
import com.hgtv.star.core.SearchSource
import com.hgtv.star.core.SearchSuggestion
import com.hgtv.star.core.Series
import com.hgtv.star.shared.content.ContentService
import com.hgtv.star.shared.data.Library
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 搜索页的行为层。
 *
 * 统一搜索源、历史、热搜、联想词去抖与结果分页。页面只保留输入法、焦点、
 * 结果列表和提示区渲染。
 */
class SearchController(
    private val library: Library,
    private val scope: CoroutineScope,
    private val sourceId: String = Series.PLATFORM_HONGGUO,
    private val sourceProvider: () -> String = { sourceId },
) {
    /** 搜索来源（App 接口 / 官网）转成 SPI 的来源提示串。 */
    private val SearchSource.hint: String
        get() = if (this == SearchSource.WEB) "web" else "app"

    data class State(
        val query: String = "",
        val source: SearchSource = SearchSource.APP,
        val history: List<String> = emptyList(),
        val hot: List<String> = emptyList(),
        val suggestions: List<SearchSuggestion> = emptyList(),
        val hotLoading: Boolean = false,
        val suggestionsLoading: Boolean = false,
        val degraded: Boolean = false,
        val error: Throwable? = null,
    ) {
        /** 空输入时的提示词：本机历史在前，系统推荐在后，按首次出现顺序去重。 */
        fun emptyPrompts(): List<String> {
            val seen=HashSet<String>()
            return (history+hot).map { it.trim() }
                .filter { it.isNotEmpty() && seen.add(it) }
        }
    }

    private val _state = MutableStateFlow(State(source = library.searchSource))
    val state: StateFlow<State> = _state.asStateFlow()

    private var hotJob: Job? = null
    private var suggestJob: Job? = null
    private var hotLoadedFor: SearchSource? = null
    private var hotLoadedPlatform: String = ""
    private var activePlatform: String = resolvedSourceId()

    init {
        refreshHistory()
    }

    private fun resolvedSourceId(): String = sourceProvider().ifBlank { Series.PLATFORM_HONGGUO }

    /** 切换内容平台时失效上一平台的推荐词/联想词状态，避免跨平台复用旧词。 */
    fun syncSource() {
        val next = resolvedSourceId()
        if (next == activePlatform) return
        activePlatform = next
        hotJob?.cancel()
        hotJob = null
        suggestJob?.cancel()
        suggestJob = null
        hotLoadedFor = null
        hotLoadedPlatform = ""
        _state.update {
            it.copy(
                hot = emptyList(),
                hotLoading = false,
                suggestions = emptyList(),
                suggestionsLoading = false,
                error = null,
            )
        }
    }

    fun refreshHistory() {
        _state.update { it.copy(history = library.searches().map { row -> row.query }) }
    }

    fun clearHistory() {
        library.clearSearches()
        _state.update { it.copy(history = emptyList()) }
    }

    fun remember(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        library.rememberSearch(clean)
        refreshHistory()
    }

    fun setSource(source: SearchSource) {
        if (_state.value.source == source) return
        library.searchSource = source
        hotJob?.cancel()
        hotJob = null
        hotLoadedFor = null
        _state.update {
            it.copy(source = source, hot = emptyList(), suggestions = emptyList(), error = null)
        }
    }

    fun loadHot(limit: Int = AppConfig.Content.HOT_SEARCH_COUNT, force: Boolean = false) {
        syncSource()
        val platform = activePlatform
        val source = _state.value.source
        if (!force && hotLoadedFor == source && hotLoadedPlatform == platform) return
        if (hotJob?.isActive == true) return
        hotLoadedFor = source
        hotLoadedPlatform = platform
        _state.update { it.copy(hotLoading = true, error = null) }
        hotJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    ContentService.hotSearches(platform, limit, source.hint)
                }
            }
            if (activePlatform != platform) return@launch
            _state.update {
                it.copy(
                    hot = result.getOrDefault(emptyList()),
                    hotLoading = false,
                    error = result.exceptionOrNull(),
                )
            }
        }
    }

    /**
     * 输入变化后的联想词请求。空白输入会取消在途请求并切回历史 / 热搜。
     */
    fun scheduleSuggestions(
        text: String,
        count: Int = 10,
        debounceMs: Long = 220L,
    ) {
        syncSource()
        suggestJob?.cancel()
        val clean = text.trim()
        _state.update { it.copy(query = clean) }
        if (clean.isEmpty()) {
            _state.update { it.copy(suggestions = emptyList(), suggestionsLoading = false) }
            loadHot()
            return
        }
        val platform = activePlatform
        suggestJob = scope.launch {
            _state.update { it.copy(suggestionsLoading = true, error = null) }
            delay(debounceMs)
            val source = _state.value.source
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    ContentService.suggestions(platform, clean, count, source.hint)
                }
            }
            if (activePlatform != platform || _state.value.query != clean) return@launch
            _state.update {
                it.copy(
                    suggestions = result.getOrDefault(emptyList()),
                    suggestionsLoading = false,
                    error = result.exceptionOrNull(),
                )
            }
        }
    }

    /**
     * 取一页搜索结果。页面滚动 / 加载更多只调用这里。
     */
    suspend fun page(query: String, page: Int, source: SearchSource? = null): CatalogPage {
        syncSource()
        val clean = query.trim()
        require(clean.isNotEmpty()) { "搜索词不能为空" }
        val use = source ?: _state.value.source
        val platform = activePlatform
        val result = withContext(Dispatchers.IO) {
            ContentService.searchPage(
                query = clean,
                page = page,
                sourceId = platform,
                mode = ContentService.mode(),
                searchSource = use.hint,
            )
        }
        _state.update {
            it.copy(
                query = clean,
                source = use,
                degraded = SearchDiag.last?.degraded == true,
                error = null,
            )
        }
        return result
    }

    /** 兼容仍在线程池里同步取页的页面；调用方必须已在后台线程。 */
    fun pageBlocking(query: String, page: Int, source: SearchSource? = null): CatalogPage {
        syncSource()
        val clean = query.trim()
        require(clean.isNotEmpty()) { "搜索词不能为空" }
        val use = source ?: _state.value.source
        val result = ContentService.searchPage(
            query = clean,
            page = page,
            sourceId = activePlatform,
            mode = ContentService.mode(),
            searchSource = use.hint,
        )
        _state.update {
            it.copy(
                query = clean,
                source = use,
                degraded = SearchDiag.last?.degraded == true,
                error = null,
            )
        }
        return result
    }

    fun cancelSuggestions() {
        suggestJob?.cancel()
        suggestJob = null
        _state.update { it.copy(suggestionsLoading = false) }
    }

    fun clear() {
        hotJob?.cancel()
        suggestJob?.cancel()
        hotJob = null
        suggestJob = null
        hotLoadedFor = null
        _state.value = State(source = library.searchSource)
        refreshHistory()
    }
}
