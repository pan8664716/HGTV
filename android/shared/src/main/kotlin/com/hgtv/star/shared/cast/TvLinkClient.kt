// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.cast

import android.content.Context
import android.os.Build
import com.hgtv.star.core.cast.CastRemoteCommand
import com.hgtv.star.core.cast.CastRemoteState
import com.hgtv.star.core.cast.CastTokens
import com.hgtv.star.core.cast.TvLinkMediaInfo
import com.hgtv.star.core.cast.TvLinkPairResult
import com.hgtv.star.core.cast.TvLinkProtocol
import com.hgtv.star.shared.data.PlaybackTransport
import com.hgtv.star.core.toMediaType
import com.hgtv.star.core.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.TimeUnit

data class TvLinkInfo(
    val tvId: String,
    val tvName: String,
    val api: Int,
    val version: Int,
    val activePhoneName: String,
    val pairedCount: Int,
)

class TvLinkBusyException(
    message: String = "电视已连接其他手机",
    val otherClientName: String = "",
) : IOException(message)

class TvLinkUnauthorizedException(message: String = "电视配对已失效") : IOException(message)

/**
 * 手机端访问电视设备互联服务的协议客户端。
 *
 * 和旧版 [CastClient] 的方向相反：这里发现的是电视，配对令牌由电视签发；
 * 手机把遥控指令 POST 给电视，再轮询电视的播放状态。
 */
class TvLinkClient(
    context: Context,
    private val http: OkHttpClient = DEFAULT_HTTP,
) {
    private val appContext = context.applicationContext
    private val store = TvLinkClientStore(appContext)

    fun endpoint(): CastEndpoint? = store.endpoint()
    fun token(): String = store.token()
    fun isPaired(): Boolean = endpoint() != null && token().isNotBlank()
    fun clientId(): String = store.clientId()

    fun savePair(endpoint: CastEndpoint, token: String) {
        store.savePair(endpoint, token)
    }

    fun pairedTvs(): List<CastEndpoint> = store.pairedTvs()

    fun forgetTv(id: String) = store.forgetTv(id)

    fun clearConnection() = store.clearConnection()

    fun probe(endpoint: CastEndpoint): TvLinkInfo {
        val response = execute(
            Request.Builder()
                .url("http://${hostForUrl(endpoint.host)}:${endpoint.port}/v1/info")
                .get()
                .build(),
        )
        if (response.code != 200) throw IOException("电视服务不可用（${response.code}）")
        val json = JSONObject(response.body ?: "{}")
        if (json.optString("role") != "tv") throw IOException("该设备不是电视端服务")
        return TvLinkInfo(
            tvId = json.optString("id").ifBlank { endpoint.id },
            tvName = json.optString("name").ifBlank { endpoint.displayName },
            api = json.optInt("api", 0),
            version = json.optInt("version", 0),
            activePhoneName = json.optString("active"),
            pairedCount = json.optInt("paired", 0),
        )
    }

    fun pair(endpoint: CastEndpoint, media: TvLinkMediaInfo?): TvLinkPairResult {
        val body = JSONObject()
            .put("clientId", store.clientId())
            .put(
                "clientName",
                Build.MODEL.orEmpty().trim().ifBlank { "Android 手机" }.take(48),
            )
        if (media != null) body.put("media", media.toJson())
        val response = execute(
            Request.Builder()
                .url("http://${hostForUrl(endpoint.host)}:${endpoint.port}/v1/pair")
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build(),
        )
        if (response.code == 409) {
            val json = runCatching { JSONObject(response.body ?: "{}") }.getOrNull()
            throw TvLinkBusyException(
                message = json?.optString("message").orEmpty().ifBlank { "电视已连接其他手机" },
                otherClientName = json?.optString("otherClientName").orEmpty(),
            )
        }
        if (response.code != 200) throw IOException("连接电视失败（${response.code}）")
        val json = JSONObject(response.body ?: "{}")
        val token = json.optString("token")
        if (token.isBlank()) throw IOException("电视配对响应缺少令牌")
        return TvLinkPairResult(
            token = token,
            tvId = json.optString("tvId").ifBlank { endpoint.id },
            tvName = json.optString("tvName").ifBlank { endpoint.displayName },
        )
    }

    fun updateMedia(
        endpoint: CastEndpoint,
        token: String,
        media: TvLinkMediaInfo?,
    ) {
        if (token.isBlank()) throw TvLinkUnauthorizedException()
        val body = if (media == null) {
            JSONObject().put("active", false)
        } else {
            media.toJson().put("active", true)
        }
        val response = execute(
            Request.Builder()
                .url("http://${hostForUrl(endpoint.host)}:${endpoint.port}/v1/media")
                .header(TvLinkProtocol.HEADER_TOKEN, token)
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build(),
        )
        when (response.code) {
            200 -> Unit
            401 -> throw TvLinkUnauthorizedException()
            409 -> throw TvLinkBusyException()
            else -> throw IOException("同步手机解密状态失败（${response.code}）")
        }
    }

    fun sendCommand(
        endpoint: CastEndpoint,
        token: String,
        command: CastRemoteCommand,
    ) {
        if (token.isBlank()) throw TvLinkUnauthorizedException()
        val response = execute(
            Request.Builder()
                .url("http://${hostForUrl(endpoint.host)}:${endpoint.port}/v1/remote/command")
                .header(TvLinkProtocol.HEADER_TOKEN, token)
                .post(command.toJson().toString().toRequestBody(JSON_MEDIA))
                .build(),
        )
        when (response.code) {
            200 -> Unit
            401 -> throw TvLinkUnauthorizedException()
            409 -> throw TvLinkBusyException()
            503 -> throw IOException("电视应用未在前台")
            else -> throw IOException("遥控指令发送失败（${response.code}）")
        }
    }

    fun fetchState(endpoint: CastEndpoint, token: String): CastRemoteState {
        if (token.isBlank()) throw TvLinkUnauthorizedException()
        val response = execute(
            Request.Builder()
                .url("http://${hostForUrl(endpoint.host)}:${endpoint.port}/v1/remote/state")
                .header(TvLinkProtocol.HEADER_TOKEN, token)
                .get()
                .build(),
        )
        when (response.code) {
            200 -> Unit
            401 -> throw TvLinkUnauthorizedException()
            409 -> throw TvLinkBusyException()
            else -> throw IOException("读取电视状态失败（${response.code}）")
        }
        return CastRemoteState.fromJson(JSONObject(response.body ?: "{}"))
    }

    fun disconnect(endpoint: CastEndpoint, token: String): Boolean = runCatching {
        if (token.isBlank()) return@runCatching false
        val response = execute(
            Request.Builder()
                .url("http://${hostForUrl(endpoint.host)}:${endpoint.port}/v1/disconnect")
                .header(TvLinkProtocol.HEADER_TOKEN, token)
                .post("".toRequestBody(JSON_MEDIA))
                .build(),
        )
        response.code in 200..299
    }.getOrDefault(false)

    fun discoverTvs(
        windowMs: Long = 6_000L,
        onPeers: (List<CastEndpoint>) -> Unit,
        onError: (String) -> Unit = {},
    ): CastDiscoverySession {
        val session = CastDiscoverySession(
            context = appContext,
            onPeers = onPeers,
            onError = onError,
            serviceTypes = listOf(TvLinkProtocol.SERVICE_TYPE),
        )
        session.start(windowMs)
        return session
    }

    private fun execute(request: Request): TvLinkResponse {
        http.newCall(request).execute().use { response ->
            return TvLinkResponse(response.code(), response.body()?.string())
        }
    }

    private fun hostForUrl(host: String): String =
        if (host.contains(':') && !host.startsWith("[")) "[$host]" else host

    private data class TvLinkResponse(val code: Int, val body: String?)

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val DEFAULT_HTTP: OkHttpClient = PlaybackTransport.client.newBuilder()
            .callTimeout(3, TimeUnit.SECONDS)
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .writeTimeout(2, TimeUnit.SECONDS)
            .build()
    }
}

private class TvLinkClientStore(context: Context) {
    private val prefs = context.getSharedPreferences("hgtv-tv-link-client", Context.MODE_PRIVATE)

    fun endpoint(): CastEndpoint? {
        val host = prefs.getString(KEY_HOST, "").orEmpty()
        val port = prefs.getInt(KEY_PORT, 0)
        if (host.isBlank() || port <= 0) return null
        return CastEndpoint(
            serviceName = prefs.getString(KEY_SERVICE, "").orEmpty(),
            displayName = prefs.getString(KEY_NAME, host).orEmpty(),
            id = prefs.getString(KEY_ID, "").orEmpty(),
            host = host,
            port = port,
        )
    }

    fun savePair(endpoint: CastEndpoint, token: String) {
        prefs.edit()
            .putString(KEY_SERVICE, endpoint.serviceName)
            .putString(KEY_NAME, endpoint.displayName)
            .putString(KEY_ID, endpoint.id)
            .putString(KEY_HOST, endpoint.host)
            .putInt(KEY_PORT, endpoint.port)
            .putString(KEY_TOKEN, token)
            .apply()
        upsertPaired(endpoint)
    }

    fun token(): String = prefs.getString(KEY_TOKEN, "").orEmpty()

    fun clientId(): String {
        val current = prefs.getString(KEY_CLIENT_ID, "").orEmpty()
        if (current.isNotBlank()) return current
        val value = "phone-${CastTokens.token(16)}"
        prefs.edit().putString(KEY_CLIENT_ID, value).apply()
        return value
    }

    fun pairedTvs(): List<CastEndpoint> {
        val raw = prefs.getString(KEY_PAIRED, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val host = item.optString("host").trim()
                val port = item.optInt("port", 0)
                if (host.isBlank() || port <= 0) continue
                add(
                    CastEndpoint(
                        serviceName = item.optString("service"),
                        displayName = item.optString("name").ifBlank { host },
                        id = item.optString("id"),
                        host = host,
                        port = port,
                    ),
                )
            }
        }
    }

    fun forgetTv(id: String) {
        val current = endpoint()
        if (current != null && current.id == id) {
            clearConnection()
        }
        writePaired(pairedTvs().filterNot { it.id == id })
    }

    fun clearConnection() {
        prefs.edit()
            .remove(KEY_SERVICE)
            .remove(KEY_NAME)
            .remove(KEY_ID)
            .remove(KEY_HOST)
            .remove(KEY_PORT)
            .remove(KEY_TOKEN)
            .apply()
    }

    private fun upsertPaired(endpoint: CastEndpoint) {
        writePaired(pairedTvs().filterNot { it.id == endpoint.id } + endpoint)
    }

    private fun writePaired(endpoints: List<CastEndpoint>) {
        val array = JSONArray()
        endpoints.forEach { endpoint ->
            array.put(
                JSONObject()
                    .put("service", endpoint.serviceName)
                    .put("name", endpoint.displayName)
                    .put("id", endpoint.id)
                    .put("host", endpoint.host)
                    .put("port", endpoint.port),
            )
        }
        prefs.edit().putString(KEY_PAIRED, array.toString()).apply()
    }

    private companion object {
        const val KEY_SERVICE = "service"
        const val KEY_NAME = "name"
        const val KEY_ID = "id"
        const val KEY_HOST = "host"
        const val KEY_PORT = "port"
        const val KEY_TOKEN = "token"
        const val KEY_CLIENT_ID = "client-id"
        const val KEY_PAIRED = "paired"
    }
}
