// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.hongguo

import com.hgtv.star.content.api.CatalogRequest
import com.hgtv.star.content.api.CatalogTabDescriptor
import com.hgtv.star.content.api.CatalogTabProvider
import com.hgtv.star.content.api.AuthorProvider
import com.hgtv.star.content.api.AuthorLookupProvider
import com.hgtv.star.content.api.AuthorRequest
import com.hgtv.star.content.api.AccountFavoriteItem
import com.hgtv.star.content.api.AccountHistoryItem
import com.hgtv.star.content.api.AccountLikeItem
import com.hgtv.star.content.api.AccountProfileInfo
import com.hgtv.star.content.api.AccountProvider
import com.hgtv.star.content.api.AccountRequest
import com.hgtv.star.content.api.AccountReserveItem
import com.hgtv.star.content.api.AccountSnapshot
import com.hgtv.star.content.api.AccountTabDescriptor
import com.hgtv.star.content.api.AccountBatchProvider
import com.hgtv.star.content.api.AccountColumnsProvider
import com.hgtv.star.content.api.ContentException
import com.hgtv.star.content.api.ContentProvider
import com.hgtv.star.content.api.DanmakuRequest
import com.hgtv.star.content.api.DanmakuSink
import com.hgtv.star.content.api.DanmakuStreamProvider
import com.hgtv.star.content.api.DetailOptionsProvider
import com.hgtv.star.content.api.DetailRequest
import com.hgtv.star.content.api.FilterProvider
import com.hgtv.star.content.api.FilterRow
import com.hgtv.star.content.api.HomeFeed
import com.hgtv.star.content.api.HomeRequest
import com.hgtv.star.content.api.HomeSection
import com.hgtv.star.content.api.LoginMethod
import com.hgtv.star.content.api.LoginProvider
import com.hgtv.star.content.api.LoginRequest
import com.hgtv.star.content.api.LoginSession
import com.hgtv.star.content.api.MediaCard
import com.hgtv.star.content.api.MediaDetail
import com.hgtv.star.content.api.MediaPage
import com.hgtv.star.content.api.PlatformSettingAction
import com.hgtv.star.content.api.PlatformSettingGroup
import com.hgtv.star.content.api.PlatformSettingItem
import com.hgtv.star.content.api.PlatformSettingOption
import com.hgtv.star.content.api.PlatformSettingResult
import com.hgtv.star.content.api.PlatformSettingsProvider
import com.hgtv.star.content.api.PluginSettingsStore
import com.hgtv.star.content.api.PlatformDescriptor
import com.hgtv.star.content.api.PlaybackProvider
import com.hgtv.star.content.api.PlaybackRequest
import com.hgtv.star.content.api.PlaybackSource
import com.hgtv.star.content.api.PlaybackInvalidationProvider
import com.hgtv.star.content.api.PlaybackModelPrefetchProvider
import com.hgtv.star.content.api.ProgressUpdate
import com.hgtv.star.content.api.RankDescriptor
import com.hgtv.star.content.api.RankProvider
import com.hgtv.star.content.api.RankRequest
import com.hgtv.star.content.api.RecommendEvent
import com.hgtv.star.content.api.RecommendProvider
import com.hgtv.star.content.api.RecommendRequest
import com.hgtv.star.content.api.RecommendTabDescriptor
import com.hgtv.star.content.api.RelatedProvider
import com.hgtv.star.content.api.RelatedPage
import com.hgtv.star.content.api.RelatedTitleProvider
import com.hgtv.star.content.api.SessionProvider
import com.hgtv.star.content.api.ReservationProvider
import com.hgtv.star.content.api.ReservationRequest
import com.hgtv.star.content.api.SearchHint
import com.hgtv.star.content.api.SearchProvider
import com.hgtv.star.content.api.SearchRequest
import com.hgtv.star.content.api.SuggestProvider
import com.hgtv.star.content.api.SuggestSourceProvider
import com.hgtv.star.core.CategoryCatalog
import com.hgtv.star.core.CategoryGenres
import com.hgtv.star.core.AccountCredentials
import com.hgtv.star.core.PhoneLoginServer
import com.hgtv.star.core.CategorySelection
import com.hgtv.star.core.ContentRepository
import com.hgtv.star.core.PlaybackProfile
import com.hgtv.star.core.RankBoard
import com.hgtv.star.core.RecommendCellCursor
import com.hgtv.star.core.RecommendFeed
import com.hgtv.star.core.RecommendStatData
import com.hgtv.star.core.RecommendGenre
import com.hgtv.star.core.RecommendTab
import com.hgtv.star.core.SearchSource
import com.hgtv.star.core.accountAddFavorite
import com.hgtv.star.core.accountClearHistory
import com.hgtv.star.core.authorsOf
import com.hgtv.star.core.accountData
import com.hgtv.star.core.accountDeleteHistory
import com.hgtv.star.core.accountDeleteHistories
import com.hgtv.star.core.accountRemoveFavorite
import com.hgtv.star.core.accountReserve
import com.hgtv.star.core.accountUploadProgress
import com.hgtv.star.core.categoryFeed
import com.hgtv.star.core.content.platform.toFilterRows
import com.hgtv.star.core.content.platform.toItem
import com.hgtv.star.core.content.platform.toMediaCard
import com.hgtv.star.core.content.platform.toMediaDetail
import com.hgtv.star.core.content.platform.toMediaPage
import com.hgtv.star.core.content.platform.toPlaybackSource
import com.hgtv.star.core.content.platform.toSearchHint
import com.hgtv.star.core.content.platform.toSeries
import com.hgtv.star.core.content.platform.parseRanking
import com.hgtv.star.core.content.platform.rankingToJson
import com.hgtv.star.core.danmaku
import com.hgtv.star.core.detail
import com.hgtv.star.core.invalidateModelCache
import com.hgtv.star.core.prefetchModels
import com.hgtv.star.core.accountProfile
import com.hgtv.star.core.clearDeviceIdentity
import com.hgtv.star.core.deviceCookiesSnapshot
import com.hgtv.star.core.forgetStreamAllQualities
import com.hgtv.star.core.homeFeed
import com.hgtv.star.core.hotSearches
import com.hgtv.star.core.primaryCookiesSnapshot
import com.hgtv.star.core.refreshRecommendStatConfigAfterFirstFrame
import com.hgtv.star.core.refreshTncAsync
import com.hgtv.star.core.registerDevice
import com.hgtv.star.core.related
import com.hgtv.star.core.restoreDeviceCookies
import com.hgtv.star.core.rank
import com.hgtv.star.core.search
import com.hgtv.star.core.stream
import com.hgtv.star.core.suggestions
import java.io.IOException

/**
 * 红果内容平台适配器。
 *
 * 它是 `:content-plugin-hongguo` 的唯一内容入口，不复制协议实现，只把
 * [ContentRepository] 的能力翻译成通用 SPI；红果专属字段走 extras 往返。
 */
class HongguoContentProvider(
    repositoryProvider: () -> ContentRepository,
    private val providerDescriptor: PlatformDescriptor = HongguoPlatform.descriptor,
    private val settingsStore: PluginSettingsStore = PluginSettingsStore.inMemory(),
) : ContentProvider,
    CatalogTabProvider,
    SearchProvider,
    SuggestProvider,
    SuggestSourceProvider,
    FilterProvider,
    RelatedProvider,
    DetailOptionsProvider,
    RelatedTitleProvider,
    AuthorLookupProvider,
    PlaybackInvalidationProvider,
    PlaybackModelPrefetchProvider,
    SessionProvider,
    PlaybackProvider,
    DanmakuStreamProvider,
    RecommendProvider,
    RankProvider,
    AuthorProvider,
    ReservationProvider,
    AccountProvider,
    AccountColumnsProvider,
    AccountBatchProvider,
    LoginProvider,
    PlatformSettingsProvider {

    constructor(repository: ContentRepository) : this({ repository })

    private val repository: ContentRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        repositoryProvider()
    }

    override fun descriptor(): PlatformDescriptor = providerDescriptor

    override fun loginMethods(): List<LoginMethod> = listOf(
        LoginMethod(LOGIN_QR, "扫码登录", LoginMethod.QR, "用手机上的官方 App 扫一扫"),
        LoginMethod(LOGIN_PHONE, "手机号登录", LoginMethod.PHONE, "验证码由平台短信发出"),
    )

    override fun begin(request: LoginRequest): LoginSession =
        HongguoLoginSession(repository, request.methodId)

    private fun visibleRecommendGenres() = CategoryGenres.recommendable.filterNot {
        it.id in setOf(CategoryGenres.COMIC, CategoryGenres.AI, CategoryGenres.REAL)
    }

    override fun settings(): List<PlatformSettingGroup> {
        val visibleGenres = visibleRecommendGenres()
        val genreItems = visibleGenres.map { genre ->
            val genreId = genre.id.orEmpty()
            PlatformSettingItem.switchItem(
                "recommend.genre.$genreId",
                genre.label,
                settingsStore.getBoolean("recommend.genre.$genreId", true),
            )
        }
        val horizontalOnly = settingsStore.getBoolean("recommend.horizontal", false)
        val audience = settingsStore.getString("recommend.audience", "") ?: ""
        val recommendItems = listOf(
            PlatformSettingItem.switchItem("recommend.horizontal", "只推荐横屏短剧", horizontalOnly),
            PlatformSettingItem.choiceWithOptions(
                "recommend.audience",
                "受众",
                audience,
                listOf(
                    PlatformSettingOption("", "全部"),
                    PlatformSettingOption("male", "男频"),
                    PlatformSettingOption("female", "女频"),
                ),
            ),
        ) + genreItems
        val deviceItems = listOf(
            PlatformSettingItem.action("platform.deviceId", "设备ID", "", false),
        )
        return listOf(
            PlatformSettingGroup("hongguo.recommend", PlatformSettingGroup.PAGE_CONTENT, "红果推荐范围", 10, recommendItems),
            PlatformSettingGroup("hongguo.device", PlatformSettingGroup.PAGE_SYSTEM, "红果设备与身份", 20, deviceItems),
        )
    }

    override fun applySetting(action: PlatformSettingAction): PlatformSettingResult {
        val id = action.id
        return when {
            id == "recommend.horizontal" && action.type == PlatformSettingAction.TYPE_SWITCH -> {
                settingsStore.putBoolean("recommend.horizontal", action.isChecked)
                PlatformSettingResult.ok(
                    if (action.isChecked) "已开启：推荐页切换为横屏推荐流"
                    else "已关闭：推荐页恢复默认推荐流",
                    true,
                    setOf(PlatformSettingResult.INVALIDATE_RECOMMEND),
                )
            }
            id == "recommend.audience" && action.type == PlatformSettingAction.TYPE_CHOICE -> {
                val chosen = action.value.trim()
                if (chosen !in setOf("", "male", "female")) {
                    return PlatformSettingResult.rejected("无效的受众选项")
                }
                settingsStore.putString("recommend.audience", chosen)
                PlatformSettingResult.ok(
                    "推荐范围已更新，下次进推荐生效",
                    true,
                    setOf(PlatformSettingResult.INVALIDATE_RECOMMEND),
                )
            }
            id.startsWith("recommend.genre.") && action.type == PlatformSettingAction.TYPE_SWITCH -> {
                val genreId = id.removePrefix("recommend.genre.")
                val visible = visibleRecommendGenres().map { it.id.orEmpty() }
                if (genreId !in visible) {
                    return PlatformSettingResult.rejected("未知的推荐分类")
                }
                if (!action.isChecked) {
                    val enabledAfter = visible.count { candidate ->
                        if (candidate == genreId) false
                        else settingsStore.getBoolean("recommend.genre.$candidate", true)
                    }
                    if (enabledAfter <= 0) {
                        return PlatformSettingResult.rejected("至少保留一个推荐大类")
                    }
                }
                settingsStore.putBoolean("recommend.genre.$genreId", action.isChecked)
                PlatformSettingResult.ok(
                    "推荐范围已更新，下次进推荐生效",
                    true,
                    setOf(PlatformSettingResult.INVALIDATE_RECOMMEND),
                )
            }
            id == "platform.deviceId" && action.type == PlatformSettingAction.TYPE_ACTION -> {
                PlatformSettingResult.delegateHost("platform.deviceId", "")
            }
            else -> PlatformSettingResult.unsupported()
        }
    }

    override fun accountTabs(): List<AccountTabDescriptor> = listOf(
        AccountTabDescriptor(AccountTabDescriptor.FAVORITES, "收藏", AccountTabDescriptor.FAVORITES),
        AccountTabDescriptor(AccountTabDescriptor.HISTORY, "历史", AccountTabDescriptor.HISTORY),
        AccountTabDescriptor(AccountTabDescriptor.LIKES, "点赞", AccountTabDescriptor.LIKES),
        AccountTabDescriptor(AccountTabDescriptor.RESERVES, "预约", AccountTabDescriptor.RESERVES),
    )

    override fun recommendTabs(): List<RecommendTabDescriptor> =
        RecommendTab.entries.map { tab ->
            val genre = RecommendGenre.entries.firstOrNull { it.genre == tab.genre }
            RecommendTabDescriptor(
                tab.name.lowercase(),
                genre?.label ?: "推荐",
                tab.genre.orEmpty(),
                tab.tabType?.toString().orEmpty(),
                "",
            )
        }

    override fun catalogTabs(): List<CatalogTabDescriptor> =
        com.hgtv.star.core.CategoryGenres.options.map { option ->
            CatalogTabDescriptor(
                option.id ?: "recommend",
                option.label,
                option.id.orEmpty(),
                "",
            )
        }

    override fun home(request: HomeRequest): HomeFeed = try {
        val sections = repository.homeFeed().map { (board, page) ->
            HomeSection(
                board.storedValue,
                board.homeTitle,
                HomeSection.STYLE_RAIL,
                page.items.map { it.toMediaCard().withOutputPlatform() },
                page.hasMore,
                "",
                buildMap {
                    put("rankBoard", board.apiValue)
                    page.ranking?.let { put("hgtv.ranking", rankingToJson(it)) }
                },
            )
        }
        HomeFeed(sections)
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun catalog(request: CatalogRequest): MediaPage = try {
        repository.categoryFeed(request.toSelection(), request.page, needPanel = false)
            .page.toMediaPage().withOutputPlatform()
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun detail(request: DetailRequest): MediaDetail = try {
        repository.detail(request.mediaId, cached = request.isCached).toMediaDetail().withOutputPlatform()
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun detail(request: DetailRequest, includeAuthor: Boolean): MediaDetail = try {
        repository.detail(request.mediaId, cached = request.isCached, includeAuthor = includeAuthor)
            .toMediaDetail().withOutputPlatform()
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun authorsOf(mediaIds: List<String>): Map<String, String> = try {
        repository.authorsOf(mediaIds)
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun search(request: SearchRequest): MediaPage = try {
        val source = if (request.source.equals("web", ignoreCase = true)) {
            SearchSource.WEB
        } else {
            SearchSource.APP
        }
        repository.search(request.keyword, request.page, source).toMediaPage().withOutputPlatform()
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun suggest(keyword: String, count: Int): List<SearchHint> = try {
        // SPI 基础入口保持来源无关（默认 App 接口）；来源切换由 SuggestSourceProvider 承接。
        repository.suggestions(keyword, count, SearchSource.APP)
            .map { it.toSearchHint().withOutputPlatform() }
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun suggest(keyword: String, count: Int, source: String): List<SearchHint> = try {
        val from = if (source.equals("web", ignoreCase = true)) SearchSource.WEB else SearchSource.APP
        repository.suggestions(keyword, count, from)
            .map { it.toSearchHint().withOutputPlatform() }
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun hotSearches(limit: Int): List<String> = try {
        repository.hotSearches(limit, SearchSource.APP)
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun hotSearches(limit: Int, source: String): List<String> = try {
        val from = if (source.equals("web", ignoreCase = true)) SearchSource.WEB else SearchSource.APP
        repository.hotSearches(limit, from)
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun filters(catalogId: String): List<FilterRow> = try {
        val selection = if (catalogId.isBlank()) {
            CategorySelection()
        } else {
            CategoryCatalog.selectionOf(catalogId)
        }
        repository.categoryFeed(selection, 1, needPanel = true).panel?.toFilterRows().orEmpty()
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun related(mediaId: String): List<MediaCard> = try {
        repository.related(mediaId).items.map { it.toMediaCard().withOutputPlatform() }
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun related(mediaId: String, title: String): RelatedPage = try {
        val works = repository.related(mediaId, title)
        RelatedPage(
            works.items.map { it.toMediaCard().withOutputPlatform() },
            works.seasons.map { it.toMediaCard().withOutputPlatform() },
        )
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun resolve(request: PlaybackRequest): PlaybackSource = try {
        val profile = PlaybackProfile(
            contentType = request.extras["contentType"]?.toIntOrNull() ?: 1004,
            videoPlatform = request.extras["videoPlatform"]?.toIntOrNull() ?: 3,
        )
        // 队列 = 批量播放模型请求的后续集；列表页预热用它减少请求数。
        val queue = request.extras["queue"].orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        repository.stream(
            id = request.episodeId.ifBlank { request.mediaId },
            maxQuality = request.maxQuality,
            playback = profile,
            queue = queue,
            direct = request.isDirect,
        ).toPlaybackSource()
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun forgetStreamAllQualities(episodeId: String) {
        repository.forgetStreamAllQualities(episodeId)
    }

    override fun prefetchModels(episodeIds: List<String>, playbackExtras: Map<String, String>): Int = try {
        val profile = PlaybackProfile(
            contentType = playbackExtras["contentType"]?.toIntOrNull() ?: 1004,
            videoPlatform = playbackExtras["videoPlatform"]?.toIntOrNull() ?: 3,
        )
        repository.prefetchModels(episodeIds, profile)
    } catch (error: Throwable) {
        0
    }

    override fun clearModelCaches() {
        repository.invalidateModelCache()
    }

    // ---------------------------------------------------------------- 会话
    // 宿主是真源（本机书库）；仓库里的会话字段只是运行时缓存。键约定见 SessionProvider。

    override fun isSignedIn(): Boolean = repository.signedIn

    override fun credentialSnapshot(): Map<String, String> =
        repository.credentials?.let(::snapshotOfCredentials) ?: emptyMap()

    override fun applyCredentials(snapshot: Map<String, String>): Boolean {
        repository.credentials = credentialsOf(snapshot)
        return repository.credentials?.configured == true
    }

    override fun clearCredentials() {
        repository.credentials = null
    }

    override fun sessionToken(): String = repository.sessionToken.orEmpty()

    override fun setSessionToken(token: String) {
        repository.sessionToken = token.ifBlank { null }
    }

    override fun accountProfile(): AccountProfileInfo? = try {
        repository.accountProfile()?.let { profile ->
            AccountProfileInfo(
                profile.userId,
                profile.nickname,
                profile.avatar,
                profile.displayId,
                profile.signature,
                profile.follows,
                profile.fans,
                profile.likes,
                profile.anonymous,
            )
        }
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun deviceIdentity(): Map<String, String> = repository.deviceIdentity

    override fun effectiveDeviceProfile(): Map<String, String> = repository.effectiveDeviceProfile()

    override fun setDeviceIdentity(identity: Map<String, String>) {
        repository.deviceIdentity = identity
    }

    override fun setRegisterProfile(profile: Map<String, String>) {
        repository.registerProfile = profile
    }

    override fun setCustomDeviceId(id: String) {
        repository.customDeviceId = id
    }

    override fun setTvDeviceProfile(profile: Map<String, String>) {
        repository.tvDeviceProfile = profile
    }

    override fun registerDevice(profile: Map<String, String>, withIdentity: Boolean): Map<String, String>? = try {
        repository.registerDevice(profile, withIdentity)?.let { registered ->
            linkedMapOf(
                "device_id" to registered.deviceId,
                "install_id" to registered.installId,
                "klink_egdi" to registered.klinkEgdi,
                "device_token" to registered.deviceToken,
            )
        }
    } catch (error: Throwable) {
        null
    }

    override fun lastRegisterError(): String =
        repository.lastRegisterError?.let { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }.orEmpty()

    override fun clearDeviceIdentity() {
        repository.clearDeviceIdentity()
    }

    override fun deviceCookieSnapshot(): Map<String, String> = repository.deviceCookiesSnapshot()

    override fun primaryCookieSnapshot(): Map<String, String> = repository.primaryCookiesSnapshot()

    override fun restoreDeviceCookies(cookies: Map<String, String>): Boolean =
        runCatching {
            repository.restoreDeviceCookies(cookies)
            true
        }.getOrDefault(false)

    override fun deviceLevel(): Int = repository.deviceLevel

    override fun preconnect() {
        repository.preconnect()
    }

    override fun warmSignature() {
        repository.warmSignature()
    }

    override fun refreshTnc(force: Boolean): Boolean = repository.refreshTncAsync(force)

    override fun preferredHost(group: String): String =
        // 无 TNC 下发 / 本地记录时返回空串，宿主回落到静态 security 入口。
        runCatching { com.hgtv.star.core.TncConfigStore.localHost(group, "") }.getOrDefault("")

    override fun refreshRecommendStatConfig() {
        repository.refreshRecommendStatConfigAfterFirstFrame()
    }

    override fun startWebLoginServer(
        address: String,
        callback: com.hgtv.star.content.api.WebLoginCallback,
    ): com.hgtv.star.content.api.WebLoginHandle? = runCatching {
        val session = HongguoLoginSession(repository, LOGIN_PHONE)
        val server = PhoneLoginServer(
            address,
            session,
            object : com.hgtv.star.content.api.WebLoginCallback {
                override fun onCredentials(credentials: Map<String, String>) =
                    callback.onCredentials(credentials)
                override fun onExpired() = callback.onExpired()
            },
        )
        object : com.hgtv.star.content.api.WebLoginHandle {
            override fun url(): String = server.url
            override fun close() { server.close() }
        }
    }.getOrNull()

    /** 凭据快照键（与宿主 AccountCredentials / AccountLogin.credentialsOf 对齐）。 */
    private val credentialKeys = setOf(
        "cookie", "token", "tsSign", "deviceId", "installId", "cdid", "openudid", "expiresAt",
    )

    private fun credentialsOf(snapshot: Map<String, String>): AccountCredentials? {
        val cookie = snapshot["cookie"].orEmpty()
        if (cookie.isBlank()) return null
        return AccountCredentials(
            cookie = cookie,
            token = snapshot["token"].orEmpty(),
            tsSign = snapshot["tsSign"].orEmpty(),
            deviceId = snapshot["deviceId"].orEmpty(),
            installId = snapshot["installId"].orEmpty(),
            cdid = snapshot["cdid"].orEmpty(),
            openudid = snapshot["openudid"].orEmpty(),
            expiresAt = snapshot["expiresAt"]?.toLongOrNull() ?: 0L,
            device = snapshot.filterKeys { it !in credentialKeys },
        )
    }

    private fun snapshotOfCredentials(credentials: AccountCredentials): Map<String, String> = buildMap {
        put("cookie", credentials.cookie)
        if (credentials.token.isNotBlank()) put("token", credentials.token)
        if (credentials.tsSign.isNotBlank()) put("tsSign", credentials.tsSign)
        if (credentials.deviceId.isNotBlank()) put("deviceId", credentials.deviceId)
        if (credentials.installId.isNotBlank()) put("installId", credentials.installId)
        if (credentials.cdid.isNotBlank()) put("cdid", credentials.cdid)
        if (credentials.openudid.isNotBlank()) put("openudid", credentials.openudid)
        if (credentials.expiresAt > 0) put("expiresAt", credentials.expiresAt.toString())
        putAll(credentials.device)
    }

    override fun load(request: DanmakuRequest): List<com.hgtv.star.content.api.DanmakuItem> = try {
        val episode = request.episodeId.ifBlank { request.mediaId }
        repository.danmaku(episode, request.mediaId, request.durationSeconds)
            .map { it.toItem() }
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun loadStream(request: DanmakuRequest, sink: DanmakuSink) {
        val episode = request.episodeId.ifBlank { request.mediaId }
        try {
            repository.danmaku(
                episode,
                request.mediaId,
                request.durationSeconds,
                shouldStop = { sink.isCancelled },
                onWindow = { partial -> sink.onWindow(partial.map { it.toItem() }) },
            )
        } catch (error: Throwable) {
            throw error.toContentException()
        }
    }

    override fun recommend(request: RecommendRequest): MediaPage = try {
        val tab = RecommendTab.entries.firstOrNull {
            it.name.equals(request.tab, ignoreCase = true)
        } ?: RecommendTab.fromGenre(request.genres.firstOrNull())
        val cell = RecommendCellCursor(
            id = request.extras["cellId"].orEmpty(),
            sessionId = request.extras["cellSessionId"].orEmpty(),
            template = request.extras["cellTemplate"]?.toIntOrNull() ?: 0,
        )
        val feed = repository.recommendFeed(
            selection = CategorySelection(),
            sessionId = request.sessionId,
            offset = request.offset,
            limit = request.limit,
            genres = request.genres,
            filterIds = request.filterIds,
            tab = tab,
            horizontalOnly = request.isHorizontalOnly,
            cell = cell,
        )
        val page = feed.page.toMediaPage().withOutputPlatform()
        MediaPage(
            page.items,
            page.hasMore(),
            "",
            page.extras + mapOf(
                "hgtv.recommend.sessionId" to feed.sessionId,
                "hgtv.recommend.nextOffset" to feed.nextOffset.toString(),
                "hgtv.recommend.cellId" to feed.cell.id,
                "hgtv.recommend.cellSessionId" to feed.cell.sessionId,
                "hgtv.recommend.cellTemplate" to feed.cell.template.toString(),
            ),
        )
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun report(event: RecommendEvent) {
        val data = RecommendStatData(
            groupId = event.extras["groupId"].orEmpty(),
            recommendInfo = event.extras["recommendInfo"].orEmpty(),
            contentType = event.extras["contentType"]?.toIntOrNull() ?: 0,
            statItemType = event.extras["statItemType"]?.toIntOrNull() ?: 0,
        )
        repository.reportRecommendStats(listOf(data))
    }

    override fun ranks(): List<RankDescriptor> = RankBoard.entries.map { board ->
        RankDescriptor(board.storedValue, board.homeTitle, board.label, "rank")
    }

    override fun rank(request: RankRequest): MediaPage = try {
        val board = RankBoard.entries.firstOrNull { it.storedValue == request.rankId }
            ?: RankBoard.RECOMMEND
        val previous = request.extras["hgtv.ranking"]?.let(::parseRanking)
        repository.rank(request.page, board, previous).toMediaPage().withOutputPlatform()
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun authorWorks(request: AuthorRequest): List<MediaCard> = try {
        repository.authorWorks(
            request.author,
            request.seed?.toSeries(),
        ).map { it.toMediaCard().withOutputPlatform() }
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun setReservation(request: ReservationRequest): Boolean = try {
        // extras 可带 "online"（该部是否已开播）；旧调用方不带时保持全量 true。
        val online = request.extras["online"]?.toBooleanStrictOrNull() ?: true
        repository.accountReserve(request.mediaId, request.isReserved, online)
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun snapshot(request: AccountRequest, columns: Set<String>): AccountSnapshot = try {
        val data = if (columns.isEmpty()) {
            repository.accountData()
        } else {
            repository.accountData(columns)
        }
        AccountSnapshot(
            data.profile?.let { profile ->
                AccountProfileInfo(
                    profile.userId,
                    profile.nickname,
                    profile.avatar,
                    profile.displayId,
                    profile.signature,
                    profile.follows,
                    profile.fans,
                    profile.likes,
                    profile.anonymous,
                )
            },
            data.favorites.map {
                AccountFavoriteItem(it.series.toMediaCard().withOutputPlatform(), it.collectTime, it.episodes)
            },
            data.history.map {
                AccountHistoryItem(
                    it.series.toMediaCard().withOutputPlatform(),
                    it.episodeId,
                    it.episodeIndex,
                    it.position,
                    it.updatedAt,
                    it.episodes,
                )
            },
            data.likes.map { AccountLikeItem(it.series.toMediaCard().withOutputPlatform(), it.updatedAt) },
            data.reserves.map {
                AccountReserveItem(it.series.toMediaCard().withOutputPlatform(), it.updatedAt, it.online)
            },
            data.errors,
        )
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun deleteHistories(mediaIds: List<String>): Boolean = try {
        repository.accountDeleteHistories(mediaIds)
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun clearHistories(extraMediaIds: List<String>): Boolean = try {
        repository.accountClearHistory(extraMediaIds)
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun setReservation(mediaId: String, reserved: Boolean): Boolean = try {
        repository.accountReserve(mediaId, reserved, true)
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun snapshot(request: AccountRequest): AccountSnapshot = try {
        val data = repository.accountData()
        AccountSnapshot(
            data.profile?.let { profile ->
                AccountProfileInfo(
                    profile.userId,
                    profile.nickname,
                    profile.avatar,
                    profile.displayId,
                    profile.signature,
                    profile.follows,
                    profile.fans,
                    profile.likes,
                    profile.anonymous,
                )
            },
            data.favorites.map {
                AccountFavoriteItem(it.series.toMediaCard().withOutputPlatform(), it.collectTime, it.episodes)
            },
            data.history.map {
                AccountHistoryItem(
                    it.series.toMediaCard().withOutputPlatform(),
                    it.episodeId,
                    it.episodeIndex,
                    it.position,
                    it.updatedAt,
                    it.episodes,
                )
            },
            data.likes.map { AccountLikeItem(it.series.toMediaCard().withOutputPlatform(), it.updatedAt) },
            data.reserves.map {
                AccountReserveItem(it.series.toMediaCard().withOutputPlatform(), it.updatedAt, it.online)
            },
            data.errors,
        )
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun setFavorite(mediaId: String, add: Boolean): Boolean = try {
        if (add) repository.accountAddFavorite(mediaId)
        else repository.accountRemoveFavorite(mediaId)
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun deleteHistory(mediaId: String): Boolean = try {
        repository.accountDeleteHistory(mediaId)
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    override fun uploadProgress(update: ProgressUpdate): Boolean = try {
        repository.accountUploadProgress(
            update.mediaId,
            update.episodeId,
            update.episodeIndex,
            update.position,
            update.duration,
            update.episodeCount,
        )
    } catch (error: Throwable) {
        throw error.toContentException()
    }

    private fun CatalogRequest.toSelection(): CategorySelection {
        var selection = if (catalogId.isBlank()) {
            CategorySelection()
        } else {
            CategoryCatalog.selectionOf(catalogId)
        }
        filters.forEach { (type, value) ->
            if (value.isNotBlank()) selection = selection.with(type, value)
        }
        return selection
    }

    private fun MediaCard.withOutputPlatform(): MediaCard {
        if (platformId == providerDescriptor.id) return this
        return MediaCard.builder()
            .id(id)
            .title(title)
            .cover(cover)
            .description(description)
            .author(author)
            .badge(badge)
            .label(label)
            .labelColors(labelColors)
            .notice(notice)
            .ranking(ranking)
            .rankingColors(rankingColors)
            .platformId(providerDescriptor.id)
            .tags(tags)
            .episodeCount(episodeCount)
            .seasonIndex(seasonIndex)
            .playCount(playCount)
            .heat(heat)
            .vertical(isVertical())
            .upcoming(isUpcoming())
            .extras(extras)
            .build()
    }

    private fun MediaPage.withOutputPlatform(): MediaPage = MediaPage(
        items.map { it.withOutputPlatform() },
        hasMore(),
        cursor,
        extras,
    )

    private fun MediaDetail.withOutputPlatform(): MediaDetail = MediaDetail(
        card.withOutputPlatform(),
        episodes,
        isUpcoming(),
        isReserved(),
        playbackContext,
        episodeCovers,
    )

    private fun SearchHint.withOutputPlatform(): SearchHint = SearchHint(
        name,
        card?.withOutputPlatform(),
        wordType,
    )

    private fun AccountSnapshot.withOutputPlatform(): AccountSnapshot = AccountSnapshot(
        profile,
        favorites.map { AccountFavoriteItem(it.series.withOutputPlatform(), it.collectTime, it.episodes) },
        history.map {
            AccountHistoryItem(
                it.series.withOutputPlatform(),
                it.episodeId,
                it.episodeIndex,
                it.position,
                it.updatedAt,
                it.episodes,
            )
        },
        likes.map { AccountLikeItem(it.series.withOutputPlatform(), it.updatedAt) },
        reserves.map {
            AccountReserveItem(it.series.withOutputPlatform(), it.updatedAt, it.isOnline)
        },
        errors,
    )

    private fun Throwable.toContentException(): ContentException {
        if (this is ContentException) return this
        val message = message ?: "红果内容请求失败"
        return when (this) {
            is IOException -> ContentException.retryable(ContentException.NETWORK, message)
            else -> ContentException(ContentException.UNAVAILABLE, message, 0, false, "", this)
        }
    }

    companion object {
        const val LOGIN_QR = "qr"
        const val LOGIN_PHONE = "phone"
    }

}
