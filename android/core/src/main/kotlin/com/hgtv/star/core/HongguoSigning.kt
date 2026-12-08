// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import java.net.URLEncoder

/**
 * 红果请求签名 SPI。
 *
 * 算法实现（V5 / Medusa / Argus / Ladon / Passport）不随宿主 APK 编译，
 * 只存在于红果插件的 `classes.dex`；宿主协议层只依赖本接口。
 * 插件加载后由 `HongguoPlugin` 安装实现；宿主在插件就绪前会短暂等待。
 */
object HongguoSigning {
    /** 已签名的请求；字段与旧 `Signer.Request` 保持一致。 */
    data class SignedRequest(
        val url: String,
        val headers: Map<String, String>,
        val body: ByteArray?,
        val method: String = if (body == null) "GET" else "POST",
    )

    /** 插件提供的签名实现。 */
    interface Signer {
        fun updateDevice(values: Map<String, String>)

        fun sign(
            base: String,
            values: Map<String, String> = emptyMap(),
            body: ByteArray? = null,
            method: String? = null,
            deviceOverride: Map<String, String>? = null,
            gzipBody: Boolean = true,
        ): SignedRequest

        fun branch(query: String, body: ByteArray?, ts: Int): Int

        fun passportSign(
            base: String,
            values: Map<String, String>,
            body: ByteArray? = null,
        ): SignedRequest
    }

    private val lock = java.lang.Object()

    @Volatile
    private var signer: Signer? = null

    fun install(value: Signer) {
        synchronized(lock) {
            signer = value
            lock.notifyAll()
        }
    }

    fun isInstalled(): Boolean = signer != null

    /**
     * 取插件签名实现。
     *
     * 插件在首帧后加载；第一次网络请求可能比插件稍早，这里最多等 10 秒。
     * 调用点都在 IO 线程，不会阻塞主线程。
     */
    fun get(): Signer {
        signer?.let { return it }
        synchronized(lock) {
            signer?.let { return it }
            val deadline = System.currentTimeMillis() + 10_000L
            while (signer == null) {
                val remain = deadline - System.currentTimeMillis()
                if (remain <= 0L) break
                runCatching { lock.wait(remain) }
            }
            return signer ?: throw IllegalStateException("红果签名插件尚未加载")
        }
    }

    fun encode(values: Map<String, String>): String =
        values.entries.joinToString("&") { (k, v) -> "${encode(k)}=${encode(v)}" }

    fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20").replace("%7E", "~")
}
