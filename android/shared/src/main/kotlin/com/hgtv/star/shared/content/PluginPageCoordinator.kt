// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.content

import com.hgtv.star.content.api.PageAction
import com.hgtv.star.content.api.PageActionResult
import com.hgtv.star.content.api.PageBlock
import com.hgtv.star.content.api.PageChip
import com.hgtv.star.content.api.PageDescriptor
import com.hgtv.star.content.api.PageRequest
import com.hgtv.star.content.api.PageSchema
import com.hgtv.star.core.Series
import com.hgtv.star.core.content.platform.ContentGateway
import com.hgtv.star.core.content.platform.toSeries

/** 插件挂载界面描述符（跨端 UI 消费的不可变领域模型）。 */
data class MountedPageSpec(
    val platformId: String,
    val id: String,
    val title: String,
    val subtitle: String,
    val iconName: String,
    val mountTarget: String,
    val order: Int,
)

data class PluginActionSpec(
    val type: String,
    val targetId: String,
    val title: String,
    val params: Map<String, String> = emptyMap(),
) {
    fun toApi(): PageAction = PageAction.of(type, targetId, title, params)
}

data class PluginChipSpec(
    val id: String,
    val label: String,
    val selected: Boolean,
    val action: PluginActionSpec?,
)

sealed interface PluginBlockSpec {
    val id: String
    val title: String

    data class Banner(
        override val id: String,
        override val title: String,
        val subtitle: String,
        val badge: String,
        val coverUrl: String,
        val action: PluginActionSpec?,
    ) : PluginBlockSpec

    data class Carousel(
        override val id: String,
        override val title: String,
        val subtitle: String,
        val cards: List<Series>,
        val action: PluginActionSpec?,
    ) : PluginBlockSpec

    data class Grid(
        override val id: String,
        override val title: String,
        val columns: Int,
        val cards: List<Series>,
        val action: PluginActionSpec?,
    ) : PluginBlockSpec

    data class Chips(
        override val id: String,
        override val title: String,
        val chips: List<PluginChipSpec>,
    ) : PluginBlockSpec

    data class TextCard(
        override val id: String,
        override val title: String,
        val body: String,
        val badge: String,
        val action: PluginActionSpec?,
    ) : PluginBlockSpec

    data class ActionRow(
        override val id: String,
        override val title: String,
        val value: String,
        val badge: String,
        val action: PluginActionSpec?,
    ) : PluginBlockSpec
}

data class PluginPageSpec(
    val platformId: String,
    val pageId: String,
    val title: String,
    val subtitle: String,
    val blocks: List<PluginBlockSpec>,
    val hasMore: Boolean,
    val nextCursor: String,
)

sealed interface PluginActionOutcome {
    data class OpenDetail(val platformId: String, val seriesId: String, val title: String) : PluginActionOutcome
    data class PlayEpisode(
        val platformId: String,
        val seriesId: String,
        val title: String,
        val episode: Int?,
        val positionMs: Long?,
    ) : PluginActionOutcome
    data class OpenPage(
        val platformId: String,
        val pageId: String,
        val title: String,
        val params: Map<String, String>,
        val message: String = "",
    ) : PluginActionOutcome
    data class FilterCatalog(
        val genreId: String,
        val title: String,
        val params: Map<String, String>,
    ) : PluginActionOutcome
    data class OpenUrl(val url: String, val title: String) : PluginActionOutcome
    data class CommandCompleted(val message: String, val reloadPage: Boolean) : PluginActionOutcome
    data object Unhandled : PluginActionOutcome
}

interface PluginPageBackend {
    fun listPages(platformId: String): List<PageDescriptor>
    fun loadPage(platformId: String, request: PageRequest): PageSchema?
    fun executeAction(platformId: String, action: PageAction): PageActionResult
    fun detailBlocks(platformId: String, mediaId: String): List<PageBlock>
}

object GatewayPluginPageBackend : PluginPageBackend {
    override fun listPages(platformId: String): List<PageDescriptor> =
        ContentGateway.pluginPages(platformId)

    override fun loadPage(platformId: String, request: PageRequest): PageSchema? =
        ContentGateway.loadPluginPage(platformId, request)

    override fun executeAction(platformId: String, action: PageAction): PageActionResult =
        ContentGateway.executePluginPageAction(platformId, action)

    override fun detailBlocks(platformId: String, mediaId: String): List<PageBlock> =
        ContentGateway.detailExtensions(platformId, mediaId)
}

/**
 * 插件自定义界面与详情扩展块协调器（TV / 手机共用）。
 *
 * 负责形态过滤、排序、协议模型归一化与动作路由，完全解耦插件 SPI 与 Android View 渲染。
 */
class PluginPageCoordinator(
    private val backend: PluginPageBackend = GatewayPluginPageBackend,
) {
    fun mountedPages(
        platformId: String,
        forTv: Boolean,
        mountTarget: String? = null,
    ): List<MountedPageSpec> {
        val id = platformId.trim()
        if (id.isEmpty()) return emptyList()
        return runCatching { backend.listPages(id) }
            .getOrDefault(emptyList())
            .asSequence()
            .filter { descriptor ->
                descriptor.id().isNotBlank() &&
                    descriptor.title().isNotBlank() &&
                    (if (forTv) descriptor.supportsTv() else descriptor.supportsPhone()) &&
                    (mountTarget == null || descriptor.mountTarget() == mountTarget)
            }
            .sortedBy { it.order() }
            .map { descriptor ->
                MountedPageSpec(
                    platformId = id,
                    id = descriptor.id().trim(),
                    title = descriptor.title().trim(),
                    subtitle = descriptor.subtitle(),
                    iconName = descriptor.iconName(),
                    mountTarget = descriptor.mountTarget(),
                    order = descriptor.order(),
                )
            }
            .toList()
    }

    fun loadPage(
        platformId: String,
        pageId: String,
        formFactor: String,
        cursor: String = "",
        params: Map<String, String> = emptyMap(),
    ): PluginPageSpec? {
        val id = platformId.trim()
        if (id.isEmpty() || pageId.isBlank()) return null
        val schema = backend.loadPage(
            id,
            PageRequest(pageId.trim(), cursor, formFactor, params),
        ) ?: return null
        val blocks = schema.blocks().mapNotNull { it.toSpecOrNull(id) }
        return PluginPageSpec(
            platformId = id,
            pageId = schema.pageId().ifBlank { pageId.trim() },
            title = schema.title(),
            subtitle = schema.subtitle(),
            blocks = blocks,
            hasMore = schema.hasMore(),
            nextCursor = schema.nextCursor(),
        )
    }

    fun detailExtensions(
        platformId: String,
        mediaId: String,
    ): List<PluginBlockSpec> {
        val id = platformId.trim()
        if (id.isEmpty() || mediaId.isBlank()) return emptyList()
        return runCatching { backend.detailBlocks(id, mediaId) }
            .getOrDefault(emptyList())
            .mapNotNull { it.toSpecOrNull(id) }
    }

    fun dispatchAction(
        platformId: String,
        action: PluginActionSpec,
    ): PluginActionOutcome {
        val id = platformId.trim()
        return when (action.type) {
            PageAction.TYPE_OPEN_DETAIL -> {
                if (action.targetId.isBlank()) PluginActionOutcome.Unhandled
                else PluginActionOutcome.OpenDetail(id, action.targetId, action.title)
            }
            PageAction.TYPE_PLAY_EPISODE -> {
                if (action.targetId.isBlank()) PluginActionOutcome.Unhandled
                else PluginActionOutcome.PlayEpisode(
                    platformId = id,
                    seriesId = action.targetId,
                    title = action.title,
                    episode = action.params["episode"]?.toIntOrNull(),
                    positionMs = action.params["positionMs"]?.toLongOrNull(),
                )
            }
            PageAction.TYPE_OPEN_PAGE -> {
                if (action.targetId.isBlank()) PluginActionOutcome.Unhandled
                else PluginActionOutcome.OpenPage(id, action.targetId, action.title, action.params)
            }
            PageAction.TYPE_FILTER_CATALOG -> PluginActionOutcome.FilterCatalog(
                genreId = action.targetId,
                title = action.title,
                params = action.params,
            )
            PageAction.TYPE_OPEN_URL -> {
                if (action.targetId.isBlank()) PluginActionOutcome.Unhandled
                else PluginActionOutcome.OpenUrl(action.targetId, action.title)
            }
            PageAction.TYPE_RUN_COMMAND -> {
                val result = runCatching { backend.executeAction(id, action.toApi()) }
                    .getOrElse { error ->
                        return PluginActionOutcome.CommandCompleted(
                            message = error.message.orEmpty().ifBlank { "操作失败" },
                            reloadPage = false,
                        )
                    }
                if (!result.handled()) {
                    PluginActionOutcome.Unhandled
                } else if (result.navigatePageId().isNotBlank()) {
                    PluginActionOutcome.OpenPage(
                        platformId = id,
                        pageId = result.navigatePageId(),
                        title = result.navigateTitle().ifBlank { action.title },
                        params = result.navigateParams(),
                        message = result.message(),
                    )
                } else {
                    PluginActionOutcome.CommandCompleted(
                        message = result.message(),
                        reloadPage = result.reloadPage(),
                    )
                }
            }
            else -> PluginActionOutcome.Unhandled
        }
    }

    private fun PageBlock.toSpecOrNull(platformId: String): PluginBlockSpec? {
        val blockId = id().trim().ifBlank { "${kind()}_${title().hashCode()}" }
        return when (kind()) {
            PageBlock.KIND_BANNER -> {
                if (title().isBlank() && coverUrl().isBlank()) null
                else PluginBlockSpec.Banner(
                    id = blockId,
                    title = title(),
                    subtitle = subtitle(),
                    badge = badge(),
                    coverUrl = coverUrl(),
                    action = action()?.toSpec(),
                )
            }
            PageBlock.KIND_CAROUSEL -> {
                val mapped = cards().map { it.toSeries(platformId) }
                if (mapped.isEmpty()) null
                else PluginBlockSpec.Carousel(
                    id = blockId,
                    title = title(),
                    subtitle = subtitle(),
                    cards = mapped,
                    action = action()?.toSpec(),
                )
            }
            PageBlock.KIND_GRID -> {
                val mapped = cards().map { it.toSeries(platformId) }
                if (mapped.isEmpty()) null
                else PluginBlockSpec.Grid(
                    id = blockId,
                    title = title(),
                    columns = columns(),
                    cards = mapped,
                    action = action()?.toSpec(),
                )
            }
            PageBlock.KIND_CHIPS -> {
                val mapped = chips().mapNotNull { chip -> chip.toSpecOrNull() }
                if (mapped.isEmpty()) null
                else PluginBlockSpec.Chips(blockId, title(), mapped)
            }
            PageBlock.KIND_TEXT_CARD -> {
                if (title().isBlank() && body().isBlank()) null
                else PluginBlockSpec.TextCard(
                    id = blockId,
                    title = title(),
                    body = body(),
                    badge = badge(),
                    action = action()?.toSpec(),
                )
            }
            PageBlock.KIND_ACTION_ROW -> {
                if (title().isBlank()) null
                else PluginBlockSpec.ActionRow(
                    id = blockId,
                    title = title(),
                    value = subtitle().ifBlank { body() },
                    badge = badge(),
                    action = action()?.toSpec(),
                )
            }
            else -> null
        }
    }

    private fun PageChip.toSpecOrNull(): PluginChipSpec? {
        if (id().isBlank() || label().isBlank()) return null
        return PluginChipSpec(
            id = id().trim(),
            label = label().trim(),
            selected = selected(),
            action = action()?.toSpec(),
        )
    }

    private fun PageAction.toSpec(): PluginActionSpec = PluginActionSpec(
        type = type(),
        targetId = targetId(),
        title = title(),
        params = params(),
    )
}
