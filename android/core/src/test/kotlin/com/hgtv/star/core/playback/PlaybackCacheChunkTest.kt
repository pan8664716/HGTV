// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.playback

import com.hgtv.star.core.PlaybackCache
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class PlaybackCacheChunkTest {
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        PlaybackCache.detach()
        tempDir = Files.createTempDirectory("hgtv-chunk-test").toFile()
        PlaybackCache.init(tempDir)
    }

    @After
    fun tearDown() {
        PlaybackCache.clear()
        PlaybackCache.detach()
        tempDir.deleteRecursively()
    }

    @Test
    fun `stream chunks roundtrip validate total and clean up on invalidate or clear`() {
        val key = "ep-100:1080:0"
        val total = 4_000_000L
        val blockStart = 512L * 1024L
        val payload = ByteArray(16 * 1024) { index -> (index % 251).toByte() }

        assertNull(PlaybackCache.loadStreamChunk(key, total, 0L))
        PlaybackCache.saveStreamChunkLater(key, total, blockStart, payload)

        var loaded: ByteArray? = null
        val deadline = System.currentTimeMillis() + 2_000L
        while (System.currentTimeMillis() < deadline) {
            loaded = PlaybackCache.loadStreamChunk(key, total, blockStart)
            if (loaded != null) break
            Thread.sleep(20L)
        }
        assertArrayEquals(payload, loaded)
        assertNull(PlaybackCache.loadStreamChunk(key, total + 1L, blockStart))

        PlaybackCache.invalidateIndex(key)
        assertNull(PlaybackCache.loadStreamChunk(key, total, blockStart))

        PlaybackCache.saveStreamChunkLater(key, total, blockStart * 2, payload)
        val deadline2 = System.currentTimeMillis() + 2_000L
        while (System.currentTimeMillis() < deadline2) {
            if (PlaybackCache.loadStreamChunk(key, total, blockStart * 2) != null) break
            Thread.sleep(20L)
        }
        PlaybackCache.clear()
        assertNull(PlaybackCache.loadStreamChunk(key, total, blockStart * 2))
    }
}
