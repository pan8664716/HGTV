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

    private fun runCatchingClose(resource: AutoCloseable) {
        runCatching { resource.close() }
    }
}
