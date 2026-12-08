// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.feature.rank

import com.hgtv.star.core.CatalogPage
import com.hgtv.star.core.ComicRanking
import com.hgtv.star.core.RANK_PAGE_SIZE
import com.hgtv.star.core.Series
import com.hgtv.star.shared.content.RankTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RankStoreTest {
    @Test
    fun savesFirstPageToCacheFiltersHiddenAndPassesRankingCursor() {
        var savedBoard: String? = null
        var capturedExtras: Map<String, String> = emptyMap()
        val backend = object : RankBackend {
            override fun rankTabs(sourceId: String) = listOf(RankTab("hot", "热播", "", sourceId))
            override fun fetchRank(
                sourceId: String,
                rankId: String,
                page: Int,
                pageSize: Int,
                extras: Map<String, String>,
            ): CatalogPage {
                capturedExtras = extras
                return CatalogPage(
                    items = listOf(
                        Series("s1", "第一名", platformId = sourceId),
                        Series("blocked", "黑名单", platformId = sourceId),
                    ),
                    hasMore = true,
                    ranking = ComicRanking(emptyMap(), 2, "刚刚更新"),
                )
            }
            override fun loadCachedRank(board: RankTab): CatalogPage? = null
            override fun saveCachedRank(board: RankTab, page: CatalogPage) {
                savedBoard = board.id
            }
            override fun filterVisible(page: CatalogPage): CatalogPage =
                page.copy(items = page.items.filter { it.id != "blocked" })
        }

        val store = RankStore(backend) { "cursor:${it.updatedText}" }
        val board = RankTab("hot", "热播", "", "demo")
        assertNull(store.cachedPage(board))

        val page1 = store.fetchPage(board, page = 1, pageSize = RANK_PAGE_SIZE)
        assertEquals(listOf("s1"), page1.items.map { it.id })
        assertEquals("hot", savedBoard)
        assertTrue(capturedExtras.isEmpty())

        savedBoard = null
        store.fetchPage(board, page = 2, previousRanking = page1.ranking, pageSize = RANK_PAGE_SIZE)
        assertNull(savedBoard)
        assertTrue(capturedExtras.containsKey("hgtv.ranking"))
    }
}
