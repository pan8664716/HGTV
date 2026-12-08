// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.player

import com.hgtv.star.core.DanmakuMode
import com.hgtv.star.tv.TvMainActivity
import com.hgtv.star.shared.media.DanmakuMemoryCache
import com.hgtv.star.shared.media.ContentDanmakuSource
import com.hgtv.star.shared.architecture.fanout

/**
 * TV 稳定播放后预热下一集弹幕。
 *
 * 预热走后台扇出道，不占用 [com.hgtv.star.shared.media.DanmakuLoader] 的实时弹幕道；
 * 无缝换集 / 手动换集命中缓存后可以直接铺屏，不再等弹幕接口首窗。
 */
internal fun TvMainActivity.maybePrefetchDanmaku() {
    val player=player ?: return
    val data=detail ?: return
    if(library.danmakuMode == DanmakuMode.HIDDEN) return
    if(!playbackReady || !player.isPlaying || playError || sleepStopped) return
    if(screen!="player" && screen!="recommend") return
    val nextIndex=episodeIndex+1
    if(nextIndex !in data.episodes.indices) return
    val episodeId=data.episodes[nextIndex]
    val platformId=data.series.platformId
    val seriesId=data.series.id
    if(DanmakuMemoryCache.contains(platformId,seriesId,episodeId)) return
    val key="$seriesId:$episodeId"
    if(danmakuPrefetchingFor==key) return
    danmakuPrefetchingFor=key
    appScope.fanout {
        try {
            DanmakuMemoryCache.preload(
                platformId = platformId,
                seriesId = seriesId,
                episodeId = episodeId,
                source = ContentDanmakuSource(),
            )
        } finally {
            danmakuPrefetchingFor=""
        }
    }
}
