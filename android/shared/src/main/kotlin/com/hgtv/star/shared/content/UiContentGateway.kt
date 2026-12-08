// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.content

import com.hgtv.star.content.api.PlatformCapabilities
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
}

/** 默认实现：全部委托给 [ContentService]，行为与直接调用一致。 */
object DefaultUiContentGateway : UiContentGateway {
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
}

/** UI 页统一入口；测试替换 [DefaultUiContentGateway] 即可。 */
var uiContent: UiContentGateway = DefaultUiContentGateway
