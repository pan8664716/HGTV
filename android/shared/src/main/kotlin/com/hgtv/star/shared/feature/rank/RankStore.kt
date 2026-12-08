// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.feature.rank

import com.hgtv.star.core.CatalogFilter
import com.hgtv.star.core.CatalogPage
import com.hgtv.star.core.CatalogPageCache
import com.hgtv.star.core.ComicRanking
import com.hgtv.star.core.RANK_PAGE_SIZE
import com.hgtv.star.core.RankBoard
import com.hgtv.star.core.Series
import com.hgtv.star.core.content.platform.rankingToJson
import com.hgtv.star.shared.content.ContentService
import com.hgtv.star.shared.content.RankTab

interface RankBackend {
    fun rankTabs(sourceId: String): List<RankTab>
    fun fetchRank(
        sourceId: String,
        rankId: String,
        page: Int,
        pageSize: Int,
        extras: Map<String, String>,
    ): CatalogPage
    fun loadCachedRank(board: RankTab): CatalogPage?
    fun saveCachedRank(board: RankTab, page: CatalogPage)
    fun filterVisible(page: CatalogPage): CatalogPage
}

class ServiceRankBackend(
    private val hiddenProvider: () -> Set<String> = { emptySet() },
    private val legacyCached: (RankBoard) -> CatalogPage? = { null },
    private val legacySaver: (RankBoard, CatalogPage) -> Unit = { _, _ -> },
) : RankBackend {
    override fun rankTabs(sourceId: String): List<RankTab> = ContentService.rankTabs(sourceId)

    override fun fetchRank(
        sourceId: String,
        rankId: String,
        page: Int,
        pageSize: Int,
        extras: Map<String, String>,
    ): CatalogPage = ContentService.rank(
        sourceId = sourceId,
        rankId = rankId,
        page = page,
        pageSize = pageSize,
        extras = extras,
    )

    override fun loadCachedRank(board: RankTab): CatalogPage? {
        CatalogPageCache.loadRank(board.id, board.sourceId)?.let { return it }
        if (board.sourceId != Series.PLATFORM_HONGGUO) return null
        val legacy = RankBoard.entries.firstOrNull { it.storedValue == board.id } ?: return null
        return legacyCached(legacy)
    }

    override fun saveCachedRank(board: RankTab, page: CatalogPage) {
        if (page.items.isEmpty()) return
        CatalogPageCache.saveRank(board.id, page, board.sourceId)
        if (board.sourceId == Series.PLATFORM_HONGGUO) {
            RankBoard.entries.firstOrNull { it.storedValue == board.id }?.let { legacy ->
                legacySaver(legacy, page)
            }
        }
    }

    override fun filterVisible(page: CatalogPage): CatalogPage =
        CatalogFilter.visible(page, hiddenProvider())
}

/**
 * 榜单页共享状态仓库（TV / 手机共用）。
 *
 * 统一榜单参数（ranking 续页游标）、首屏持久化缓存读写与隐藏剧过滤规则。
 */
class RankStore(
    private val backend: RankBackend = ServiceRankBackend(),
    private val rankingSerializer: (ComicRanking) -> String = ::rankingToJson,
) {
    fun cachedPage(board: RankTab): CatalogPage? {
        val cached = backend.loadCachedRank(board) ?: return null
        val visible = backend.filterVisible(cached)
        return visible.takeIf { it.items.isNotEmpty() }
    }

    fun fetchPage(
        board: RankTab,
        page: Int,
        previousRanking: ComicRanking? = null,
        pageSize: Int = RANK_PAGE_SIZE,
    ): CatalogPage {
        val extras = previousRanking?.let {
            mapOf("hgtv.ranking" to rankingSerializer(it))
        }.orEmpty()
        val fetched = backend.fetchRank(
            sourceId = board.sourceId,
            rankId = board.id,
            page = page,
            pageSize = pageSize,
            extras = extras,
        )
        val visible = backend.filterVisible(fetched)
        if (page == 1 && visible.items.isNotEmpty()) {
            backend.saveCachedRank(board, visible)
        }
        return visible
    }
}
