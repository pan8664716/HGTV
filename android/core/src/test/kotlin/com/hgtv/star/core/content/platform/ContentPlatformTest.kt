// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.content.platform

import com.hgtv.star.content.api.CatalogRequest
import com.hgtv.star.content.api.ContentPluginRegistry
import com.hgtv.star.content.api.ContentProvider
import com.hgtv.star.content.api.DetailRequest
import com.hgtv.star.content.api.HomeFeed
import com.hgtv.star.content.api.HomeRequest
import com.hgtv.star.content.api.MediaDetail
import com.hgtv.star.content.api.MediaCard
import com.hgtv.star.content.api.MediaPage
import com.hgtv.star.content.api.PlatformDescriptor
import com.hgtv.star.content.api.PlaybackSource
import com.hgtv.star.core.CatalogPage
import com.hgtv.star.core.ComicRanking
import com.hgtv.star.core.ContentId
import com.hgtv.star.core.Detail
import com.hgtv.star.core.PlaybackProfile
import com.hgtv.star.core.RankPosition
import com.hgtv.star.core.Series
import com.hgtv.star.core.StreamInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentPlatformTest {
    @Test
    fun seriesRoundTripPreservesPlatformAndHongguoExtras() {
        val source = Series(
            id = "huangguo-42",
            title = "测试短剧",
            cover = "https://example.com/a.jpg",
            description = "简介",
            badge = "全 80 集",
            tags = "都市 · 逆袭",
            author = "测试作者",
            episodeCount = 80,
            seasonIndex = 2,
            upcoming = false,
            notice = "",
            vertical = true,
            heat = 12_345L,
            playCount = 678,
            label = "新剧",
            labelBg = "#00AE83",
            recommendInfo = "{\"gid\":\"g1\"}",
            recommendGroupId = "g1",
            contentType = 1004,
            recommendRanking = "热播榜 No.3",
            recommendRankingBg = "#E8402A",
            platformId = "huangguo",
        )

        val restored = source.toMediaCard().toSeries()

        assertEquals(source, restored)
    }

    @Test
    fun detailRoundTripPreservesPlaybackProfileAndCovers() {
        val source = Detail(
            series = Series("huangguo-42", "测试短剧", platformId = "huangguo"),
            episodes = listOf("e1", "e2"),
            upcoming = false,
            reserved = true,
            playback = PlaybackProfile(2001, 9),
            publisherUid = "778899",
            episodeCovers = mapOf("e1" to "https://example.com/e1.jpg"),
        )

        val restored = source.toMediaDetail().toDetail()

        // 分集数缺失时适配器会用实际分集数补齐，这是详情页需要的兜底。
        assertEquals(source.series.copy(episodeCount = 2), restored.series)
        assertEquals(source.episodes, restored.episodes)
        assertEquals(source.reserved, restored.reserved)
        assertEquals(source.playback, restored.playback)
        assertEquals(source.publisherUid, restored.publisherUid)
        assertEquals(source.episodeCovers, restored.episodeCovers)
    }

    @Test
    fun catalogRoundTripPreservesRankingCursor() {
        val ranking = ComicRanking(
            positions = mapOf("huangguo-42" to RankPosition(3, "9014万")),
            totalPages = 8,
            updatedText = "刚刚更新",
            nextOffset = 20,
            rankVersion = "v1",
            sessionId = "s1",
            filterIds = "f1",
        )
        val source = CatalogPage(
            listOf(Series("huangguo-42", "测试短剧", platformId = "huangguo")),
            hasMore = true,
            ranking = ranking,
        )

        val restored = source.toMediaPage().toCatalogPage()

        assertEquals(source.items, restored.items)
        assertEquals(source.hasMore, restored.hasMore)
        assertEquals(ranking, restored.ranking)
    }

    @Test
    fun streamRoundTripPreservesPlaybackFacts() {
        val source = StreamInfo(
            url = "https://example.com/video.mp4",
            key = byteArrayOf(1, 2, 3),
            quality = "1080P",
            requestedQuality = 1080,
            actualQuality = 720,
            available = listOf(1080, 720, 480),
            backupUrls = listOf("https://example.com/backup.mp4"),
            videoWidth = 1280,
            videoHeight = 720,
            requestHeaders = mapOf("X-Token" to "t"),
            cacheKey = "cast",
            plainText = true,
            contentLength = 1024L,
            hls = false,
            raw = false,
            durationMs = 60_000L,
        )

        val restored = source.toPlaybackSource().toStreamInfo()

        assertEquals(source.url, restored.url)
        assertTrue(source.key.contentEquals(restored.key))
        assertEquals(source.quality, restored.quality)
        assertEquals(source.available, restored.available)
        assertEquals(source.requestHeaders, restored.requestHeaders)
        assertEquals(source.plainText, restored.plainText)
        assertEquals(source.durationMs, restored.durationMs)
    }

    @Test
    fun contentIdAcceptsNumericAndOpaquePluginIds() {
        assertTrue(ContentId.valid("7470092475068071998"))
        assertTrue(ContentId.valid("huangguo-42"))
        assertTrue(ContentId.valid("green-bubble_1.2"))
        assertTrue(!ContentId.valid("huangguo:42"))
        assertTrue(!ContentId.valid(""))
        assertTrue(!ContentId.valid("../etc/passwd"))
        assertTrue(!ContentId.valid("id with space"))
    }

    @Test
    fun mediaCardWithoutPlatformUsesGatewayFallback() {
        val card = MediaCard.builder()
            .id("huangguo-1")
            .title("未写平台")
            .build()

        assertEquals("huangguo", card.toSeries("huangguo").platformId)
    }

    @Test
    fun registryRegistersSelectsAndUnregisters() {
        val registry = ContentPluginRegistry.global()
        val id = "test-platform-${System.nanoTime()}"
        val descriptor = PlatformDescriptor.builder(id, "测试平台")
            .capabilities(com.hgtv.star.content.api.PlatformCapabilities.of("detail"))
            .build()
        registry.register(descriptor, DummyProvider(descriptor))
        assertTrue(registry.setActiveId(id))
        assertEquals(id, registry.getActiveId())
        assertTrue(registry.unregister(id))
        assertNull(registry.get(id))
    }

    @Test
    fun categorySelectionToCatalogFiltersProducesFlatFilterMap() {
        val defaultFilters = com.hgtv.star.core.CategorySelection().toCatalogFilters()
        assertEquals(
            mapOf(
                com.hgtv.star.core.CategorySelection.TYPE_SORT to
                    com.hgtv.star.core.CategorySelection.DEFAULT_SORT,
            ),
            defaultFilters,
        )
        assertTrue(com.hgtv.star.core.CategorySelection(sort = null).toCatalogFilters().isEmpty())

        val selected = com.hgtv.star.core.CategorySelection(
            genre = com.hgtv.star.core.CategoryGenres.AI,
            theme = "cate_755",
            role = "cate_6174",
            epoch = "cate_200",
            sort = "hot_score",
            gender = "male",
        )
        assertEquals(
            mapOf(
                com.hgtv.star.core.CategorySelection.TYPE_GENRE to com.hgtv.star.core.CategoryGenres.AI,
                com.hgtv.star.core.CategorySelection.TYPE_THEME to "cate_755",
                com.hgtv.star.core.CategorySelection.TYPE_ROLE to "cate_6174",
                com.hgtv.star.core.CategorySelection.TYPE_EPOCH to "cate_200",
                com.hgtv.star.core.CategorySelection.TYPE_SORT to "hot_score",
                com.hgtv.star.core.CategorySelection.TYPE_GENDER to "male",
            ),
            selected.toCatalogFilters(),
        )

        val custom = com.hgtv.star.core.CategorySelection.initialFor("huangguo", "ai-duanju")
            .with("categoryId", "ai-manju")
            .with("sort", "popular")
        assertEquals(
            com.hgtv.star.core.CategorySelection.DEFAULT_SORT,
            com.hgtv.star.core.CategorySelection.initialFor("huangguo").sort,
        )
        assertEquals("ai-manju", custom.valueOf("categoryId"))
        assertEquals("popular", custom.valueOf("sort"))
        assertEquals(
            mapOf(
                com.hgtv.star.core.CategorySelection.TYPE_GENRE to "ai-duanju",
                com.hgtv.star.core.CategorySelection.TYPE_SORT to "popular",
                "categoryId" to "ai-manju",
            ),
            custom.toCatalogFilters(),
        )
        assertTrue(custom.newGenre("original").extras.isEmpty())
    }

    @Test
    fun cachesIsolateEntriesByPlatformId() {
        val dir = kotlin.io.path.createTempDirectory("hgtv-cache-iso").toFile()
        try {
            com.hgtv.star.core.CategoryPanelCache.init(java.io.File(dir, "panel.json"))
            com.hgtv.star.core.CatalogPageCache.init(java.io.File(dir, "catalog.json"))
            com.hgtv.star.core.DetailCache.init(java.io.File(dir, "detail.json"))

            val hgPanel = com.hgtv.star.core.CategoryPanel(
                listOf(
                    com.hgtv.star.core.CategoryFilterRow(
                        "sort",
                        "红果排序",
                        listOf(com.hgtv.star.core.CategoryFilterOption("hot_score", "最热")),
                    ),
                ),
            )
            val huangPanel = com.hgtv.star.core.CategoryPanel(
                listOf(
                    com.hgtv.star.core.CategoryFilterRow(
                        "sort",
                        "黄果排序",
                        listOf(com.hgtv.star.core.CategoryFilterOption("popular", "当前热播")),
                    ),
                ),
            )
            com.hgtv.star.core.CategoryPanelCache.save("all", hgPanel, Series.PLATFORM_HONGGUO)
            com.hgtv.star.core.CategoryPanelCache.save("all", huangPanel, "huangguo")
            assertEquals("红果排序", com.hgtv.star.core.CategoryPanelCache.load("all", Series.PLATFORM_HONGGUO)?.rows?.first()?.title)
            assertEquals("黄果排序", com.hgtv.star.core.CategoryPanelCache.load("all", "huangguo")?.rows?.first()?.title)

            val hgRank = CatalogPage(listOf(Series("12", "红果热播", platformId = Series.PLATFORM_HONGGUO)), false)
            val huangRank = CatalogPage(listOf(Series("12", "黄果热播", platformId = "huangguo")), false)
            com.hgtv.star.core.CatalogPageCache.saveRank("hot", hgRank, Series.PLATFORM_HONGGUO)
            com.hgtv.star.core.CatalogPageCache.saveRank("hot", huangRank, "huangguo")
            assertEquals("红果热播", com.hgtv.star.core.CatalogPageCache.loadRank("hot", Series.PLATFORM_HONGGUO)?.items?.first()?.title)
            assertEquals("黄果热播", com.hgtv.star.core.CatalogPageCache.loadRank("hot", "huangguo")?.items?.first()?.title)

            val hgDetail = Detail(Series("12", "红果剧", platformId = Series.PLATFORM_HONGGUO), listOf("e1"))
            val huangDetail = Detail(Series("12", "黄果剧", platformId = "huangguo"), listOf("1"))
            com.hgtv.star.core.DetailCache.save(hgDetail)
            com.hgtv.star.core.DetailCache.save(huangDetail)
            assertEquals("红果剧", com.hgtv.star.core.DetailCache.load("12", Series.PLATFORM_HONGGUO)?.series?.title)
            assertEquals("黄果剧", com.hgtv.star.core.DetailCache.load("12", "huangguo")?.series?.title)
        } finally {
            com.hgtv.star.core.CategoryPanelCache.clear()
            com.hgtv.star.core.CatalogPageCache.clear()
            com.hgtv.star.core.DetailCache.clear()
            dir.deleteRecursively()
        }
    }

    private class DummyProvider(
        private val descriptor: PlatformDescriptor,
    ) : ContentProvider {
        override fun descriptor(): PlatformDescriptor = descriptor
        override fun home(request: HomeRequest): HomeFeed = HomeFeed.empty()
        override fun catalog(request: CatalogRequest): MediaPage = MediaPage.empty()
        override fun detail(request: DetailRequest): MediaDetail =
            throw com.hgtv.star.content.api.ContentException.of("NOT_FOUND", "测试没有详情")
    }
}
