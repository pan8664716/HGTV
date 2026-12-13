// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.device

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.hgtv.star.core.cast.CastRemoteCommand
import com.hgtv.star.core.cast.TvLinkMediaInfo
import com.hgtv.star.core.cast.TvLinkProtocol
import com.hgtv.star.phone.cast.PhoneCastRuntime
import com.hgtv.star.shared.cast.CastDiscoverySession
import com.hgtv.star.shared.cast.CastEndpoint
import com.hgtv.star.shared.cast.TvLinkBusyException
import com.hgtv.star.shared.cast.TvLinkClient
import com.hgtv.star.shared.cast.TvLinkUnauthorizedException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * 手机端设备互联链路。
 *
 * 方向与旧版相反：手机发现电视、选择电视、配对电视；遥控指令直接 POST 给电视，
 * 电视播放状态由手机每 500ms 拉取。手机解密媒体服务仍由 [PhoneCastRuntime] 管理，
 * 这里只负责把媒体服务地址同步给电视。
 */
object PhoneDeviceLinkRuntime {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hgtv-phone-link").apply { isDaemon = true }
    }
    private val poller = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "hgtv-phone-link-poll").apply { isDaemon = true }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile private var appContext: Context? = null
    private var discovery: CastDiscoverySession? = null
    private var discoveryToken = Any()
    private var pollFuture: ScheduledFuture<*>? = null
    private var mediaJob: Job? = null
    @Volatile private var failures = 0
    private var lastMediaKey = ""
    @Volatile private var connectingEndpointId = ""

    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    fun discover(context: Context) {
        attach(context)
        stopDiscovery()
        val token = Any()
        discoveryToken = token
        PhoneCastRuntime.updateLink {
            it.copy(
                discovering = true,
                connecting = false,
                starting = false,
                error = "",
                tvs = emptyList(),
            )
        }
        val app = context.applicationContext
        val session = TvLinkClient(app).discoverTvs(
            windowMs = TvLinkProtocol.DISCOVERY_WINDOW_MS,
            onPeers = { peers ->
                main.post {
                    if (discoveryToken === token) {
                        PhoneCastRuntime.updateLink { it.copy(tvs = peers) }
                    }
                }
            },
            onError = { message ->
                main.post {
                    if (discoveryToken === token) {
                        PhoneCastRuntime.updateLink {
                            it.copy(discovering = false, error = message)
                        }
                    }
                }
            },
        )
        discovery = session
        main.postDelayed({
            if (discoveryToken === token) {
                discovery = null
                runCatching { session.close() }
                PhoneCastRuntime.updateLink { it.copy(discovering = false) }
            }
        }, TvLinkProtocol.DISCOVERY_CLOSE_DELAY_MS)
    }

    fun stopDiscovery() {
        discoveryToken = Any()
        discovery?.let { runCatching { it.close() } }
        discovery = null
        PhoneCastRuntime.updateLink { it.copy(discovering = false) }
    }

    fun connect(context: Context, endpoint: CastEndpoint) {
        attach(context)
        val state = PhoneCastRuntime.state.value
        val sameAsConnected = state.active && (
            (endpoint.id.isNotBlank() && state.connectedClientId == endpoint.id) ||
                (endpoint.host == state.address && endpoint.port == state.port)
            )
        if (sameAsConnected) return
        val key = endpointKey(endpoint)
        if (state.connecting && connectingEndpointId == key) return
        if (state.active && !sameAsConnected) {
            // 从“已配对电视”切到另一台：先断开旧电视，避免旧链路继续占着活动手机位。
            disconnectInternal(context, "正在切换电视", notifyTv = true)
        }
        stopDiscovery()
        connectingEndpointId = key
        PhoneCastRuntime.updateLink {
            it.copy(
                starting = true,
                connecting = true,
                discovering = false,
                error = "",
                address = endpoint.host,
                port = endpoint.port,
                connectedClientName = endpoint.displayName,
                connectedClientId = endpoint.id,
                selectedClientId = endpoint.id,
            )
        }
        val app = context.applicationContext
        worker.execute {
            val client = TvLinkClient(app)
            val result = runCatching {
                client.probe(endpoint)
                val pair = client.pair(endpoint, currentMedia())
                val saved = endpoint.copy(
                    id = pair.tvId.ifBlank { endpoint.id },
                    displayName = pair.tvName.ifBlank { endpoint.displayName },
                )
                client.savePair(saved, pair.token)
                pair to saved
            }
            result.onSuccess { (_, saved) ->
                if (connectingEndpointId != key) {
                    // 用户已经改连其他电视，撤销这次迟到的配对，避免旧电视继续占着活动手机位。
                    runCatching { client.disconnect(saved, client.token()) }
                    return@onSuccess
                }
                main.post {
                    PhoneCastRuntime.updateLink {
                        it.copy(
                            active = true,
                            starting = false,
                            connecting = false,
                            discovering = false,
                            address = saved.host,
                            port = saved.port,
                            connectedClients = 1,
                            connectedClientName = saved.displayName,
                            connectedClientId = saved.id,
                            selectedClientId = saved.id,
                            error = "",
                        )
                    }
                    startPolling(app)
                    startMediaObserver(app)
                    // 连接电视就启动前台服务：即使“手机解密”关闭，也要保留设备互联通知，
                    // 并让 500ms 状态轮询在手机退后台后继续运行。
                    PhoneCastRuntime.start(app)
                    refreshMedia(app)
                }
            }.onFailure { problem ->
                if (connectingEndpointId != key) return@onFailure
                main.post {
                    PhoneCastRuntime.updateLink {
                        it.copy(
                            active = false,
                            starting = false,
                            connecting = false,
                            error = connectionError(problem),
                        )
                    }
                }
            }
        }
    }

    fun disconnect(context: Context) {
        attach(context)
        disconnectInternal(context, "", notifyTv = true)
        discover(context)
    }

    /**
     * 通知栏「停止服务」：前台服务即将停止，这里只清理链路并通知电视，
     * 不再回头调用 [PhoneCastRuntime.stop]（避免重复 stopService 和误开发现）。
     */
    internal fun disconnectFromService(context: Context) {
        attach(context)
        disconnectInternal(context, "", notifyTv = true, stopMediaService = false)
    }

    fun forgetTv(context: Context, id: String) {
        attach(context)
        if (PhoneCastRuntime.state.value.connectedClientId == id) {
            disconnectInternal(context, "", notifyTv = true)
        }
        // 同时撤销本机媒体服务里发给电视的长期令牌；新方向下一台手机只服务一台电视。
        PhoneCastRuntime.pairedClients(context).forEach { client ->
            PhoneCastRuntime.revokeClient(context, client.tokenHash)
        }
        TvLinkClient(context.applicationContext).forgetTv(id)
    }

    fun pairedTvs(context: Context): List<CastEndpoint> =
        TvLinkClient(context.applicationContext).pairedTvs()

    fun isConnected(): Boolean = PhoneCastRuntime.state.value.active

    fun refreshMedia(context: Context) {
        attach(context)
        lastMediaKey = ""
        sendMediaUpdate(context.applicationContext, currentMedia())
    }

    /**
     * UI 线程调用：只负责入队，返回 false 表示当前没有电视连接。
     * 网络错误通过 [PhoneCastRuntime.state] 的 error 回传。
     */
    fun sendCommand(
        action: String,
        value: Double? = null,
        index: Int? = null,
        seriesId: String? = null,
        title: String? = null,
    ): Boolean {
        val context = appContext ?: return false
        val state = PhoneCastRuntime.state.value
        if (!state.active || state.address.isBlank() || state.port <= 0) return false
        val endpoint = endpointOf(state) ?: return false
        val token = TvLinkClient(context).token()
        if (token.isBlank()) return false
        val command = CastRemoteCommand(
            seq = 0L,
            action = action,
            value = value,
            index = index,
            seriesId = seriesId,
            title = title,
        )
        worker.execute {
            runCatching {
                TvLinkClient(context).sendCommand(endpoint, token, command)
            }.onFailure { problem ->
                if (problem is TvLinkUnauthorizedException) {
                    main.post { disconnectInternal(context, "电视配对已失效") }
                } else {
                    PhoneCastRuntime.updateLink {
                        it.copy(
                            error = problem.message.orEmpty()
                                .ifBlank { "遥控指令发送失败" },
                        )
                    }
                }
            }
        }
        return true
    }

    private fun startPolling(context: Context) {
        pollFuture?.cancel(false)
        failures = 0
        pollFuture = poller.scheduleWithFixedDelay(
            { pollOnce(context.applicationContext) },
            0L,
            TvLinkProtocol.STATE_POLL_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun pollOnce(context: Context) {
        val state = PhoneCastRuntime.state.value
        if (!state.active) return
        val endpoint = endpointOf(state) ?: return
        val client = TvLinkClient(context)
        val token = client.token()
        if (token.isBlank()) {
            main.post { disconnectInternal(context, "电视配对已失效") }
            return
        }
        val result = runCatching { client.fetchState(endpoint, token) }
        result.onSuccess { remote ->
            failures = 0
            PhoneCastRuntime.publishRemote(remote)
        }.onFailure { problem ->
            when (problem) {
                is TvLinkUnauthorizedException -> main.post {
                    disconnectInternal(context, "电视配对已失效")
                }
                is TvLinkBusyException -> main.post {
                    reconnect(context, endpoint)
                }
                else -> {
                    failures++
                    if (failures >= TvLinkProtocol.POLL_FAILURE_LIMIT) {
                        main.post { disconnectInternal(context, "电视连接已断开") }
                    }
                }
            }
        }
    }

    private fun startMediaObserver(context: Context) {
        mediaJob?.cancel()
        lastMediaKey = ""
        mediaJob = scope.launch {
            PhoneCastRuntime.state.collect { state ->
                if (!state.active) return@collect
                val media = mediaOf(state)
                val key = media?.let {
                    "${it.host}:${it.port}:${it.decryptEnabled}:${it.h264TranscodeEnabled}"
                } ?: "none"
                if (key == lastMediaKey) return@collect
                lastMediaKey = key
                sendMediaUpdate(context.applicationContext, media)
            }
        }
    }

    /**
     * 电视服务重启或活动连接被清掉时，手机侧自动重新配对一次。
     * 如果电视已被另一台手机占用，[connect] 会以 409 失败并在页面上显示原因。
     */
    private fun reconnect(context: Context, endpoint: CastEndpoint) {
        if (PhoneCastRuntime.state.value.connecting) return
        pollFuture?.cancel(false)
        pollFuture = null
        mediaJob?.cancel()
        mediaJob = null
        PhoneCastRuntime.updateLink {
            it.copy(
                active = false,
                starting = true,
                connecting = false,
                error = "",
            )
        }
        connect(context, endpoint)
    }

    private fun sendMediaUpdate(context: Context, media: TvLinkMediaInfo?) {
        val state = PhoneCastRuntime.state.value
        if (!state.active) return
        val endpoint = endpointOf(state) ?: return
        val token = TvLinkClient(context).token()
        if (token.isBlank()) return
        worker.execute {
            runCatching {
                TvLinkClient(context).updateMedia(endpoint, token, media)
            }.onFailure { problem ->
                if (problem is TvLinkUnauthorizedException) {
                    main.post { disconnectInternal(context, "电视配对已失效") }
                }
            }
        }
    }

    private fun disconnectInternal(
        context: Context,
        reason: String,
        notifyTv: Boolean = false,
        stopMediaService: Boolean = true,
    ) {
        val state = PhoneCastRuntime.state.value
        val endpoint = endpointOf(state)
        val token = TvLinkClient(context).token()
        pollFuture?.cancel(false)
        pollFuture = null
        mediaJob?.cancel()
        mediaJob = null
        failures = 0
        connectingEndpointId = ""
        if (notifyTv && endpoint != null && token.isNotBlank()) {
            worker.execute {
                runCatching { TvLinkClient(context).disconnect(endpoint, token) }
            }
        }
        PhoneCastRuntime.publishRemote(null)
        PhoneCastRuntime.updateLink {
            it.copy(
                active = false,
                starting = false,
                connecting = false,
                discovering = false,
                connectedClients = 0,
                connectedClientName = "",
                connectedClientId = "",
                selectedClientId = "",
                address = "",
                port = 0,
                error = reason,
            )
        }
        if (stopMediaService) PhoneCastRuntime.stop(context)
    }

    private fun currentMedia(): TvLinkMediaInfo? = mediaOf(PhoneCastRuntime.state.value)

    private fun mediaOf(state: PhoneCastRuntime.State): TvLinkMediaInfo? {
        if (!state.decryptEnabled) return null
        if (!state.mediaActive || state.mediaAddress.isBlank() || state.mediaPort <= 0) return null
        return TvLinkMediaInfo(
            host = state.mediaAddress,
            port = state.mediaPort,
            decryptEnabled = true,
            h264TranscodeEnabled = state.h264TranscodeEnabled,
        )
    }

    private fun endpointOf(state: PhoneCastRuntime.State): CastEndpoint? {
        if (state.address.isBlank() || state.port <= 0) return null
        return CastEndpoint(
            serviceName = "tv-link",
            displayName = state.connectedClientName.ifBlank { state.address },
            id = state.connectedClientId,
            host = state.address,
            port = state.port,
        )
    }

    private fun endpointKey(endpoint: CastEndpoint): String =
        endpoint.id.ifBlank { "${endpoint.host}:${endpoint.port}" }

    private fun connectionError(problem: Throwable): String = when (problem) {
        is TvLinkBusyException -> {
            val other = problem.otherClientName.takeIf { it.isNotBlank() }
            if (other != null) "电视已连接其他手机：$other" else "电视已连接其他手机"
        }
        is TvLinkUnauthorizedException -> "电视配对已失效，请重新连接"
        else -> problem.message.orEmpty().ifBlank { "连接电视失败" }
    }

    internal fun dispose() {
        pollFuture?.cancel(false)
        pollFuture = null
        mediaJob?.cancel()
        mediaJob = null
        scope.cancel()
    }
}
