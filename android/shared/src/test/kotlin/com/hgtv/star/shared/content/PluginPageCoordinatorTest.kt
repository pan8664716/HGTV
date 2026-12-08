// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.content

import com.hgtv.star.content.api.MediaCard
import com.hgtv.star.content.api.PageAction
import com.hgtv.star.content.api.PageActionResult
import com.hgtv.star.content.api.PageBlock
import com.hgtv.star.content.api.PageChip
import com.hgtv.star.content.api.PageDescriptor
import com.hgtv.star.content.api.PageRequest
import com.hgtv.star.content.api.PageSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginPageCoordinatorTest {
    private val fakeBackend = object : PluginPageBackend {
        override fun listPages(platformId: String): List<PageDescriptor> = listOf(
            PageDescriptor("z-late", "专题合集", "VIP精选", "star", PageDescriptor.MOUNT_MINE_SHORTCUT, 20, PageDescriptor.FORM_ALL),
            PageDescriptor("a-tv-only", "TV专区", "", "tv", PageDescriptor.MOUNT_MINE_SHORTCUT, 5, PageDescriptor.FORM_TV),
            PageDescriptor("a-phone-only", "手机专区", "", "phone", PageDescriptor.MOUNT_NAV_TAB, 1, PageDescriptor.FORM_PHONE),
            PageDescriptor("", "无效空白页", "", "", PageDescriptor.MOUNT_MINE_SHORTCUT, 0, PageDescriptor.FORM_ALL),
        )

        override fun loadPage(platformId: String, request: PageRequest): PageSchema = PageSchema(
            request.pageId(),
            "专题合集",
            "精选内容",
            listOf(
                PageBlock.builder(PageBlock.KIND_CHIPS, "tabs")
                    .chips(listOf(
                        PageChip("hot", "最热", true, PageAction.openPage("z-late", "专题", mapOf("sort" to "hot"))),
                        PageChip("", "无效", false, null),
                    ))
                    .build(),
                PageBlock.builder(PageBlock.KIND_GRID, "cards")
                    .title("热播榜")
                    .columns(3)
                    .cards(listOf(
                        MediaCard.builder().id("s1").platformId(platformId).title("第一部").build(),
                    ))
                    .build(),
                PageBlock.builder("unknown_kind", "bad").title("ignored").build(),
            ),
            true,
            "cursor-2",
        )

        override fun executeAction(platformId: String, action: PageAction): PageActionResult =
            if (action.targetId() == "check_in") {
                PageActionResult.ok("签到成功", true)
            } else {
                PageActionResult.navigate("next-page", "下一页", mapOf("from" to action.targetId()), "跳转")
            }

        override fun detailBlocks(platformId: String, mediaId: String): List<PageBlock> = listOf(
            PageBlock.builder(PageBlock.KIND_TEXT_CARD, "cast")
                .title("主创阵容")
                .body("领衔主演：测试演员")
                .badge("独家")
                .build(),
        )
    }

    private val coordinator = PluginPageCoordinator(fakeBackend)

    @Test
    fun filtersMountedPagesByFormAndSortsByOrder() {
        val tvPages = coordinator.mountedPages("demo", forTv = true)
        assertEquals(listOf("a-tv-only", "z-late"), tvPages.map { it.id })

        val phoneNavPages = coordinator.mountedPages("demo", forTv = false, mountTarget = PageDescriptor.MOUNT_NAV_TAB)
        assertEquals(listOf("a-phone-only"), phoneNavPages.map { it.id })
    }

    @Test
    fun mapsPageSchemaAndDetailExtensionsWhileFilteringInvalidBlocks() {
        val page = coordinator.loadPage("demo", "z-late", PageRequest.FORM_PHONE_PORTRAIT)
        assertNotNull(page)
        assertEquals(2, page!!.blocks.size)
        assertTrue(page.blocks[0] is PluginBlockSpec.Chips)
        val grid = page.blocks[1] as PluginBlockSpec.Grid
        assertEquals("s1", grid.cards.single().id)
        assertEquals("demo", grid.cards.single().platformId)

        val detailExt = coordinator.detailExtensions("demo", "s1")
        assertEquals(1, detailExt.size)
        val text = detailExt.single() as PluginBlockSpec.TextCard
        assertEquals("主创阵容", text.title)
    }

    @Test
    fun dispatchesCommandAndNavigationActions() {
        val cmd = coordinator.dispatchAction(
            "demo",
            PluginActionSpec(PageAction.TYPE_RUN_COMMAND, "check_in", "签到"),
        )
        assertEquals(PluginActionOutcome.CommandCompleted("签到成功", reloadPage = true), cmd)

        val nav = coordinator.dispatchAction(
            "demo",
            PluginActionSpec(PageAction.TYPE_RUN_COMMAND, "go", "跳转"),
        )
        assertTrue(nav is PluginActionOutcome.OpenPage)
        assertEquals("next-page", (nav as PluginActionOutcome.OpenPage).pageId)
    }
}
