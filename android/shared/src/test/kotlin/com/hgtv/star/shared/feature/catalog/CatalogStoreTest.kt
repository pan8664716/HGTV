// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.feature.catalog

import com.hgtv.star.core.CatalogPage
import com.hgtv.star.core.CategoryFilterOption
import com.hgtv.star.core.CategoryFilterRow
import com.hgtv.star.core.CategoryPanel
import com.hgtv.star.core.CategorySelection
import com.hgtv.star.core.Series
import com.hgtv.star.shared.content.CatalogTabInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class CatalogStoreTest {
    @Test
    fun selectsTabLoadsPanelAndFiltersHiddenSeries() = runBlocking {
        var panelSaves = 0
        var pageSaves = 0
        val backend = object : CatalogBackend {
            override fun activeSourceId(): String = "demo"
            override fun catalogTabs(sourceId: String) = listOf(
                CatalogTabInfo("tab-a", "古风", "tab-a", sourceId),
                CatalogTabInfo("tab-b", "都市", "tab-b", sourceId),
            )
            override fun supportsFilters(sourceId: String): Boolean = true
            override fun cachedPanel(genre: String?, sourceId: String): CategoryPanel? = null
            override fun savePanel(genre: String?, panel: CategoryPanel, sourceId: String) { panelSaves++ }
            override fun loadFilters(sourceId: String, catalogId: String) = CategoryPanel(
                rows = listOf(CategoryFilterRow(CategorySelection.TYPE_THEME, "主题", listOf(CategoryFilterOption("1", "穿越")))),
            )
            override fun cachedPage(selection: CategorySelection, sourceId: String): CatalogPage? = null
            override fun savePage(selection: CategorySelection, page: CatalogPage, sourceId: String) { pageSaves++ }
            override fun fetchPage(sourceId: String, selection: CategorySelection, page: Int, cursor: String) =
                CatalogPage(
                    items = listOf(
                        Series("visible-1", "保留剧", platformId = sourceId),
                        Series("hidden-1", "隐藏剧", platformId = sourceId),
                    ),
                    hasMore = false,
                )
            override fun filterVisible(page: CatalogPage): CatalogPage =
                page.copy(items = page.items.filter { it.id != "hidden-1" })
        }

        val store = CatalogStore(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), backend, Dispatchers.Unconfined)
        assertEquals(2, store.state.value.tabs.size)
        store.selectTab(1)

        assertEquals(1, store.state.value.selectedTabIndex)
        assertEquals("tab-b", store.state.value.selection.genre)
        assertNotNull(store.state.value.panel)
        assertEquals(listOf("visible-1"), store.state.value.currentPage?.items?.map { it.id })
        assertEquals(1, panelSaves)
        assertEquals(1, pageSaves)
    }
}
