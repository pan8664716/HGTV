// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.architecture

import com.hgtv.star.core.PlaybackCache
import com.hgtv.star.core.PlaybackProfile
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.core.Series
import com.hgtv.star.core.StreamInfo
import com.hgtv.star.shared.content.ContentService
import com.hgtv.star.shared.data.PlaybackTransport
import com.hgtv.star.shared.media.PlaybackFailures
import okhttp3.OkHttpClient

/**
 * TV / Phone 共用的播放源获取门面。
 *
 * 页面仍然负责何时请求、展示什么状态、以及把准备好的 [RemoteVideo] 挂到播放器；
 * 这里统一三件容易写漏的事：
 * * 取地址始终走同一组参数；
 * * 本地准备失败时一定关闭已经创建的 [RemoteVideo]；
 * * 地址 / 索引作废使用同一个键与顺序。
 */
class PlaybackSourceCoordinator(
    private val client: OkHttpClient = PlaybackTransport.client,
    private val sourceId: String = Series.PLATFORM_HONGGUO,
    private val mediaId: String = "",
) {
    /** 当前来源平台 ID；推荐预热用它定位详情与地址来源。 */
    val platformId: String get() = sourceId

    /** 同一套传输层，切到某一部剧对应的来源与 mediaId。 */
    fun forSeries(series: Series?): PlaybackSourceCoordinator {
        if (series == null) return this
        val id = series.platformId.ifBlank { Series.PLATFORM_HONGGUO }
        if (id == sourceId && series.id == mediaId) return this
        return PlaybackSourceCoordinator(client, id, series.id)
    }

    fun stream(
        episodeId: String,
        maxQuality: Int,
        playback: PlaybackProfile,
        queue: List<String> = emptyList(),
        direct: Boolean = false,
    ): StreamInfo =
        ContentService.stream(
            sourceId = sourceId,
            mediaId = mediaId.ifBlank { episodeId },
            episodeId = episodeId,
            maxQuality = maxQuality,
            direct = direct,
            extras = buildMap {
                put("contentType", playback.contentType.toString())
                put("videoPlatform", playback.videoPlatform.toString())
                // 批量播放模型的后续集；红果实现用它减少请求数，其他平台忽略。
                if (queue.isNotEmpty()) put("queue", queue.joinToString(","))
            },
        )

    /**
     * 准备一份可挂到播放器的源。
     *
     * [beforePrepare] 用于保留页面侧的必要差异（例如调试故障注入），它在
     * `RemoteVideo` 创建之后、真正读索引之前执行。任何异常都会先关闭这一份源。
     */
    fun prepare(
        episodeId: String,
        info: StreamInfo,
        beforePrepare: ((RemoteVideo) -> Unit)? = null,
    ): RemoteVideo {
        val remote=RemoteVideo(client,info,info.mediaKey(cacheEpisodeId(episodeId)))
        return try {
            beforePrepare?.invoke(remote)
            remote.prepare()
            remote
        } catch(problem: Throwable) {
            runCatching { remote.close() }
            throw problem
        }
    }

    fun load(
        episodeId: String,
        maxQuality: Int,
        playback: PlaybackProfile,
        queue: List<String> = emptyList(),
        direct: Boolean = false,
        beforePrepare: ((RemoteVideo) -> Unit)? = null,
    ): RemoteVideo = prepare(
        episodeId,
        stream(episodeId,maxQuality,playback,queue,direct),
        beforePrepare,
    )

    /**
     * 创建并预热一份源。
     *
     * [warm] 由调用方决定预热级别（地址级已经由 [stream] 完成，这里是元数据或首块），
     * 预热失败时同样保证关闭这一份源。
     */
    fun warm(
        episodeId: String,
        info: StreamInfo,
        warm: (RemoteVideo) -> Unit = { it.warm() },
    ): RemoteVideo {
        val remote=RemoteVideo(client,info,info.mediaKey(cacheEpisodeId(episodeId)))
        return try {
            warm(remote)
            remote
        } catch(problem: Throwable) {
            runCatching { remote.close() }
            throw problem
        }
    }

    /** 丢掉这一集的地址与索引；[info] 为空时只清地址。 */
    fun invalidate(episodeId: String, info: StreamInfo? = null) {
        // 平台没有失效能力时返回 false，只清宿主侧索引缓存。
        runCatching { ContentService.forgetStreamAllQualities(sourceId, episodeId) }
        info?.let {
            runCatching { PlaybackCache.invalidateIndex(it.mediaKey(cacheEpisodeId(episodeId))) }
        }
    }

    private fun cacheEpisodeId(episodeId: String): String =
        // 全平台统一前缀键：索引缓存互不串台；旧键的缓存会在 TTL 后自然淘汰。
        "$sourceId:$episodeId"

    fun host(info: StreamInfo): String =
        runCatching { java.net.URI(info.url).host }.getOrNull().orEmpty()

    /**
     * 把同一档位的下一个 CDN 地址提升为主地址。
     *
     * 只在传输层重试时调用；不更换设备号，也不改写用户设置。
     */
    fun switchHost(info: StreamInfo): StreamInfo {
        val urls = (listOf(info.url) + info.backupUrls).filter { it.isNotBlank() }.distinct()
        if (urls.size < 2) return info
        val rotated = urls.drop(1) + urls.first()
        return info.copy(url = rotated.first(), backupUrls = rotated.drop(1))
    }

    fun dropTransport(hosts: Collection<String>) {
        PlaybackFailures.dropTransportCaches(hosts)
    }
}
