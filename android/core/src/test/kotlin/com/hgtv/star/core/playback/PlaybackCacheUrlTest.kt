// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.playback

import com.hgtv.star.core.PlaybackCache
import com.hgtv.star.core.StreamInfo
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class PlaybackCacheUrlTest {
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        PlaybackCache.detach()
        tempDir = Files.createTempDirectory("hgtv-url-test").toFile()
        PlaybackCache.init(tempDir)
    }

    @After
    fun tearDown() {
        PlaybackCache.clear()
        PlaybackCache.detach()
        tempDir.deleteRecursively()
    }

    @Test
    fun requestHeadersSurviveUrlCacheRoundtrip() {
        val headers = linkedMapOf(
            "User-Agent" to "ua",
            "Referer" to "https://example.invalid/",
        )
        PlaybackCache.saveUrl(
            "ep-1:1080",
            StreamInfo(
                url = "https://cdn.invalid/video.mp4",
                key = null,
                quality = "1080P",
                requestHeaders = headers,
            ),
        )

        assertEquals(headers, PlaybackCache.loadUrl("ep-1:1080")?.info?.requestHeaders)
    }
}
