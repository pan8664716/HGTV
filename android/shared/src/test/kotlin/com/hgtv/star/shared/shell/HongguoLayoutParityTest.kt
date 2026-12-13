// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.shell

import com.hgtv.star.core.shell.ShellForm
import com.hgtv.star.core.shell.ShellLayouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M6 parity 红线（协议文档 §六 M6）：hongguo 首版清单必须与内置出厂布局逐项相等——
 * 页面集合、顺序、标题全同。这条测试保证「启用清单路径」对用户零行为差异。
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
            { "key": "recommend", "title": "推荐", "forms": ["phone_portrait", "phone_landscape"] },
            { "key": "category", "title": "分类" },
            { "key": "rank", "title": "榜单" },
            { "key": "settings", "title": "设置", "forms": ["tv"] },
            { "key": "profile", "title": "我的", "forms": ["tv"] },
            { "key": "mine", "title": "我的", "forms": ["phone_portrait", "phone_landscape"] }
          ]
        }
    """.trimIndent()

    private fun composed(form: ShellForm) = ShellLayoutComposer.compose(
        ShellLayoutManifestLoader.parse(fixture, "hongguo").model ?: error("fixture 必须可解析"),
        form,
        emptyList(),
        PassthroughContext,
    )

    @Test
    fun `tv parity - pages keys and titles`() {
        val base = ShellLayouts.base(ShellForm.TV).pages
        val composed = composed(ShellForm.TV).pages
        assertEquals(base.map { it.key }, composed.map { it.key })
        assertEquals(base.map { it.title }, composed.map { it.title })
    }

    @Test
    fun `phone parity - pages keys and titles`() {
        val base = ShellLayouts.base(ShellForm.PHONE_PORTRAIT).pages
        val composed = composed(ShellForm.PHONE_PORTRAIT).pages
        assertEquals(base.map { it.key }, composed.map { it.key })
        assertEquals(base.map { it.title }, composed.map { it.title })
    }

    @Test
    fun `all composed pages are built-in`() {
        assertTrue(composed(ShellForm.TV).pages.all { it.builtIn })
        assertTrue(composed(ShellForm.PHONE_PORTRAIT).pages.all { it.builtIn })
    }

    @Test
    fun `no home section keeps shelf passthrough`() {
        val model = ShellLayoutManifestLoader.parse(fixture, "hongguo").model ?: error("fixture 必须可解析")
        val order = HomeShelfOrchestrator.localOrder(model.home, listOf("history", "favorites", "later"))
        assertTrue(order.passthrough)
        assertEquals(listOf("history", "favorites", "later"), order.keys)
    }

    private object PassthroughContext : ShellConditionContext {
        override fun capability(name: String) = true
        override fun setting(key: String): String? = null
        override fun mode() = "single"
        override fun form() = "tv"
    }
}
