// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellLayoutTest {
    private val base = listOf(
        ShellEntry("a", "A"),
        ShellEntry("b", "B"),
        ShellEntry("c", "C"),
    )

    @Test
    fun `later layers win and order is applied`() {
        val global = ShellLayoutLayer(
            mapOf(
                "a" to ShellEntryOverride(title = "甲", order = 2),
                "b" to ShellEntryOverride(title = "乙"),
            )
        )
        val form = ShellLayoutLayer(mapOf("a" to ShellEntryOverride(title = "甲二", order = 0)))
        val result = ShellLayoutResolver.resolve(base, global, form)
        assertEquals(listOf("a", "b", "c"), result.map { it.key })
        assertEquals("甲二", result[0].title)
        assertEquals("乙", result[1].title)
    }

    @Test
    fun `unknown keys and blank titles are ignored`() {
        val layer = ShellLayoutLayer(
            mapOf(
                "missing" to ShellEntryOverride(title = "不存在", order = 0),
                "b" to ShellEntryOverride(title = "   "),
            )
        )
        val result = ShellLayoutResolver.resolve(base, layer)
        assertEquals(listOf("a", "b", "c"), result.map { it.key })
        assertEquals("B", result[1].title)
    }

    @Test
    fun `title is trimmed and truncated`() {
        val layer = ShellLayoutLayer(
            mapOf("a" to ShellEntryOverride(title = "  12345678901234567890  "))
        )
        val result = ShellLayoutResolver.resolve(base, layer)
        assertEquals(ShellLayoutResolver.MAX_TITLE_LENGTH, result[0].title.length)
        assertEquals("123456789012", result[0].title)
    }

    @Test
    fun `codec round trips`() {
        val layer = ShellLayoutLayer(
            mapOf(
                "a" to ShellEntryOverride(title = "甲", order = 3),
                "b" to ShellEntryOverride(order = 0),
                DetailModules.RELATED.key to ShellEntryOverride(visible = false),
            )
        )
        assertEquals(layer, ShellLayoutCodec.decode(ShellLayoutCodec.encode(layer)))
    }

    @Test
    fun `codec tolerates broken data`() {
        assertTrue(ShellLayoutCodec.decode(null).isEmpty())
        assertTrue(ShellLayoutCodec.decode("not json").isEmpty())
        assertTrue(ShellLayoutCodec.decode("""{"entries":"bad"}""").isEmpty())
    }

    @Test
    fun `card spec normalizes its options`() {
        assertEquals(11, CardSpec.DEFAULT_CORNER_DP)
        assertEquals(listOf(8, 9, 10, 11, 12, 13, 14), CardSpec.CORNER_OPTIONS)
        assertEquals(CardSpec.DEFAULT_CORNER_DP, CardSpec.normalizeCorner(-1))
        assertEquals(11, CardSpec.normalizeCorner(0))
        assertEquals(11, CardSpec.normalizeCorner(20))
        assertEquals(8, CardSpec.normalizeCorner(8))
        assertEquals(14, CardSpec.normalizeCorner(14))
        assertEquals(CardSpec.DEFAULT_ASPECT, CardSpec.normalizeAspect(0.1f))
        assertEquals(7f / 10f, CardSpec.normalizeAspect(0.71f))
        assertEquals(1, CardSpec.normalizeTitleLines(0))
        assertEquals(2, CardSpec.normalizeTitleLines(5))
    }

    @Test
    fun `card containers scale their gaps`() {
        assertEquals(6, CardContainers.grid(6, 6, CardSpacing.NORMAL).gapDp)
        assertEquals(4, CardContainers.grid(6, 6, CardSpacing.COMPACT).gapDp)
        assertEquals(7, CardContainers.shelf(6, 10, CardSpacing.COMPACT).gapDp)
        assertEquals(13, CardContainers.shelf(6, 10, CardSpacing.LOOSE).gapDp)
        assertEquals(0, CardContainers.rail(0, CardSpacing.LOOSE).gapDp)
    }

    @Test
    fun `base layouts stay stable`() {
        assertEquals(
            listOf("search", "category", "rank", "settings", "profile"),
            ShellLayouts.pages(ShellForm.TV).map { it.key },
        )
        assertEquals(
            listOf("recommend", "category", "rank", "mine"),
            ShellLayouts.pages(ShellForm.PHONE_PORTRAIT).map { it.key },
        )
        assertTrue(ShellLayouts.locked(ShellForm.TV, "settings"))
        assertTrue(ShellLayouts.locked(ShellForm.PHONE_PORTRAIT, "mine"))
    }
}
