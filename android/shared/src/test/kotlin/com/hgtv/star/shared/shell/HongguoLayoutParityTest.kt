// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.shell

import com.hgtv.star.core.shell.ShellForm
import com.hgtv.star.core.shell.ShellLayouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * hongguo 清单基线测试。
 *
 * * **TV**：清单与内置出厂布局逐项相等（parity 红线——TV 用户零行为差异）。
 * * **Phone**：清单声明的是产品目标结构（首页 / 分类 / 榜单 / 我的），
 *   分类页四个 tab（推荐｜漫剧｜AI｜真人）、我的页四个 tab（历史｜收藏｜预约｜稍后看）、
 *   首页五个剧架（历史｜收藏｜追剧｜推荐｜热播）。与内置布局**有意不同**，
 *   这里钉住目标结构，防止清单被意外改坏。
 *
 * 插件包里的 layout.json（content-plugin-hongguo/src/main/resources/layout.json）
 * 与这里的 fixture 内容一致；改插件清单必须同步改 fixture 并重跑。
 */
class HongguoLayoutParityTest {

    /** 与 content-plugin-hongguo/src/main/resources/layout.json 保持一致。 */
    private val fixture = """
        {
          "schemaVersion": 1,
          "platform": "hongguo",
          "navigation": [
            { "key": "search", "title": "搜索", "forms": ["tv"] },
            { "key": "home", "title": "首页", "forms": ["phone_portrait", "phone_landscape"] },
            { "key": "category", "title": "分类", "tabs": [
              { "key": "recommend", "title": "推荐", "source": { "type": "catalog", "params": { "catalogId": "recommend" } } },
              { "key": "comic", "title": "漫剧", "source": { "type": "catalog", "params": { "catalogId": "comic_series" } } },
              { "key": "ai", "title": "AI", "source": { "type": "catalog", "params": { "catalogId": "ai_series" } } },
              { "key": "real", "title": "真人", "source": { "type": "catalog", "params": { "catalogId": "short_play" } } }
            ] },
            { "key": "rank", "title": "榜单" },
            { "key": "settings", "title": "设置", "forms": ["tv"] },
            { "key": "profile", "title": "我的", "forms": ["tv"] },
            { "key": "mine", "title": "我的", "forms": ["phone_portrait", "phone_landscape"], "tabs": [
              { "key": "history", "title": "历史", "source": { "type": "local", "params": { "column": "history" } } },
              { "key": "favorites", "title": "收藏", "source": { "type": "local", "params": { "column": "favorites" } } },
              { "key": "reserves", "title": "预约", "source": { "type": "local", "params": { "column": "reserves" } } },
              { "key": "later", "title": "稍后看", "source": { "type": "local", "params": { "column": "later" } } }
            ] }
          ],
          "home": {
            "shelves": [
              { "id": "home-history", "type": "rail", "title": "历史", "source": { "type": "local", "params": { "column": "history" } } },
              { "id": "home-favorites", "type": "rail", "title": "收藏", "source": { "type": "local", "params": { "column": "favorites" } } },
              { "id": "home-chase", "type": "rail", "title": "追剧", "source": { "type": "local", "params": { "column": "reserves" } } },
              { "id": "home-recommend", "type": "rail", "title": "推荐", "source": { "type": "home", "params": { "shelfId": "recommend" } } },
              { "id": "home-hot", "type": "rail", "title": "热播", "source": { "type": "home", "params": { "shelfId": "hot" } } }
            ]
          }
        }
    """.trimIndent()

    private fun composed(form: ShellForm) = ShellLayoutComposer.compose(
        ShellLayoutManifestLoader.parse(fixture, "hongguo").model ?: error("fixture 必须可解析"),
        form,
        emptyList(),
        PassthroughContext,
    )

    private val model by lazy {
        ShellLayoutManifestLoader.parse(fixture, "hongguo").model ?: error("fixture 必须可解析")
    }

    @Test
    fun `tv parity - pages keys and titles`() {
        val base = ShellLayouts.base(ShellForm.TV).pages
        val composed = composed(ShellForm.TV).pages
        assertEquals(base.map { it.key }, composed.map { it.key })
        assertEquals(base.map { it.title }, composed.map { it.title })
        assertTrue(composed.all { it.builtIn })
    }

    @Test
    fun `phone nav - home first then category rank mine`() {
        val pages = composed(ShellForm.PHONE_PORTRAIT).pages
        assertEquals(listOf("home", "category", "rank", "mine"), pages.map { it.key })
        assertEquals(listOf("首页", "分类", "榜单", "我的"), pages.map { it.title })
    }

    @Test
    fun `category tabs - four genres in declared order`() {
        val page = composed(ShellForm.PHONE_PORTRAIT).pages.first { it.key == "category" }
        assertEquals(listOf("推荐", "漫剧", "AI", "真人"), page.tabs.map { it.title })
        val catalogIds = model.navigation.first { it.key == "category" }
            .tabs.map { it.source.params["catalogId"] }
        assertEquals(listOf("recommend", "comic_series", "ai_series", "short_play"), catalogIds)
    }

    @Test
    fun `mine tabs - history favorites reserves later`() {
        val page = composed(ShellForm.PHONE_PORTRAIT).pages.first { it.key == "mine" }
        assertEquals(listOf("历史", "收藏", "预约", "稍后看"), page.tabs.map { it.title })
        val columns = model.navigation.first { it.key == "mine" }
            .tabs.map { it.source.params["column"] }
        assertEquals(listOf("history", "favorites", "reserves", "later"), columns)
    }

    @Test
    fun `home shelves - five rows in declared order`() {
        val home = model.home ?: error("home 段必须存在")
        assertEquals(
            listOf("home-history", "home-favorites", "home-chase", "home-recommend", "home-hot"),
            home.shelves.map { it.id },
        )
        assertEquals(
            listOf("历史", "收藏", "追剧", "推荐", "热播"),
            home.shelves.map { it.title },
        )
        val columns = home.shelves.map { it.source?.params?.get("column") }
        assertEquals(listOf("history", "favorites", "reserves", null, null), columns)
        val shelfIds = home.shelves.map { it.source?.params?.get("shelfId") }
        assertEquals(listOf(null, null, null, "recommend", "hot"), shelfIds)
    }

    @Test
    fun `all composed pages are built-in keys`() {
        assertTrue(composed(ShellForm.TV).pages.all { it.builtIn })
        // home 是手机新页（内置 PHONE_PAGES 没有它），category/rank/mine 是内建键。
        val phone = composed(ShellForm.PHONE_PORTRAIT).pages
        assertTrue(phone.first { it.key == "home" }.let { !it.builtIn })
        assertTrue(phone.filter { it.key != "home" }.all { it.builtIn })
    }

    private object PassthroughContext : ShellConditionContext {
        override fun capability(name: String) = true
        override fun setting(key: String): String? = null
        override fun mode() = "single"
        override fun form() = "tv"
    }
}
