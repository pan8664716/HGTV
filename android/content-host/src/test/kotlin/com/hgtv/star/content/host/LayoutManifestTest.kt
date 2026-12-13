// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.host

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** layout.json 安装期校验的边界（docs/壳布局声明协议-JSON方案.md 第八节）。 */
class LayoutManifestTest {

    private fun manifest(platform: String = "hongguo", navigation: String = """[{"key":"recommend"}]""") =
        """{"schemaVersion":1,"platform":"$platform","navigation":$navigation}"""

    @Test
    fun `valid manifest passes`() {
        val error = StringBuilder()
        val valid = LayoutManifest.validate(manifest(), "hongguo", error)
        assertNotNull(valid)
        assertEquals(1, valid!!.schemaVersion)
        assertTrue(error.isEmpty())
    }

    @Test
    fun `null or empty fails`() {
        assertNull(LayoutManifest.validate(null, "hongguo"))
        assertNull(LayoutManifest.validate("", "hongguo"))
    }

    @Test
    fun `oversize fails`() {
        val big = manifest().padEnd(LayoutManifest.MAX_BYTES + 1, ' ')
        val error = StringBuilder()
        assertNull(LayoutManifest.validate(big, "hongguo", error))
        assertTrue(error.contains("过大"))
    }

    @Test
    fun `broken json fails`() {
        val error = StringBuilder()
        assertNull(LayoutManifest.validate("{not-json", "hongguo", error))
        assertTrue(error.contains("不是合法 JSON"))
    }

    @Test
    fun `unsupported schema version fails`() {
        val raw = """{"schemaVersion":2,"platform":"hongguo","navigation":[]}"""
        val error = StringBuilder()
        assertNull(LayoutManifest.validate(raw, "hongguo", error))
        assertTrue(error.contains("schemaVersion 不支持"))
    }

    @Test
    fun `platform mismatch fails`() {
        val error = StringBuilder()
        assertNull(LayoutManifest.validate(manifest(platform = "huangguo"), "hongguo", error))
        assertTrue(error.contains("不一致"))
    }

    @Test
    fun `missing or empty navigation fails`() {
        val error = StringBuilder()
        assertNull(LayoutManifest.validate(manifest(navigation = "[]"), "hongguo", error))
        assertTrue(error.contains("navigation"))
    }

    @Test
    fun `over-deep nesting fails`() {
        // 12 层以内放行；13 层以上拒绝。构造 14 层深度。
        var inner = """{"leaf":1}"""
        repeat(14) { inner = """{"n":$inner}""" }
        val raw = """{"schemaVersion":1,"platform":"hongguo","navigation":[{"key":"a","sections":[]}],"deep":$inner}"""
        assertNull(LayoutManifest.validate(raw, "hongguo"))
    }
}
