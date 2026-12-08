// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 内核包下载。
 *
 * 与业务网络分离：这里只需要 GET + 重定向 + 超时，不携带账号 Cookie，
 * 避免把用户会话发给第三方内核 CDN。校验和大小由目录给出，下载完再交给
 * [KernelStore.install] 做第二次校验。
 */
internal object KernelDownloader {
    private const val MAX_BYTES = 96L * 1024L * 1024L

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun download(
        url: String,
        destination: File,
        expectedSha256: String?,
        expectedSize: Long,
    ): File {
        require(url.startsWith("https://") || url.startsWith("http://")) {
            "内核下载地址必须是 HTTP(S)：$url"
        }
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/octet-stream")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("内核下载失败：HTTP ${response.code()}")
            }
            val body = response.body() ?: throw IllegalStateException("内核下载响应为空")
            val length = body.contentLength()
            if (length > MAX_BYTES) throw IllegalStateException("内核包超过 96MB")
            if (expectedSize > 0L && length > 0L && length != expectedSize) {
                throw IllegalStateException("内核包大小不符：期望 $expectedSize，响应 $length")
            }
            destination.parentFile?.mkdirs()
            val temp = File(destination.parentFile, destination.name + ".part")
            runCatching { temp.delete() }
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            body.byteStream().use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_BYTES) throw IllegalStateException("内核包超过 96MB")
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (expectedSize > 0L && total != expectedSize) {
                runCatching { temp.delete() }
                throw IllegalStateException("内核包大小不符：期望 $expectedSize，实际 $total")
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (!expectedSha256.isNullOrBlank() && !sha.equals(expectedSha256, ignoreCase = true)) {
                runCatching { temp.delete() }
                throw SecurityException("内核包校验失败：期望 $expectedSha256，实际 $sha")
            }
            runCatching { destination.delete() }
            if (!temp.renameTo(destination)) {
                runCatching { temp.delete() }
                throw IllegalStateException("内核包落盘失败")
            }
            return destination
        }
    }
}
