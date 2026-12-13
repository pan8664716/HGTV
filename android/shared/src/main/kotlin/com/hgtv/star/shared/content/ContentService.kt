// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.content

import android.content.Context
import com.hgtv.star.content.api.AccountSnapshot
import com.hgtv.star.content.api.DanmakuSink
import com.hgtv.star.content.api.LoginMethod
import com.hgtv.star.content.api.LoginSession
import com.hgtv.star.content.api.PlatformDescriptor
import com.hgtv.star.content.api.PlatformSettingAction
import com.hgtv.star.content.api.PlatformSettingGroup
import com.hgtv.star.content.api.PlatformSettingItem
import com.hgtv.star.content.api.PlatformSettingResult
import com.hgtv.star.content.api.PlatformSettingsProvider
import com.hgtv.star.content.api.ProgressUpdate
import com.hgtv.star.content.api.RankDescriptor
import com.hgtv.star.core.CatalogPage
import com.hgtv.star.core.Detail
import com.hgtv.star.core.RecommendCellCursor
import com.hgtv.star.core.RecommendFeed
import com.hgtv.star.core.RecommendStatData
import com.hgtv.star.core.RecommendTab
import com.hgtv.star.core.Series
import com.hgtv.star.core.StreamInfo
import com.hgtv.star.core.content.platform.ContentGateway
import com.hgtv.star.core.content.platform.HomeShelf
import com.hgtv.star.shared.feature.settings.SettingRowSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import java.io.IOException

/** 内容来源的展示模式。 */
enum class SourceMode {
    /** 只看当前选中的来源。 */
    SINGLE,

    /** 首页合并、搜索并行。 */
    ALL,
}

/** 带来源信息的聚合结果；UI 用它画来源角标、分组和失败行。 */
data class Sourced<T>(
    val source: PlatformDescriptor,
    val value: T,
    val alternates: List<PlatformDescriptor> = emptyList(),
)

/** 单个来源失败；聚合页只显示这一行，不影响其他来源。 */
data class SourceFailure(
    val sourceId: String,
    val sourceName: String,
    val message: String,
)

data class HomeResult(
    val shelves: List<Sourced<HomeShelf>>,
    val failures: List<SourceFailure>,
)

data class SearchGroup(
    val source: PlatformDescriptor,
    val page: CatalogPage,
)

data class SearchResult(
    val groups: List<SearchGroup>,
    val merged: List<Sourced<Series>>,
    val failures: List<SourceFailure>,
) {
    val hasMore: Boolean get() = groups.any { it.page.hasMore }
}

/** 一个平台插件设置分组；TV 端据此拆成独立面板，并保留所属来源与稳定分组标识。 */
data class PlatformSettingGroupSpec(
    val title: String,
    val specs: List<SettingRowSpec>,
    val sourceId: String = "",
    val sourceName: String = "",
    val groupId: String = "",
    val order: Int = 0,
)

/**
 * UI 唯一的内容入口。
 *
 * 它把“选源 / 启用列表 / 聚合 / 超时 / 部分失败”收在一层，页面只拿通用模型。
 * `ContentGateway` 仍然是单源路由；这里负责多源编排，避免把聚合逻辑散到 TV/手机页面。
 */
object ContentService {
    private const val PREFS = "content-sources"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_MODE = "mode"
    private const val HOME_TIMEOUT_MS = 15_000L
    private const val SEARCH_TIMEOUT_MS = 10_000L

    @Volatile private var appContext: Context? = null

    fun install(context: Context) {
        appContext = context.applicationContext
    }

    fun sources(): List<PlatformDescriptor> = ContentPlatforms.platforms()

    /** 无任何已装载的内容平台：首页 / 搜索显示导入引导，设置页可从插件目录下载。 */
    fun needsOnboarding(): Boolean = sources().isEmpty()

    fun source(platformId: String): PlatformDescriptor? =
        sources().firstOrNull { it.id == platformId }

    fun activeSourceId(): String = ContentPlatforms.activePlatformId()

    fun selectSource(platformId: String): Boolean {
        val previous = activeSourceId()
        val selected = ContentPlatforms.select(platformId)
        // 手动选择单源时退出聚合模式；否则旧模式 ALL 会继续合并红果，
        // 用户看起来就像“选了 Huangguo 但界面仍是红果”。
        if (selected) setMode(SourceMode.SINGLE)
        if (selected && activeSourceId() != previous) {
            // 账号数据属于单个内容平台；切源时先把资料、点赞、预约等从内存收掉，
            // 不等到“我的”页下一次打开才清。
            com.hgtv.star.shared.data.AppRuntime.accountControllerOrNull()?.resetForSource()
        }
        return selected
    }

    fun mode(): SourceMode = SourceMode.SINGLE

    fun setMode(value: SourceMode) {
        prefs()?.edit()?.putString(KEY_MODE, SourceMode.SINGLE.name)?.apply()
    }

    /**
     * 已启用来源；空集合表示“全部”。顺序沿用注册表（内置在前，插件按名称）。
     */
    private fun resolveSourceId(sourceId: String): String {
        ContentPlatforms.awaitLoadedOnWorker()
        return sourceId.ifBlank { activeSourceId() }
    }

    fun enabledSources(): List<PlatformDescriptor> {
        ContentPlatforms.awaitLoadedOnWorker()
        val all = sources()
        val enabled = prefs()?.getStringSet(KEY_ENABLED, emptySet()).orEmpty()
        if (enabled.isEmpty()) return all
        val selected = all.filter { it.id in enabled }
        return selected.ifEmpty { all }
    }

    fun isEnabled(platformId: String): Boolean =
        enabledSources().any { it.id == platformId }

    fun setEnabled(platformId: String, enabled: Boolean) {
        val all = sources().map { it.id }.toSet()
        val current = prefs()?.getStringSet(KEY_ENABLED, emptySet()).orEmpty()
            .ifEmpty { all }
            .toMutableSet()
        if (enabled) current += platformId else current -= platformId
        // 至少保留一个来源；否则首页/搜索会变成空页面。
        if (current.isEmpty()) current += activeSourceId()
        prefs()?.edit()?.putStringSet(KEY_ENABLED, current)?.apply()
        if (!enabled && activeSourceId() == platformId) {
            selectSource(current.first())
        }
    }

    fun home(
        page: Int = 1,
        pageSize: Int = 20,
        filters: Map<String, String> = emptyMap(),
        mode: SourceMode = mode(),
    ): HomeResult = runBlocking(Dispatchers.IO) {
        homeSuspend(page, pageSize, filters, mode)
    }

    suspend fun homeSuspend(
        page: Int = 1,
        pageSize: Int = 20,
        filters: Map<String, String> = emptyMap(),
        mode: SourceMode = mode(),
    ): HomeResult = supervisorScope {
        val selected = selectedSources(mode)
        if (selected.isEmpty()) {
            return@supervisorScope HomeResult(emptyList(), listOf(SourceFailure("", "", "没有可用的内容来源")))
        }
        val results = selected.map { source ->
            async(Dispatchers.IO) {
                source to runCatching {
                    withTimeout(HOME_TIMEOUT_MS) {
                        runInterruptible { ContentGateway.home(source.id, page, pageSize, filters) }
                    }
                }
            }
        }.awaitAll()
        val shelves = ArrayList<Sourced<HomeShelf>>()
        val failures = ArrayList<SourceFailure>()
        results.forEach { (source, result) ->
            result.onSuccess { rows ->
                rows.forEach { shelves += Sourced(source, it) }
            }.onFailure { error ->
                failures += failure(source, error)
            }
        }
        HomeResult(shelves, failures)
    }

    fun catalog(
        sourceId: String = activeSourceId(),
        catalogId: String,
        page: Int = 1,
        pageSize: Int = 20,
        cursor: String = "",
        filters: Map<String, String> = emptyMap(),
    ): CatalogPage = ContentGateway.catalog(resolveSourceId(sourceId), catalogId, page, pageSize, cursor, filters)

    fun detail(
        sourceId: String = activeSourceId(),
        mediaId: String,
        cached: Boolean = false,
        includeAuthor: Boolean = true,
    ): Detail = ContentGateway.detail(resolveSourceId(sourceId), mediaId, cached, includeAuthor)

    /**
     * 批量预热详情（后台加速，失败逐条吞掉）。
     *
     * 原红果实现走 multi_detail 批量接口；通用网关逐条取（`cached=true` 时命中缓存
     * 不发请求），条目数小（推荐一屏几十条）且在后台车道上，可接受。
     */
    fun prefetchDetails(
        sourceId: String = activeSourceId(),
        mediaIds: List<String>,
    ): Int = mediaIds.count { id ->
        runCatching { ContentGateway.detail(sourceId, id, cached = true) }.isSuccess
    }

    fun authorsOf(
        sourceId: String = activeSourceId(),
        mediaIds: List<String>,
    ): Map<String, String> = ContentGateway.authorsOf(sourceId, mediaIds)

    fun search(
        query: String,
        page: Int = 1,
        pageSize: Int = 20,
        sourceIds: Set<String> = emptySet(),
        mode: SourceMode = mode(),
        searchSource: String = "",
    ): SearchResult = runBlocking(Dispatchers.IO) {
        searchSuspend(query, page, pageSize, sourceIds, mode, searchSource)
    }

    /**
     * 单页搜索的兼容入口：单源直接返回该源分页；多源返回去重后的合并分页。
     * 现有搜索页只需要 `CatalogPage`，先走这里，后续再改成按来源分组渲染。
     */
    fun searchPage(
        query: String,
        page: Int = 1,
        pageSize: Int = 20,
        sourceId: String = activeSourceId(),
        mode: SourceMode = mode(),
        searchSource: String = "",
    ): CatalogPage {
        val resolvedId = resolveSourceId(sourceId)
        val result = search(
            query = query,
            page = page,
            pageSize = pageSize,
            sourceIds = if (mode == SourceMode.SINGLE && resolvedId.isNotBlank()) setOf(resolvedId) else emptySet(),
            mode = mode,
            searchSource = searchSource,
        )
        if (mode == SourceMode.SINGLE) {
            result.groups.firstOrNull()?.page?.let { return it }
        }
        return CatalogPage(
            result.merged.map { sourced ->
                val sourceBadge = sourced.source.name
                sourced.value.copy(
                    badge = listOf(sourceBadge, sourced.value.badge)
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                )
            },
            result.hasMore,
        )
    }

    suspend fun searchSuspend(
        query: String,
        page: Int = 1,
        pageSize: Int = 20,
        sourceIds: Set<String> = emptySet(),
        mode: SourceMode = mode(),
        searchSource: String = "",
    ): SearchResult = supervisorScope {
        val selected = selectedSources(mode, sourceIds)
        if (selected.isEmpty()) {
            return@supervisorScope SearchResult(
                emptyList(),
                emptyList(),
                listOf(SourceFailure("", "", "没有可用的搜索来源")),
            )
        }
        val results = selected.map { source ->
            async(Dispatchers.IO) {
                source to runCatching {
                    withTimeout(SEARCH_TIMEOUT_MS) {
                        runInterruptible {
                            ContentGateway.search(source.id, query, page, pageSize, searchSource)
                        }
                    }
                }
            }
        }.awaitAll()
        val groups = ArrayList<SearchGroup>()
        val failures = ArrayList<SourceFailure>()
        results.forEach { (source, result) ->
            result.onSuccess { groups += SearchGroup(source, it) }
                .onFailure { failures += failure(source, it) }
        }
        SearchResult(groups, mergeSearch(groups), failures)
    }

    fun related(
        sourceId: String = activeSourceId(),
        mediaId: String,
        title: String = "",
        author: String = "",
    ) = ContentGateway.related(resolveSourceId(sourceId), mediaId, title, author)

    fun stream(
        sourceId: String = activeSourceId(),
        mediaId: String,
        episodeId: String = "",
        maxQuality: Int = 1080,
        direct: Boolean = false,
        extras: Map<String, String> = emptyMap(),
    ): StreamInfo = ContentGateway.stream(resolveSourceId(sourceId), mediaId, episodeId, maxQuality, direct, extras)

    fun forgetStreamAllQualities(
        sourceId: String = activeSourceId(),
        episodeId: String,
    ): Boolean = ContentGateway.forgetStreamAllQualities(sourceId, episodeId)

    fun clearModelCaches(sourceId: String = activeSourceId()): Boolean =
        ContentGateway.clearModelCaches(sourceId)

    fun prefetchModels(
        sourceId: String = activeSourceId(),
        episodeIds: List<String>,
        playbackExtras: Map<String, String> = emptyMap(),
        maxQuality: Int = 1080,
    ): Int = ContentGateway.prefetchModels(sourceId, episodeIds, playbackExtras, maxQuality)

    fun danmaku(
        sourceId: String = activeSourceId(),
        mediaId: String,
        episodeId: String = "",
        durationSeconds: Long = 0,
    ) = ContentGateway.danmaku(resolveSourceId(sourceId), mediaId, episodeId, durationSeconds)

    fun filters(
        sourceId: String = activeSourceId(),
        catalogId: String = "",
    ) = ContentGateway.filters(resolveSourceId(sourceId), catalogId)

    fun suggestions(
        sourceId: String = activeSourceId(),
        keyword: String,
        count: Int = 10,
        source: String = "",
    ) = ContentGateway.suggestions(resolveSourceId(sourceId), keyword, count, source)

    fun hotSearches(
        sourceId: String = activeSourceId(),
        limit: Int = 20,
        source: String = "",
    ) = ContentGateway.hotSearches(resolveSourceId(sourceId), limit, source)

    fun supports(platformId: String, capability: String): Boolean =
        source(platformId)?.supports(capability) == true

    fun ranks(sourceId: String = activeSourceId()): List<RankDescriptor> =
        ContentGateway.ranks(resolveSourceId(sourceId))

    fun rank(
        sourceId: String = activeSourceId(),
        rankId: String,
        page: Int = 1,
        pageSize: Int = 20,
        cursor: String = "",
        extras: Map<String, String> = emptyMap(),
    ): CatalogPage = ContentGateway.rank(resolveSourceId(sourceId), rankId, page, pageSize, cursor, extras)

    fun authorWorks(
        sourceId: String = activeSourceId(),
        author: String,
        seed: Series,
        page: Int = 1,
        pageSize: Int = 20,
        publisherUid: String = "",
    ): List<Series> = ContentGateway.authorWorks(
        resolveSourceId(sourceId), author, seed, page, pageSize, publisherUid,
    )

    fun recommend(
        sourceId: String = activeSourceId(),
        tab: RecommendTab = RecommendTab.RECOMMEND,
        sessionId: String = "",
        offset: Int = 0,
        limit: Int = 20,
        genres: List<String> = emptyList(),
        filterIds: String = "",
        horizontalOnly: Boolean = false,
        cell: RecommendCellCursor = RecommendCellCursor(),
    ): RecommendFeed = ContentGateway.recommend(
        resolveSourceId(sourceId), tab, sessionId, offset, limit, genres, filterIds, horizontalOnly, cell,
    )

    fun reportRecommend(
        sourceId: String = activeSourceId(),
        events: List<RecommendStatData>,
    ) = ContentGateway.reportRecommend(sourceId, events)

    /**
     * 平台无关的推荐行为上报槽（`RecommendBehavior.record` 的 sink）。
     *
     * 行为先在宿主排队聚合，再经网关按当前平台上报；换平台时旧队列里的
     * 事件仍归属产生它们的来源（events 自带 platformId）。
     */
    fun recommendReportSink(): com.hgtv.star.core.RecommendReportSink =
        object : com.hgtv.star.core.RecommendReportSink {
            override fun reportRecommendStats(events: List<com.hgtv.star.core.RecommendStatData>) {
                reportRecommend(events = events)
            }
        }

    fun reserve(
        sourceId: String = activeSourceId(),
        mediaId: String,
        reserved: Boolean,
        extras: Map<String, String> = emptyMap(),
    ): Boolean = ContentGateway.reserve(sourceId, mediaId, reserved, extras)

    fun account(sourceId: String = activeSourceId()): AccountSnapshot =
        ContentGateway.account(sourceId)

    fun account(
        sourceId: String = activeSourceId(),
        columns: Set<String>,
    ): AccountSnapshot = ContentGateway.account(sourceId, columns)

    fun setFavorite(
        sourceId: String = activeSourceId(),
        mediaId: String,
        add: Boolean,
    ): Boolean = ContentGateway.setFavorite(sourceId, mediaId, add)

    fun deleteHistory(
        sourceId: String = activeSourceId(),
        mediaId: String,
    ): Boolean = ContentGateway.deleteHistory(sourceId, mediaId)

    fun deleteHistories(
        sourceId: String = activeSourceId(),
        mediaIds: List<String>,
    ): Boolean = ContentGateway.deleteHistories(sourceId, mediaIds)

    fun clearHistories(
        sourceId: String = activeSourceId(),
        extraMediaIds: List<String>,
    ): Boolean = ContentGateway.clearHistories(sourceId, extraMediaIds)

    fun uploadProgress(
        sourceId: String = activeSourceId(),
        update: ProgressUpdate,
    ): Boolean = ContentGateway.uploadProgress(sourceId, update)

    fun rankTabs(sourceId: String = activeSourceId()): List<RankTab> {
        if (sourceId.isBlank() || !supports(sourceId, com.hgtv.star.content.api.PlatformCapabilities.RANK)) {
            return emptyList()
        }
        return runCatching { ContentGateway.ranks(sourceId) }
            .getOrDefault(emptyList())
            .map { it.toRankTab(sourceId) }
    }

    fun recommendTabs(sourceId: String = activeSourceId()): List<RecommendTabInfo> {
        if (sourceId.isBlank() || !supports(sourceId, com.hgtv.star.content.api.PlatformCapabilities.RECOMMEND)) {
            return emptyList()
        }
        val declared = runCatching { ContentGateway.recommendTabs(sourceId) }
            .getOrDefault(emptyList())
            .map { it.toTabInfo() }
        return declared.ifEmpty { listOf(RecommendTabInfo("recommend", "推荐", "", "")) }
    }

    fun catalogTabs(sourceId: String = activeSourceId()): List<CatalogTabInfo> {
        if (sourceId.isBlank()) return emptyList()
        val declared = runCatching { ContentGateway.catalogTabs(sourceId) }
            .getOrDefault(emptyList())
            .map { it.toTabInfo(sourceId) }
        return declared.ifEmpty { listOf(CatalogTabInfo("all", "全部", "", sourceId)) }
    }

    fun accountTabs(sourceId: String = activeSourceId()): List<AccountTabInfo> {
        val declared = runCatching { ContentGateway.accountTabs(sourceId) }
            .getOrDefault(emptyList())
            .map { it.toTabInfo() }
        return declared.ifEmpty { DEFAULT_ACCOUNT_TABS }
    }

    fun loginMethods(sourceId: String = activeSourceId()): List<LoginMethod> =
        runCatching { ContentGateway.loginMethods(sourceId) }.getOrDefault(emptyList())

    /**
     * 平台插件自挂载的设置项。
     *
     * 这里把插件声明安全校验并翻译成宿主通用 [SettingRowSpec]，再交给 [PlatformSettingsCoordinator]
     * 统一做命名空间隔离、真实状态同步和双向交互分发。
     */
    fun platformSettingGroups(
        page: String = PlatformSettingGroup.PAGE_CONTENT,
        sourceId: String = activeSourceId(),
    ): List<PlatformSettingGroupSpec> {
        val sourceName = source(sourceId)?.name.orEmpty()
        return runCatching { ContentGateway.settings(sourceId) }.getOrDefault(emptyList())
            .filter { it.page == page }
            .sortedBy { it.order }
            .mapIndexedNotNull { index, group ->
                val seenIds = HashSet<String>()
                val specs = group.items.mapNotNull { item ->
                    val spec = item.toSpecOrNull() ?: return@mapNotNull null
                    if (!seenIds.add(spec.id)) return@mapNotNull null
                    spec
                }
                if (specs.isEmpty()) return@mapIndexedNotNull null
                PlatformSettingGroupSpec(
                    title = group.title,
                    specs = specs,
                    sourceId = sourceId,
                    sourceName = sourceName,
                    groupId = group.id.ifBlank { "group_$index" },
                    order = group.order,
                )
            }
    }

    /** 兼容手机端一次性列表渲染；TV 端优先使用 [platformSettingGroups] 拆面板。 */
    fun platformSettings(
        page: String = PlatformSettingGroup.PAGE_CONTENT,
        sourceId: String = activeSourceId(),
    ): List<SettingRowSpec> =
        platformSettingGroups(page, sourceId).flatMap { group ->
            buildList {
                if (group.title.isNotBlank()) add(SettingRowSpec.Section(group.title))
                addAll(group.specs)
            }
        }

    private val pluginPageCoordinator = PluginPageCoordinator()

    fun mountedPages(
        sourceId: String = activeSourceId(),
        forTv: Boolean,
        mountTarget: String? = null,
    ): List<MountedPageSpec> =
        pluginPageCoordinator.mountedPages(sourceId, forTv, mountTarget)

    fun loadPluginPage(
        sourceId: String = activeSourceId(),
        pageId: String,
        formFactor: String,
        cursor: String = "",
        params: Map<String, String> = emptyMap(),
    ): PluginPageSpec? = runCatching {
        pluginPageCoordinator.loadPage(sourceId, pageId, formFactor, cursor, params)
    }.getOrNull()

    fun dispatchPluginPageAction(
        sourceId: String = activeSourceId(),
        action: PluginActionSpec,
    ): PluginActionOutcome = pluginPageCoordinator.dispatchAction(sourceId, action)

    fun detailExtensions(
        sourceId: String = activeSourceId(),
        mediaId: String,
    ): List<PluginBlockSpec> = pluginPageCoordinator.detailExtensions(sourceId, mediaId)

    fun applySetting(
        sourceId: String = activeSourceId(),
        action: PlatformSettingAction,
    ): PlatformSettingResult = runCatching {
        ContentGateway.applySetting(sourceId, action)
    }.getOrElse { error ->
        PlatformSettingResult.rejected(error.message ?: "设置保存失败")
    }

    fun observePlatformSettings(
        sourceId: String = activeSourceId(),
        observer: PlatformSettingsProvider.Observer?,
    ) {
        ContentGateway.observeSettings(sourceId, observer)
    }

    internal fun PlatformSettingItem.toSpecOrNull(): SettingRowSpec? {
        val itemId = id.trim()
        if (itemId.isEmpty()) return null
        return when (type) {
            PlatformSettingItem.TYPE_CHOICE -> {
                val structured = choiceOptions
                val labels = if (structured.isNotEmpty()) {
                    structured.map { it.label }
                } else {
                    options
                }
                val optionIds = if (structured.isNotEmpty()) {
                    structured.map { it.id }
                } else {
                    options
                }
                if (labels.isEmpty()) return null
                val matchedById = optionIds.indexOf(value)
                val matchedByLabel = if (matchedById >= 0) matchedById else labels.indexOf(value)
                val selectedId = if (matchedByLabel >= 0) optionIds[matchedByLabel] else value
                val displayValue = if (matchedByLabel >= 0) labels[matchedByLabel] else value.ifBlank { labels.first() }
                SettingRowSpec.Choice(
                    id = itemId,
                    title = title,
                    value = displayValue,
                    options = labels,
                    optionIds = optionIds,
                    selectedId = selectedId,
                    enabled = isEnabled,
                    subtitle = subtitle,
                    confirmTitle = confirmTitle,
                    confirmMessage = confirmMessage,
                )
            }
            PlatformSettingItem.TYPE_SWITCH -> SettingRowSpec.Switch(
                id = itemId,
                title = title,
                checked = isChecked,
                enabled = isEnabled,
                subtitle = subtitle,
                confirmTitle = confirmTitle,
                confirmMessage = confirmMessage,
            )
            PlatformSettingItem.TYPE_SLIDER -> {
                val low = minOf(min, max)
                val high = maxOf(min, max)
                if (high <= low) return null
                val safeStep = if (step > 0f) step else 1f
                val current = numericValue.coerceIn(low, high)
                SettingRowSpec.Slider(
                    id = itemId,
                    title = title,
                    value = current,
                    min = low,
                    max = high,
                    step = safeStep,
                    valueLabel = value,
                    enabled = isEnabled,
                    subtitle = subtitle,
                    unit = unit,
                )
            }
            PlatformSettingItem.TYPE_ACTION -> SettingRowSpec.Action(
                id = itemId,
                title = title,
                subtitle = subtitle.ifBlank { value },
                badge = hasBadge(),
                enabled = isEnabled,
                confirmTitle = confirmTitle,
                confirmMessage = confirmMessage,
            )
            PlatformSettingItem.TYPE_HINT -> SettingRowSpec.Hint(
                id = itemId,
                text = value.ifBlank { title },
            )
            else -> null
        }
    }

    /** 按登录方式种类（`LoginMethod.QR` / `LoginMethod.PHONE`）取 methodId；平台不支持时为 null。 */
    fun loginMethodId(sourceId: String = activeSourceId(), kind: String): String? =
        loginMethods(sourceId).firstOrNull { it.kind == kind }?.id

    fun beginLogin(sourceId: String = activeSourceId(), methodId: String): LoginSession? =
        runCatching { ContentGateway.beginLogin(sourceId, methodId) }.getOrNull()

    fun recommend(
        sourceId: String = activeSourceId(),
        tabId: String,
        sessionId: String = "",
        offset: Int = 0,
        limit: Int = 20,
        genres: List<String> = emptyList(),
        filterIds: String = "",
        horizontalOnly: Boolean = false,
        cell: RecommendCellCursor = RecommendCellCursor(),
    ): RecommendFeed = ContentGateway.recommend(
        platformId = sourceId,
        tabId = tabId,
        sessionId = sessionId,
        offset = offset,
        limit = limit,
        genres = genres,
        filterIds = filterIds,
        horizontalOnly = horizontalOnly,
        cell = cell,
    )

    fun danmakuStream(
        sourceId: String = activeSourceId(),
        mediaId: String,
        episodeId: String = "",
        durationSeconds: Long = 0,
        sink: DanmakuSink,
    ) = ContentGateway.danmakuStream(sourceId, mediaId, episodeId, durationSeconds, sink)

    fun decryptImage(url: String, data: ByteArray): ByteArray = ContentGateway.decryptImage(url, data)

    private fun selectedSources(
        mode: SourceMode,
        sourceIds: Set<String> = emptySet(),
    ): List<PlatformDescriptor> =
        if (mode == SourceMode.SINGLE) {
            val targetId = resolveSourceId(sourceIds.firstOrNull().orEmpty())
            listOfNotNull(source(targetId))
        } else {
            enabledSources().filter { sourceIds.isEmpty() || it.id in sourceIds }
        }

    private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun failure(source: PlatformDescriptor, error: Throwable): SourceFailure =
        SourceFailure(
            source.id,
            source.name,
            when (error) {
                is kotlinx.coroutines.TimeoutCancellationException -> "请求超时"
                is IOException -> error.message.orEmpty().ifBlank { "网络请求失败" }
                else -> error.message.orEmpty().ifBlank { error.javaClass.simpleName }
            },
        )

    /**
     * 跨来源去重：标题归一化 + 集数 + 季号。
     *
     * 保留第一个来源的卡片，其余来源记在 `alternates` 里，供 UI 显示“其他源也有”。
     */
    private fun mergeSearch(groups: List<SearchGroup>): List<Sourced<Series>> {
        val merged = LinkedHashMap<String, Sourced<Series>>()
        groups.forEach { group ->
            group.page.items.forEach { series ->
                val key = searchKey(series)
                val existing = merged[key]
                if (existing == null) {
                    merged[key] = Sourced(group.source, series)
                } else if (existing.source.id != group.source.id &&
                    existing.alternates.none { it.id == group.source.id }
                ) {
                    merged[key] = existing.copy(alternates = existing.alternates + group.source)
                }
            }
        }
        return merged.values.toList()
    }

    private fun searchKey(series: Series): String {
        val title = series.title.lowercase()
            .replace(Regex("[\\s\\p{Punct}·]+"), "")
        return "$title|${series.episodeCount}|${series.seasonIndex}"
    }
}
