// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.player.api.MediaItem

/**
 * 把取到的片源描述成统一 MediaItem。
 *
 * 具体是 HLS / 原始转码流 / 本地解密 MP4 由 tag 里的 RemoteVideo 决定，
 * 由播放引擎内部构建对应的数据源；页面不再构造 Exo MediaSource。
 */
fun castMediaItem(remote: RemoteVideo, mediaId: String): MediaItem =
    MediaItem.builder()
        .setMediaId(mediaId)
        .setUri(remote.info.url)
        .setMimeType(if (remote.info.hls) "application/x-mpegURL" else "video/mp4")
        .setTag(remote)
        .build()
