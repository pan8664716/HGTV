// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 多来源共用一套本机库时的键规则。
 *
 * 两个来源出现相同内容 id 是常态（红果和插件都可能用 `1`），收藏 / 历史 / 隐藏
 * 必须按 `platform:id` 分开；旧数据只有裸 id，加载时按红果迁移。
 */
class LibraryKeyTest {

    @Test
    fun sameContentIdFromDifferentSourcesDoesNotCollide() {
        val hongguo = Series("1", "红果剧", platformId = Series.LEGACY_PLATFORM_ID)
        val plugin = Series("1", "插件剧", platformId = "huangguo")
        val index = LibraryDisk.decode(
            mapOf("favorites" to LibraryDisk.series(listOf(hongguo, plugin))),
        )

        assertEquals(2, index.favorites().size)
        assertTrue(index.favorite(hongguo))
        assertTrue(index.favorite(plugin))

        index.toggle(hongguo)

        assertFalse(index.favorite(hongguo))
        assertTrue(index.favorite(plugin))
    }

    @Test
    fun legacyRawIdsMigrateToHongguoKey() {
        val index = LibraryDisk.decode(
            mapOf("favorites" to LibraryDisk.series(listOf(Series("7", "旧数据")))),
        )

        assertTrue(index.favorite("7"))
        assertTrue(index.favorite(Series("7", "旧数据")))
    }

    @Test
    fun historyKeepsBothSources() {
        val hongguo = Series("9", "红果剧", platformId = Series.LEGACY_PLATFORM_ID)
        val plugin = Series("9", "插件剧", platformId = "huangguo")
        val first = BackupProgress(hongguo, "e1", 0, 10, 100, false, 1)
        val second = BackupProgress(plugin, "e1", 0, 20, 100, false, 2)
        val index = LibraryDisk.decode(
            mapOf("progress" to LibraryDisk.history(listOf(first, second))),
        )

        assertEquals(2, index.history().size)
        assertEquals(10L, index.progress(hongguo)?.position)
        assertEquals(20L, index.progress(plugin)?.position)
    }

    @Test
    fun hiddenAndWatchedUseCompositeKeys() {
        val hongguo = Series("3", "红果剧", platformId = Series.LEGACY_PLATFORM_ID)
        val plugin = Series("3", "插件剧", platformId = "huangguo")
        val index = LibraryDisk.decode(emptyMap<String, Any>())

        index.hide(plugin)
        index.setWatched(plugin, true)

        assertFalse(index.hidden(hongguo))
        assertTrue(index.hidden(plugin))
        assertFalse(index.watched(hongguo))
        assertTrue(index.watched(plugin))
    }
}
