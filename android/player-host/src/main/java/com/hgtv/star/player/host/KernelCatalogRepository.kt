// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 内核目录拉取。
 *
 * 目录是纯静态 JSON，不携带任何账号信息；失败时保留上一份缓存，
 * 设置页仍能看到已安装内核。
 */
internal object KernelCatalogRepository {
    private const val MAX_BYTES = 2 * 1024 * 1024

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    data class Fetched(val catalog: KernelCatalog, val text: String)

    fun fetch(url: String): Fetched {
        require(url.startsWith("https://") || url.startsWith("http://")) {
            "内核目录地址必须是 HTTP(S)：$url"
        }
        val request = Request.Builder()
            .url(freshUrl(url))
            .header("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("内核目录请求失败：HTTP ${response.code()}")
            }
            val body = response.body() ?: throw IllegalStateException("内核目录响应为空")
            if (body.contentLength() > MAX_BYTES) throw IllegalStateException("内核目录过大")
            val bytes = body.bytes()
            if (bytes.size > MAX_BYTES) throw IllegalStateException("内核目录过大")
            val text = String(bytes, Charsets.UTF_8)
            return Fetched(KernelCatalog.parse(text), text)
        }
    }

    /**
     * `releases/latest/download/player-kernels.json` 会被 gh-proxy / CDN 缓存。
     * 内核发版后，旧目录可能继续返回上一版的 per-kernel versionCode，用户就看不到
     * 红点。这里给目录 URL 加一个时间戳参数，强制每次拉最新目录；内核包 URL 本身
     * 仍然指向具体 Release，不受影响。
     */
    private fun freshUrl(url: String): String {
        if (!url.contains("player-kernels.json")) return url
        val separator = if (url.contains('?')) '&' else '?'
        return "$url${separator}ts=${System.currentTimeMillis()}"
    }
}
