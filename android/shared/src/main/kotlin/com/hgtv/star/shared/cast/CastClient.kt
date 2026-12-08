// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.hgtv.star.core.StreamInfo
import com.hgtv.star.core.cast.CastProtocol
import com.hgtv.star.core.cast.CastRemoteCommand
import com.hgtv.star.core.cast.CastRemoteState
import com.hgtv.star.core.cast.CastRemoteSyncResult
import com.hgtv.star.core.cast.CastSessionRequest
import com.hgtv.star.core.cast.CastTokens
import com.hgtv.star.shared.data.PlaybackTransport
import com.hgtv.star.core.toMediaType
import com.hgtv.star.core.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

data class CastEndpoint(
    val serviceName: String,
    val displayName: String,
    val id: String,
    val host: String,
    val port: Int,
)

data class CastPhoneMode(
    val decryptEnabled: Boolean = false,
    val h264TranscodeEnabled: Boolean = false,
)

fun castDeviceName(context: Context? = null): String {
    val resolver = context?.contentResolver
    val systemName = resolver?.let {
        runCatching { Settings.Global.getString(it, "device_name") }.getOrNull()
    }
    return sequenceOf(systemName, Build.MODEL)
        .map { value -> value.orEmpty().trim().take(48) }
        .firstOrNull { it.isNotBlank() }
        .orEmpty()
        .ifBlank { "HGTV TV" }
}

data class CastStreamSession(
    val sessionId: String,
    val streamToken: String,
    val streamUrl: String,
    val quality: String,
    val mimeType: String,
    val durationMs: Long,
    val totalBytes: Long,
    val videoCodec: String,
    val audioCodec: String,
    val requestedQuality: Int,
    val raw: Boolean = false,
) {
    fun streamInfo(): StreamInfo = StreamInfo(
        url = streamUrl,
        key = null,
        quality = quality.ifBlank { "${requestedQuality}P" },
        requestedQuality = requestedQuality,
        actualQuality = requestedQuality,
        requestHeaders = mapOf(CastProtocol.HEADER_STREAM_TOKEN to streamToken),
        cacheKey = "cast",
        plainText = mimeType != CastProtocol.CONTENT_TYPE_HLS,
        contentLength = totalBytes,
        hls = mimeType == CastProtocol.CONTENT_TYPE_HLS,
        raw = raw,
        durationMs = durationMs,
        videoCodec = videoCodec,
    )
}

class CastUnauthorizedException(message: String = "手机投屏服务未配对") : IOException(message)

class CastDeviceBusyException(
    message: String = "手机已连接其他电视",
    val otherClientName: String = "",
) : IOException(message)

/**
 * TV 端访问手机解密服务的协议客户端。
 *
 * 官方 URL、内容密钥和 Cookie 从不经过这里；这里只保存局域网端点、长期配对令牌，
 * 以及当前播放会话的短期流令牌。
 */
class CastClient(
    context: Context,
    private val http: OkHttpClient = PlaybackTransport.client,
) : CastProvider {
    private val appContext = context.applicationContext
    private val store = CastClientStore(appContext)

    override fun endpoint(): CastEndpoint? = store.endpoint()
    override fun paired(): Boolean = store.endpoint() != null && store.token().isNotBlank()
    override fun isEnabled(): Boolean = store.enabled()
    override fun decryptEnabled(): Boolean = store.decryptEnabled()
    override fun h264TranscodeEnabled(): Boolean = store.h264TranscodeEnabled()
    override fun phoneMode(): CastPhoneMode = store.phoneMode()
    override fun setEnabled(enabled: Boolean) {
        store.setEnabled(enabled)
        if (!enabled) store.setPhoneMode(CastPhoneMode())
    }
    override fun setPhoneMode(mode: CastPhoneMode) {
        store.setPhoneMode(mode)
    }
    override fun rememberEndpoint(endpoint: CastEndpoint) = store.saveEndpoint(endpoint)

    override fun probe(endpoint: CastEndpoint): CastPhoneMode {
        val response = execute(
            Request.Builder()
                .url("http://${hostForUrl(endpoint.host)}:${endpoint.port}/v1/info")
                .get()
                .build(),
        )
        if (response.code != 200) throw IOException("手机服务不可用（${response.code}）")
        val json = JSONObject(response.body ?: "{}")
        return parsePhoneMode(json).also(store::setPhoneMode)
    }

    private fun parsePhoneMode(json: JSONObject): CastPhoneMode {
        val hasCap = { name: String ->
            val caps = json.optJSONArray("caps")
            val count = caps?.length() ?: 0
            (0 until count).any { caps?.optString(it) == name }
        }
        val mode = json.optString("mode")
        return when {
            mode == "link" -> CastPhoneMode()
            mode == "h264" -> CastPhoneMode(decryptEnabled = true, h264TranscodeEnabled = true)
            mode == "mp4" -> CastPhoneMode(decryptEnabled = true)
            hasCap("h264") -> CastPhoneMode(decryptEnabled = true, h264TranscodeEnabled = true)
            hasCap("decrypt") -> CastPhoneMode(decryptEnabled = true)
            else -> CastPhoneMode()
        }
    }

    override fun pair(endpoint: CastEndpoint, clientName: String) {
        val body = JSONObject()
            .put("clientName", clientName)
            .put("clientId", store.clientId())
            .toString()
        val response = execute(
            Request.Builder()
                .url("http://${hostForUrl(endpoint.host)}:${endpoint.port}/v1/pair")
                .post(body.toRequestBody(JSON_MEDIA))
                .build(),
        )
        if (response.code == 409) {
            val json = runCatching { JSONObject(response.body ?: "{}") }.getOrNull()
            throw CastDeviceBusyException(
                message = json?.optString("message").orEmpty().ifBlank { "手机已连接其他电视" },
                otherClientName = json?.optString("otherClientName").orEmpty(),
            )
        }
        if (response.code != 200) throw IOException("配对失败（${response.code}）")
        val json = JSONObject(response.body ?: "{}")
        val token = json.optString("token")
        if (token.isBlank()) throw IOException("配对响应缺少令牌")
        store.savePair(endpoint, token)
    }

    fun pair(endpoint: CastEndpoint) = pair(endpoint, castDeviceName(appContext))

    fun discover(
        windowMs: Long = 5_000L,
        onPeers: (List<CastEndpoint>) -> Unit,
    ): CastDiscoverySession = discover(windowMs, onPeers) {}

    override fun disconnect(): Boolean = runCatching {
        val endpoint = store.endpoint() ?: return@runCatching false
        val token = store.token()
        if (token.isBlank()) return@runCatching false
        val response = execute(
            Request.Builder()
                .url("http://${hostForUrl(endpoint.host)}:${endpoint.port}/v1/disconnect")
                .header(CastProtocol.HEADER_TOKEN, token)
                .post("".toRequestBody(JSON_MEDIA))
                .build(),
        )
        response.code in 200..299
    }.getOrDefault(false)

    override fun clearPairing() {
        store.clearToken()
    }

    fun clearConnection() {
        store.clearConnection()
    }

    fun lastConnectionError(): String = store.lastConnectionError()
    fun setLastConnectionError(message: String) {
        store.setLastConnectionError(message.trim())
    }
    fun clearLastConnectionError() {
        store.setLastConnectionError("")
    }

    fun createSession(
        request: CastSessionRequest,
        endpointOverride: CastEndpoint? = null,
    ): CastStreamSession {
        val endpoint = endpointOverride ?: store.endpoint()
            ?: throw IOException("没有可用的手机解密服务")
        val token = store.token()
        if (token.isBlank()) throw CastUnauthorizedException()
        val body = JSONObject()
            .put("videoId", request.videoId)
            .put("contentType", request.contentType)
            .put("videoPlatform", request.videoPlatform)
            .put("maxQuality", request.maxQuality)
            .put("startPositionMs", request.startPositionMs)
            .put("clientName", request.clientName)
            .put("seriesTitle", request.seriesTitle)
            .put("episodeNumber", request.episodeNumber)
            .put("raw", request.raw)
            .toString()
        val response = execute(
            Request.Builder()
                .url("http://${hostForUrl(endpoint.host)}:${endpoint.port}/v1/sessions")
                .header(CastProtocol.HEADER_TOKEN, token)
                .post(body.toRequestBody(JSON_MEDIA))
                .build(),
        )
        if (response.code == 401) throw CastUnauthorizedException()
        if (response.code == 410) throw CastSessionExpiredException()
        if (response.code == 429) throw IOException("手机正在播放其他投屏")
        if (response.code == 403) {
            val message = runCatching {
                JSONObject(response.body ?: "{}").optString("message")
            }.getOrNull().orEmpty()
            throw IOException(message.ifBlank { "请先在手机上开启手机解密" })
        }
        if (response.code != 200) throw IOException("创建播放会话失败（${response.code}）")
        val json = JSONObject(response.body ?: "{}")
        val sessionId = json.optString("sessionId")
        val streamToken = json.optString("streamToken")
        val streamUrl = json.optString("streamUrl")
        if (sessionId.isBlank() || streamToken.isBlank() || streamUrl.isBlank()) {
            throw IOException("播放会话响应不完整")
        }
        return CastStreamSession(
            sessionId = sessionId,
            streamToken = streamToken,
            streamUrl = streamUrl,
            quality = json.optString("quality"),
            mimeType = json.optString("mimeType", CastProtocol.CONTENT_TYPE_MP4),
            durationMs = json.optLong("durationMs", 0L),
            totalBytes = json.optLong("totalBytes", 0L),
            videoCodec = json.optString("videoCodec"),
            audioCodec = json.optString("audioCodec"),
            requestedQuality = request.maxQuality,
            raw = json.optBoolean("raw", false) || response.body?.contains("\"raw\":true") == true,
        )
    }

    fun prefetch(
        request: CastSessionRequest,
        endpointOverride: CastEndpoint? = null,
    ) {
        val endpoint = endpointOverride ?: store.endpoint()
            ?: throw IOException("没有可用的手机解密服务")
        val token = store.token()
        if (token.isBlank()) throw CastUnauthorizedException()
        val body = JSONObject()
            .put("videoId", request.videoId)
            .put("contentType", request.contentType)
            .put("videoPlatform", request.videoPlatform)
            .put("maxQuality", request.maxQuality)
            .put("startPositionMs", request.startPositionMs)
            .put("clientName", request.clientName)
            .put("seriesTitle", request.seriesTitle)
            .put("episodeNumber", request.episodeNumber)
            .toString()
        val response = execute(
            Request.Builder()
                .url("http://${hostForUrl(endpoint.host)}:${endpoint.port}/v1/prefetch")
                .header(CastProtocol.HEADER_TOKEN, token)
                .post(body.toRequestBody(JSON_MEDIA))
                .build(),
        )
        if (response.code == 401) throw CastUnauthorizedException()
        if (response.code != 202 && response.code != 200) {
            throw IOException("预取下一集失败（${response.code}）")
        }
    }

    fun remoteSync(
        state: CastRemoteState,
        lastCommandSeq: Long,
        endpointOverride: CastEndpoint? = null,
    ): CastRemoteSyncResult {
        val endpoint = endpointOverride ?: store.endpoint()
            ?: throw IOException("没有可用的手机解密服务")
        val token = store.token()
        if (token.isBlank()) throw CastUnauthorizedException()
        val body = JSONObject()
            .put("state", state.toJson())
            .put("lastCommandSeq", lastCommandSeq)
            .put("clientName", castDeviceName(appContext))
            .toString()
        val response = execute(
            Request.Builder()
                .url("http://${hostForUrl(endpoint.host)}:${endpoint.port}/v1/remote/sync")
                .header(CastProtocol.HEADER_TOKEN, token)
                .post(body.toRequestBody(JSON_MEDIA))
                .build(),
        )
        if (response.code == 401) throw CastUnauthorizedException()
        if (response.code == 409) {
            val json = runCatching {
                JSONObject(response.body ?: "{}")
            }.getOrNull()
            val message = json?.optString("message").orEmpty()
            throw CastDeviceBusyException(
                message = message.ifBlank { "手机已连接其他电视" },
                otherClientName = json?.optString("otherClientName").orEmpty(),
            )
        }
        if (response.code != 200) throw IOException("遥控状态同步失败（${response.code}）")
        val json = JSONObject(response.body ?: "{}")
        return CastRemoteSyncResult(
            latestSeq = json.optLong("latestSeq", lastCommandSeq),
            commands = CastRemoteCommand.listFromJson(json.optJSONArray("commands")),
        )
    }

    fun deleteSession(sessionId: String, endpointOverride: CastEndpoint? = null) {
        if (sessionId.isBlank()) return
        val endpoint = endpointOverride ?: store.endpoint() ?: return
        val token = store.token()
        if (token.isBlank()) return
        runCatching {
            execute(
                Request.Builder()
                    .url("http://${hostForUrl(endpoint.host)}:${endpoint.port}/v1/sessions/$sessionId")
                    .header(CastProtocol.HEADER_TOKEN, token)
                    .delete()
                    .build(),
            )
        }
    }

    override fun discover(
        windowMs: Long,
        onPeers: (List<CastEndpoint>) -> Unit,
        onError: (String) -> Unit,
    ): CastDiscoverySession {
        val session = CastDiscoverySession(appContext, onPeers, onError)
        session.start(windowMs)
        return session
    }

    private fun execute(request: Request): CastResponse {
        http.newCall(request).execute().use { response ->
            val body = response.body()?.string()
            return CastResponse(response.code(), body)
        }
    }

    private fun hostForUrl(host: String): String =
        if (host.contains(':') && !host.startsWith("[")) "[$host]" else host

    private data class CastResponse(val code: Int, val body: String?)

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}

class CastSessionExpiredException(message: String = "手机播放会话已失效") : IOException(message)

private class CastClientStore(context: Context) {
    private val prefs = context.getSharedPreferences("hgtv-cast-client", Context.MODE_PRIVATE)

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

    fun saveEndpoint(endpoint: CastEndpoint) {
        prefs.edit()
            .putString(KEY_SERVICE, endpoint.serviceName)
            .putString(KEY_NAME, endpoint.displayName)
            .putString(KEY_ID, endpoint.id)
            .putString(KEY_HOST, endpoint.host)
            .putInt(KEY_PORT, endpoint.port)
            .apply()
    }

    fun savePair(endpoint: CastEndpoint, token: String) {
        saveEndpoint(endpoint)
        prefs.edit().putString(KEY_TOKEN, token).apply()
    }

    fun token(): String = prefs.getString(KEY_TOKEN, "").orEmpty()
    fun clearToken() = prefs.edit().remove(KEY_TOKEN).apply()

    fun clearConnection() {
        prefs.edit()
            .remove(KEY_SERVICE)
            .remove(KEY_NAME)
            .remove(KEY_ID)
            .remove(KEY_HOST)
            .remove(KEY_PORT)
            .remove(KEY_TOKEN)
            .putBoolean(KEY_ENABLED, false)
            .putBoolean(KEY_DECRYPT_ENABLED, false)
            .putBoolean(KEY_H264_ENABLED, false)
            .remove(KEY_LAST_CONNECTION_ERROR)
            .apply()
    }

    fun lastConnectionError(): String =
        prefs.getString(KEY_LAST_CONNECTION_ERROR, "").orEmpty()

    fun setLastConnectionError(value: String) {
        prefs.edit().putString(KEY_LAST_CONNECTION_ERROR, value).apply()
    }

    fun clientId(): String {
        val current = prefs.getString(KEY_CLIENT_ID, "").orEmpty()
        if (current.isNotBlank()) return current
        val value = "tv-${CastTokens.token(16)}"
        prefs.edit().putString(KEY_CLIENT_ID, value).apply()
        return value
    }

    fun enabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)
    fun setEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()
    fun decryptEnabled(): Boolean = prefs.getBoolean(KEY_DECRYPT_ENABLED, false)
    fun h264TranscodeEnabled(): Boolean =
        prefs.getBoolean(KEY_H264_ENABLED, false)
    fun phoneMode() = CastPhoneMode(decryptEnabled(), h264TranscodeEnabled())
    fun setPhoneMode(value: CastPhoneMode) {
        if (value == phoneMode()) return
        prefs.edit()
            .putBoolean(KEY_DECRYPT_ENABLED, value.decryptEnabled)
            .putBoolean(KEY_H264_ENABLED, value.h264TranscodeEnabled)
            .apply()
    }

    companion object {
        private const val KEY_SERVICE = "service"
        private const val KEY_NAME = "name"
        private const val KEY_ID = "id"
        private const val KEY_HOST = "host"
        private const val KEY_PORT = "port"
        private const val KEY_TOKEN = "token"
        private const val KEY_CLIENT_ID = "client-id"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_DECRYPT_ENABLED = "decrypt-enabled"
        private const val KEY_H264_ENABLED = "h264-transcode-enabled"
        private const val KEY_LAST_CONNECTION_ERROR = "last-connection-error"
    }
}

class CastDiscoverySession(
    context: Context,
    private val onPeers: (List<CastEndpoint>) -> Unit,
    private val onError: (String) -> Unit,
) : Closeable {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val main = Handler(Looper.getMainLooper())
    private val peers = ConcurrentHashMap<String, CastEndpoint>()
    private val resolving = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val listeners = mutableListOf<Pair<String, NsdManager.DiscoveryListener>>()
    @Volatile private var closed = false
    @Volatile private var stopPosted = false

    fun start(windowMs: Long) {
        if (closed) return
        if (nsd == null) {
            reportError("本机不支持 mDNS")
            return
        }
        discover(CastProtocol.SERVICE_TYPE)
        discover(CastProtocol.LEGACY_SERVICE_TYPE)
        main.postDelayed({
            if (closed) return@postDelayed
            stopPosted = true
            stopDiscovery()
            onPeers(peers.values.sortedBy { it.displayName })
        }, windowMs.coerceAtLeast(1_000L))
    }

    private fun discover(type: String) {
        val manager = nsd ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                reportError("mDNS 发现启动失败（$errorCode）")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                if (closed || !resolving.add(info.serviceName)) return
                runCatching {
                    manager.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                            resolving.remove(serviceInfo.serviceName)
                        }

                        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                            resolving.remove(serviceInfo.serviceName)
                            val host = serviceInfo.host?.hostAddress.orEmpty()
                            if (closed || host.isBlank() || serviceInfo.port <= 0) return
                            val txt = attributes(serviceInfo)
                            val id = txt["id"].orEmpty()
                            val name = txt["name"].orEmpty().ifBlank {
                                serviceInfo.serviceName.removeSuffix(".")
                            }
                            val endpoint = CastEndpoint(
                                serviceName = serviceInfo.serviceName,
                                displayName = name,
                                id = id,
                                host = preferredAddress(serviceInfo),
                                port = serviceInfo.port,
                            )
                            peers[endpoint.serviceName] = endpoint
                            main.post {
                                if (!closed) onPeers(peers.values.sortedBy { it.displayName })
                            }
                        }
                    })
                }.onFailure { resolving.remove(info.serviceName) }
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                peers.remove(info.serviceName)
                resolving.remove(info.serviceName)
                main.post {
                    if (!closed) onPeers(peers.values.sortedBy { it.displayName })
                }
            }
        }
        listeners += type to listener
        runCatching { manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { reportError("mDNS 发现不可用") }
    }

    private fun attributes(info: NsdServiceInfo): Map<String, String> {
        if (Build.VERSION.SDK_INT < 21) return emptyMap()
        return runCatching {
            info.attributes.orEmpty().mapValues { (_, bytes) -> String(bytes, Charsets.UTF_8) }
        }.getOrDefault(emptyMap())
    }

    private fun preferredAddress(info: NsdServiceInfo): String {
        val host = info.host
        if (host is Inet4Address) return host.hostAddress.orEmpty()
        return host?.hostAddress.orEmpty()
    }

    private fun stopDiscovery() {
        val manager = nsd ?: return
        listeners.forEach { (_, listener) ->
            runCatching { manager.stopServiceDiscovery(listener) }
        }
    }

    private fun reportError(message: String) {
        main.post { if (!closed) onError(message) }
    }

    override fun close() {
        if (closed) return
        closed = true
        stopDiscovery()
        listeners.clear()
        peers.clear()
        resolving.clear()
    }
}
