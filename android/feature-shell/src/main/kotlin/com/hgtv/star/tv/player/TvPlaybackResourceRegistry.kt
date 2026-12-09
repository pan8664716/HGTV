// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.player

import com.hgtv.star.core.Detail
import com.hgtv.star.core.RemoteVideo

/**
 * TV 播放期资源状态：当前播放、队列下一集、旧集收尾与孤儿资源。
 *
 * 这里只集中所有权；关闭时机仍由调用方决定，避免把「可读性」和「生命周期」混成一个方法。
 */
internal class TvPlaybackResourceRegistry {
    var retiringVideo: RemoteVideo? = null
    var retiringHttp: okhttp3.OkHttpClient? = null

    var queuedEpisodeId: String? = null
    var queuedVideo: RemoteVideo? = null
    var queuedHttp: okhttp3.OkHttpClient? = null
    var queuedQuality: String = ""
    var queuedDetail: Detail? = null
    var queuedAt: Long = 0

    private val _orphanResources =
        mutableListOf<Pair<RemoteVideo?, okhttp3.OkHttpClient?>>()

    /** releasePlayer 兜底关闭时才允许清空。 */
    val orphanResources: MutableList<Pair<RemoteVideo?, okhttp3.OkHttpClient?>>
        get() = _orphanResources

    fun hasQueuedEpisode(id: String?): Boolean = queuedEpisodeId != null && queuedEpisodeId == id

    fun queue(
        episodeId: String,
        video: RemoteVideo,
        http: okhttp3.OkHttpClient?,
        quality: String,
        detail: Detail?,
        queuedAt: Long,
    ) {
        queuedEpisodeId = episodeId
        queuedVideo = video
        queuedHttp = http
        queuedQuality = quality
        queuedDetail = detail
        this.queuedAt = queuedAt
    }

    /**
     * 起播路径从队列接管预热资源。
     * 返回后 registry 立即清空所有权，调用方必须把 video / http 转交给当前播放状态。
     */
    fun takeQueuedIf(episodeId: String?): TvPlaybackResource? {
        if (episodeId == null || queuedEpisodeId != episodeId) return null
        val resource = TvPlaybackResource(queuedVideo, queuedHttp)
        queuedVideo = null
        queuedHttp = null
        clearQueuedMetadata()
        return resource
    }

    /** 自动换集路径不依赖 id 校验，由调用方已经完成 mediaId 匹配。 */
    fun takeQueued(): TvPlaybackResource {
        val resource = TvPlaybackResource(queuedVideo, queuedHttp)
        queuedVideo = null
        queuedHttp = null
        clearQueuedMetadata()
        return resource
    }

    fun clearQueuedMetadata() {
        queuedEpisodeId = null
        queuedQuality = ""
        queuedDetail = null
        queuedAt = 0
    }

    fun releaseQueued(closeTransport: (okhttp3.OkHttpClient?) -> Unit) {
        queuedVideo?.let(::runCatchingClose)
        closeTransport(queuedHttp)
        queuedVideo = null
        queuedHttp = null
        clearQueuedMetadata()
    }

    fun orphanQueued() {
        orphanResources += queuedVideo to queuedHttp
        queuedVideo = null
        queuedHttp = null
    }

    fun retire(video: RemoteVideo?, http: okhttp3.OkHttpClient?) {
        retiringVideo = video
        retiringHttp = http
    }

    fun releaseRetiring(closeTransport: (okhttp3.OkHttpClient?) -> Unit) {
        retiringVideo?.let(::runCatchingClose)
        retiringVideo = null
        closeTransport(retiringHttp)
        retiringHttp = null
    }

    fun orphanRetiring() {
        orphanResources += retiringVideo to retiringHttp
        retiringVideo = null
        retiringHttp = null
    }

    fun releaseOrphans(closeTransport: (okhttp3.OkHttpClient?) -> Unit) {
        orphanResources.forEach { (video, http) ->
            video?.let(::runCatchingClose)
            closeTransport(http)
        }
        orphanResources.clear()
    }

    /**
     * 页面切回首页时只摘 Surface，传输延迟关闭。
     * 这条路径要求“先原子摘除所有权，再延迟释放”，因此方法只负责取走状态，
     * 关闭动作由返回值在延迟回调里执行。
     */
    fun takeDeferredRelease(
        currentVideo: RemoteVideo?,
        currentHttp: okhttp3.OkHttpClient?,
    ): TvDeferredPlaybackResources {
        val deferred = TvDeferredPlaybackResources(
            current = TvPlaybackResource(currentVideo, currentHttp),
            queued = TvPlaybackResource(queuedVideo, queuedHttp),
            retiring = TvPlaybackResource(retiringVideo, retiringHttp),
            orphans = orphanResources.map { TvPlaybackResource(it.first, it.second) },
        )
        queuedVideo = null
        queuedHttp = null
        clearQueuedMetadata()
        retiringVideo = null
        retiringHttp = null
        orphanResources.clear()
        return deferred
    }

    private fun runCatchingClose(resource: AutoCloseable) {
        runCatching { resource.close() }
    }
}

internal data class TvPlaybackResource(
    val video: RemoteVideo?,
    val http: okhttp3.OkHttpClient?,
) {
    fun release(closeTransport: (okhttp3.OkHttpClient?) -> Unit) {
        video?.let { runCatching { it.close() } }
        closeTransport(http)
    }
}

internal data class TvDeferredPlaybackResources(
    val current: TvPlaybackResource,
    val queued: TvPlaybackResource,
    val retiring: TvPlaybackResource,
    val orphans: List<TvPlaybackResource>,
) {
    fun release(closeTransport: (okhttp3.OkHttpClient?) -> Unit) {
        current.release(closeTransport)
        queued.release(closeTransport)
        retiring.release(closeTransport)
        orphans.forEach { it.release(closeTransport) }
    }
}
