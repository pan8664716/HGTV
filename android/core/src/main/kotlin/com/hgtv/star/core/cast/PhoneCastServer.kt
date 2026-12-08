// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.cast

import com.hgtv.star.core.MediaCrypto
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.core.StreamExpiredException
import com.hgtv.star.core.VideoChangedException
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.BindException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 手机端局域网明文 MP4 服务。
 *
 * 媒体读取复用 [RemoteVideo]：官方播放模型、CDN 地址、内容密钥和 CENC 索引都只在本机，
 * TV 收到的只有临时会话 ID、短期流令牌和本机局域网 URL。
 */
data class CastClientConflict(
    val incomingClientId: String,
    val incomingClientName: String,
    val activeClientId: String,
    val activeClientName: String,
)

class PhoneCastServer(
    private val bindAddress: String,
    private val http: OkHttpClient,
    private val resolver: CastStreamResolver,
    private val authStore: CastAuthStore,
    val serviceId: String,
    val serviceName: String,
    val decryptEnabled: Boolean = true,
    private val preferredPort: Int = CastProtocol.DEFAULT_PORT,
    private val maxSessions: Int = CastProtocol.DEFAULT_MAX_SESSIONS,
    private val transcoder: CastHlsTranscoder? = null,
    private val rawTranscoder: CastRawTranscoder? = null,
    private val transcodeDir: File? = null,
    private val preferredClientId: String = "",
    private val onClientConflict: (CastClientConflict) -> Unit = {},
    private val onEvent: (String) -> Unit = {},
    private val onRemoteState: (CastRemoteState?) -> Unit = {},
    private val onIdle: () -> Unit = {},
) : Closeable {
    private companion object {
        const val REMOTE_COMMAND_LIMIT = 64
        const val REMOTE_STATE_STALE_MS = 5_000L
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

    data class MediaMetadata(
        val durationMs: Long,
        val videoCodec: String,
        val audioCodec: String,
        val width: Int,
        val height: Int,
    )

    private data class FailureWindow(var failures: Int, var blockedUntil: Long)
    private data class ConnectedClient(
        val name: String,
        val lastSeenAt: Long,
    )
    private data class PrefetchedMedia(
        val info: com.hgtv.star.core.StreamInfo,
        val total: Long,
        val metadata: MediaMetadata,
        val head: ByteArray,
        val localFile: File?,
        val expiresAt: Long,
    )

    private enum class PrefetchState { READY, RUNNING, STARTED }

    private class Session(
        val id: String,
        val videoId: String,
        val clientName: String,
        val seriesTitle: String,
        val episodeNumber: Int,
        val streamToken: String,
        val streamTokenExpiresAt: Long,
        val info: com.hgtv.star.core.StreamInfo,
        val request: CastSessionRequest,
        val total: Long,
        val metadata: MediaMetadata,
        val prefetchedHead: ByteArray,
        initialRemote: RemoteVideo?,
        val localFile: File? = null,
        val hlsSession: CastHlsSession? = null,
    ) : Closeable {
        val createdAt = System.currentTimeMillis()
        val lastAccess = AtomicLong(createdAt)
        private val activeRequests = AtomicLong()
        private val cacheLock = Any()
        private val remoteLock = Any()
        private val closed = AtomicBoolean(false)
        @Volatile
        private var remote: RemoteVideo? = initialRemote
        @Volatile
        private var rawSession: CastRawSession? = null
        @Volatile
        private var readAheadRunning = false
        private var cachedStart = -1L
        private var cachedBytes = ByteArray(0)

        val isClosed: Boolean get() = closed.get()
        val hasActiveRequest: Boolean get() = activeRequests.get() > 0

        fun beginRequest(): Boolean {
            if (closed.get()) return false
            activeRequests.incrementAndGet()
            return !closed.get()
        }

        fun endRequest() {
            activeRequests.decrementAndGet()
        }

        fun touch() {
            lastAccess.set(System.currentTimeMillis())
        }

        fun cached(start: Long, length: Int): ByteArray? {
            synchronized(cacheLock) {
                if (cachedStart < 0 || start < cachedStart) return null
                val offset = start - cachedStart
                if (offset >= cachedBytes.size) return null
                val count = minOf(length.toLong(), cachedBytes.size - offset).toInt()
                if (count <= 0) return null
                return cachedBytes.copyOfRange(offset.toInt(), offset.toInt() + count)
            }
        }

        fun cache(start: Long, bytes: ByteArray) {
            if (bytes.isEmpty()) return
            synchronized(cacheLock) {
                cachedStart = start
                cachedBytes = bytes
            }
        }

        fun clearCache() {
            synchronized(cacheLock) {
                cachedStart = -1L
                cachedBytes = ByteArray(0)
            }
        }

        fun remoteForRead(): RemoteVideo? = remote

        @Synchronized
        fun takeRemoteForRaw(): RemoteVideo? {
            val current = remote
            remote = null
            return current
        }

        @Synchronized
        fun replaceRawSession(next: CastRawSession?): CastRawSession? {
            val previous = rawSession
            rawSession = next
            return previous
        }

        @Synchronized
        fun clearRawSession(value: CastRawSession) {
            if (rawSession === value) rawSession = null
        }

        fun installRemote(value: RemoteVideo): RemoteVideo {
            remote = value
            return value
        }

        fun discardRemote() {
            val current = remote
            remote = null
            runCatching { current?.close() }
            clearCache()
        }

        fun markReadAhead(): Boolean {
            if (closed.get()) return false
            synchronized(remoteLock) {
                if (readAheadRunning) return false
                readAheadRunning = true
                return true
            }
        }

        fun finishReadAhead() {
            synchronized(remoteLock) { readAheadRunning = false }
        }

        fun withRemoteLock(block: () -> ByteArray): ByteArray = synchronized(remoteLock, block)

        fun localRead(start: Long, length: Int): ByteArray? {
            val file = localFile ?: return null
            RandomAccessFile(file, "r").use { input ->
                if (start < 0 || start >= input.length()) return byteArrayOf()
                val count = minOf(length.toLong(), input.length() - start).toInt()
                if (count <= 0) return byteArrayOf()
                val bytes = ByteArray(count)
                input.seek(start)
                input.readFully(bytes)
                return bytes
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            activeRequests.set(0)
            discardRemote()
            localFile?.let { runCatching { it.delete() } }
            hlsSession?.let { runCatching { it.close() } }
            replaceRawSession(null)?.let { runCatching { it.close() } }
        }
    }

    private val running = AtomicBoolean(false)
    private val sessions = ConcurrentHashMap<String, Session>()
    private val connectedClients = ConcurrentHashMap<String, ConnectedClient>()
    private val clientLock = Any()
    private val prefetched = ConcurrentHashMap<String, PrefetchedMedia>()
    private val prefetching = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val prefetchWaiters = ConcurrentHashMap<String, CountDownLatch>()
    private val failures = ConcurrentHashMap<String, FailureWindow>()
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "hgtv-cast").apply { isDaemon = true }
    }
    private val sessionSequence = AtomicLong()
    private var listener: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var cleanupThread: Thread? = null
    private val remoteLock = Any()
    private val remoteCommands = mutableListOf<CastRemoteCommand>()
    private var remoteSequence = 0L
    @Volatile private var remoteState: CastRemoteState? = null
    @Volatile private var _selectedClientId = preferredClientId
    @Volatile private var activeClientId = ""
    @Volatile private var activeClientName = ""

    @Volatile
    private var lastActivityAt = now()

    val port: Int get() = listener?.localPort ?: 0

    val activeSessionCount: Int get() = sessions.size
    val connectedClientCount: Int get() = connectedClients.size
    val connectedClientId: String get() = activeClientId
    val selectedClientId: String get() = _selectedClientId

    val activeSessionLabel: String
        get() = sessions.values.minByOrNull { it.createdAt }?.let { session ->
            when {
                session.seriesTitle.isNotBlank() && session.episodeNumber > 0 ->
                    "《${session.seriesTitle}》第${session.episodeNumber}集"
                session.episodeNumber > 0 -> "第${session.episodeNumber}集"
                session.seriesTitle.isNotBlank() -> session.seriesTitle
                else -> "正在播放"
            }
        }.orEmpty()

    val connectedClientLabel: String
        get() = activeClientName

    fun setSelectedClient(clientId: String?) {
        val target = clientId.orEmpty()
        val retired = synchronized(clientLock) {
            _selectedClientId = target
            if (target == activeClientId || (target.isBlank() && activeClientId.isBlank())) {
                emptyList()
            } else {
                connectedClients.clear()
                activeClientId = ""
                activeClientName = ""
                synchronized(remoteLock) {
                    remoteCommands.clear()
                }
                remoteState = null
                val retire = sessions.values.toList()
                sessions.clear()
                retire
            }
        }
        retired.forEach { session ->
            runCatching { session.close() }
        }
        if (retired.isNotEmpty()) onRemoteState(null)
        if (target.isNotBlank()) onEvent("client_selected client=${target.take(12)}")
    }

    val activeSessionClientName: String
        get() = sessions.values.minByOrNull { it.createdAt }?.clientName.orEmpty()

    val currentRemoteState: CastRemoteState?
        get() = remoteState?.takeIf {
            System.currentTimeMillis() - it.updatedAt <= REMOTE_STATE_STALE_MS
        }

    fun enqueueRemoteCommand(
        action: String,
        value: Double? = null,
        index: Int? = null,
        seriesId: String? = null,
        title: String? = null,
    ): Long = synchronized(remoteLock) {
        if (action !in REMOTE_ACTIONS) throw IllegalArgumentException("不支持的遥控指令")
        val command = CastRemoteCommand(
            seq = ++remoteSequence,
            action = action,
            value = value,
            index = index,
            seriesId = seriesId,
            title = title,
        )
        remoteCommands += command
        while (remoteCommands.size > REMOTE_COMMAND_LIMIT) remoteCommands.removeAt(0)
        command.seq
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
            synchronized(remoteLock) {
                remoteCommands.clear()
                remoteSequence = 0L
            }
            remoteState = null
            cleanupTranscodeDirectory()
            onEvent("service_start port=$port sessions=0")
            acceptThread = Thread(::acceptLoop, "hgtv-cast-accept").apply {
                isDaemon = true
                start()
            }
            cleanupThread = Thread(::cleanupLoop, "hgtv-cast-cleanup").apply {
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
        val last = minOf(65_535, first + CastProtocol.PORT_SEARCH_COUNT - 1)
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
        throw IOException("固定端口 ${first}-${last} 均被占用", lastFailure)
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

    private fun cleanupLoop() {
        while (running.get()) {
            try {
                Thread.sleep(30_000L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
            val current = now()
            val clientRetired = synchronized(clientLock) {
                val active = connectedClients.entries.firstOrNull()
                val shouldRetire = active != null &&
                    current - active.value.lastSeenAt >= CastProtocol.CONNECTED_CLIENT_TTL_MS
                if (shouldRetire) {
                    connectedClients.clear()
                    activeClientId = ""
                    activeClientName = ""
                }
                shouldRetire
            }
            if (clientRetired) {
                remoteState = null
                onRemoteState(null)
            }
            if (clientRetired) onEvent("client_idle")
            sessions.values.filter {
                !it.hasActiveRequest &&
                    current - it.lastAccess.get() >= CastProtocol.IDLE_TIMEOUT_MS
            }.forEach {
                sessions.remove(it.id, it)
                it.close()
                onEvent("session_idle id=${it.id.take(8)}")
            }
            if (sessions.isEmpty() && current - lastActivityAt >= CastProtocol.IDLE_TIMEOUT_MS) {
                onIdle()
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
        val query = target.substringAfter('?', "")
        val headers = readHeaders(input)
        if (headers == null) {
            writeJson(client, 431, "headers_too_large", "请求头过大")
            return
        }
        if (!validHost(headers["host"].orEmpty())) {
            writeJson(client, 421, "bad_host", "Host 校验失败")
            return
        }
        if (isBlocked(remote.hostAddress.orEmpty())) {
            writeJson(client, 429, "rate_limited", "请求过于频繁")
            return
        }
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        if (contentLength < 0 || contentLength > CastProtocol.MAX_BODY_BYTES) {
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

        lastActivityAt = now()
        when {
            method == "GET" && path == "/v1/info" -> info(client)
            method == "POST" && path == "/v1/pair" -> pair(client, remote.hostAddress.orEmpty(), body)
            method == "POST" && path == "/v1/prefetch" -> prefetch(client, headers, body)
            method == "POST" && path == "/v1/sessions" -> createSession(client, remote.hostAddress.orEmpty(), headers, body)
            method == "POST" && path == "/v1/remote/sync" -> syncRemote(client, headers, body)
            method == "POST" && path == "/v1/disconnect" -> disconnectClient(client, headers)
            path.startsWith("/v1/sessions/") -> sessionRoute(client, method, path, query, headers)
            else -> writeJson(client, 404, "not_found", "接口不存在")
        }
    }

    private fun syncRemote(client: Socket, headers: Map<String, String>, body: String) {
        val token = headers[CastProtocol.HEADER_TOKEN.lowercase()].orEmpty()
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
        authStore.clientForTokenHash(CastTokens.hash(token))?.let { (clientId, storedName) ->
            val reportedName = cleanText(request.optString("clientName"), 64)
                .ifBlank { storedName }
            if (reportedName != storedName) {
                authStore.savePairedClient(clientId, reportedName, CastTokens.hash(token))
            }
            val previousName = connectedClients[clientId]?.name
            val conflict = rejectNewClient(clientId, reportedName)
            if (conflict != null) {
                onClientConflict(conflict)
                writeBusy(client, conflict.activeClientName)
                return
            }
            // rejectNewClient 会登记新连接，必须在它之前判断是否是首次上线。
            if (previousName == null || previousName != reportedName) {
                onEvent("client_seen client=${clientId.take(12)}")
            }
        }
        val state = request.optJSONObject("state")?.let(CastRemoteState::fromJson)
        val normalized = state?.copy(updatedAt = System.currentTimeMillis())
        if (normalized != null) {
            remoteState = normalized
            onRemoteState(normalized)
        }
        val since = request.optLong("lastCommandSeq", 0L)
        val snapshot = synchronized(remoteLock) {
            val commands = remoteCommands
                .filter { it.seq > since }
                .takeLast(REMOTE_COMMAND_LIMIT)
            CastRemoteSyncResult(remoteSequence, commands)
        }
        writeJson(
            client,
            200,
            JSONObject()
                .put("latestSeq", snapshot.latestSeq)
                .put(
                    "commands",
                    JSONArray().apply {
                        snapshot.commands.forEach { put(it.toJson()) }
                    },
                ),
        )
    }

    private fun disconnectClient(client: Socket, headers: Map<String, String>) {
        val token = headers[CastProtocol.HEADER_TOKEN.lowercase()].orEmpty()
        if (!authorized(token)) {
            writeJson(client, 401, "unauthorized", "请先配对")
            return
        }
        authStore.clientForTokenHash(CastTokens.hash(token))?.let { (clientId, _) ->
            val removed = synchronized(clientLock) {
                val didRemove = connectedClients.remove(clientId) != null
                if (didRemove) {
                    activeClientId = ""
                    activeClientName = ""
                }
                didRemove
            }
            if (removed) {
                remoteState = null
                onRemoteState(null)
                onEvent("client_disconnected client=${clientId.take(12)}")
            }
        }
        writeJson(client, 200, JSONObject().put("ok", true))
    }

    private fun info(client: Socket) {
        val caps = JSONArray()
        if (decryptEnabled) caps.put("decrypt") else caps.put("link")
        if (transcoder != null) caps.put("h264")
        val json = JSONObject()
            .put("name", serviceName)
            .put("id", serviceId)
            .put("v", CastProtocol.PROTOCOL_VERSION)
            .put("api", CastProtocol.API_VERSION)
            .put(
                "mode",
                when {
                    !decryptEnabled -> "link"
                    transcoder != null -> "h264"
                    else -> "mp4"
                },
            )
            .put("caps", caps)
            .put(
                "stream",
                JSONObject()
                    .put("range", true)
                    .put("mimeTypes", org.json.JSONArray().put(CastProtocol.CONTENT_TYPE_MP4)),
            )
        writeJson(client, 200, json)
    }

    private fun pair(client: Socket, remoteIp: String, body: String) {
        val request = try {
            parseJson(body)
        } catch (problem: CastServerException) {
            writeJson(client, problem.status, problem.code, problem.message.orEmpty())
            return
        }
        val clientName = cleanText(request.optString("clientName"), 64).ifBlank { "TV" }
        val clientId = cleanText(request.optString("clientId"), 128)
        if (clientId.isBlank()) {
            recordFailure(remoteIp)
            writeJson(client, 400, "pair_rejected", "clientId 不能为空")
            return
        }
        clearFailures(remoteIp)
        val conflict = rejectNewClient(clientId, clientName)
        if (conflict != null) {
            onClientConflict(conflict)
            writeBusy(client, conflict.activeClientName)
            return
        }
        val token = CastTokens.token()
        authStore.savePairedClient(clientId, clientName, CastTokens.hash(token))
        onEvent("paired client=${clientId.take(12)}")
        writeJson(
            client,
            200,
            JSONObject().put("token", token).put("name", serviceName),
        )
    }

    private fun rejectNewClient(clientId: String, clientName: String): CastClientConflict? {
        var retiredSessions: List<Session> = emptyList()
        val conflict = synchronized(clientLock) {
            val active = activeClientId
            when {
                active == clientId -> {
                    // 每次已连接 TV 的合法请求都续期，避免 500ms 遥控心跳仍被 30s TTL 清掉。
                    connectedClients[clientId] = ConnectedClient(clientName, now())
                    activeClientName = clientName
                    null
                }
                active.isBlank() && (selectedClientId.isBlank() || selectedClientId == clientId) -> {
                    connectClientLocked(clientId, clientName)
                    null
                }
                selectedClientId == clientId -> {
                    connectedClients.remove(active)
                    retiredSessions = sessions.values.toList()
                    sessions.clear()
                    activeClientId = ""
                    activeClientName = ""
                    remoteState = null
                    synchronized(remoteLock) { remoteCommands.clear() }
                    connectClientLocked(clientId, clientName)
                    null
                }
                else -> CastClientConflict(
                    incomingClientId = clientId,
                    incomingClientName = clientName,
                    activeClientId = active,
                    activeClientName = connectedClients[active]?.name.orEmpty()
                        .ifBlank { activeClientName },
                )
            }
        }
        retiredSessions.forEach { session -> runCatching { session.close() } }
        // 冲突只拒绝新 TV，不能清空当前 TV 的遥控状态；否则另一台设备每次重试都会
        // 让手机控制页先回到“未播放”，再被当前 TV 的下一包心跳恢复。
        return conflict
    }

    private fun connectClientLocked(clientId: String, clientName: String) {
        connectedClients.clear()
        connectedClients[clientId] = ConnectedClient(clientName, now())
        activeClientId = clientId
        activeClientName = clientName
        _selectedClientId = clientId
    }

    private fun writeBusy(client: Socket, otherName: String) {
        val suffix = otherName.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty()
        writeJson(
            client,
            409,
            JSONObject()
                .put("error", "device_busy")
                .put("message", "手机已连接其他电视$suffix")
                .put("otherClientName", otherName),
        )
    }

    private fun parseSessionRequest(body: String): CastSessionRequest {
        val request = parseJson(body)
        val videoId = cleanText(request.optString("videoId"), 128)
        if (videoId.isBlank()) {
            throw CastServerException(400, "invalid_video", "videoId 不能为空")
        }
        return CastSessionRequest(
            videoId = videoId,
            contentType = request.optInt("contentType", 0),
            videoPlatform = request.optInt("videoPlatform", 0),
            maxQuality = request.optInt("maxQuality", 1080).coerceIn(360, 2160),
            startPositionMs = request.optLong("startPositionMs", 0L).coerceAtLeast(0L),
            clientName = cleanText(request.optString("clientName"), 64).ifBlank { "TV" },
            seriesTitle = cleanText(request.optString("seriesTitle"), 80),
            episodeNumber = request.optInt("episodeNumber", 0).coerceAtLeast(0),
            raw = request.optBoolean("raw", false),
        )
    }

    private fun prefetch(client: Socket, headers: Map<String, String>, body: String) {
        if (!authorized(headers[CastProtocol.HEADER_TOKEN.lowercase()].orEmpty())) {
            writeJson(client, 401, "unauthorized", "请先配对")
            return
        }
        val clientIdentity = authStore.clientForTokenHash(
            CastTokens.hash(headers[CastProtocol.HEADER_TOKEN.lowercase()].orEmpty()),
        )
        if (clientIdentity == null) {
            writeJson(client, 401, "unauthorized", "请先配对")
            return
        }
        val conflict = rejectNewClient(clientIdentity.first, clientIdentity.second)
        if (conflict != null) {
            onClientConflict(conflict)
            writeBusy(client, conflict.activeClientName)
            return
        }
        if (!decryptEnabled) {
            writeJson(client, 403, "decrypt_disabled", "请先在手机上开启手机解密")
            return
        }
        val request = try {
            parseSessionRequest(body)
        } catch (problem: CastServerException) {
            writeJson(client, problem.status, problem.code, problem.message.orEmpty())
            return
        }
        if (transcoder != null || rawTranscoder != null) {
            writeJson(
                client,
                202,
                JSONObject().put("state", if (rawTranscoder != null) "raw" else "hls"),
            )
            return
        }
        val state = try {
            ensurePrefetch(request)
        } catch (problem: Throwable) {
            onEvent("prefetch_failed id=${request.videoId.take(12)} reason=${problem.javaClass.simpleName}")
            writeJson(client, 503, "prefetch_failed", "预取任务启动失败")
            return
        }
        val label = when (state) {
            PrefetchState.READY -> "ready"
            PrefetchState.RUNNING -> "running"
            PrefetchState.STARTED -> "queued"
        }
        writeJson(client, 202, JSONObject().put("state", label))
    }

    private fun ensurePrefetch(request: CastSessionRequest): PrefetchState {
        val key = prefetchKey(request)
        cleanupPrefetched()
        if (prefetched[key]?.expiresAt?.let { it > now() } == true) return PrefetchState.READY
        val waiter = CountDownLatch(1)
        if (prefetchWaiters.putIfAbsent(key, waiter) != null) return PrefetchState.RUNNING
        if (!prefetching.add(key)) {
            prefetchWaiters.remove(key, waiter)
            waiter.countDown()
            return PrefetchState.RUNNING
        }
        onEvent("prefetch_start id=${request.videoId.take(12)} transcoded=${transcoder != null}")
        try {
            executor.execute { prefetchNow(request, key, waiter) }
        } catch (problem: Throwable) {
            prefetching.remove(key)
            prefetchWaiters.remove(key, waiter)
            waiter.countDown()
            throw problem
        }
        return PrefetchState.STARTED
    }

    private fun prefetchNow(request: CastSessionRequest, key: String, waiter: CountDownLatch) {
        try {
            val info = resolver.resolve(request).info
            val remote = RemoteVideo(http, info, info.mediaKey(request.videoId))
            try {
                remote.prepare()
                val total = remote.total
                val headSize = minOf(total, CastProtocol.PREFETCH_HEAD_BYTES.toLong()).toInt()
                val head = if (headSize > 0) remote.read(0, headSize) else byteArrayOf()
                val metadata = metadataOf(remote.headBytes(), info)
                putPrefetched(
                    key,
                    PrefetchedMedia(
                        info = info,
                        total = total,
                        metadata = metadata,
                        head = head,
                        localFile = null,
                        expiresAt = now() + CastProtocol.PREFETCH_CACHE_TTL_MS,
                    ),
                )
                onEvent("prefetch_ready id=${request.videoId.take(12)} bytes=${head.size}")
            } finally {
                runCatching { remote.close() }
            }
        } catch (problem: Throwable) {
            onEvent("prefetch_failed id=${request.videoId.take(12)} reason=${problem.javaClass.simpleName}")
        } finally {
            prefetching.remove(key)
            prefetchWaiters.remove(key, waiter)
            waiter.countDown()
        }
    }

    private fun putPrefetched(key: String, value: PrefetchedMedia) {
        cleanupPrefetched()
        if (prefetched.size >= CastProtocol.PREFETCH_CACHE_LIMIT) {
            prefetched.entries.minByOrNull { it.value.expiresAt }?.let { entry ->
                if (prefetched.remove(entry.key, entry.value)) {
                    entry.value.localFile?.let { runCatching { it.delete() } }
                }
            }
        }
        prefetched.put(key, value)?.localFile?.let { runCatching { it.delete() } }
    }

    private fun prefetchKey(request: CastSessionRequest): String =
        "${request.videoId}:${request.contentType}:${request.videoPlatform}:${request.maxQuality}"

    private fun cleanupPrefetched() {
        val current = now()
        prefetched.entries.forEach { entry ->
            if (entry.value.expiresAt <= current && prefetched.remove(entry.key, entry.value)) {
                entry.value.localFile?.let { runCatching { it.delete() } }
            }
        }
    }

    private fun takePrefetched(request: CastSessionRequest): PrefetchedMedia? {
        cleanupPrefetched()
        return prefetched.remove(prefetchKey(request))
    }

    private fun createSession(client: Socket, remoteIp: String, headers: Map<String, String>, body: String) {
        if (!authorized(headers[CastProtocol.HEADER_TOKEN.lowercase()].orEmpty())) {
            writeJson(client, 401, "unauthorized", "请先配对")
            return
        }
        val clientIdentity = authStore.clientForTokenHash(
            CastTokens.hash(headers[CastProtocol.HEADER_TOKEN.lowercase()].orEmpty()),
        )
        if (clientIdentity == null) {
            writeJson(client, 401, "unauthorized", "请先配对")
            return
        }
        val conflict = rejectNewClient(clientIdentity.first, clientIdentity.second)
        if (conflict != null) {
            onClientConflict(conflict)
            writeBusy(client, conflict.activeClientName)
            return
        }
        if (!decryptEnabled) {
            writeJson(client, 403, "decrypt_disabled", "请先在手机上开启手机解密")
            return
        }
        val sessionRequest = try {
            parseSessionRequest(body)
        } catch (problem: CastServerException) {
            writeJson(client, problem.status, problem.code, problem.message.orEmpty())
            return
        }
        if (!makeRoomForSession(sessionRequest)) {
            writeJson(client, 429, "too_many_sessions", "同时播放会话已达上限")
            return
        }
        val started = System.nanoTime()
        val cached = if (transcoder == null) takePrefetched(sessionRequest) else null
        val info = cached?.info ?: try {
            resolver.resolve(sessionRequest).info
        } catch (problem: CastServerException) {
            recordFailure(remoteIp)
            writeJson(client, problem.status, problem.code, problem.message.orEmpty())
            return
        } catch (problem: IOException) {
            onEvent("model_failed ${problem.javaClass.simpleName}")
            writeJson(client, 502, "model_failed", "获取官方播放模型失败")
            return
        } catch (problem: Throwable) {
            onEvent("model_failed ${problem.javaClass.simpleName}")
            writeJson(client, 502, "model_failed", "获取官方播放模型失败")
            return
        }
        val hlsTranscoder = transcoder
        val rawTranscoder = rawTranscoder
        if (sessionRequest.raw && rawTranscoder != null) {
            createRawSession(client, info, sessionRequest, rawTranscoder, started)
            return
        }
        if (hlsTranscoder != null) {
            createHlsSession(client, info, sessionRequest, hlsTranscoder, started)
            return
        }
        val total: Long
        val metadata: MediaMetadata
        var preparedRemote: RemoteVideo? = null
        if (cached != null) {
            total = cached.total
            metadata = cached.metadata
        } else {
            val remote = RemoteVideo(http, info, info.mediaKey(sessionRequest.videoId))
            try {
                remote.prepare()
                total = remote.total
                metadata = metadataOf(remote.headBytes(), info)
                preparedRemote = remote
            } catch (problem: CastServerException) {
                writeJson(client, problem.status, problem.code, problem.message.orEmpty())
                return
            } catch (problem: StreamExpiredException) {
                writeJson(client, 410, "stream_expired", "官方播放地址已过期")
                return
            } catch (problem: VideoChangedException) {
                writeJson(client, 410, "stream_changed", "视频资源已变化")
                return
            } catch (problem: IOException) {
                onEvent("prepare_failed ${problem.javaClass.simpleName}")
                writeJson(client, 422, "decrypt_failed", "媒体索引或解密准备失败")
                return
            } catch (problem: Throwable) {
                onEvent("prepare_failed ${problem.javaClass.simpleName}")
                writeJson(client, 422, "decrypt_failed", "媒体索引或解密准备失败")
                return
            } finally {
                if (preparedRemote == null) runCatching { remote.close() }
            }
        }
        val token = CastTokens.token()
        val id = CastTokens.token(18)
        val session = Session(
            id = id,
            videoId = sessionRequest.videoId,
            clientName = sessionRequest.clientName,
            seriesTitle = sessionRequest.seriesTitle,
            episodeNumber = sessionRequest.episodeNumber,
            streamToken = token,
            streamTokenExpiresAt = now() + CastProtocol.STREAM_TOKEN_TTL_MS,
            info = info,
            request = sessionRequest,
            total = total,
            metadata = metadata,
            prefetchedHead = cached?.head ?: byteArrayOf(),
            initialRemote = preparedRemote,
        )
        sessions[id] = session
        sessionSequence.incrementAndGet()
        val streamUrl = "http://$bindAddress:$port/v1/sessions/$id/stream"
        onEvent(
            "session_create id=${id.take(8)} total=$total quality=${info.quality} prefetched=${cached != null} " +
                "elapsedMs=${(System.nanoTime() - started) / 1_000_000}",
        )
        writeJson(
            client,
            200,
            JSONObject()
                .put("sessionId", id)
                .put("streamUrl", streamUrl)
                .put("streamToken", token)
                .put("mimeType", CastProtocol.CONTENT_TYPE_MP4)
                .put("durationMs", metadata.durationMs)
                .put("quality", info.quality)
                .put("videoCodec", metadata.videoCodec)
                .put("audioCodec", metadata.audioCodec)
                .put("totalBytes", total),
        )
    }

    private fun createHlsSession(
        client: Socket,
        info: com.hgtv.star.core.StreamInfo,
        request: CastSessionRequest,
        transcoder: CastHlsTranscoder,
        started: Long,
    ) {
        val remote = RemoteVideo(http, info, info.mediaKey(request.videoId))
        val hls = try {
            remote.prepare()
            val workDir = transcodeDir ?: throw IOException("HLS 缓存目录不可用")
            transcoder.start(remote, request, workDir)
        } catch (problem: StreamExpiredException) {
            runCatching { remote.close() }
            writeJson(client, 410, "stream_expired", "官方播放地址已过期")
            return
        } catch (problem: VideoChangedException) {
            runCatching { remote.close() }
            writeJson(client, 410, "stream_changed", "视频资源已变化")
            return
        } catch (problem: Throwable) {
            runCatching { remote.close() }
            onEvent("hls_start_failed ${problem.javaClass.simpleName}")
            writeJson(client, 422, "transcode_failed", "H.264 HLS 转码启动失败")
            return
        }
        if (!hls.awaitFirstSegment(20_000L)) {
            val problem = hls.failure
            runCatching { hls.close() }
            onEvent(
                "hls_first_segment_timeout reason=" +
                    (problem?.javaClass?.simpleName ?: "timeout"),
            )
            writeJson(client, 422, "transcode_failed", "H.264 HLS 首片生成失败")
            return
        }
        val token = CastTokens.token()
        val id = CastTokens.token(18)
        val metadata = MediaMetadata(
            durationMs = hls.durationMs,
            videoCodec = "h264",
            audioCodec = "aac",
            width = hls.width,
            height = hls.height,
        )
        val session = Session(
            id = id,
            videoId = request.videoId,
            clientName = request.clientName,
            seriesTitle = request.seriesTitle,
            episodeNumber = request.episodeNumber,
            streamToken = token,
            streamTokenExpiresAt = now() + CastProtocol.STREAM_TOKEN_TTL_MS,
            info = info,
            request = request,
            total = 0L,
            metadata = metadata,
            prefetchedHead = byteArrayOf(),
            initialRemote = null,
            hlsSession = hls,
        )
        sessions[id] = session
        sessionSequence.incrementAndGet()
        val streamUrl = "http://$bindAddress:$port/v1/sessions/$id/hls/index.m3u8"
        onEvent(
            "session_create id=${id.take(8)} hls=true quality=${info.quality} " +
                "elapsedMs=${(System.nanoTime() - started) / 1_000_000}",
        )
        writeJson(
            client,
            200,
            JSONObject()
                .put("sessionId", id)
                .put("streamUrl", streamUrl)
                .put("streamToken", token)
                .put("mimeType", CastProtocol.CONTENT_TYPE_HLS)
                .put("durationMs", metadata.durationMs)
                .put("quality", info.quality)
                .put("videoCodec", metadata.videoCodec)
                .put("audioCodec", metadata.audioCodec)
                .put("totalBytes", 0L),
        )
    }

    private fun createRawSession(
        client: Socket,
        info: com.hgtv.star.core.StreamInfo,
        request: CastSessionRequest,
        transcoder: CastRawTranscoder,
        started: Long,
    ) {
        val remote = RemoteVideo(http, info, info.mediaKey(request.videoId))
        try {
            remote.prepare()
        } catch (problem: StreamExpiredException) {
            runCatching { remote.close() }
            writeJson(client, 410, "stream_expired", "官方播放地址已过期")
            return
        } catch (problem: VideoChangedException) {
            runCatching { remote.close() }
            writeJson(client, 410, "stream_changed", "视频资源已变化")
            return
        } catch (problem: Throwable) {
            runCatching { remote.close() }
            onEvent("raw_prepare_failed ${problem.javaClass.simpleName}")
            writeJson(client, 422, "decrypt_failed", "媒体索引或解密准备失败")
            return
        }
        val metadata = runCatching { metadataOf(remote.headBytes(), info) }.getOrElse {
            runCatching { remote.close() }
            writeJson(client, 422, "metadata_failed", "无法读取媒体信息")
            return
        }
        val token = CastTokens.token()
        val id = CastTokens.token(18)
        val session = Session(
            id = id,
            videoId = request.videoId,
            clientName = request.clientName,
            seriesTitle = request.seriesTitle,
            episodeNumber = request.episodeNumber,
            streamToken = token,
            streamTokenExpiresAt = now() + CastProtocol.STREAM_TOKEN_TTL_MS,
            info = info,
            request = request,
            total = remote.total,
            metadata = metadata,
            prefetchedHead = byteArrayOf(),
            initialRemote = remote,
        )
        sessions[id] = session
        sessionSequence.incrementAndGet()
        val streamUrl = "http://$bindAddress:$port/v1/sessions/$id/raw"
        onEvent(
            "session_create id=${id.take(8)} raw=true quality=${info.quality} " +
                "elapsedMs=${(System.nanoTime() - started) / 1_000_000}",
        )
        writeJson(
            client,
            200,
            JSONObject()
                .put("sessionId", id)
                .put("streamUrl", streamUrl)
                .put("streamToken", token)
                .put("mimeType", CastProtocol.CONTENT_TYPE_RAW)
                .put("raw", true)
                .put("durationMs", metadata.durationMs)
                .put("quality", info.quality)
                .put("videoCodec", "h264")
                .put("audioCodec", "aac")
                .put("totalBytes", remote.total),
        )
    }

    private fun makeRoomForSession(request: CastSessionRequest): Boolean {
        val limit = maxSessions.coerceIn(1, CastProtocol.HARD_MAX_SESSIONS)
        if (sessions.size < limit) return true
        val now = now()
        val sameClient = sessions.values.firstOrNull {
            it.clientName.equals(request.clientName, ignoreCase = true)
        }
        val replaceable = sameClient ?: sessions.values
            .filter {
                !it.hasActiveRequest ||
                    now - it.lastAccess.get() >= CastProtocol.SESSION_REPLACE_IDLE_MS
            }
            .minByOrNull { it.lastAccess.get() }
            ?: return false
        if (!sessions.remove(replaceable.id, replaceable)) return false
        replaceable.close()
        onEvent("session_replaced id=${replaceable.id.take(8)} client=${replaceable.clientName.take(24)}")
        return true
    }

    private fun sessionRoute(
        client: Socket,
        method: String,
        path: String,
        query: String,
        headers: Map<String, String>,
    ) {
        val tail = path.removePrefix("/v1/sessions/")
        val id = tail.substringBefore('/')
        val stream = tail.endsWith("/stream")
        val raw = tail.endsWith("/raw")
        val hlsResource = tail.substringAfter("/hls/", "")
            .takeIf { tail.contains("/hls/") }
        if (id.isBlank()) {
            writeJson(client, 404, "not_found", "会话不存在")
            return
        }
        val session = sessions[id]
        if (session == null || session.isClosed) {
            if (method == "DELETE") {
                writeEmpty(client, 204)
                return
            }
            writeJson(client, 410, "session_expired", "会话已失效")
            return
        }
        if (stream || raw || hlsResource != null) {
            val supplied = headers[CastProtocol.HEADER_STREAM_TOKEN.lowercase()].orEmpty()
            if (now() >= session.streamTokenExpiresAt ||
                !CastTokens.constantTimeEquals(session.streamToken, supplied)
            ) {
                writeJson(client, 401, "stream_unauthorized", "流令牌无效或已过期")
                return
            }
            if (method != "GET" && method != "HEAD") {
                writeJson(client, 405, "method_not_allowed", "不支持该请求方法")
                return
            }
            if (raw) {
                rawSessionRoute(client, query, session)
            } else if (hlsResource != null) {
                hlsSessionRoute(client, method, hlsResource, session)
            } else {
                streamSession(client, method, headers, session)
            }
            return
        }
        if (!authorized(headers[CastProtocol.HEADER_TOKEN.lowercase()].orEmpty())) {
            writeJson(client, 401, "unauthorized", "配对令牌无效")
            return
        }
        when (method) {
            "GET" -> {
                session.touch()
                writeJson(
                    client,
                    200,
                    JSONObject()
                        .put("sessionId", session.id)
                        .put("state", if (session.hasActiveRequest) "streaming" else "ready")
                        .put("totalBytes", session.total)
                        .put("durationMs", session.metadata.durationMs),
                )
            }
            "DELETE" -> {
                sessions.remove(session.id, session)
                session.close()
                onEvent("session_delete id=${session.id.take(8)}")
                writeEmpty(client, 204)
            }
            else -> writeJson(client, 405, "method_not_allowed", "不支持该请求方法")
        }
    }

    private fun hlsSessionRoute(
        client: Socket,
        method: String,
        resource: String,
        session: Session,
    ) {
        val hls = session.hlsSession
        if (hls == null) {
            writeJson(client, 404, "not_found", "HLS 会话不存在")
            return
        }
        val playlist = resource == "index.m3u8"
        val segment = resource.matches(Regex("segment-\\d{5}\\.ts"))
        if (!playlist && !segment) {
            writeJson(client, 404, "not_found", "HLS 资源不存在")
            return
        }
        val file = if (playlist) {
            hls.playlistFile
        } else {
            File(hls.playlistFile.parentFile, resource)
        }
        if (!file.isFile) {
            writeJson(client, 404, "not_found", "HLS 分片尚未生成")
            return
        }
        session.touch()
        val length = file.length()
        writeHeaders(
            client,
            200,
            mapOf(
                "Content-Type" to if (playlist) {
                    CastProtocol.CONTENT_TYPE_HLS
                } else {
                    "video/mp2t"
                },
                "Content-Length" to length.toString(),
                "Cache-Control" to if (playlist) "no-store" else "max-age=3600",
                "Connection" to "close",
            ),
        )
        if (method == "HEAD") return
        file.inputStream().use { input ->
            val output = BufferedOutputStream(client.getOutputStream(), 64 * 1024)
            input.copyTo(output)
            output.flush()
        }
    }

    private fun rawSessionRoute(client: Socket, query: String, session: Session) {
        val transcoder = rawTranscoder
        if (transcoder == null) {
            writeJson(client, 404, "raw_disabled", "手机端未启用原始转码")
            return
        }
        if (!session.beginRequest()) {
            writeJson(client, 410, "session_expired", "会话已失效")
            return
        }
        val startMs = queryParameter(query, "startMs")
            ?.toLongOrNull()
            ?.coerceAtLeast(0L)
            ?: session.request.startPositionMs
        session.touch()
        session.replaceRawSession(null)?.close()
        val remote = session.takeRemoteForRaw()
            ?: RemoteVideo(http, session.info, session.info.mediaKey(session.videoId))
        var sink: ChunkedRawFrameSink? = null
        var job: CastRawSession? = null
        try {
            remote.prepare()
            if (remote.total != session.total) {
                throw CastServerException(410, "stream_changed", "视频资源已变化")
            }
            writeHeaders(
                client,
                200,
                mapOf(
                    "Content-Type" to CastProtocol.CONTENT_TYPE_RAW,
                    "Transfer-Encoding" to "chunked",
                    "Cache-Control" to "no-store",
                    "Connection" to "close",
                ),
            )
            val nextSink = ChunkedRawFrameSink(client.getOutputStream())
            sink = nextSink
            val nextJob = transcoder.start(
                remote,
                session.request.copy(startPositionMs = startMs),
                startMs,
                nextSink,
            )
            job = nextJob
            session.replaceRawSession(nextJob)?.close()
            onEvent("raw_route id=${session.id.take(8)} startMs=$startMs")
            job.await()
        } catch (problem: CastServerException) {
            if (sink == null) {
                writeJson(client, problem.status, problem.code, problem.message.orEmpty())
            } else {
                runCatching { sink.sendError(problem.message ?: "原始转码启动失败") }
            }
        } catch (problem: StreamExpiredException) {
            if (sink == null) {
                writeJson(client, 410, "stream_expired", "官方播放地址已过期")
            } else {
                runCatching { sink.sendError("官方播放地址已过期") }
            }
        } catch (problem: VideoChangedException) {
            if (sink == null) {
                writeJson(client, 410, "stream_changed", "视频资源已变化")
            } else {
                runCatching { sink.sendError("视频资源已变化") }
            }
        } catch (problem: Throwable) {
            onEvent("raw_route_failed id=${session.id.take(8)} reason=${problem.javaClass.simpleName}")
            if (sink == null) {
                writeJson(client, 422, "raw_failed", "原始转码启动失败")
            } else {
                runCatching { sink.sendError(problem.message ?: "原始转码失败") }
            }
        } finally {
            job?.let { session.clearRawSession(it) }
            runCatching { sink?.finish() }
            if (job == null) runCatching { remote.close() }
            session.endRequest()
            session.touch()
        }
    }

    private fun queryParameter(query: String, name: String): String? {
        if (query.isBlank()) return null
        return query.split('&').firstNotNullOfOrNull { pair ->
            val key = pair.substringBefore('=', "")
            if (key != name) null else {
                java.net.URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
            }
        }
    }

    private class ChunkedRawFrameSink(
        outputStream: OutputStream,
    ) : RawFrameSink {
        private val output = BufferedOutputStream(outputStream, 64 * 1024)
        private val closed = AtomicBoolean(false)
        private var pendingBytes = 0
        private var firstVideoFlushed = false

        override val isClosed: Boolean get() = closed.get()

        @Synchronized
        override fun sendConfig(config: RawCodecConfig) {
            val json = JSONObject()
                .put("durationMs", config.durationMs)
                .put("width", config.width)
                .put("height", config.height)
                .put("videoCsd0", encode(config.videoCsd0))
                .put("videoCsd1", encode(config.videoCsd1))
                .put("audioCsd0", encode(config.audioCsd0))
                .put("sampleRate", config.sampleRate)
                .put("channelCount", config.channelCount)
                .toString()
                .toByteArray(Charsets.UTF_8)
            writeFrame(RawCastProtocol.TYPE_CONFIG, 0, 0L, json)
        }

        @Synchronized
        override fun sendVideo(data: ByteArray, presentationTimeUs: Long, keyFrame: Boolean) {
            writeFrame(
                RawCastProtocol.TYPE_VIDEO,
                if (keyFrame) RawCastProtocol.FLAG_KEY_FRAME else 0,
                presentationTimeUs,
                data,
            )
            if (!firstVideoFlushed) {
                firstVideoFlushed = true
                output.flush()
                pendingBytes = 0
            }
        }

        @Synchronized
        override fun sendAudio(data: ByteArray, presentationTimeUs: Long) {
            writeFrame(RawCastProtocol.TYPE_AUDIO, RawCastProtocol.FLAG_HAS_PTS, presentationTimeUs, data)
        }

        @Synchronized
        override fun sendEos() {
            if (!closed.get()) writeFrame(RawCastProtocol.TYPE_EOS, 0, 0L, byteArrayOf())
        }

        @Synchronized
        override fun sendError(message: String) {
            if (!closed.get()) {
                writeFrame(RawCastProtocol.TYPE_ERROR, 0, 0L, message.toByteArray(Charsets.UTF_8))
            }
        }

        @Synchronized
        fun finish() {
            if (!closed.compareAndSet(false, true)) return
            runCatching {
                output.flush()
                output.write("0\r\n\r\n".toByteArray(Charsets.US_ASCII))
                output.flush()
            }
        }

        private fun writeFrame(type: Int, flags: Int, ptsUs: Long, payload: ByteArray) {
            if (closed.get()) throw IOException("原始流已关闭")
            try {
                val header = ByteArray(RawCastProtocol.HEADER_SIZE)
                header[0] = type.toByte()
                header[1] = flags.toByte()
                writeInt(header, 4, payload.size)
                writeLong(header, 8, ptsUs)
                val frameLength = header.size + payload.size
                output.write("${frameLength.toString(16)}\r\n".toByteArray(Charsets.US_ASCII))
                output.write(header)
                output.write(payload)
                output.write("\r\n".toByteArray(Charsets.US_ASCII))
                pendingBytes += frameLength
                if (type == RawCastProtocol.TYPE_CONFIG ||
                    type == RawCastProtocol.TYPE_EOS ||
                    type == RawCastProtocol.TYPE_ERROR ||
                    pendingBytes >= RAW_FLUSH_BYTES
                ) {
                    output.flush()
                    pendingBytes = 0
                }
            } catch (problem: IOException) {
                closed.set(true)
                throw problem
            }
        }

        private fun encode(value: ByteArray?): String =
            if (value == null) {
                ""
            } else {
                buildString(value.size * 2) {
                    value.forEach { byte ->
                        val value = byte.toInt() and 0xFF
                        append("0123456789abcdef"[value ushr 4])
                        append("0123456789abcdef"[value and 0x0F])
                    }
                }
            }

        private fun writeInt(target: ByteArray, offset: Int, value: Int) {
            target[offset] = (value ushr 24).toByte()
            target[offset + 1] = (value ushr 16).toByte()
            target[offset + 2] = (value ushr 8).toByte()
            target[offset + 3] = value.toByte()
        }

        private fun writeLong(target: ByteArray, offset: Int, value: Long) {
            for (index in 0 until 8) {
                target[offset + index] = (value ushr ((7 - index) * 8)).toByte()
            }
        }

        private companion object {
            const val RAW_FLUSH_BYTES = 32 * 1024
        }
    }

    private fun streamSession(client: Socket, method: String, headers: Map<String, String>, session: Session) {
        val range = parseRange(headers["range"].orEmpty(), session.total)
        if (range == null) {
            writeHeaders(
                client,
                416,
                mapOf(
                    "Accept-Ranges" to "bytes",
                    "Content-Range" to "bytes */${session.total}",
                    "Content-Length" to "0",
                    "Connection" to "close",
                ),
            )
            return
        }
        val start = range.first
        val end = range.last
        val length = end - start + 1
        val partial = headers.containsKey("range")
        if (method == "HEAD") {
            writeStreamHeaders(client, partial, start, end, length, session.total)
            return
        }
        val cachedHead = session.prefetchedHead
        val cachedEnd = minOf(end, cachedHead.size.toLong() - 1)
        if (!session.beginRequest()) {
            writeJson(client, 410, "session_expired", "会话已失效")
            return
        }
        var position = start
        val began = System.nanoTime()
        var headersSent = false
        try {
            writeStreamHeaders(client, partial, start, end, length, session.total)
            headersSent = true
            val output = BufferedOutputStream(client.getOutputStream(), 64 * 1024)
            if (start < cachedHead.size && cachedEnd >= start) {
                output.write(cachedHead, start.toInt(), (cachedEnd - start + 1).toInt())
                position = cachedEnd + 1
            }
            while (position <= end && running.get() && !session.isClosed) {
                val wanted = minOf(CastProtocol.MAX_STREAM_CHUNK.toLong(), end - position + 1).toInt()
                val bytes = readSessionBytes(session, position, wanted)
                if (bytes.isEmpty()) throw IOException("上游媒体提前结束")
                val count = minOf(bytes.size.toLong(), end - position + 1).toInt()
                output.write(bytes, 0, count)
                position += count
                session.touch()
            }
            output.flush()
            if (session.localFile == null &&
                position > end &&
                position < session.total &&
                position >= cachedHead.size &&
                position >= CastProtocol.STREAM_READ_AHEAD_MIN_POSITION_BYTES
            ) {
                scheduleSessionReadAhead(session, position)
            }
            onEvent(
                "range id=${session.id.take(8)} start=$start end=$end " +
                    "bytes=${position - start} elapsedMs=${(System.nanoTime() - began) / 1_000_000}",
            )
        } catch (problem: CastServerException) {
            if (!headersSent) writeJson(client, problem.status, problem.code, problem.message.orEmpty())
        } catch (problem: StreamExpiredException) {
            onEvent("range_expired id=${session.id.take(8)}")
            if (!headersSent) writeJson(client, 410, "stream_expired", "官方播放地址已过期")
        } catch (problem: VideoChangedException) {
            if (!headersSent) writeJson(client, 410, "stream_changed", "视频资源已变化")
        } catch (problem: IOException) {
            // 客户端断开时写 socket 也会抛 IOException；关闭本次上游 Call 即可停止对应 Range。
            onEvent("range_closed id=${session.id.take(8)} reason=${problem.javaClass.simpleName}")
        } finally {
            session.endRequest()
        }
    }

    /**
     * 同一会话只保留一条上游连接。
     *
     * TV 播放器每次读取 2MB；会话在响应写完后继续顺序预读 2MB，下一次 Range
     * 通常直接命中内存。这样既避免每个 Range 重建 RemoteVideo，也避免把
     * TV 的播放缓冲完全绑在单次上游 CDN 往返上。
     */
    private fun readSessionBytes(session: Session, start: Long, length: Int): ByteArray {
        session.cached(start, length)?.let { return it }
        session.localRead(start, length)?.let { return it }
        return session.withRemoteLock {
            session.cached(start, length)?.let { return@withRemoteLock it }
            val remote = try {
                ensureSessionRemote(session)
            } catch (problem: Throwable) {
                session.discardRemote()
                throw problem
            }
            try {
                remote.read(start, length)
            } catch (problem: Throwable) {
                session.discardRemote()
                throw problem
            }
        }
    }

    private fun ensureSessionRemote(session: Session): RemoteVideo {
        session.remoteForRead()?.let { return it }
        val next = RemoteVideo(http, session.info, session.info.mediaKey(session.videoId))
        try {
            next.prepare()
            if (next.total != session.total) {
                throw CastServerException(410, "stream_changed", "视频资源已变化")
            }
            return session.installRemote(next)
        } catch (problem: Throwable) {
            runCatching { next.close() }
            throw problem
        }
    }

    private fun scheduleSessionReadAhead(session: Session, start: Long) {
        if (start < 0 || start >= session.total || session.isClosed) return
        val length = minOf(
            CastProtocol.STREAM_READ_AHEAD_BYTES.toLong(),
            session.total - start,
        ).toInt()
        if (length <= 0) return
        if (session.cached(start, length)?.size == length) return
        if (!session.markReadAhead()) return
        executor.execute {
            try {
                val bytes = session.withRemoteLock {
                    session.cached(start, length)?.let { return@withRemoteLock it }
                    ensureSessionRemote(session).read(start, length)
                }
                if (bytes.isNotEmpty() && !session.isClosed) {
                    session.cache(start, bytes)
                    onEvent(
                        "stream_prefetch_ready id=${session.id.take(8)} start=$start bytes=${bytes.size}",
                    )
                }
            } catch (problem: Throwable) {
                if (!session.isClosed) {
                    onEvent(
                        "stream_prefetch_failed id=${session.id.take(8)} " +
                            "reason=${problem.javaClass.simpleName}",
                    )
                }
            } finally {
                session.finishReadAhead()
            }
        }
    }

    private fun writeStreamHeaders(
        client: Socket,
        partial: Boolean,
        start: Long,
        end: Long,
        length: Long,
        total: Long,
    ) {
        writeHeaders(
            client,
            if (partial) 206 else 200,
            buildMap {
                put("Content-Type", CastProtocol.CONTENT_TYPE_MP4)
                put("Accept-Ranges", "bytes")
                put("Content-Length", length.toString())
                if (partial) put("Content-Range", "bytes $start-$end/$total")
                put("Cache-Control", "no-store")
                put("Connection", "close")
            },
        )
    }

    private fun metadataOf(header: ByteArray, info: com.hgtv.star.core.StreamInfo): MediaMetadata {
        fun contains(vararg tags: String): Boolean =
            tags.any { tag ->
                val bytes = tag.toByteArray(Charsets.US_ASCII)
                (0..header.size - bytes.size).any { at ->
                    bytes.indices.all { offset -> header[at + offset] == bytes[offset] }
                }
            }
        val videoCodec = when {
            contains("hvc1", "hev1") -> "hevc"
            contains("avc1", "avc3") -> "h264"
            else -> ""
        }
        val audioCodec = if (contains("mp4a")) "aac" else ""
        return MediaMetadata(
            durationMs = durationMs(header),
            videoCodec = videoCodec,
            audioCodec = audioCodec,
            width = info.videoWidth,
            height = info.videoHeight,
        )
    }

    private fun durationMs(header: ByteArray): Long {
        val typeAt = findFourCc(header, "mvhd") ?: return 0L
        val at = typeAt - 4
        if (at < 0 || at + 20 > header.size) return 0L
        val version = header[at + 8].toInt() and 0xFF
        val timescale: Long
        val duration: Long
        if (version == 1) {
            if (at + 40 > header.size) return 0L
            timescale = readU32(header, at + 28)
            duration = readU64(header, at + 32)
        } else {
            timescale = readU32(header, at + 20)
            duration = readU32(header, at + 24)
        }
        if (timescale <= 0 || duration <= 0) return 0L
        return duration * 1000L / timescale
    }

    private fun findFourCc(data: ByteArray, type: String): Int? {
        val bytes = type.toByteArray(Charsets.US_ASCII)
        if (bytes.isEmpty() || data.size < bytes.size) return null
        for (at in 0..data.size - bytes.size) {
            if (bytes.indices.all { offset -> data[at + offset] == bytes[offset] }) return at
        }
        return null
    }

    private fun readU32(data: ByteArray, at: Int): Long =
        ((data[at].toLong() and 0xFF) shl 24) or
            ((data[at + 1].toLong() and 0xFF) shl 16) or
            ((data[at + 2].toLong() and 0xFF) shl 8) or
            (data[at + 3].toLong() and 0xFF)

    private fun readU64(data: ByteArray, at: Int): Long =
        (readU32(data, at) shl 32) or readU32(data, at + 4)

    private fun parseRange(value: String, total: Long): LongRange? {
        if (value.isBlank()) return if (total > 0) 0L..(total - 1) else null
        if (value.contains(',')) return null
        if (!value.startsWith("bytes=")) return null
        val raw = value.removePrefix("bytes=").trim()
        val startText = raw.substringBefore('-', "")
        val endText = raw.substringAfter('-', "")
        val start = startText.toLongOrNull() ?: return null
        if (start < 0 || start >= total) return null
        val end = if (endText.isBlank()) total - 1 else endText.toLongOrNull() ?: return null
        if (end < start || end >= total) return null
        return start..end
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
            if (total > CastProtocol.MAX_HEADER_BYTES) return null
            if (line.isEmpty()) return headers
            val colon = line.indexOf(':')
            if (colon <= 0) return null
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            if (name.isEmpty() || value.any(Char::isISOControl)) return null
            headers[name] = if (name == "x-cast-token" || name == "x-stream-token") {
                value
            } else {
                value
            }
        }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val output = ByteArrayOutputStream()
        while (output.size() <= CastProtocol.MAX_HEADER_BYTES) {
            val value = input.read()
            if (value < 0) return if (output.size() == 0) null else output.toString("UTF-8")
            if (value == '\n'.code) {
                val bytes = output.toByteArray()
                val length = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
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
                "Content-Type" to CastProtocol.CONTENT_TYPE_JSON,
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
            202 -> "Accepted"
            204 -> "No Content"
            206 -> "Partial Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            410 -> "Gone"
            413 -> "Payload Too Large"
            416 -> "Range Not Satisfiable"
            421 -> "Misdirected Request"
            422 -> "Unprocessable Entity"
            429 -> "Too Many Requests"
            431 -> "Request Header Fields Too Large"
            502 -> "Bad Gateway"
            507 -> "Insufficient Storage"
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

    private fun writeEmpty(client: Socket, status: Int) {
        writeHeaders(client, status, mapOf("Content-Length" to "0", "Connection" to "close"))
    }

    private fun now() = System.currentTimeMillis()

    private fun cleanupTranscodeDirectory() {
        val root = transcodeDir ?: return
        listOf("hgtv-cast-transcode", "hgtv-cast-hls").forEach { name ->
            root.resolve(name).listFiles()?.forEach { file ->
                runCatching { file.deleteRecursively() }
            }
        }
    }

    @Synchronized
    override fun close() {
        if (!running.compareAndSet(true, false)) return
        runCatching { listener?.close() }
        listener = null
        sessions.values.toList().forEach { it.close() }
        sessions.clear()
        prefetched.values.forEach { it.localFile?.let { file -> runCatching { file.delete() } } }
        prefetched.clear()
        executor.shutdownNow()
        acceptThread = null
        cleanupThread = null
        onEvent("service_stop")
    }
}
