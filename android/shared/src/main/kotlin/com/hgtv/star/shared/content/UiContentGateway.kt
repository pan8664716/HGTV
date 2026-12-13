// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.content

import com.hgtv.star.content.api.LoginMethod
import com.hgtv.star.content.api.LoginSession
import com.hgtv.star.content.api.PageAction
import com.hgtv.star.content.api.PageBlock
import com.hgtv.star.content.api.PageDescriptor
import com.hgtv.star.content.api.PlatformCapabilities
import com.hgtv.star.content.api.PlatformDescriptor
import com.hgtv.star.content.api.PlatformSettingsProvider

/**
 * P2-02：UI 页对内容基础设施的最小门面。
 *
 * 现状：feature-shell 里 `ContentService.activeSourceId()` 64 处、
 * `ContentService.supports()` 22 处直接调 `object` 静态入口。这里把
 * UI 最常用的三个读操作抽成接口，默认实现仍委托 [ContentService]；
 * 测试可以换假实现，页面不再直接认识 ContentService。
 *
 * 迁移策略：新代码用这个门面；存量调用点逐步替换。
 */
interface UiContentGateway {
    /** 当前激活的内容平台 ID。 */
    fun activeSourceId(): String

    /** 内容平台是否支持某项能力（如 [PlatformCapabilities.DETAIL]）。 */
    fun supports(platformId: String, capability: String): Boolean

    /** 当前来源模式（SINGLE / ALL）。 */
    fun mode(): SourceMode

    /** 当前来源是否需要引导（= 没有任何来源）。 */
    fun needsOnboarding(): Boolean

    /** 分类页 tab 列表。 */
    fun catalogTabs(sourceId: String = activeSourceId()): List<CatalogTabInfo>

    /** 榜单 tab 列表。 */
    fun rankTabs(sourceId: String = activeSourceId()): List<RankTab>

    /** 账号页 tab 列表。 */
    fun accountTabs(sourceId: String = activeSourceId()): List<AccountTabInfo>

    /** 注册平台设置变更监听。 */
    fun observePlatformSettings(
        sourceId: String = activeSourceId(),
        observer: PlatformSettingsProvider.Observer?,
    )

    /** 切换内容平台。 */
    fun selectSource(platformId: String): Boolean

    /** 设置来源模式。 */
    fun setMode(value: SourceMode)

    /** 来源列表。 */
    fun sources(): List<PlatformDescriptor>

    /** 按平台 ID 取描述符。 */
    fun source(platformId: String): PlatformDescriptor?

    /** 批量预热详情。 */
    fun prefetchDetails(sourceId: String, mediaIds: List<String>): Int

    /** 批量预热推荐模型。 */
    fun prefetchModels(
        sourceId: String = activeSourceId(),
        episodeIds: List<String>,
        playbackExtras: Map<String, String> = emptyMap(),
        maxQuality: Int = 1080,
    ): Int

    /** 清空模型缓存。 */
    fun clearModelCaches(sourceId: String = activeSourceId()): Boolean

    /** 预约 / 取消预约。 */
    fun reserve(
        platformId: String,
        seriesId: String,
        target: Boolean,
        params: Map<String, String> = emptyMap(),
    ): Boolean

    /** 推荐页 tab 列表。 */
    fun recommendTabs(sourceId: String = activeSourceId()): List<RecommendTabInfo>

    /** 登录方式列表。 */
    fun loginMethods(sourceId: String = activeSourceId()): List<LoginMethod>

    /** 登录方式 ID。 */
    fun loginMethodId(sourceId: String = activeSourceId(), kind: String): String?

    /** 发起登录。 */
    fun beginLogin(sourceId: String = activeSourceId(), methodId: String): LoginSession?

    /** 插件扩展区块。 */
    fun detailExtensions(sourceId: String, mediaId: String): List<PluginBlockSpec>

    /** 插件页区块。 */
    fun loadPluginPage(
        sourceId: String = activeSourceId(),
        pageId: String,
        formFactor: String,
        cursor: String = "",
        params: Map<String, String> = emptyMap(),
    ): PluginPageSpec?

    /** 插件页动作。 */
    fun dispatchPluginPageAction(sourceId: String, action: PluginActionSpec): PluginActionOutcome

    /** 插件已挂载页面列表。 */
    fun mountedPages(sourceId: String = activeSourceId(), forTv: Boolean): List<MountedPageSpec>

    /** 推荐事件上报通道。 */
    fun recommendReportSink(): com.hgtv.star.core.RecommendReportSink

    /** 取详情。 */
    fun detail(
        sourceId: String = activeSourceId(),
        mediaId: String,
        cached: Boolean = false,
        includeAuthor: Boolean = true,
    ): com.hgtv.star.core.Detail

    /** 相关剧集。 */
    fun related(
        sourceId: String = activeSourceId(),
        mediaId: String,
        title: String = "",
        author: String = "",
    ): com.hgtv.star.core.RelatedWorks

    /** 取播放地址。 */
    fun stream(
        sourceId: String = activeSourceId(),
        mediaId: String,
        episodeId: String = "",
        maxQuality: Int = 1080,
        direct: Boolean = false,
        extras: Map<String, String> = emptyMap(),
    ): com.hgtv.star.core.StreamInfo

    /** 筛选项。 */
    fun filters(
        sourceId: String = activeSourceId(),
        catalogId: String = "",
    ): com.hgtv.star.core.CategoryPanel

    /** 分类列表。 */
    fun catalog(
        sourceId: String = activeSourceId(),
        catalogId: String,
        page: Int = 1,
        pageSize: Int = 20,
        cursor: String = "",
        filters: Map<String, String> = emptyMap(),
    ): com.hgtv.star.core.CatalogPage

    /** 首页四栏。 */
    fun home(
        page: Int = 1,
        pageSize: Int = 20,
        filters: Map<String, String> = emptyMap(),
        mode: SourceMode = mode(),
    ): HomeResult

    /** 榜单。 */
    fun rank(
        sourceId: String = activeSourceId(),
        rankId: String,
        page: Int = 1,
        pageSize: Int = 20,
        cursor: String = "",
        extras: Map<String, String> = emptyMap(),
    ): com.hgtv.star.core.CatalogPage

    /** 搜索结果页。 */
    fun searchPage(
        query: String,
        page: Int = 1,
        pageSize: Int = 20,
        sourceId: String = activeSourceId(),
        searchSource: String = "",
    ): com.hgtv.star.core.CatalogPage

    /** 作者作品。 */
    fun authorWorks(
        sourceId: String = activeSourceId(),
        author: String,
        seed: com.hgtv.star.core.Series,
        page: Int = 1,
        pageSize: Int = 20,
        publisherUid: String = "",
    ): List<com.hgtv.star.core.Series>

    /**
     * 注册内容平台装载 / 卸载变化回调。
     *
     * 返回注销函数；壳层用它替代直接操作 ContentPluginRegistry.Listener。
     */
    fun addOnPlatformsChanged(callback: () -> Unit): () -> Unit
}

/** 默认实现：全部委托给 [ContentService]，行为与直接调用一致。 */
object DefaultUiContentGateway : UiContentGateway {
    private val registry get() = com.hgtv.star.content.api.ContentPluginRegistry.global()

    private val callbacks = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private val listenerAttached = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun addOnPlatformsChanged(callback: () -> Unit): () -> Unit {
        callbacks += callback
        if (listenerAttached.compareAndSet(false, true)) {
            registry.addListener { callbacks.forEach { runCatching { it() } } }
        }
        return { callbacks.remove(callback) }
    }

    override fun activeSourceId(): String = ContentService.activeSourceId()

    override fun supports(platformId: String, capability: String): Boolean =
        ContentService.supports(platformId, capability)

    override fun mode(): SourceMode = ContentService.mode()

    override fun needsOnboarding(): Boolean = ContentService.needsOnboarding()

    override fun catalogTabs(sourceId: String): List<CatalogTabInfo> =
        ContentService.catalogTabs(sourceId)

    override fun rankTabs(sourceId: String): List<RankTab> =
        ContentService.rankTabs(sourceId)

    override fun accountTabs(sourceId: String): List<AccountTabInfo> =
        ContentService.accountTabs(sourceId)

    override fun observePlatformSettings(
        sourceId: String,
        observer: PlatformSettingsProvider.Observer?,
    ) = ContentService.observePlatformSettings(sourceId, observer)

    override fun selectSource(platformId: String): Boolean = ContentService.selectSource(platformId)

    override fun setMode(value: SourceMode) = ContentService.setMode(value)

    override fun sources(): List<PlatformDescriptor> = ContentService.sources()

    override fun source(platformId: String): PlatformDescriptor? = ContentService.source(platformId)

    override fun prefetchDetails(sourceId: String, mediaIds: List<String>): Int =
        ContentService.prefetchDetails(sourceId, mediaIds)

    override fun prefetchModels(
        sourceId: String,
        episodeIds: List<String>,
        playbackExtras: Map<String, String>,
        maxQuality: Int,
    ): Int = ContentService.prefetchModels(sourceId, episodeIds, playbackExtras, maxQuality)

    override fun clearModelCaches(sourceId: String): Boolean =
        ContentService.clearModelCaches(sourceId)

    override fun reserve(
        platformId: String,
        seriesId: String,
        target: Boolean,
        params: Map<String, String>,
    ): Boolean = ContentService.reserve(platformId, seriesId, target, params)

    override fun recommendTabs(sourceId: String): List<RecommendTabInfo> =
        ContentService.recommendTabs(sourceId)

    override fun loginMethods(sourceId: String): List<LoginMethod> =
        ContentService.loginMethods(sourceId)

    override fun loginMethodId(sourceId: String, kind: String): String? =
        ContentService.loginMethodId(sourceId, kind)

    override fun beginLogin(sourceId: String, methodId: String): LoginSession? =
        ContentService.beginLogin(sourceId, methodId)

    override fun detailExtensions(sourceId: String, mediaId: String): List<PluginBlockSpec> =
        ContentService.detailExtensions(sourceId, mediaId)

    override fun loadPluginPage(
        sourceId: String,
        pageId: String,
        formFactor: String,
        cursor: String,
        params: Map<String, String>,
    ): PluginPageSpec? = ContentService.loadPluginPage(sourceId, pageId, formFactor, cursor, params)

    override fun dispatchPluginPageAction(sourceId: String, action: PluginActionSpec): PluginActionOutcome =
        ContentService.dispatchPluginPageAction(sourceId, action)

    override fun mountedPages(sourceId: String, forTv: Boolean): List<MountedPageSpec> =
        ContentService.mountedPages(sourceId, forTv)

    override fun recommendReportSink(): com.hgtv.star.core.RecommendReportSink =
        ContentService.recommendReportSink()

    override fun detail(
        sourceId: String,
        mediaId: String,
        cached: Boolean,
        includeAuthor: Boolean,
    ): com.hgtv.star.core.Detail =
        ContentService.detail(sourceId, mediaId, cached, includeAuthor)

    override fun related(
        sourceId: String,
        mediaId: String,
        title: String,
        author: String,
    ): com.hgtv.star.core.RelatedWorks =
        ContentService.related(sourceId, mediaId, title, author)

    override fun stream(
        sourceId: String,
        mediaId: String,
        episodeId: String,
        maxQuality: Int,
        direct: Boolean,
        extras: Map<String, String>,
    ): com.hgtv.star.core.StreamInfo =
        ContentService.stream(sourceId, mediaId, episodeId, maxQuality, direct, extras)

    override fun filters(sourceId: String, catalogId: String): com.hgtv.star.core.CategoryPanel =
        ContentService.filters(sourceId, catalogId)

    override fun catalog(
        sourceId: String,
        catalogId: String,
        page: Int,
        pageSize: Int,
        cursor: String,
        filters: Map<String, String>,
    ): com.hgtv.star.core.CatalogPage =
        ContentService.catalog(sourceId, catalogId, page, pageSize, cursor, filters)

    override fun home(
        page: Int,
        pageSize: Int,
        filters: Map<String, String>,
        mode: SourceMode,
    ): HomeResult = ContentService.home(page, pageSize, filters, mode)

    override fun rank(
        sourceId: String,
        rankId: String,
        page: Int,
        pageSize: Int,
        cursor: String,
        extras: Map<String, String>,
    ): com.hgtv.star.core.CatalogPage =
        ContentService.rank(sourceId, rankId, page, pageSize, cursor, extras)

    override fun searchPage(
        query: String,
        page: Int,
        pageSize: Int,
        sourceId: String,
        searchSource: String,
    ): com.hgtv.star.core.CatalogPage =
        ContentService.searchPage(query, page, pageSize, sourceId, searchSource = searchSource)

    override fun authorWorks(
        sourceId: String,
        author: String,
        seed: com.hgtv.star.core.Series,
        page: Int,
        pageSize: Int,
        publisherUid: String,
    ): List<com.hgtv.star.core.Series> =
        ContentService.authorWorks(sourceId, author, seed, page, pageSize, publisherUid)
}

/** UI 页统一入口；测试替换 [DefaultUiContentGateway] 即可。 */
var uiContent: UiContentGateway = DefaultUiContentGateway
