// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.media

import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.PlaybackPlayer

/**
 * 换媒体源：**先停、再挂**。
 *
 * 直接换源会在部分厂商解码器上 flush 出 0x80000000；先 stop 让渲染器按正常顺序
 * 释放编解码器，再挂新源，起播路径与第一次起播一致。输出面保留上一帧。
 */
fun PlaybackPlayer.swapMediaItem(
    mediaId: String,
    remote: RemoteVideo,
) {
    runCatching { stop() }
    setMediaItem(
        MediaItem.builder()
            .setMediaId(mediaId)
            .setUri(remote.info.url)
            .setMimeType(if (remote.info.hls) "application/x-mpegURL" else "video/mp4")
            .setTag(remote)
            .build(),
    )
}
