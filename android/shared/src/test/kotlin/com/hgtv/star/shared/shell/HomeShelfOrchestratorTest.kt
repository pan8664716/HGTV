// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 首页编排纯函数（协议文档 §4.5）。 */
class HomeShelfOrchestratorTest {

    private fun homeSection(id: String, shelfId: String) = ManifestSection(
        id = id,
        type = "rail",
        source = ManifestSource(type = "home", params = mapOf("shelfId" to shelfId)),
    )

    private fun home(local: List<String>, shelves: List<ManifestSection>) = ManifestHome(
        localColumns = local,
        shelves = shelves,
    )

    @Test
    fun `no home section is passthrough`() {
        val order = HomeShelfOrchestrator.localOrder(null, listOf("history", "favorites", "later"))
        assertTrue(order.passthrough)
        assertEquals(listOf("history", "favorites", "later"), order.keys)
    }

    @Test
    fun `local columns reorder by declaration`() {
        val order = HomeShelfOrchestrator.localOrder(
            home(listOf("favorites", "history", "later"), emptyList()),
            listOf("history", "favorites", "later"),
        )
        assertFalse(order.passthrough)
        assertEquals(listOf("favorites", "history", "later"), order.keys)
    }

    @Test
    fun `empty local columns hides all`() {
        val order = HomeShelfOrchestrator.localOrder(
            home(emptyList(), emptyList()),
            listOf("history"),
        )
        assertFalse(order.passthrough)
        assertTrue(order.keys.isEmpty())
    }

    @Test
    fun `unknown declared keys ignored`() {
        val order = HomeShelfOrchestrator.localOrder(
            home(listOf("favorites", "ghost"), emptyList()),
            listOf("history", "favorites", "later"),
        )
        assertEquals(listOf("favorites"), order.keys)
    }

    @Test
    fun `generic shelves reordered by declared shelfId`() {
        val home = home(emptyList(), listOf(homeSection("a", "rank-week"), homeSection("b", "rank-month")))
        val result = HomeShelfOrchestrator.genericOrder(home, listOf("rank-month", "rank-week", "hot"))
        assertEquals(listOf("rank-week", "rank-month", "hot"), result)
    }

    @Test
    fun `undeclared generic shelves appended not dropped`() {
        val home = home(emptyList(), listOf(homeSection("a", "hot")))
        val result = HomeShelfOrchestrator.genericOrder(home, listOf("rank-week", "hot", "later-shelf"))
        assertEquals(listOf("hot", "rank-week", "later-shelf"), result)
    }

    @Test
    fun `no declared home sources is passthrough`() {
        val home = home(
            listOf("history"),
            listOf(ManifestSection(id = "banner", type = "banner", source = ManifestSource(type = "plugin", pageId = "b"))),
        )
        val result = HomeShelfOrchestrator.genericOrder(home, listOf("a", "b"))
        assertEquals(listOf("a", "b"), result)
    }
}
