// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.cast

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 电视端设备互联服务。
 *
 * 只负责“谁连着电视、电视在播什么、手机发来的遥控指令”：
 * - 手机 `POST /v1/pair` 选择并配对电视；
 * - 手机 `POST /v1/remote/command` 发遥控指令，电视在主线程执行；
 * - 手机 `GET /v1/remote/state` 读取电视播放状态；
 * - 手机 `POST /v1/media` 上报自己的解密媒体服务地址，电视据此建立拉流会话。
 *
 * 媒体流不经过这里，仍由手机侧 `PhoneCastServer` 提供。
 */
class TvLinkServer(
    private val bindAddress: String,
    private val serviceId: String,
    private val serviceName: String,
    private val authStore: TvLinkAuthStore,
    private val stateProvider: () -> CastRemoteState,
    private val onCommand: (CastRemoteCommand) -> Boolean,
    private val onPaired: (clientId: String, clientName: String, media: TvLinkMediaInfo?) -> Unit,
    private val onDisconnected: (clientId: String) -> Unit,
    private val onMediaChanged: (media: TvLinkMediaInfo?) -> Unit,
    private val preferredPort: Int = TvLinkProtocol.DEFAULT_PORT,
    private val onEvent: (String) -> Unit = {},
) : Closeable {
    private companion object {
        val REMOTE_ACTIONS = setOf(
            CastRemoteActions.PREVIOUS,
            CastRemoteActions.REWIND,
            CastRemoteActions.PLAY_PAUSE,
            CastRemoteActions.FORWARD,
            CastRemoteActions.NEXT,
            CastRemoteActions.SEEK,
            CastRemoteActions.SELECT_EPISODE,
            CastRemoteActions.SET_QUALITY,
            CastRemoteActions.SET_SPEED,
            CastRemoteActions.SET_DECODER,
            CastRemoteActions.SET_DANMAKU_ENABLED,
            CastRemoteActions.SET_DANMAKU_MODE,
            CastRemoteActions.SET_DANMAKU_SPEED,
            CastRemoteActions.SET_DANMAKU_SCALE,
            CastRemoteActions.SET_DANMAKU_ALPHA,
            CastRemoteActions.SET_DANMAKU_AVOID_INFO,
            CastRemoteActions.SYNC_PULL,
            CastRemoteActions.PLAY_SERIES,
        )
    }

    private data class FailureWindow(var failures: Int, var blockedUntil: Long)

    private val running = AtomicBoolean(false)
    private val clientLock = Any()
    private val failures = ConcurrentHashMap<String, FailureWindow>()
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "hgtv-tv-link").apply { isDaemon = true }
    }

    @Volatile private var listener: ServerSocket? = null
    @Volatile private var acceptThread: Thread? = null
    @Volatile private var watchdogThread: Thread? = null
    @Volatile private var activeClientId = ""
    @Volatile private var activeClientName = ""
    @Volatile private var media: TvLinkMediaInfo? = null
    @Volatile private var lastSeenAt = 0L

    val port: Int get() = listener?.localPort ?: 0
    val activePhoneId: String get() = activeClientId
    val activePhoneName: String get() = activeClientName
    val mediaInfo: TvLinkMediaInfo? get() = media
    val pairedClients: List<TvLinkPairedClient> get() = authStore.clients()

    /** 电视设置页撤销某台手机：令牌由调用方删除，这里只负责断开当前活动连接。 */
    fun revoke(clientId: String) {
        val removed = synchronized(clientLock) {
            if (activeClientId != clientId) return@synchronized false
            clearActiveLocked()
            true
        }
        if (removed) {
            runCatching { onDisconnected(clientId) }
            runCatching { onMediaChanged(null) }
        }
    }

    fun revokeAll() {
        val removed = synchronized(clientLock) {
            if (activeClientId.isBlank()) return@synchronized false
            clearActiveLocked()
            true
        }
        if (removed) {
            runCatching { onDisconnected("") }
            runCatching { onMediaChanged(null) }
        }
    }

    @Synchronized
    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            val local = InetAddress.getByName(bindAddress)
            if (!local.isSiteLocalAddress && !local.isLoopbackAddress) {
                throw IOException("只允许绑定局域网地址")
            }
            listener = bindListener(local)
            lastSeenAt = 0L
            onEvent("service_start port=$port")
            acceptThread = Thread(::acceptLoop, "hgtv-tv-link-accept").apply {
                isDaemon = true
                start()
            }
            watchdogThread = Thread(::watchdogLoop, "hgtv-tv-link-watchdog").apply {
                isDaemon = true
                start()
            }
        } catch (problem: Throwable) {
            running.set(false)
            runCatching { listener?.close() }
            listener = null
            throw problem
        }
    }

    private fun bindListener(local: InetAddress): ServerSocket {
        val first = preferredPort.coerceIn(1_024, 65_535)
        val last = minOf(65_535, first + TvLinkProtocol.PORT_SEARCH_COUNT - 1)
        var lastFailure: BindException? = null
        for (candidate in first..last) {
            val socket = ServerSocket()
            try {
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(local, candidate), 16)
                return socket
            } catch (problem: BindException) {
                lastFailure = problem
                runCatching { socket.close() }
            } catch (problem: Throwable) {
                runCatching { socket.close() }
                throw problem
            }
        }
        throw IOException("固定端口 $first-$last 均被占用", lastFailure)
    }

    private fun acceptLoop() {
        while (running.get()) {
            val socket = try {
                listener?.accept() ?: break
            } catch (problem: IOException) {
                if (running.get()) onEvent("accept_failed ${problem.javaClass.simpleName}")
                break
            }
            runCatching {
                executor.execute {
                    socket.use { client ->
                        runCatching { handle(client) }.onFailure { problem ->
                            if (problem !is SocketException) {
                                onEvent("request_failed ${problem.javaClass.simpleName}")
                            }
                        }
                    }
                }
            }.onFailure { runCatching { socket.close() } }
        }
    }

    private fun watchdogLoop() {
        while (running.get()) {
            try {
                Thread.sleep(TvLinkProtocol.WATCHDOG_INTERVAL_MS)
            } catch (_: InterruptedException) {
                return
            }
            val current = now()
            val expire = synchronized(clientLock) {
                if (activeClientId.isBlank()) return@synchronized false
                if (lastSeenAt > 0L && current - lastSeenAt <= TvLinkProtocol.ACTIVE_TIMEOUT_MS) {
                    return@synchronized false
                }
                clearActiveLocked()
                true
            }
            if (expire) {
                onEvent("client_timeout")
                runCatching { onDisconnected("") }
                runCatching { onMediaChanged(null) }
            }
        }
    }

    private fun handle(client: Socket) {
        client.soTimeout = 30_000
        val remote = client.inetAddress
        if (!remote.isSiteLocalAddress && !remote.isLoopbackAddress) {
            writeJson(client, 403, "forbidden", "仅允许局域网访问")
            return
        }
        val input = BufferedInputStream(client.getInputStream())
        val requestLine = readLine(input) ?: throw EOFException("请求行为空")
        val parts = requestLine.split(' ')
        if (parts.size != 3 || !parts[2].startsWith("HTTP/")) {
            writeJson(client, 400, "bad_request", "请求格式错误")
            return
        }
        val method = parts[0].uppercase()
        val target = parts[1]
        val path = target.substringBefore('?')
        val headers = readHeaders(input)
        if (headers == null) {
            writeJson(client, 431, "headers_too_large", "请求头过大")
            return
        }
        if (!validHost(headers["host"].orEmpty())) {
            writeJson(client, 421, "bad_host", "Host 校验失败")
            return
        }
        val ip = remote.hostAddress.orEmpty()
        if (isBlocked(ip)) {
            writeJson(client, 429, "rate_limited", "请求过于频繁")
            return
        }
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        if (contentLength < 0 || contentLength > TvLinkProtocol.MAX_BODY_BYTES) {
            writeJson(client, 413, "body_too_large", "请求体过大")
            return
        }
        val body = if (contentLength > 0) {
            val bytes = ByteArray(contentLength)
            var read = 0
            while (read < bytes.size) {
                val count = input.read(bytes, read, bytes.size - read)
                if (count < 0) throw EOFException("请求体不完整")
                read += count
            }
            String(bytes, Charsets.UTF_8)
        } else ""

        when {
            method == "GET" && path == "/v1/info" -> info(client)
            method == "POST" && path == "/v1/pair" -> pair(client, body)
            method == "POST" && path == "/v1/media" -> updateMedia(client, headers, body)
            method == "POST" && path == "/v1/remote/command" -> command(client, headers, body)
            method == "GET" && path == "/v1/remote/state" -> remoteState(client, headers)
            method == "POST" && path == "/v1/disconnect" -> disconnect(client, headers)
            else -> writeJson(client, 404, "not_found", "接口不存在")
        }
    }

    private fun info(client: Socket) {
        writeJson(
            client,
            200,
            JSONObject()
                .put("role", "tv")
                .put("id", serviceId)
                .put("name", serviceName)
                .put("api", TvLinkProtocol.API_VERSION)
                .put("version", TvLinkProtocol.PROTOCOL_VERSION),
        )
    }

    private fun pair(client: Socket, body: String) {
        val request = try {
            parseJson(body)
        } catch (problem: CastServerException) {
            writeJson(client, problem.status, problem.code, problem.message.orEmpty())
            return
        }
        val clientId = cleanText(request.optString("clientId"), 80)
        val clientName = cleanText(request.optString("clientName"), 64)
        if (clientId.isBlank() || clientName.isBlank()) {
            writeJson(client, 400, "invalid_client", "缺少手机标识")
            return
        }
        val requestedMedia = TvLinkMediaInfo.fromJson(request.optJSONObject("media"))
        val token = CastTokens.token(32)
        val busyName: String
        synchronized(clientLock) {
            if (activeClientId.isNotBlank() && activeClientId != clientId) {
                busyName = activeClientName.ifBlank { "其他手机" }
            } else {
                busyName = ""
            }
            if (busyName.isBlank()) {
                authStore.savePairedClient(clientId, clientName, CastTokens.hash(token))
                activeClientId = clientId
                activeClientName = clientName
                media = requestedMedia
                lastSeenAt = now()
            }
        }
        if (busyName.isNotBlank()) {
            writeJson(
                client,
                409,
                JSONObject()
                    .put("error", "busy")
                    .put("message", "电视已连接其他手机")
                    .put("otherClientName", busyName),
            )
            return
        }
        clearFailures(client.inetAddress.hostAddress.orEmpty())
        onEvent("paired client=${clientId.take(12)}")
        runCatching { onPaired(clientId, clientName, requestedMedia) }
        writeJson(
            client,
            200,
            JSONObject()
                .put("token", token)
                .put("tvId", serviceId)
                .put("tvName", serviceName),
        )
    }

    private fun updateMedia(client: Socket, headers: Map<String, String>, body: String) {
        val token = headers[TvLinkProtocol.HEADER_TOKEN.lowercase()].orEmpty()
        if (!authorized(token)) {
            writeJson(client, 401, "unauthorized", "请先配对")
            return
        }
        val request = try {
            parseJson(body)
        } catch (problem: CastServerException) {
            writeJson(client, problem.status, problem.code, problem.message.orEmpty())
            return
        }
        val next = if (request.optBoolean("active", true)) {
            TvLinkMediaInfo.fromJson(request)
        } else {
            null
        }
        val allowed = synchronized(clientLock) {
            val clientId = authStore.clientForTokenHash(CastTokens.hash(token))?.first
                ?: return@synchronized false
            if (clientId != activeClientId) return@synchronized false
            media = next
            lastSeenAt = now()
            true
        }
        if (!allowed) {
            writeJson(client, 409, "not_active", "当前不是已连接手机")
            return
        }
        runCatching { onMediaChanged(next) }
        writeJson(client, 200, JSONObject().put("ok", true))
    }

    private fun command(client: Socket, headers: Map<String, String>, body: String) {
        val token = headers[TvLinkProtocol.HEADER_TOKEN.lowercase()].orEmpty()
        if (!authorized(token)) {
            writeJson(client, 401, "unauthorized", "请先配对")
            return
        }
        val request = try {
            parseJson(body)
        } catch (problem: CastServerException) {
            writeJson(client, problem.status, problem.code, problem.message.orEmpty())
            return
        }
        val action = cleanText(request.optString("action"), 40)
        if (action !in REMOTE_ACTIONS) {
            writeJson(client, 400, "invalid_action", "不支持的遥控指令")
            return
        }
        val allowed = synchronized(clientLock) {
            val clientId = authStore.clientForTokenHash(CastTokens.hash(token))?.first
                ?: return@synchronized false
            if (clientId != activeClientId) return@synchronized false
            lastSeenAt = now()
            true
        }
        if (!allowed) {
            writeJson(client, 409, "not_active", "当前不是已连接手机")
            return
        }
        val command = CastRemoteCommand(
            seq = 0L,
            action = action,
            value = if (request.has("value")) request.optDouble("value") else null,
            index = if (request.has("index")) request.optInt("index") else null,
            seriesId = cleanText(request.optString("seriesId"), 80).takeIf { it.isNotBlank() },
            title = cleanText(request.optString("title"), 120).takeIf { it.isNotBlank() },
        )
        val handled = runCatching { onCommand(command) }.getOrDefault(false)
        if (!handled) {
            writeJson(client, 503, "unavailable", "电视应用未在前台")
            return
        }
        writeJson(client, 200, JSONObject().put("ok", true))
    }

    private fun remoteState(client: Socket, headers: Map<String, String>) {
        val token = headers[TvLinkProtocol.HEADER_TOKEN.lowercase()].orEmpty()
        if (!authorized(token)) {
            writeJson(client, 401, "unauthorized", "请先配对")
            return
        }
        val allowed = synchronized(clientLock) {
            val clientId = authStore.clientForTokenHash(CastTokens.hash(token))?.first
                ?: return@synchronized false
            if (clientId != activeClientId) return@synchronized false
            lastSeenAt = now()
            true
        }
        if (!allowed) {
            writeJson(client, 409, "not_active", "当前不是已连接手机")
            return
        }
        val state = runCatching { stateProvider() }.getOrDefault(CastRemoteState())
        writeJson(client, 200, state.toJson())
    }

    private fun disconnect(client: Socket, headers: Map<String, String>) {
        val token = headers[TvLinkProtocol.HEADER_TOKEN.lowercase()].orEmpty()
        if (!authorized(token)) {
            writeJson(client, 401, "unauthorized", "请先配对")
            return
        }
        val clientId = authStore.clientForTokenHash(CastTokens.hash(token))?.first.orEmpty()
        val removed = synchronized(clientLock) {
            if (clientId.isBlank() || clientId != activeClientId) return@synchronized false
            clearActiveLocked()
            true
        }
        if (removed) {
            onEvent("client_disconnected client=${clientId.take(12)}")
            runCatching { onDisconnected(clientId) }
            runCatching { onMediaChanged(null) }
        }
        writeJson(client, 200, JSONObject().put("ok", true))
    }

    private fun clearActiveLocked() {
        activeClientId = ""
        activeClientName = ""
        media = null
        lastSeenAt = 0L
    }

    private fun authorized(token: String): Boolean {
        if (token.isBlank()) return false
        return authStore.hasTokenHash(CastTokens.hash(token))
    }

    private fun isBlocked(ip: String): Boolean {
        val window = failures[ip] ?: return false
        if (now() >= window.blockedUntil) return false
        return window.failures >= 5
    }

    private fun recordFailure(ip: String) {
        val current = now()
        val window = failures.computeIfAbsent(ip) { FailureWindow(0, 0L) }
        synchronized(window) {
            if (current >= window.blockedUntil) window.failures = 0
            window.failures++
            if (window.failures >= 5) window.blockedUntil = current + 60_000L
        }
    }

    private fun clearFailures(ip: String) {
        failures.remove(ip)
    }

    private fun validHost(host: String): Boolean {
        if (host.isBlank()) return false
        val normalized = host.lowercase()
        return normalized == "$bindAddress:$port".lowercase() ||
            normalized == "localhost:$port" ||
            normalized == "127.0.0.1:$port" ||
            normalized == "[::1]:$port"
    }

    private fun readHeaders(input: BufferedInputStream): Map<String, String>? {
        val headers = linkedMapOf<String, String>()
        var total = 0
        while (true) {
            val line = readLine(input) ?: throw EOFException("请求头不完整")
            total += line.length + 2
            if (total > TvLinkProtocol.MAX_HEADER_BYTES) return null
            if (line.isEmpty()) return headers
            val colon = line.indexOf(':')
            if (colon <= 0) return null
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            if (name.isEmpty() || value.any(Char::isISOControl)) return null
            headers[name] = value
        }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val output = ByteArrayOutputStream()
        while (output.size() <= TvLinkProtocol.MAX_HEADER_BYTES) {
            val value = input.read()
            if (value < 0) return if (output.size() == 0) null else output.toString("UTF-8")
            if (value == '\n'.code) {
                val bytes = output.toByteArray()
                val length = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) {
                    bytes.size - 1
                } else {
                    bytes.size
                }
                return String(bytes, 0, length, Charsets.UTF_8)
            }
            output.write(value)
        }
        throw IOException("请求行过长")
    }

    private fun parseJson(body: String): JSONObject =
        runCatching { JSONObject(body) }.getOrElse {
            throw CastServerException(400, "invalid_json", "JSON 格式错误", it)
        }

    private fun cleanText(value: String, max: Int): String =
        value.filterNot(Char::isISOControl).trim().take(max)

    private fun writeJson(client: Socket, status: Int, body: JSONObject) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        writeHeaders(
            client,
            status,
            mapOf(
                "Content-Type" to TvLinkProtocol.CONTENT_TYPE_JSON,
                "Content-Length" to bytes.size.toString(),
                "Cache-Control" to "no-store",
                "Connection" to "close",
            ),
        )
        client.getOutputStream().write(bytes)
        client.getOutputStream().flush()
    }

    private fun writeJson(client: Socket, status: Int, code: String, message: String) {
        writeJson(client, status, JSONObject().put("error", code).put("message", message))
    }

    private fun writeHeaders(client: Socket, status: Int, headers: Map<String, String>) {
        val reason = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            409 -> "Conflict"
            413 -> "Payload Too Large"
            421 -> "Misdirected Request"
            429 -> "Too Many Requests"
            431 -> "Request Header Fields Too Large"
            503 -> "Service Unavailable"
            else -> "Error"
        }
        val output = BufferedOutputStream(client.getOutputStream(), 8 * 1024)
        val text = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            headers.forEach { (name, value) -> append(name).append(": ").append(value).append("\r\n") }
            append("\r\n")
        }
        output.write(text.toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private fun now() = System.currentTimeMillis()

    @Synchronized
    override fun close() {
        if (!running.compareAndSet(true, false)) return
        runCatching { listener?.close() }
        listener = null
        acceptThread = null
        watchdogThread = null
        executor.shutdownNow()
        synchronized(clientLock) { clearActiveLocked() }
        onEvent("service_stop")
    }
}
