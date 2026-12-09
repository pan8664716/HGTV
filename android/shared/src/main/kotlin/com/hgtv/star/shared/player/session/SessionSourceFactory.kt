// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.PlaybackSource
import com.hgtv.star.player.api.PlayerKernelDescriptor
import com.hgtv.star.shared.player.RemoteVideoStreamProvider
import com.hgtv.star.shared.player.SystemStreamProxy

/**
 * SessionPlaybackPlayer 的建源规则。
 *
 * 它只回答一个问题：给定 [MediaItem] 和起播位置，应该构造一条什么样的
 * [PlaybackSource]。这里不持有会话状态；内核描述符通过 provider 读取，
 * 因此同一实例换内核后也能拿到最新 behavior。
 */
internal class SessionSourceFactory(
    private val activeDescriptor: () -> PlayerKernelDescriptor,
) {
    fun build(
        item: MediaItem,
        startPositionMs: Long,
        onProxyCreated: (String, AutoCloseable) -> Unit,
    ): PlaybackSource {
        val remote = item.localConfiguration.tag as? RemoteVideo
        if (remote == null) {
            return PlaybackSource.builder(item.localConfiguration.uri?.toString().orEmpty())
                .mediaId(item.mediaId)
                .mimeType(item.localConfiguration.mimeType)
                .startPositionMs(startPositionMs)
                .build()
        }
        if (remote.info.raw) {
            return PlaybackSource.builder(remote.info.url)
                .mediaId(item.mediaId)
                .mimeType("video/mp4")
                .startPositionMs(startPositionMs)
                .headers(remote.info.requestHeaders)
                .build()
        }
        if (remote.info.hls) {
            return PlaybackSource.builder(remote.info.url)
                .mediaId(item.mediaId)
                .mimeType("application/x-mpegURL")
                .startPositionMs(startPositionMs)
                .headers(remote.info.requestHeaders)
                .build()
        }

        val useDirectStreamProvider = activeDescriptor().behavior().supportsDirectStreamProvider()
        if (useDirectStreamProvider) {
            val provider = RemoteVideoStreamProvider(remote)
            onProxyCreated(item.mediaId, AutoCloseable { provider.close() })
            return PlaybackSource.builder("hgtv://stream/${item.mediaId}")
                .mediaId(item.mediaId)
                .mimeType("video/mp4")
                .startPositionMs(startPositionMs)
                .headers(remote.info.requestHeaders)
                .streamProvider(provider)
                .build()
        }

        val proxy = SystemStreamProxy(remote)
        onProxyCreated(item.mediaId, AutoCloseable { proxy.close() })
        return PlaybackSource.builder(proxy.url)
            .mediaId(item.mediaId)
            .mimeType("video/mp4")
            .startPositionMs(startPositionMs)
            .build()
    }
}
