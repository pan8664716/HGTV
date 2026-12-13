// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.shell

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 降级链：当前 raw → lastGood 缓存 → null（内置布局兜底由 Composer 分支承担）。 */
@RunWith(RobolectricTestRunner::class)
class ShellLayoutManifestCacheTest {
    private lateinit var cache: ShellLayoutManifestCache

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        cache = ShellLayoutManifestCache(context)
        cache.clear("hongguo")
    }

    @Test
    fun `fresh success caches raw`() {
        val raw = """{"schemaVersion":1,"platform":"hongguo","navigation":[{"key":"recommend"}]}"""
        val result = cache.loadWithFallback("hongguo", raw)
        assertTrue(result.ok)
        assertTrue(result.warnings.isEmpty())
        assertEquals(raw, cache.readLastGood("hongguo"))
    }

    @Test
    fun `broken raw falls back to last good`() {
        val good = """{"schemaVersion":1,"platform":"hongguo","navigation":[{"key":"recommend","title":"推荐"}]}"""
        cache.writeLastGood("hongguo", good)
        val result = cache.loadWithFallback("hongguo", "{broken")
        val model = result.model ?: error("应回退 lastGood")
        assertEquals("推荐", model.navigation[0].title)
        assertTrue(result.warnings.any { it.contains("回退上次良好清单") })
    }

    @Test
    fun `no last good returns fresh failure`() {
        val result = cache.loadWithFallback("hongguo", "{broken")
        assertNull(result.model)
        assertTrue(result.warnings.none { it.contains("回退") })
    }

    @Test
    fun `corrupted last good clears cache`() {
        cache.writeLastGood("hongguo", "{also-broken")
        val result = cache.loadWithFallback("hongguo", "{broken")
        assertNull(result.model)
        assertNull(cache.readLastGood("hongguo"))
    }

    @Test
    fun `null raw uses last good when present`() {
        val good = """{"schemaVersion":1,"platform":"hongguo","navigation":[{"key":"rank"}]}"""
        cache.writeLastGood("hongguo", good)
        val result = cache.loadWithFallback("hongguo", null)
        assertTrue(result.ok)
        assertEquals("rank", result.model!!.navigation[0].key)
    }
}
