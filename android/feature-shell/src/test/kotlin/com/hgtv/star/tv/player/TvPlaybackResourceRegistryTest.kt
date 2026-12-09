// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.core.StreamInfo

class TvPlaybackResourceRegistryTest {
    private fun video(): RemoteVideo =
        RemoteVideo(
            http = okhttp3.OkHttpClient(),
            info = StreamInfo(
                url = "https://example.com/video.mp4",
                key = null,
                quality = "720P",
                contentLength = 1024L,
            ),
        )

    @Test
    fun `takeDeferredRelease clears owned state and returns resources`() {
        val registry = TvPlaybackResourceRegistry()
        val currentHttp = okhttp3.OkHttpClient()
        val queuedHttp = okhttp3.OkHttpClient()
        val retiringHttp = okhttp3.OkHttpClient()
        val orphanHttp = okhttp3.OkHttpClient()
        registry.retire(null, retiringHttp)
        registry.orphanResources += null to orphanHttp
        registry.queuedEpisodeId = "ep-2"
        registry.queuedHttp = queuedHttp
        registry.queuedQuality = "720P"
        registry.queuedAt = 123L

        val deferred = registry.takeDeferredRelease(null, currentHttp)

        assertNull(registry.queuedEpisodeId)
        assertNull(registry.queuedHttp)
        assertEquals("", registry.queuedQuality)
        assertEquals(0L, registry.queuedAt)
        assertNull(registry.retiringHttp)
        assertTrue(registry.orphanResources.isEmpty())

        val closed = mutableListOf<okhttp3.OkHttpClient?>()
        deferred.release { closed += it }
        assertEquals(listOf(currentHttp, queuedHttp, retiringHttp, orphanHttp), closed)
    }

    @Test
    fun `releaseOrphans closes transport and clears state`() {
        val registry = TvPlaybackResourceRegistry()
        val orphanHttp = okhttp3.OkHttpClient()
        registry.orphanResources += null to orphanHttp

        val closed = mutableListOf<okhttp3.OkHttpClient?>()
        registry.releaseOrphans { closed += it }

        assertTrue(registry.orphanResources.isEmpty())
        assertEquals(listOf<okhttp3.OkHttpClient?>(orphanHttp), closed)
    }

    @Test
    fun `takeQueuedIf transfers queued ownership and clears metadata`() {
        val registry = TvPlaybackResourceRegistry()
        val queuedHttp = okhttp3.OkHttpClient()
        registry.queue("ep-2", video(), queuedHttp, "720P", null, 456L)

        val queued = registry.takeQueuedIf("ep-2")

        assertNull(registry.queuedEpisodeId)
        assertNull(registry.queuedHttp)
        assertEquals("", registry.queuedQuality)
        assertEquals(0L, registry.queuedAt)
        assertEquals(queuedHttp, queued?.http)
        assertNull(registry.takeQueuedIf("ep-2"))
    }
}
