// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.shell

import com.hgtv.star.core.shell.ShellEntryOverride
import com.hgtv.star.core.shell.ShellForm
import com.hgtv.star.core.shell.ShellLayoutLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 合并语义矩阵（协议文档 §七，全部有单测钉住）。 */
class ShellLayoutComposerTest {

    /** 可控取值上下文。 */
    private class FakeContext(
        private val capabilities: Set<String> = emptySet(),
        private val settings: Map<String, String> = emptyMap(),
        private val mode: String = "single",
        private val form: String = "tv",
    ) : ShellConditionContext {
        override fun capability(name: String) = name in capabilities
        override fun setting(key: String) = settings[key]
        override fun mode() = mode
        override fun form() = form
    }

    private fun manifest(navigation: String, extra: String = "") = ShellLayoutManifestLoader.parse(
        """{"schemaVersion":1,"platform":"hongguo"$extra,"navigation":$navigation}""",
        "hongguo",
    ).model ?: error("测试清单必须可解析")

    @Test
    fun `no manifest falls back to built-in pages with user overrides`() {
        val layer = ShellLayoutLayer(entries = mapOf("search" to ShellEntryOverride(title = "找片")))
        val shell = ShellLayoutComposer.compose(null, ShellForm.TV, listOf(layer), FakeContext())
        val keys = shell.pages.map { it.key }
        assertTrue("search" in keys)
        assertTrue("settings" in keys)
        assertEquals("找片", shell.pages.first { it.key == "search" }.title)
        assertTrue(shell.pages.all { it.builtIn })
    }

    @Test
    fun `manifest defines page set and order`() {
        val model = manifest(navigation = """
            [{"key":"category","title":"分类"},
             {"key":"rank","title":"榜单","order":0},
             {"key":"plugin:topic","title":"专题","mount":"nav_tab"}]
        """.trimIndent())
        val shell = ShellLayoutComposer.compose(model, ShellForm.TV, emptyList(), FakeContext())
        // order 语义与 ShellLayoutResolver 对齐：缺省 = 数组下标，同值按下标稳定
        assertEquals(listOf("category", "rank", "plugin:topic"), shell.pages.map { it.key })
        val topic = shell.pages[2]
        assertFalse(topic.builtIn)
        assertTrue(topic.isPluginPage)
        assertEquals("专题", topic.title)
    }

    @Test
    fun `user override beats manifest title order and visible`() {
        val model = manifest(navigation = """
            [{"key":"category","title":"分类","visible":true},
             {"key":"rank","title":"榜单"}]
        """.trimIndent())
        val layer = ShellLayoutLayer(
            entries = mapOf(
                "category" to ShellEntryOverride(title = "找剧", order = 0, visible = false),
                "rank" to ShellEntryOverride(order = 1),
            )
        )
        val shell = ShellLayoutComposer.compose(model, ShellForm.TV, listOf(layer), FakeContext())
        assertEquals(listOf("category", "rank"), shell.pages.map { it.key })
        assertEquals("找剧", shell.pages[0].title)
        assertFalse(shell.pages[0].visible)
        assertEquals("榜单", shell.pages[1].title)
    }

    @Test
    fun `later user layer wins`() {
        val model = manifest(navigation = """[{"key":"category","title":"分类"}]""")
        val layers = listOf(
            ShellLayoutLayer(entries = mapOf("category" to ShellEntryOverride(title = "第一层"))),
            ShellLayoutLayer(entries = mapOf("category" to ShellEntryOverride(title = "第二层"))),
        )
        val shell = ShellLayoutComposer.compose(model, ShellForm.TV, layers, FakeContext())
        assertEquals("第二层", shell.pages[0].title)
    }

    @Test
    fun `locked settings entry ignores visible false`() {
        val model = manifest(navigation = """[{"key":"settings","title":"设置","visible":false}]""")
        val layer = ShellLayoutLayer(entries = mapOf("settings" to ShellEntryOverride(visible = false)))
        val shell = ShellLayoutComposer.compose(model, ShellForm.TV, listOf(layer), FakeContext())
        val settings = shell.pages.first { it.key == "settings" }
        assertTrue(settings.visible)
        assertEquals("设置", settings.title)
    }

    @Test
    fun `page filtered by forms`() {
        val model = manifest(navigation = """
            [{"key":"plugin:phone-only","title":"手机专区","forms":["phone_portrait"]},
             {"key":"plugin:tv-only","title":"TV专区","forms":["tv"]}]
        """.trimIndent())
        val tvShell = ShellLayoutComposer.compose(model, ShellForm.TV, emptyList(), FakeContext())
        assertEquals(listOf("plugin:tv-only"), tvShell.pages.map { it.key })
        val phoneShell = ShellLayoutComposer.compose(model, ShellForm.PHONE_PORTRAIT, emptyList(), FakeContext())
        assertEquals(listOf("plugin:phone-only"), phoneShell.pages.map { it.key })
    }

    @Test
    fun `capability condition hides page when missing`() {
        val model = manifest(navigation = """
            [{"key":"search","visibleWhen":{"capability":"search"}},
             {"key":"rank","visibleWhen":{"capability":"rank"}}]
        """.trimIndent())
        val shell = ShellLayoutComposer.compose(model, ShellForm.TV, emptyList(), FakeContext(capabilities = setOf("rank")))
        assertEquals(listOf("rank"), shell.pages.filter { it.visible }.map { it.key })
    }

    @Test
    fun `setting unknown value treated as visible`() {
        val model = manifest(navigation = """[{"key":"rank","visibleWhen":{"setting":"recommend.horizontal","equals":false}}]""")
        val shell = ShellLayoutComposer.compose(model, ShellForm.TV, emptyList(), FakeContext(settings = emptyMap()))
        assertTrue(shell.pages[0].visible)
        val withSetting = ShellLayoutComposer.compose(
            model, ShellForm.TV, emptyList(),
            FakeContext(settings = mapOf("recommend.horizontal" to "false")),
        )
        assertTrue(withSetting.pages[0].visible)
        val off = ShellLayoutComposer.compose(
            model, ShellForm.TV, emptyList(),
            FakeContext(settings = mapOf("recommend.horizontal" to "true")),
        )
        assertFalse(off.pages[0].visible)
    }

    @Test
    fun `condition error treated as visible`() {
        val model = manifest(navigation = """[{"key":"rank","visibleWhen":{"capability":"boom"}}]""")
        val context = object : ShellConditionContext {
            override fun capability(name: String): Boolean = throw IllegalStateException("坏实现")
            override fun setting(key: String): String? = throw IllegalStateException("坏实现")
            override fun mode(): String = throw IllegalStateException("坏实现")
            override fun form(): String = throw IllegalStateException("坏实现")
        }
        val shell = ShellLayoutComposer.compose(model, ShellForm.TV, emptyList(), context)
        assertTrue(shell.pages[0].visible)
    }

    @Test
    fun `tabs and sections respect conditions`() {
        val model = manifest(navigation = """
            [{"key":"category","tabs":[
                {"key":"movie","source":{"type":"catalog"},"visibleWhen":{"capability":"catalog"}},
                {"key":"lost","source":{"type":"catalog"},"visibleWhen":{"capability":"nope"}}
             ],
             "sections":[
                {"id":"hot","type":"rail","source":{"type":"home"}},
                {"id":"gone","type":"grid","source":{"type":"home"},"visibleWhen":{"capability":"nope"}}
             ]}]
        """.trimIndent())
        val shell = ShellLayoutComposer.compose(model, ShellForm.TV, emptyList(), FakeContext(capabilities = setOf("catalog")))
        val page = shell.pages[0]
        assertEquals(listOf("movie"), page.tabs.map { it.key })
        assertEquals(listOf("hot"), page.sections.map { it.id })
    }

    @Test
    fun `theme accent passes through`() {
        val model = manifest(navigation = """[{"key":"rank"}]""", extra = ""","theme":{"accent":"#00AE83"}""")
        val shell = ShellLayoutComposer.compose(model, ShellForm.TV, emptyList(), FakeContext())
        assertEquals("#00AE83", shell.themeAccent)
    }

    @Test
    fun `phone mine entry is locked too`() {
        val model = manifest(navigation = """[{"key":"mine","title":"我的","visible":false}]""")
        val shell = ShellLayoutComposer.compose(model, ShellForm.PHONE_PORTRAIT, emptyList(), FakeContext(form = "phone_portrait"))
        assertTrue(shell.pages.first { it.key == "mine" }.visible)
    }
}
