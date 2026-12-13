// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import android.content.Context
import android.os.SystemClock
import com.hgtv.star.core.StreamInfo
import com.hgtv.star.core.cast.CastSessionRequest
import com.hgtv.star.shared.cast.CastClient
import com.hgtv.star.shared.cast.CastEndpoint
import com.hgtv.star.shared.cast.CastStreamSession
import com.hgtv.star.shared.cast.CastUnauthorizedException
import com.hgtv.star.shared.cast.castDeviceName
import com.hgtv.star.shared.data.PlaybackTransport
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * TV 端手机解密投屏的当前会话。
 *
 * 一集对应一个手机会话；换集先删除旧会话，播放结束或离开播放页再删除当前会话。
 * 这里不保存官方播放地址或密钥。
 */
object TvCastRuntime {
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
    @Volatile private var currentHls = false

    fun isEnabled(context: Context): Boolean {
        val client = CastClient(context)
        return client.isEnabled() && client.decryptEnabled()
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
     * TV 把返回的 StreamInfo 预热成 RemoteVideo 后挂进 ExoPlayer 队列；片尾由播放器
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
    ): CastStreamSession = client.createSession(request, endpoint)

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

}
