// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.LinkedHashMap

/**
 * 提前把 HLS 播放列表和首个 TS 分片拉一遍。
 *
 * 手机端创建 HLS 会话后会先生成首片；TV 这里主动读取一次，切集时
 * 播放内核不需要再等手机端刚开始转码。请求仍然走短期流令牌。
 */
internal object HlsPrefetch {
    private const val MAX_CACHE_BYTES = 48 * 1024 * 1024
    private const val PLAYLIST_POLL_MS = 500L
    private const val PLAYLIST_WAIT_MS = 25_000L
    private val byteCache = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>): Boolean =
            size > 64
    }

    fun warmAll(playlistUrl: String, headers: Map<String, String>, http: OkHttpClient) {
        if (cached(playlistUrl) != null) return
        val deadline = System.nanoTime() + PLAYLIST_WAIT_MS * 1_000_000L
        while (System.nanoTime() < deadline) {
            val playlist = fetchPlaylist(playlistUrl, headers, http) ?: return
            val segmentUrls = playlist.lineSequence()
                .map(String::trim)
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .map { URI(playlistUrl).resolve(it).toString() }
                .distinct()
                .toList()
            segmentUrls.forEach { segmentUrl ->
                if (cached(segmentUrl) == null) fetchSegment(segmentUrl, headers, http)
            }
            if (playlist.lineSequence().any { it.trim() == "#EXT-X-ENDLIST" }) {
                put(playlistUrl, playlist.toByteArray(Charsets.UTF_8))
                return
            }
            try {
                Thread.sleep(PLAYLIST_POLL_MS)
            } catch (problem: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    private fun fetchPlaylist(
        url: String,
        headers: Map<String, String>,
        http: OkHttpClient,
    ): String? {
        val request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        return http.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body()?.string() else null
        }
    }

    private fun fetchSegment(url: String, headers: Map<String, String>, http: OkHttpClient) {
        val request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        http.newCall(request).execute().use { response ->
            if (response.isSuccessful) {
                response.body()?.bytes()?.let { put(url, it) }
            }
        }
    }

    internal fun cached(url: String): ByteArray? = synchronized(byteCache) {
        byteCache[url]
    }

    private fun put(url: String, bytes: ByteArray) {
        synchronized(byteCache) {
            byteCache[url] = bytes
            var total = byteCache.values.sumOf { it.size.toLong() }
            val iterator = byteCache.entries.iterator()
            while (total > MAX_CACHE_BYTES && iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.key == url) continue
                total -= entry.value.size
                iterator.remove()
            }
        }
    }
}
