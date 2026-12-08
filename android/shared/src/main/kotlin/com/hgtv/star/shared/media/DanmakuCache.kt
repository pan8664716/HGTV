// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.media

import com.hgtv.star.core.Danmaku

/**
 * TV / 手机播放页共用的弹幕内存缓存。
 *
 * 换集时弹幕如果才开始拉接口，首窗仍要等网络；先把下一集整包预热好，
 * 换集瞬间就能交给 [DanmakuLoader] 铺屏。缓存键含内容平台，避免不同插件
 * 的同一集 ID 撞车；只保留最近几集，控制内存。
 */
object DanmakuMemoryCache {
    private const val MAX_EPISODES = 8
    private val values = LinkedHashMap<String, List<Danmaku>>()

    @Synchronized
    fun contains(platformId: String, seriesId: String, episodeId: String): Boolean =
        values.containsKey(key(platformId, seriesId, episodeId))

    @Synchronized
    fun get(platformId: String, seriesId: String, episodeId: String): List<Danmaku>? =
        values[key(platformId, seriesId, episodeId)]

    @Synchronized
    fun put(platformId: String, seriesId: String, episodeId: String, items: List<Danmaku>) {
        if (items.isEmpty()) return
        val key = key(platformId, seriesId, episodeId)
        values.remove(key)
        values[key] = items
        while (values.size > MAX_EPISODES) {
            val oldest = values.keys.firstOrNull() ?: break
            values.remove(oldest)
        }
    }

    /** 阻塞预热一集，调用方负责放到自己的后台线程。 */
    fun preload(
        platformId: String,
        seriesId: String,
        episodeId: String,
        source: DanmakuSource,
    ) {
        if (contains(platformId, seriesId, episodeId)) return
        val collected = mutableListOf<Danmaku>()
        runCatching {
            source.load(
                platformId = platformId,
                seriesId = seriesId,
                episodeId = episodeId,
                shouldStop = { false },
                onWindow = { partial ->
                    collected.clear()
                    collected.addAll(partial)
                },
            )
        }
        if (collected.isNotEmpty()) put(platformId, seriesId, episodeId, collected)
    }

    /** 把直接网络源包成缓存源；中间窗口照常边拉边画，全量返回后写入缓存。 */
    fun cached(source: DanmakuSource): DanmakuSource = CachedDanmakuSource(source)

    private fun key(platformId: String, seriesId: String, episodeId: String): String =
        "$platformId:$seriesId:$episodeId"
}

/** 加载源包装：缓存命中立即整包交付，未命中走原源。 */
class CachedDanmakuSource(
    private val actual: DanmakuSource,
) : DanmakuSource {
    override fun load(
        platformId: String,
        seriesId: String,
        episodeId: String,
        shouldStop: () -> Boolean,
        onWindow: (List<Danmaku>) -> Unit,
    ) {
        val cached = DanmakuMemoryCache.get(platformId, seriesId, episodeId)
        if (cached != null) {
            if (!shouldStop()) onWindow(cached)
            return
        }
        val collected = mutableListOf<Danmaku>()
        actual.load(
            platformId = platformId,
            seriesId = seriesId,
            episodeId = episodeId,
            shouldStop = shouldStop,
            onWindow = { partial ->
                if (!shouldStop()) {
                    collected.clear()
                    collected.addAll(partial)
                    onWindow(partial)
                }
            },
        )
        if (!shouldStop() && collected.isNotEmpty()) {
            DanmakuMemoryCache.put(platformId, seriesId, episodeId, collected)
        }
    }
}
