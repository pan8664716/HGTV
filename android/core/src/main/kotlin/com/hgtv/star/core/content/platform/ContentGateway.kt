// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.content.platform

import com.hgtv.star.content.api.CatalogRequest
import com.hgtv.star.content.api.CatalogTabDescriptor
import com.hgtv.star.content.api.CatalogTabProvider
import com.hgtv.star.content.api.AccountProvider
import com.hgtv.star.content.api.AccountRequest
import com.hgtv.star.content.api.AccountSnapshot
import com.hgtv.star.content.api.AccountTabDescriptor
import com.hgtv.star.content.api.AccountBatchProvider
import com.hgtv.star.content.api.AccountColumnsProvider
import com.hgtv.star.content.api.AuthorProvider
import com.hgtv.star.content.api.AuthorRequest
import com.hgtv.star.content.api.AuthorLookupProvider
import com.hgtv.star.content.api.DetailExtensionProvider
import com.hgtv.star.content.api.DetailOptionsProvider
import com.hgtv.star.content.api.ContentException
import com.hgtv.star.content.api.ContentPluginRegistry
import com.hgtv.star.content.api.DanmakuProvider
import com.hgtv.star.content.api.DanmakuRequest
import com.hgtv.star.content.api.DanmakuSink
import com.hgtv.star.content.api.DanmakuStreamProvider
import com.hgtv.star.content.api.DetailRequest
import com.hgtv.star.content.api.FilterProvider
import com.hgtv.star.content.api.HomeRequest
import com.hgtv.star.content.api.ImageDecryptProvider
import com.hgtv.star.content.api.LoginMethod
import com.hgtv.star.content.api.LoginProvider
import com.hgtv.star.content.api.LoginRequest
import com.hgtv.star.content.api.LoginSession
import com.hgtv.star.content.api.PageAction
import com.hgtv.star.content.api.PageActionResult
import com.hgtv.star.content.api.PageBlock
import com.hgtv.star.content.api.PageDescriptor
import com.hgtv.star.content.api.PageRequest
import com.hgtv.star.content.api.PageSchema
import com.hgtv.star.content.api.PlaybackInvalidationProvider
import com.hgtv.star.content.api.PlaybackModelPrefetchProvider
import com.hgtv.star.content.api.PlaybackProvider
import com.hgtv.star.content.api.PlatformCapabilities
import com.hgtv.star.content.api.PlatformSettingAction
import com.hgtv.star.content.api.PlatformSettingGroup
import com.hgtv.star.content.api.PlatformSettingResult
import com.hgtv.star.content.api.PlatformSettingsProvider
import com.hgtv.star.content.api.PlaybackRequest
import com.hgtv.star.content.api.PlatformDescriptor
import com.hgtv.star.content.api.PluginPageProvider
import com.hgtv.star.content.api.ProgressUpdate
import com.hgtv.star.content.api.RelatedProvider
import com.hgtv.star.content.api.RelatedTitleProvider
import com.hgtv.star.content.api.RankDescriptor
import com.hgtv.star.content.api.RankProvider
import com.hgtv.star.content.api.RankRequest
import com.hgtv.star.content.api.RecommendEvent
import com.hgtv.star.content.api.RecommendTabDescriptor
import com.hgtv.star.content.api.RecommendProvider
import com.hgtv.star.content.api.RecommendRequest
import com.hgtv.star.content.api.ReservationProvider
import com.hgtv.star.content.api.ReservationRequest
import com.hgtv.star.content.api.SearchProvider
import com.hgtv.star.content.api.SearchRequest
import com.hgtv.star.content.api.SuggestProvider
import com.hgtv.star.content.api.SuggestSourceProvider
import com.hgtv.star.core.CatalogPage
import com.hgtv.star.core.CategoryPanel
import com.hgtv.star.core.Danmaku
import com.hgtv.star.core.Detail
import com.hgtv.star.core.RelatedWorks
import com.hgtv.star.core.RecommendCellCursor
import com.hgtv.star.core.RecommendFeed
import com.hgtv.star.core.RecommendStatData
import com.hgtv.star.core.RecommendTab
import com.hgtv.star.core.SearchSuggestion
import com.hgtv.star.core.Series
import com.hgtv.star.core.StreamInfo
import java.io.IOException

/** 首页一条剧架的 UI 模型；插件与内置平台都归一到这里。 */
data class HomeShelf(
    val id: String,
    val title: String,
    val style: String,
    val items: List<Series>,
    val hasMore: Boolean,
    val cursor: String,
    val extras: Map<String, String> = emptyMap(),
)

/**
 * 平台无关的内容网关。
 *
 * 现有页面仍可直接用红果 [com.hgtv.star.core.ContentRepository]；需要跨平台的新页面
 * 从这里按 `platformId` 取数据。`Series.platformId` 是路由依据，历史 / 收藏里保存的
 * 平台 id 会一直跟着卡片走。
 */
object ContentGateway {
    private val registry get() = ContentPluginRegistry.global()

    fun platforms(): List<PlatformDescriptor> = registry.all().map { it.descriptor }

    fun activePlatformId(): String = registry.activeId.ifBlank { Series.PLATFORM_HONGGUO }

    fun select(platformId: String): Boolean = registry.setActiveId(platformId)

    fun home(
        platformId: String = activePlatformId(),
        page: Int = 1,
        pageSize: Int = 20,
        filters: Map<String, String> = emptyMap(),
    ): List<HomeShelf> = call(platformId) { id, provider ->
        val feed = provider.home(HomeRequest(id, page, pageSize, filters, null))
            ?: throw IOException("平台 ${provider.descriptor().name} 首页返回空")
        feed.sections.map { section ->
            HomeShelf(
                section.id,
                section.title,
                section.style,
                section.items.map { it.toSeries(id) },
                section.hasMore(),
                section.cursor,
                section.extras,
            )
        }
    }

    fun catalog(
        platformId: String = activePlatformId(),
        catalogId: String,
        page: Int = 1,
        pageSize: Int = 20,
        cursor: String = "",
        filters: Map<String, String> = emptyMap(),
    ): CatalogPage = call(platformId) { id, provider ->
        val pageResult = provider.catalog(
            CatalogRequest(id, catalogId, page, pageSize, cursor, filters, null)
        ) ?: throw IOException("平台 ${provider.descriptor().name} 分类返回空")
        pageResult.toCatalogPage(id)
    }

    fun detail(
        platformId: String = activePlatformId(),
        mediaId: String,
        cached: Boolean = false,
        includeAuthor: Boolean = true,
    ): Detail = call(platformId) { id, provider ->
        val request = DetailRequest(id, mediaId, cached)
        // 附加选项是可选能力：详情页先上屏主体、作者后台补，不让附加字段挡整页。
        val detail = (provider as? DetailOptionsProvider)
            ?.detail(request, includeAuthor)
            ?: provider.detail(request)
            ?: throw IOException("平台 ${provider.descriptor().name} 详情返回空")
        detail.toDetail(id)
    }

    /** 列出平台声明的可挂载自定义页面。不支持时返回空表。 */
    fun pluginPages(platformId: String = activePlatformId()): List<PageDescriptor> {
        val id = platformId.ifBlank { return emptyList() }
        val handle = registry.get(id) ?: return emptyList()
        val pagesProvider = handle.provider as? PluginPageProvider ?: return emptyList()
        val caps = handle.provider.descriptor()?.capabilities
        if (!caps.isNullOrEmpty() && !PlatformCapabilities.has(caps, PlatformCapabilities.CUSTOM_PAGES)) {
            return emptyList()
        }
        return runCatching { pagesProvider.pages().orEmpty() }.getOrDefault(emptyList())
    }

    /** 加载平台声明的自定义页面区块。 */
    fun loadPluginPage(
        platformId: String = activePlatformId(),
        request: PageRequest,
    ): PageSchema? = call(platformId) { _, provider ->
        val pagesProvider = provider as? PluginPageProvider ?: return@call null
        pagesProvider.loadPage(request)
    }

    /** 执行自定义页面区块上的命令动作。 */
    fun executePluginPageAction(
        platformId: String = activePlatformId(),
        action: PageAction,
    ): PageActionResult = call(platformId) { _, provider ->
        val pagesProvider = provider as? PluginPageProvider ?: return@call PageActionResult.unhandled()
        pagesProvider.executeAction(action) ?: PageActionResult.unhandled()
    }

    /** 加载平台详情页扩展区块。不支持或异常时返回空表，不影响主详情展示。 */
    fun detailExtensions(
        platformId: String = activePlatformId(),
        mediaId: String,
    ): List<PageBlock> {
        val id = platformId.ifBlank { return emptyList() }
        val handle = registry.get(id) ?: return emptyList()
        val extension = handle.provider as? DetailExtensionProvider ?: return emptyList()
        val caps = handle.provider.descriptor()?.capabilities
        if (!caps.isNullOrEmpty() && !PlatformCapabilities.has(caps, PlatformCapabilities.DETAIL_EXTENSIONS)) {
            return emptyList()
        }
        return runCatching {
            extension.detailBlocks(DetailRequest(id, mediaId, false)).orEmpty()
        }.getOrDefault(emptyList())
    }

    /** 批量补查作者；平台不支持时返回空表（详情要么自带作者，要么不显示）。 */
    fun authorsOf(
        platformId: String = activePlatformId(),
        mediaIds: List<String>,
    ): Map<String, String> = call(platformId) { _, provider ->
        (provider as? AuthorLookupProvider)?.authorsOf(mediaIds).orEmpty()
    }

    fun search(
        platformId: String = activePlatformId(),
        keyword: String,
        page: Int = 1,
        pageSize: Int = 20,
        source: String = "",
    ): CatalogPage = call(platformId) { id, provider ->
        val search = provider as? SearchProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持搜索")
        val result = search.search(SearchRequest(id, keyword, page, pageSize, source, null))
            ?: throw IOException("平台 ${provider.descriptor().name} 搜索返回空")
        result.toCatalogPage(id)
    }

    fun suggestions(
        platformId: String = activePlatformId(),
        keyword: String,
        count: Int = 10,
        source: String = "",
    ): List<SearchSuggestion> = call(platformId) { id, provider ->
        val suggest = provider as? SuggestProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持联想词")
        // 来源感知是可选能力：旧插件没实现它时回落到来源无关实现。
        val hints = (provider as? SuggestSourceProvider)
            ?.suggest(keyword, count, source)
            ?: suggest.suggest(keyword, count)
        hints.orEmpty().map { it.toSearchSuggestion(id) }
    }

    fun hotSearches(
        platformId: String = activePlatformId(),
        limit: Int = 20,
        source: String = "",
    ): List<String> = call(platformId) { _, provider ->
        val suggest = provider as? SuggestProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持热搜")
        (provider as? SuggestSourceProvider)?.hotSearches(limit, source)
            ?: suggest.hotSearches(limit).orEmpty()
    }

    fun filters(
        platformId: String = activePlatformId(),
        catalogId: String = "",
    ): CategoryPanel = call(platformId) { _, provider ->
        val filters = provider as? FilterProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持筛选")
        filters.filters(catalogId).orEmpty().toCategoryPanel()
    }

    fun related(
        platformId: String = activePlatformId(),
        mediaId: String,
        title: String = "",
        author: String = "",
    ): RelatedWorks = call(platformId) { id, provider ->
        // 带剧名的相关作品是可选能力：平台用它做同季分组；旧插件回落单列表。
        val page = (provider as? RelatedTitleProvider)?.related(mediaId, title, author)
        if (page != null) {
            return@call RelatedWorks(
                page.items.map { it.toSeries(id) },
                page.seasons.map { it.toSeries(id) },
            )
        }
        val related = provider as? RelatedProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持相关作品")
        val items = related.related(mediaId).orEmpty().map { it.toSeries(id) }
        RelatedWorks(items, emptyList())
    }

    fun stream(
        platformId: String = activePlatformId(),
        mediaId: String,
        episodeId: String = "",
        maxQuality: Int = 1080,
        direct: Boolean = false,
        extras: Map<String, String> = emptyMap(),
    ): StreamInfo = call(platformId) { id, provider ->
        val playback = provider as? PlaybackProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持播放地址")
        val source = playback.resolve(
            PlaybackRequest(id, mediaId, episodeId, maxQuality, direct, extras)
        ) ?: throw IOException("平台 ${provider.descriptor().name} 播放地址返回空")
        source.toStreamInfo()
    }

    /**
     * 作废一集的全部档位地址缓存。平台没实现失效能力时返回 false（宿主继续清自己的索引缓存）。
     */
    fun forgetStreamAllQualities(
        platformId: String = activePlatformId(),
        episodeId: String,
    ): Boolean = call(platformId) { _, provider ->
        val invalidation = provider as? PlaybackInvalidationProvider ?: return@call false
        invalidation.forgetStreamAllQualities(episodeId)
        true
    }

    /** 清空平台侧批量播放模型缓存；平台没有该能力时静默跳过。 */
    fun clearModelCaches(platformId: String = activePlatformId()): Boolean =
        call(platformId) { _, provider ->
            (provider as? PlaybackInvalidationProvider)?.also { it.clearModelCaches() } != null
        }

    /**
     * 批量预取播放地址模型。平台没有批量能力时逐集 resolve 兜底
     * （返回成功写入的条数）。
     */
    fun prefetchModels(
        platformId: String = activePlatformId(),
        episodeIds: List<String>,
        playbackExtras: Map<String, String> = emptyMap(),
        maxQuality: Int = 1080,
    ): Int = call(platformId) { id, provider ->
        (provider as? PlaybackModelPrefetchProvider)?.prefetchModels(episodeIds, playbackExtras) ?: run {
            val playback = provider as? PlaybackProvider
                ?: throw IOException("平台 ${provider.descriptor().name} 不支持播放地址")
            var count = 0
            episodeIds.forEach { episodeId ->
                if (runCatching {
                        playback.resolve(
                            PlaybackRequest(id, episodeId, episodeId, maxQuality, false, playbackExtras)
                        )
                    }.isSuccess
                ) count++
            }
            count
        }
    }

    fun danmaku(
        platformId: String = activePlatformId(),
        mediaId: String,
        episodeId: String = "",
        durationSeconds: Long = 0,
    ): List<Danmaku> = call(platformId) { id, provider ->
        val danmaku = provider as? DanmakuProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持弹幕")
        danmaku.load(DanmakuRequest(id, mediaId, episodeId, durationSeconds, 0))
            .orEmpty()
            .map { it.toDanmaku() }
    }

    /**
     * 弹幕流：实现 [DanmakuStreamProvider] 的平台按窗口回调；否则退回一次性结果。
     *
     * 回调可能在插件线程上发生，调用方负责切回主线程。
     */
    fun danmakuStream(
        platformId: String = activePlatformId(),
        mediaId: String,
        episodeId: String = "",
        durationSeconds: Long = 0,
        sink: DanmakuSink,
    ) = call(platformId) { id, provider ->
        val request = DanmakuRequest(id, mediaId, episodeId, durationSeconds, 0)
        val stream = provider as? DanmakuStreamProvider
        if (stream != null) {
            stream.loadStream(request, sink)
        } else {
            val danmaku = provider as? DanmakuProvider
                ?: throw IOException("平台 ${provider.descriptor().name} 不支持弹幕")
            val items = danmaku.load(request).orEmpty()
            if (!sink.isCancelled()) sink.onWindow(items)
        }
    }

    fun ranks(platformId: String = activePlatformId()): List<RankDescriptor> =
        call(platformId) { _, provider ->
            (provider as? RankProvider)?.ranks()
                ?: throw IOException("平台 ${provider.descriptor().name} 不支持榜单")
        }

    fun accountTabs(platformId: String = activePlatformId()): List<AccountTabDescriptor> =
        call(platformId) { _, provider ->
            (provider as? AccountProvider)?.accountTabs().orEmpty()
        }

    fun recommendTabs(platformId: String = activePlatformId()): List<RecommendTabDescriptor> =
        call(platformId) { _, provider ->
            (provider as? RecommendProvider)?.recommendTabs().orEmpty()
        }

    fun catalogTabs(platformId: String = activePlatformId()): List<CatalogTabDescriptor> =
        call(platformId) { _, provider ->
            (provider as? CatalogTabProvider)?.catalogTabs().orEmpty()
        }

    fun loginMethods(platformId: String = activePlatformId()): List<LoginMethod> =
        call(platformId) { _, provider ->
            (provider as? LoginProvider)?.loginMethods().orEmpty()
        }

    fun settings(platformId: String = activePlatformId()): List<PlatformSettingGroup> =
        call(platformId) { _, provider ->
            if (!supportsSettings(provider)) return@call emptyList()
            (provider as? PlatformSettingsProvider)?.settings().orEmpty()
        }

    fun applySetting(
        platformId: String = activePlatformId(),
        action: PlatformSettingAction,
    ): PlatformSettingResult = call(platformId) { _, provider ->
        if (!supportsSettings(provider)) return@call PlatformSettingResult.unsupported()
        val settingsProvider = provider as? PlatformSettingsProvider
            ?: return@call PlatformSettingResult.unsupported()
        settingsProvider.applySetting(action) ?: PlatformSettingResult.unsupported()
    }

    fun observeSettings(
        platformId: String = activePlatformId(),
        observer: PlatformSettingsProvider.Observer?,
    ) {
        val handle = registry.get(platformId) ?: return
        val provider = handle.provider as? PlatformSettingsProvider ?: return
        if (!supportsSettings(handle.provider)) return
        runCatching { provider.setSettingsObserver(observer) }
    }

    private fun supportsSettings(provider: com.hgtv.star.content.api.ContentProvider): Boolean {
        if (provider !is PlatformSettingsProvider) return false
        val capabilities = provider.descriptor()?.capabilities
        return capabilities.isNullOrEmpty() || PlatformCapabilities.has(capabilities, PlatformCapabilities.SETTINGS)
    }

    fun beginLogin(
        platformId: String = activePlatformId(),
        methodId: String,
    ): LoginSession = call(platformId) { id, provider ->
        val login = provider as? LoginProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持登录")
        login.begin(LoginRequest(id, methodId))
            ?: throw IOException("平台 ${provider.descriptor().name} 没有返回登录会话")
    }

    fun rank(
        platformId: String = activePlatformId(),
        rankId: String,
        page: Int = 1,
        pageSize: Int = 20,
        cursor: String = "",
        extras: Map<String, String> = emptyMap(),
    ): CatalogPage = call(platformId) { id, provider ->
        val rank = provider as? RankProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持榜单")
        val result = rank.rank(RankRequest(id, rankId, page, pageSize, cursor, extras))
            ?: throw IOException("平台 ${provider.descriptor().name} 榜单返回空")
        result.toCatalogPage(id)
    }

    fun authorWorks(
        platformId: String = activePlatformId(),
        author: String,
        seed: Series,
        page: Int = 1,
        pageSize: Int = 20,
        publisherUid: String = "",
    ): List<Series> = call(platformId) { id, provider ->
        val authorProvider = provider as? AuthorProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持作者作品")
        val extras = if (publisherUid.isBlank()) null else mapOf("publisherUid" to publisherUid)
        authorProvider.authorWorks(
            AuthorRequest(id, author, seed.toMediaCard(), page, pageSize, extras),
        ).orEmpty().map { it.toSeries(id) }
    }

    fun recommend(
        platformId: String = activePlatformId(),
        tabId: String,
        sessionId: String = "",
        offset: Int = 0,
        limit: Int = 20,
        genres: List<String> = emptyList(),
        filterIds: String = "",
        horizontalOnly: Boolean = false,
        cell: RecommendCellCursor = RecommendCellCursor(),
    ): RecommendFeed = recommend(
        platformId = platformId,
        tab = RecommendTab.entries.firstOrNull { it.name.equals(tabId, true) }
            ?: RecommendTab.fromGenre(genres.firstOrNull()),
        sessionId = sessionId,
        offset = offset,
        limit = limit,
        genres = genres,
        filterIds = filterIds,
        horizontalOnly = horizontalOnly,
        cell = cell,
        tabName = tabId,
    )

    fun recommend(
        platformId: String = activePlatformId(),
        tab: RecommendTab = RecommendTab.RECOMMEND,
        sessionId: String = "",
        offset: Int = 0,
        limit: Int = 20,
        genres: List<String> = emptyList(),
        filterIds: String = "",
        horizontalOnly: Boolean = false,
        cell: RecommendCellCursor = RecommendCellCursor(),
        tabName: String = tab.name,
    ): RecommendFeed = call(platformId) { id, provider ->
        val recommend = provider as? RecommendProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持推荐流")
        val page = recommend.recommend(
            RecommendRequest(
                id,
                tabName,
                sessionId,
                offset,
                limit,
                genres,
                filterIds,
                horizontalOnly,
                mapOf(
                    "cellId" to cell.id,
                    "cellSessionId" to cell.sessionId,
                    "cellTemplate" to cell.template.toString(),
                ),
            ),
        ) ?: throw IOException("平台 ${provider.descriptor().name} 推荐流返回空")
        RecommendFeed(
            page.toCatalogPage(id),
            page.extra("hgtv.recommend.sessionId"),
            page.extra("hgtv.recommend.nextOffset").toIntOrNull() ?: 0,
            RecommendCellCursor(
                page.extra("hgtv.recommend.cellId"),
                page.extra("hgtv.recommend.cellSessionId"),
                page.extra("hgtv.recommend.cellTemplate").toIntOrNull() ?: 0,
            ),
        )
    }

    fun reportRecommend(
        platformId: String = activePlatformId(),
        events: List<RecommendStatData>,
    ) {
        call(platformId) { id, provider ->
            val recommend = provider as? RecommendProvider
                ?: throw IOException("平台 ${provider.descriptor().name} 不支持推荐流")
            events.forEach { event ->
                recommend.report(
                    RecommendEvent(
                        id,
                        "stat",
                        "",
                        "",
                        0L,
                        mapOf(
                            "groupId" to event.groupId,
                            "recommendInfo" to event.recommendInfo,
                            "contentType" to event.contentType.toString(),
                            "statItemType" to event.statItemType.toString(),
                        ),
                    ),
                )
            }
            Unit
        }
    }

    fun reserve(
        platformId: String = activePlatformId(),
        mediaId: String,
        reserved: Boolean,
        extras: Map<String, String> = emptyMap(),
    ): Boolean = call(platformId) { id, provider ->
        val reservation = provider as? ReservationProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持预约")
        reservation.setReservation(ReservationRequest(id, mediaId, reserved, extras))
    }

    /**
     * 拉账号数据。[columns] 为空表示全量；平台支持按栏目拉取时只取对应栏目，
     * 宿主用上一份数据补回未请求的栏目（见 AccountController.refresh）。
     */
    fun account(
        platformId: String = activePlatformId(),
        columns: Set<String> = emptySet(),
    ): AccountSnapshot =
        call(platformId) { id, provider ->
            val account = provider as? AccountProvider
                ?: throw IOException("平台 ${provider.descriptor().name} 不支持账号")
            (provider as? AccountColumnsProvider)?.snapshot(AccountRequest(id), columns)
                ?: account.snapshot(AccountRequest(id))
        }

    fun setFavorite(
        platformId: String = activePlatformId(),
        mediaId: String,
        add: Boolean,
    ): Boolean = call(platformId) { _, provider ->
        val account = provider as? AccountProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持账号")
        account.setFavorite(mediaId, add)
    }

    fun deleteHistory(
        platformId: String = activePlatformId(),
        mediaId: String,
    ): Boolean = call(platformId) { _, provider ->
        val account = provider as? AccountProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持账号")
        account.deleteHistory(mediaId)
    }

    /** 批量删除云端历史；平台有批量接口就用它，否则逐条删除兜底。 */
    fun deleteHistories(
        platformId: String = activePlatformId(),
        mediaIds: List<String>,
    ): Boolean = call(platformId) { _, provider ->
        (provider as? AccountBatchProvider)?.deleteHistories(mediaIds) ?: run {
            val account = provider as? AccountProvider
                ?: throw IOException("平台 ${provider.descriptor().name} 不支持账号")
            var all = true
            mediaIds.forEach { id -> if (!account.deleteHistory(id)) all = false }
            all
        }
    }

    /** 清空云端全部观看记录（extraIds 保证本机记录一并删除）；无批量能力时逐条兜底。 */
    fun clearHistories(
        platformId: String = activePlatformId(),
        extraMediaIds: List<String>,
    ): Boolean = call(platformId) { _, provider ->
        (provider as? AccountBatchProvider)?.clearHistories(extraMediaIds) ?: run {
            val account = provider as? AccountProvider
                ?: throw IOException("平台 ${provider.descriptor().name} 不支持账号")
            var all = true
            extraMediaIds.forEach { id -> if (!account.deleteHistory(id)) all = false }
            all
        }
    }

    fun uploadProgress(
        platformId: String = activePlatformId(),
        update: ProgressUpdate,
    ): Boolean = call(platformId) { _, provider ->
        val account = provider as? AccountProvider
            ?: throw IOException("平台 ${provider.descriptor().name} 不支持账号")
        account.uploadProgress(update)
    }

    /** 若字节流为插件加密封面，依次交由已安装且实现 [ImageDecryptProvider] 的插件尝试解密。 */
    fun decryptImage(url: String, data: ByteArray): ByteArray {
        val activeId = activePlatformId()
        val ordered = buildList {
            registry.get(activeId)?.let { add(it) }
            registry.all().forEach { handle ->
                if (handle.descriptor.id != activeId) add(handle)
            }
        }
        ordered.forEach { handle ->
            val decryptor = handle.provider as? ImageDecryptProvider ?: return@forEach
            val decoded = runCatching { decryptor.decryptImage(url, data) }.getOrNull()
            if (decoded != null && decoded !== data && decoded.isNotEmpty()) return decoded
        }
        return data
    }

    private inline fun <T> call(
        platformId: String,
        block: (String, com.hgtv.star.content.api.ContentProvider) -> T,
    ): T {
        val id = platformId.ifBlank { activePlatformId() }
        val handle = registry.get(id) ?: throw IOException("内容平台未安装: $id")
        return try {
            block(id, handle.provider)
        } catch (error: ContentException) {
            throw IOException("[${handle.descriptor.name}] ${error.message}", error)
        } catch (error: IOException) {
            throw error
        } catch (error: Throwable) {
            throw IOException("[${handle.descriptor.name}] 插件异常: ${error.message.orEmpty()}", error)
        }
    }
}
