// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.shell

import android.content.Context
import com.hgtv.star.core.shell.ShellForm
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 运行时门面：从插件版本目录读 layout.json → 编排 → 插件页提取。
 * 无清单时回退内置布局（零行为差异）。
 */
@RunWith(RobolectricTestRunner::class)
class ShellLayoutRuntimeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        ShellLayoutRuntime.invalidate()
        PluginStoreTestSupport.clearAll(context)
    }

    private fun fakePlugin(id: String, layoutJson: String?) {
        val dir = java.io.File(context.filesDir, "content-plugins/$id/1.0.0")
        dir.mkdirs()
        java.io.File(dir, "plugin.json").writeText(
            """{"id":"$id","name":"$id","version":"1.0.0","versionCode":1,
               "apiVersion":1,"entryClass":"x.y.Z","minSdk":19}"""
        )
        java.io.File(dir, "classes.dex").writeBytes(byteArrayOf(0x64, 0x65, 0x78))
        layoutJson?.let { java.io.File(dir, "layout.json").writeText(it) }
    }

    @Test
    fun `no plugin falls back to built-in layout`() {
        val shell = ShellLayoutRuntime.composedShell(context, ShellForm.TV, emptyList(), "demo")
        val keys = shell.pages.map { it.key }
        assertTrue("search" in keys)
        assertTrue("settings" in keys)
        assertTrue(shell.pages.all { it.builtIn })
        assertTrue(ShellLayoutRuntime.pluginPages(context, ShellForm.TV, "nav_tab", "demo").isEmpty())
    }

    @Test
    fun `plugin pages extracted by mount and order`() {
        fakePlugin(
            "demo",
            """
            {"schemaVersion":1,"platform":"demo","navigation":[
                {"key":"category","title":"分类"},
                {"key":"plugin:topics","title":"专题","mount":"nav_tab","order":1},
                {"key":"plugin:weekly","title":"每周上新","mount":"mine_shortcut"},
                {"key":"plugin:hidden","title":"隐藏页","mount":"nav_tab","visible":false}
            ]}
            """.trimIndent(),
        )
        val shell = ShellLayoutRuntime.composedShell(context, ShellForm.TV, emptyList(), "demo")
        // 清单页替换内置页集合；mount 是提取期过滤，组合壳包含全部清单页。
        assertEquals(
            listOf("category", "plugin:topics", "plugin:weekly"),
            shell.pages.filter { it.visible }.map { it.key },
        )
        val navPages = ShellLayoutRuntime.pluginPages(context, ShellForm.TV, "nav_tab", "demo")
        assertEquals(1, navPages.size)
        assertEquals("topics", navPages[0].pageId)
        assertEquals("demo", navPages[0].platformId)
        assertEquals("专题", navPages[0].title)
        val mine = ShellLayoutRuntime.pluginPages(context, ShellForm.TV, "mine_shortcut", "demo")
        assertEquals("weekly", mine[0].pageId)
    }

    @Test
    fun `broken manifest falls back to built-in then caches last good`() {
        fakePlugin("demo", "{broken")
        val shell = ShellLayoutRuntime.composedShell(context, ShellForm.TV, emptyList(), "demo")
        assertTrue(shell.pages.all { it.builtIn })
        // 修复清单后重算（versionCode 变化触发缓存失效）。
        fakePlugin("demo", """{"schemaVersion":1,"platform":"demo","navigation":[{"key":"plugin:ok","title":"OK","mount":"nav_tab"}]}""")
        val dir = java.io.File(context.filesDir, "content-plugins/demo")
        java.io.File(dir, "1.0.0/plugin.json").writeText(
            """{"id":"demo","name":"demo","version":"1.0.1","versionCode":2,
               "apiVersion":1,"entryClass":"x.y.Z","minSdk":19}"""
        )
        java.io.File(dir, "1.0.1").mkdirs()
        java.io.File(dir, "1.0.1/plugin.json").writeText(
            """{"id":"demo","name":"demo","version":"1.0.1","versionCode":2,
               "apiVersion":1,"entryClass":"x.y.Z","minSdk":19}"""
        )
        java.io.File(dir, "1.0.1/classes.dex").writeBytes(byteArrayOf(0x64))
        java.io.File(dir, "1.0.1/layout.json").writeText(
            """{"schemaVersion":1,"platform":"demo","navigation":[{"key":"plugin:ok","title":"OK","mount":"nav_tab"}]}"""
        )
        ShellLayoutRuntime.invalidate()
        val pages = ShellLayoutRuntime.pluginPages(context, ShellForm.TV, "nav_tab", "demo")
        assertEquals("ok", pages.firstOrNull()?.pageId)
    }

    @Test
    fun `user layer overrides manifest title`() {
        fakePlugin(
            "demo",
            """{"schemaVersion":1,"platform":"demo","navigation":[{"key":"plugin:topics","title":"专题","mount":"nav_tab"}]}""",
        )
        ShellLayoutRuntime.composedShell(
            context, ShellForm.TV,
            listOf(
                com.hgtv.star.core.shell.ShellLayoutLayer(
                    entries = mapOf("plugin:topics" to com.hgtv.star.core.shell.ShellEntryOverride(title = "精选专题"))
                )
            ),
            "demo",
        )
        val layers = listOf(
            com.hgtv.star.core.shell.ShellLayoutLayer(
                entries = mapOf("plugin:topics" to com.hgtv.star.core.shell.ShellEntryOverride(title = "精选专题"))
            )
        )
        val pages = ShellLayoutRuntime.pluginPages(context, ShellForm.TV, "nav_tab", "demo", layers)
        assertEquals("精选专题", pages[0].title)
    }
}

/** 测试辅助：清空 PluginStore 目录（避免用例间串台）。 */
object PluginStoreTestSupport {
    fun clearAll(context: Context) {
        java.io.File(context.filesDir, "content-plugins").deleteRecursively()
    }
}
