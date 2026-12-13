// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.cast

import org.json.JSONObject

/**
 * 电视端设备互联服务协议。
 *
 * 方向约定：
 * - 电视是服务端：常驻 mDNS 与 HTTP 服务，保存已配对手机、当前手机和电视播放状态；
 * - 手机是客户端：发现电视、选择电视、配对，并把遥控指令 POST 给电视；
 * - 手机解密媒体仍由手机侧 [PhoneCastServer] 提供，电视按需拉取明文流。
 */
object TvLinkProtocol {
    const val SERVICE_TYPE = "_hgtv-tv._tcp."
    const val API_VERSION = 1
    const val PROTOCOL_VERSION = 1

    const val HEADER_TOKEN = "X-Cast-Token"
    const val CONTENT_TYPE_JSON = "application/json; charset=utf-8"

    const val MAX_HEADER_BYTES = 8 * 1024
    const val MAX_BODY_BYTES = 8 * 1024

    const val DEFAULT_PORT = 43128
    const val PORT_SEARCH_COUNT = 10

    /**
     * 手机每 500ms 拉一次电视状态；手机退到后台被系统限流时不应被立刻判定离线，
     * 因此给 5 分钟宽限。正常断开由手机主动 `POST /v1/disconnect` 完成。
     */
    const val ACTIVE_TIMEOUT_MS = 5 * 60_000L

    /** 电视状态轮询间隔，和旧版遥控回传保持一致。 */
    const val STATE_POLL_MS = 500L

    /** 手机查找电视的窗口与关闭延迟。 */
    const val DISCOVERY_WINDOW_MS = 6_000L
    const val DISCOVERY_CLOSE_DELAY_MS = 6_200L

    /** 连续拉取电视状态失败多少次后判定链路断开。 */
    const val POLL_FAILURE_LIMIT = 10

    /** 电视端活动手机超时检查节拍。 */
    const val WATCHDOG_INTERVAL_MS = 5_000L

    /** 手机端媒体服务不可用时，电视自动回落到官方直连播放。 */
    const val MEDIA_RETRY_MS = 1_500L
    const val MEDIA_RETRY_COUNT = 3
}

/** 手机侧解密媒体服务的地址与能力。 */
data class TvLinkMediaInfo(
    val host: String,
    val port: Int,
    val decryptEnabled: Boolean = false,
    val h264TranscodeEnabled: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("host", host)
        .put("port", port)
        .put("decrypt", decryptEnabled)
        .put("h264", h264TranscodeEnabled)

    companion object {
        fun fromJson(json: JSONObject?): TvLinkMediaInfo? {
            if (json == null) return null
            val host = json.optString("host").trim()
            val port = json.optInt("port", 0)
            if (host.isBlank() || port !in 1..65_535) return null
            return TvLinkMediaInfo(
                host = host,
                port = port,
                decryptEnabled = json.optBoolean("decrypt", false),
                h264TranscodeEnabled = json.optBoolean("h264", false),
            )
        }
    }
}

data class TvLinkPairResult(
    val token: String,
    val tvId: String,
    val tvName: String,
)

data class TvLinkPairedClient(
    val clientId: String,
    val clientName: String,
    val tokenHash: String,
)

/** 电视端长期配对令牌存储；服务端只保存 SHA-256。 */
interface TvLinkAuthStore {
    fun savePairedClient(clientId: String, clientName: String, tokenHash: String)
    fun hasTokenHash(tokenHash: String): Boolean
    fun clientForTokenHash(tokenHash: String): Pair<String, String>?
    fun revokeTokenHash(tokenHash: String)
    fun clients(): List<TvLinkPairedClient>
}
