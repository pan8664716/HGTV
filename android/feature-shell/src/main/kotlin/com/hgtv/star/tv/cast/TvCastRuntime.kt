// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import android.content.Context
import android.os.SystemClock
import com.hgtv.star.core.StreamInfo
import com.hgtv.star.core.cast.CastSessionRequest
import com.hgtv.star.shared.cast.CastClient
import com.hgtv.star.shared.cast.CastProvider
import com.hgtv.star.shared.cast.CastProviders
import com.hgtv.star.shared.cast.CastEndpoint
import com.hgtv.star.shared.cast.CastPhoneMode
import com.hgtv.star.shared.cast.CastStreamSession
import com.hgtv.star.shared.cast.CastUnauthorizedException
import com.hgtv.star.shared.cast.castDeviceName
import com.hgtv.star.shared.data.PlaybackTransport
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * TV 端手机解密投屏的当前会话。
 *
 * 一集对应一个手机会话；换集先删除旧会话，播放结束或离开播放页再删除当前会话。
 * 这里不保存官方播放地址或密钥。
 */
object TvCastRuntime {
    private fun provider(context: Context): CastProvider = CastProviders.create(context)

    private val lock = Any()
    private var session: CastStreamSession? = null
    private var sessionClient: CastClient? = null
    private var nextSession: CastStreamSession? = null
    private var nextSessionClient: CastClient? = null
    private val sessionHttp by lazy {
        PlaybackTransport.client.newBuilder()
            .callTimeout(5, TimeUnit.MINUTES)
            .readTimeout(5, TimeUnit.MINUTES)
            .writeTimeout(5, TimeUnit.MINUTES)
            .build()
    }
    private val prefetched = ConcurrentHashMap<String, Long>()
    @Volatile private var onlineEndpointId = ""
    @Volatile private var onlineAt = 0L
    @Volatile private var currentHls = false
    @Volatile private var busyClientName = ""
    @Volatile private var busyAt = 0L

    fun connectionEnabled(context: Context): Boolean = provider(context).isEnabled()

    fun isEnabled(context: Context): Boolean {
        val client = provider(context)
        return client.isEnabled() && client.decryptEnabled()
    }

    fun h264TranscodeEnabled(context: Context): Boolean {
        val client = provider(context)
        return client.isEnabled() && client.h264TranscodeEnabled()
    }

    fun phoneMode(context: Context): CastPhoneMode {
        val client = provider(context)
        if (!client.isEnabled()) return CastPhoneMode()
        return client.phoneMode()
    }

    fun applyPhoneMode(context: Context, mode: CastPhoneMode): Boolean {
        val client = provider(context)
        if (!client.isEnabled()) return false
        val previous = client.phoneMode()
        if (previous == mode) return false
        client.setPhoneMode(mode)
        return true
    }

    fun status(context: Context): String {
        val client = provider(context)
        val endpoint = client.endpoint()
        val busy = if (SystemClock.elapsedRealtime() - busyAt < 30_000L) busyClientName else ""
        val online = endpoint != null && endpoint.id == onlineEndpointId &&
            SystemClock.elapsedRealtime() - onlineAt < 30_000L
        return com.hgtv.star.core.cast.CastLink.snapshot(
            enabled = client.isEnabled(),
            endpointName = endpoint?.displayName,
            paired = endpoint != null && client.paired(),
            online = online,
            busyClientName = busy,
        ).label()
    }

    fun decryptStatus(context: Context): String {
        val client = CastClient(context)
        if (!client.isEnabled()) return "尚未连接手机"
        if (!client.decryptEnabled()) return "已连接手机 · 手机解密关闭"
        return status(context)
    }

    fun markOnline(endpoint: CastEndpoint) {
        onlineEndpointId = endpoint.id
        onlineAt = SystemClock.elapsedRealtime()
    }

    fun markOffline() {
        onlineAt = 0L
    }

    fun markBusy(otherClientName: String) {
        busyClientName = otherClientName
        busyAt = SystemClock.elapsedRealtime()
    }

    fun clearBusy() {
        busyAt = 0L
        busyClientName = ""
    }

    fun currentIsHls(): Boolean = currentHls

    fun prefetch(context: Context, request: CastSessionRequest) {
        val client = castClient(context)
        if (!client.isEnabled() || !client.paired()) return
        val key = "${request.videoId}:${request.contentType}:${request.videoPlatform}:${request.maxQuality}"
        val now = SystemClock.elapsedRealtime()
        val previous = prefetched.putIfAbsent(key, now)
        if (previous != null && now - previous < 120_000L) return
        prefetched[key] = now
        if (prefetched.size > 16) {
            prefetched.entries.minByOrNull { it.value }?.let { prefetched.remove(it.key, it.value) }
        }
        // 调用方本来就在预取工作线程上；必须等手机确认已登记任务后再创建会话，
        // 否则两个请求会抢跑，手机会对同一集启动两次转码。
        client.prefetch(request)
    }

    fun createStreamInfo(
        context: Context,
        videoId: String,
        contentType: Int,
        videoPlatform: Int,
        maxQuality: Int,
        startPositionMs: Long,
        seriesTitle: String,
        episodeNumber: Int,
    ): StreamInfo? {
        val client = castClient(context)
        if (!client.isEnabled()) return null
        if (!client.paired()) {
            throw CastUnauthorizedException("请先连接设备互联手机")
        }
        close(context, deleteAsync = false)
        val endpoint = client.endpoint()
            ?: throw IOException("没有可用的手机解密服务")
        val request = sessionRequest(
            context,
            videoId,
            contentType,
            videoPlatform,
            maxQuality,
            startPositionMs,
            seriesTitle,
            episodeNumber,
        )
        val next = createSession(client, endpoint, request)
        synchronized(lock) {
            session = next
            sessionClient = client
        }
        return next.streamInfo().also { currentHls = it.hls }
    }

    /**
     * 提前建立下一集的投屏会话，但**不关闭当前会话**。
     *
     * TV 把返回的 StreamInfo 预热成 RemoteVideo 后挂进 PlaybackPlayer 队列；片尾由播放器
     * 自动切换 media item，不再走 setMediaSource。当前会话要保留到新集真正接上，
     * 否则旧集收尾阶段仍在读的 Range 会被手机端提前删除。
     */
    fun createNextStreamInfo(
        context: Context,
        videoId: String,
        contentType: Int,
        videoPlatform: Int,
        maxQuality: Int,
        startPositionMs: Long,
        seriesTitle: String,
        episodeNumber: Int,
    ): StreamInfo? {
        val client = castClient(context)
        if (!client.isEnabled()) return null
        if (!client.paired()) {
            throw CastUnauthorizedException("请先连接设备互联手机")
        }
        val endpoint = client.endpoint()
            ?: throw IOException("没有可用的手机解密服务")
        val request = sessionRequest(
            context,
            videoId,
            contentType,
            videoPlatform,
            maxQuality,
            startPositionMs,
            seriesTitle,
            episodeNumber,
        )
        val next = createSession(client, endpoint, request)
        val previous: Pair<CastStreamSession?, CastClient?>
        synchronized(lock) {
            previous = nextSession to nextSessionClient
            nextSession = next
            nextSessionClient = client
        }
        deleteLater(previous.first, previous.second)
        return next.streamInfo()
    }

    /**
     * 片尾自动切换成功后，把下一集会话提升为当前会话。
     *
     * 旧会话延迟删除：此时旧 RemoteVideo 可能还在播放器线程上释放最后一个 Range。
     */
    fun promoteNext() {
        val previous: Pair<CastStreamSession?, CastClient?>
        val next: Pair<CastStreamSession?, CastClient?>
        val promotedHls: Boolean
        synchronized(lock) {
            if (nextSession == null) return
            previous = session to sessionClient
            next = nextSession to nextSessionClient
            session = next.first
            sessionClient = next.second
            nextSession = null
            nextSessionClient = null
            promotedHls = next.first?.streamInfo()?.hls == true
        }
        currentHls = promotedHls
        deleteLater(previous.first, previous.second)
    }

    /** 用户换集、退出播放页或取消预热时丢弃尚未接管的下一集会话。 */
    fun cancelNext() {
        val next: Pair<CastStreamSession?, CastClient?>
        synchronized(lock) {
            next = nextSession to nextSessionClient
            nextSession = null
            nextSessionClient = null
        }
        deleteLater(next.first, next.second)
    }

    fun close(context: Context) {
        close(context, deleteAsync = true)
    }

    private fun close(context: Context, deleteAsync: Boolean) {
        val current: CastStreamSession?
        val client: CastClient?
        val queued: CastStreamSession?
        val queuedClient: CastClient?
        synchronized(lock) {
            current = session
            client = sessionClient
            queued = nextSession
            queuedClient = nextSessionClient
            session = null
            sessionClient = null
            nextSession = null
            nextSessionClient = null
        }
        if (current != null && client != null) {
            if (deleteAsync) {
                Thread({
                    runCatching { client.deleteSession(current.sessionId) }
                }, "hgtv-cast-close").apply { isDaemon = true }.start()
            } else {
                runCatching { client.deleteSession(current.sessionId) }
            }
        }
        if (queued != null && queuedClient != null) {
            if (deleteAsync) {
                deleteLater(queued, queuedClient)
            } else {
                runCatching { queuedClient.deleteSession(queued.sessionId) }
            }
        }
    }

    private fun createSession(
        client: CastClient,
        endpoint: CastEndpoint,
        request: CastSessionRequest,
    ): CastStreamSession {
        return try {
            client.createSession(request, endpoint).also { markOnline(endpoint) }
        } catch (problem: IOException) {
            markOffline()
            if (problem is CastUnauthorizedException) throw problem
            val refreshed = refreshEndpoint(client, endpoint) ?: throw problem
            client.rememberEndpoint(refreshed)
            client.createSession(request, refreshed).also { markOnline(refreshed) }
        }
    }

    private fun castClient(context: Context): CastClient =
        CastClient(context.applicationContext, sessionHttp)

    private fun sessionRequest(
        context: Context,
        videoId: String,
        contentType: Int,
        videoPlatform: Int,
        maxQuality: Int,
        startPositionMs: Long,
        seriesTitle: String,
        episodeNumber: Int,
    ) = CastSessionRequest(
        videoId = videoId,
        contentType = contentType,
        videoPlatform = videoPlatform,
        maxQuality = maxQuality,
        startPositionMs = startPositionMs,
        clientName = castDeviceName(context),
        seriesTitle = seriesTitle,
        episodeNumber = episodeNumber,
        raw = true,
    )

    private fun deleteLater(session: CastStreamSession?, client: CastClient?) {
        if (session == null || client == null) return
        Thread({
            runCatching {
                Thread.sleep(3_000L)
                client.deleteSession(session.sessionId)
            }
        }, "hgtv-cast-retire").apply { isDaemon = true }.start()
    }

    private fun refreshEndpoint(client: CastClient, current: CastEndpoint): CastEndpoint? {
        if (current.id.isBlank()) return null
        val found = AtomicReference<CastEndpoint?>()
        val latch = CountDownLatch(1)
        val discovery = client.discover(
            windowMs = 4_000L,
            onPeers = { peers ->
                val match = peers.firstOrNull { it.id == current.id } ?: return@discover
                if (found.compareAndSet(null, match)) latch.countDown()
            },
        )
        try {
            latch.await(4_500L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            discovery.close()
        }
        return found.get()
    }
}
