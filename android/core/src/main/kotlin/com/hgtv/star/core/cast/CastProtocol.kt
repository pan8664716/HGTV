// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.cast

import com.hgtv.star.core.StreamInfo
import com.hgtv.star.core.RemoteVideo
import java.io.IOException
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom

/** 手机解密投屏第一阶段的协议常量。 */
object CastProtocol {
    const val SERVICE_TYPE = "_hgtv-cast._tcp."
    const val LEGACY_SERVICE_TYPE = "_zgj-cast._tcp."
    const val API_VERSION = 1
    const val PROTOCOL_VERSION = 1

    const val HEADER_TOKEN = "X-Cast-Token"
    const val HEADER_STREAM_TOKEN = "X-Stream-Token"
    const val CONTENT_TYPE_JSON = "application/json; charset=utf-8"
    const val CONTENT_TYPE_MP4 = "video/mp4"
    const val CONTENT_TYPE_HLS = "application/vnd.apple.mpegurl"
    const val CONTENT_TYPE_RAW = "application/octet-stream"

    const val MAX_HEADER_BYTES = 8 * 1024
    const val MAX_BODY_BYTES = 8 * 1024
    const val MAX_STREAM_CHUNK = 2 * 1024 * 1024
    const val STREAM_READ_AHEAD_MIN_POSITION_BYTES = 512 * 1024
    const val STREAM_READ_AHEAD_BYTES = 2 * 1024 * 1024
    const val PREFETCH_HEAD_BYTES = 2 * 1024 * 1024
    const val PREFETCH_CACHE_TTL_MS = 10 * 60_000L
    const val PREFETCH_CACHE_LIMIT = 4
    const val DEFAULT_PORT = 43127
    const val PORT_SEARCH_COUNT = 10
    const val STREAM_TOKEN_TTL_MS = 12 * 60 * 60_000L
    const val CONNECTED_CLIENT_TTL_MS = 30_000L
    const val SESSION_REPLACE_IDLE_MS = 15_000L
    const val IDLE_TIMEOUT_MS = 30 * 60_000L
    const val DEFAULT_MAX_SESSIONS = 1
    const val HARD_MAX_SESSIONS = 2
}

data class CastSessionRequest(
    val videoId: String,
    val contentType: Int,
    val videoPlatform: Int,
    val maxQuality: Int,
    val startPositionMs: Long,
    val clientName: String,
    val seriesTitle: String = "",
    val episodeNumber: Int = 0,
    /** 请求手机端返回 H.264 Annex-B + AAC 裸流；手机未启用转码时忽略。 */
    val raw: Boolean = false,
)

/** 手机服务内部解析出的官方播放源；URL、密钥和 Cookie 不会进入响应。 */
data class CastResolvedStream(val info: StreamInfo)

/** 手机端正在生成、可被 TV 边转码边播放的 HLS 会话。 */
interface CastHlsSession : java.io.Closeable {
    val playlistFile: File
    val durationMs: Long
    val width: Int
    val height: Int
    val failure: Throwable?
    val isFinished: Boolean
    fun awaitFirstSegment(timeoutMs: Long): Boolean
}

fun interface CastHlsTranscoder {
    @Throws(IOException::class)
    fun start(remote: RemoteVideo, request: CastSessionRequest, workDir: File): CastHlsSession
}

class CastServerException(
    val status: Int,
    val code: String,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * 长期配对令牌的落盘接口。
 *
 * 服务端只把 SHA-256 交给存储层，不落完整令牌；页面撤销配对时按 hash 删除即可。
 */
interface CastAuthStore {
    fun savePairedClient(clientId: String, clientName: String, tokenHash: String)
    fun hasTokenHash(tokenHash: String): Boolean
    fun clientForTokenHash(tokenHash: String): Pair<String, String>?
    fun revokeTokenHash(tokenHash: String)
}

fun interface CastStreamResolver {
    @Throws(IOException::class)
    fun resolve(request: CastSessionRequest): CastResolvedStream
}

object CastTokens {
    private val random = SecureRandom()

    fun token(bytes: Int = 32): String {
        val data = ByteArray(bytes)
        random.nextBytes(data)
        return buildString(data.size * 2) {
            data.forEach { byte ->
                append("0123456789abcdef"[(byte.toInt() ushr 4) and 0xF])
                append("0123456789abcdef"[byte.toInt() and 0xF])
            }
        }
    }

    fun hash(token: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            digest.forEach { byte ->
                append("0123456789abcdef"[(byte.toInt() ushr 4) and 0xF])
                append("0123456789abcdef"[byte.toInt() and 0xF])
            }
        }
    }

    fun constantTimeEquals(left: String, right: String): Boolean {
        val a = left.toByteArray(Charsets.UTF_8)
        val b = right.toByteArray(Charsets.UTF_8)
        var difference = a.size xor b.size
        val size = maxOf(a.size, b.size)
        for (index in 0 until size) {
            difference = difference or
                ((a.getOrElse(index) { 0 }.toInt() and 0xFF) xor
                    (b.getOrElse(index) { 0 }.toInt() and 0xFF))
        }
        return difference == 0
    }
}
