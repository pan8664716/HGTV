// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** layout.json 宽容解析的边界（协议文档 §四 / §八）。 */
class ShellLayoutManifestLoaderTest {

    private fun raw(
        platform: String = "hongguo",
        navigation: String = """[{"key":"recommend","title":"推荐"}]""",
        extra: String = "",
    ): String = """{"schemaVersion":1,"platform":"$platform"$extra,"navigation":$navigation}"""

    @Test
    fun `parses minimal manifest`() {
        val result = ShellLayoutManifestLoader.parse(raw(), "hongguo")
        val model = result.model ?: error("应为合法清单")
        assertEquals("hongguo", model.platform)
        assertEquals(1, model.navigation.size)
        assertEquals("recommend", model.navigation[0].key)
        assertEquals("推荐", model.navigation[0].title)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun `blank raw returns null`() {
        assertNull(ShellLayoutManifestLoader.parse(null, "hongguo").model)
        assertNull(ShellLayoutManifestLoader.parse("", "hongguo").model)
    }

    @Test
    fun `broken json fails whole manifest`() {
        val result = ShellLayoutManifestLoader.parse("{broken", "hongguo")
        assertNull(result.model)
        assertTrue(result.warnings.first().contains("不是合法 JSON"))
    }

    @Test
    fun `wrong platform fails`() {
        assertNull(ShellLayoutManifestLoader.parse(raw(platform = "huangguo"), "hongguo").model)
    }

    @Test
    fun `unsupported schema fails`() {
        val result = ShellLayoutManifestLoader.parse(
            """{"schemaVersion":9,"platform":"hongguo","navigation":[{"key":"a"}]}""",
            "hongguo",
        )
        assertNull(result.model)
    }

    @Test
    fun `bad page item is dropped others survive`() {
        val result = ShellLayoutManifestLoader.parse(
            raw(navigation = """
                [{"key":"Bad Key"},{"key":"category","title":"分类"},{"title":"无 key"}]
            """.trimIndent()),
            "hongguo",
        )
        val model = result.model ?: error("应保留合法页")
        assertEquals(1, model.navigation.size)
        assertEquals("category", model.navigation[0].key)
        assertTrue(result.warnings.any { it.contains("key 非法") })
    }

    @Test
    fun `duplicate page key keeps first`() {
        val result = ShellLayoutManifestLoader.parse(
            raw(navigation = """
                [{"key":"rank","title":"榜单"},{"key":"rank","title":"榜单2"}]
            """.trimIndent()),
            "hongguo",
        )
        val model = result.model ?: error("应保留合法页")
        assertEquals(1, model.navigation.size)
        assertEquals("榜单", model.navigation[0].title)
    }

    @Test
    fun `tab without source is dropped`() {
        val result = ShellLayoutManifestLoader.parse(
            raw(navigation = """
                [{"key":"category","tabs":[
                    {"key":"movie","source":{"type":"catalog","params":{"catalogId":"movie"}}},
                    {"key":"bad","title":"无源"}
                ]}]
            """.trimIndent()),
            "hongguo",
        )
        val model = result.model ?: error("应保留合法 tab")
        assertEquals(1, model.navigation[0].tabs.size)
        assertEquals("movie", model.navigation[0].tabs[0].key)
        assertEquals("catalog", model.navigation[0].tabs[0].source.type)
        assertEquals("movie", model.navigation[0].tabs[0].source.params["catalogId"])
    }

    @Test
    fun `duplicate section id keeps first`() {
        val result = ShellLayoutManifestLoader.parse(
            raw(navigation = """
                [{"key":"home","sections":[
                    {"id":"hot","type":"rail","source":{"type":"home"}},
                    {"id":"hot","type":"grid","source":{"type":"home"}}
                ]}]
            """.trimIndent()),
            "hongguo",
        )
        val model = result.model ?: error("应保留合法栏目")
        assertEquals(1, model.navigation[0].sections.size)
        assertEquals("rail", model.navigation[0].sections[0].type)
    }

    @Test
    fun `tabs sort by order with stable fallback`() {
        val result = ShellLayoutManifestLoader.parse(
            raw(navigation = """
                [{"key":"category","tabs":[
                    {"key":"a","source":{"type":"catalog"}},
                    {"key":"b","order":0,"source":{"type":"catalog"}},
                    {"key":"c","order":1,"source":{"type":"catalog"}},
                    {"key":"d","source":{"type":"catalog"}}
                ]}]
            """.trimIndent()),
            "hongguo",
        )
        val model = result.model ?: error("应保留全部 tab")
        // 与 ShellLayoutResolver 语义对齐：order 缺省 = 原数组下标；
        // 显式 order 与下标同值时按下标稳定排序 → a(0,0) b(0,1) c(1,2) d(3,3)
        assertEquals(listOf("a", "b", "c", "d"), model.navigation[0].tabs.map { it.key })
    }

    @Test
    fun `parses condition tree`() {
        val result = ShellLayoutManifestLoader.parse(
            raw(navigation = """
                [{"key":"search","visibleWhen":{"allOf":[
                    {"capability":"search"},
                    {"setting":"recommend.horizontal","equals":false},
                    {"mode":"single"},
                    {"form":"tv"},
                    {"not":{"capability":"danmaku"}}
                ]}}]
            """.trimIndent()),
            "hongguo",
        )
        val model = result.model ?: error("应解析条件")
        val condition = model.navigation[0].visibleWhen ?: error("条件不应为空")
        assertTrue(condition is ManifestCondition.AllOf)
        val items = (condition as ManifestCondition.AllOf).items
        assertEquals(5, items.size)
        assertEquals(ManifestCondition.Capability("search"), items[0])
        assertEquals(ManifestCondition.Setting("recommend.horizontal", "false"), items[1])
        assertEquals(ManifestCondition.Mode("single"), items[2])
        assertEquals(ManifestCondition.Form("tv"), items[3])
        assertEquals(ManifestCondition.Not(ManifestCondition.Capability("danmaku")), items[4])
    }

    @Test
    fun `unknown condition falls back to visible`() {
        val result = ShellLayoutManifestLoader.parse(
            raw(navigation = """[{"key":"rank","visibleWhen":{"magic":1}}]"""),
            "hongguo",
        )
        val model = result.model ?: error("应保留页面")
        assertNull(model.navigation[0].visibleWhen)
    }

    @Test
    fun `parses home detail player profile settings sections`() {
        val result = ShellLayoutManifestLoader.parse(
            raw(extra = ""","theme":{"accent":"#00AE83"},
                "home":{"localColumns":["history","favorites"],"shelves":[
                    {"id":"banner","type":"banner","source":{"type":"plugin","pageId":"home_banner"}}]},
                "detail":{"modules":[{"key":"episodes","visible":true,"order":0}],
                    "extensions":{"position":"bottom","source":{"type":"plugin","pageId":"detail_ext"}}},
                "player":{"menuExtras":[{"title":"换音轨","action":"run_command","targetId":"audio_track"}]},
                "profile":{"shortcuts":[{"key":"plugin:topic","title":"专题"}]},
                "settings":{"groups":[{"ref":"content","page":"content","order":0}]}""",
            navigation = """[{"key":"recommend"}]"""),
            "hongguo",
        )
        val model = result.model ?: error("应解析装饰段")
        assertEquals("#00AE83", model.themeAccent)
        assertEquals(listOf("history", "favorites"), model.home!!.localColumns)
        assertEquals("banner", model.home!!.shelves[0].id)
        assertEquals("plugin", model.home!!.shelves[0].source!!.type)
        assertEquals("home_banner", model.home!!.shelves[0].source!!.pageId)
        assertEquals("episodes", model.detail!!.modules[0].key)
        assertEquals("bottom", model.detail!!.extensionsPosition)
        assertEquals("detail_ext", model.detail!!.extensions!!.pageId)
        assertEquals("换音轨", model.player!!.menuExtras[0].title)
        assertEquals("run_command", model.player!!.menuExtras[0].actionType)
        assertEquals("plugin:topic", model.profile!!.shortcuts[0].key)
        assertEquals("content", model.settings!!.groups[0].ref)
    }

    @Test
    fun `paging and cache parse`() {
        val result = ShellLayoutManifestLoader.parse(
            raw(navigation = """
                [{"key":"category","sections":[
                    {"id":"grid","type":"paging_list","columns":4,
                     "source":{"type":"catalog"},
                     "paging":{"param":"page","pageSize":20,"loadMore":"manual"},
                     "cache":{"ttlSec":300}
                    }]
                }]"""
            ),
            "hongguo",
        )
        val model = result.model ?: error("应解析分页与缓存")
        val section = model.navigation[0].sections[0]
        assertEquals("page", section.pagingParam)
        assertEquals(20, section.pageSize)
        assertEquals("manual", section.loadMore)
        assertEquals(300, section.cacheTtlSec)
    }
}
