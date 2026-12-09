// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import com.hgtv.star.core.Detail
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.core.RecoveryLayer
import com.hgtv.star.core.StreamExpiredException
import com.hgtv.star.core.VideoChangedException
import com.hgtv.star.core.StageDeadline
import com.hgtv.star.shared.debug.DebugFaults
import com.hgtv.star.shared.debug.StartupBudgets
import com.hgtv.star.shared.debug.PlaybackStartupTrace
import com.hgtv.star.tv.TvMainActivity
import com.hgtv.star.tv.TvCastRuntime
import com.hgtv.star.tv.PlaybackPrepareException
import com.hgtv.star.tv.networkFailureOf
import com.hgtv.star.shell.BuildConfig

/**
 * 一次起播里“取地址 + 本地准备”的输入。
 *
 * 会话号 / 绑定号属于执行层；这里只保留片源选择需要的事实，方便从
 * `playEpisode` 的巨型函数里拆出来并复用。
 */
internal data class TvEpisodeSourceRequest(
    val data: Detail,
    val requestedId: String,
    val selectedIndex: Int,
    val maxQuality: Int,
    val positionMs: Long,
    val modelQueue: List<String>,
    val directRequest: Boolean,
    val recommendEntry: Boolean,
    val prefetched: RemoteVideo?,
    val keepMedia: Boolean,
)

/**
 * 网络层加载片源。
 *
 * 失败前可能已经从“地址层”推进到“准备层”；[setFailureLayer] 在每个阶段切换时落盘，
 * 让 `work(..., failed = ...)` 的错误处理知道本轮该按哪一层自愈。
 */
internal fun TvMainActivity.loadEpisodeSource(
    request: TvEpisodeSourceRequest,
    stage: (String) -> Unit,
    setFailureLayer: (RecoveryLayer) -> Unit,
): RemoteVideo {
    // 预热命中这条路不取地址，域名只能从预热结果里读（见 [lastStreamHost]）。
    if (request.prefetched != null) lastStreamHost = request.prefetched.host
    // 同档重建命中：下面整段取地址 + 本地准备都跳过。调试包打一行，
    // 与前面几条 `Stage ...` 一比就能看出这次重建只花了多少。
    if (request.keepMedia) stage("keepMedia")

    val castInfo = if (request.prefetched == null && !request.keepMedia &&
        TvCastRuntime.isEnabled(this)
    ) {
        setFailureLayer(RecoveryLayer.ADDRESS)
        val started = PlaybackStartupTrace.begin(
            "cast.session",
            "episode=${request.requestedId}",
        )
        val playback = request.data.playback
        val info = TvCastRuntime.createStreamInfo(
            context = this,
            videoId = request.requestedId,
            contentType = playback.contentType,
            videoPlatform = playback.videoPlatform,
            maxQuality = request.maxQuality,
            startPositionMs = request.positionMs,
            seriesTitle = request.data.series.title,
            episodeNumber = request.selectedIndex + 1,
        )
        PlaybackStartupTrace.done(
            "cast.session",
            started,
            "episode=${request.requestedId} quality=${info?.quality.orEmpty()}",
        )
        info
    } else null

    if (castInfo != null) {
        // 手机解密投屏：电视只拿到局域网明文流，不再请求官方 video_model，
        // 也不接触内容密钥。RemoteVideo 在这里只负责 HTTP Range，key 为空。
        setFailureLayer(RecoveryLayer.PREPARE)
        lastStreamHost = ""
        val prepareStarted = PlaybackStartupTrace.begin(
            "prepare",
            "episode=${request.requestedId} cast=true",
        )
        val remote = try {
            StageDeadline("playback.prepare", StartupBudgets.PREPARE_MS).use { deadline ->
                deadline.run {
                    playbackSource.forSeries(request.data.series).prepare(
                        request.requestedId,
                        castInfo,
                    )
                }
            }
        } finally {
            PlaybackStartupTrace.done(
                "prepare",
                prepareStarted,
                "episode=${request.requestedId} cast=true",
            )
        }
        stage("cast ${castInfo.quality} ${remote.total / 1024}KB")
        return remote
    }

    return request.prefetched ?: run {
        val activeSource = playbackSource.forSeries(request.data.series)
        // 只有 HEVC 一种编码，取流只剩「上限之内取最高」这一条规则。
        val streamStarted = PlaybackStartupTrace.begin(
            "stream",
            "episode=${request.requestedId} recommend=${request.recommendEntry}",
        )
        var streamInfo = StageDeadline("playback.stream", StartupBudgets.STREAM_MS).use { deadline ->
            deadline.run {
                activeSource.stream(
                    request.requestedId,
                    request.maxQuality,
                    request.data.playback,
                    queue = request.modelQueue,
                    direct = request.directRequest,
                )
            }
        }
        if (hostSwitchPending) {
            streamInfo = playbackSource.switchHost(streamInfo)
            hostSwitchPending = false
        }
        PlaybackStartupTrace.done(
            "stream",
            streamStarted,
            "episode=${request.requestedId} quality=${streamInfo.quality}",
        )
        // 记下这一集的视频域名：`prepare()` 里建连失败时 [video] 还是上一集的，
        // 自愈清 DNS 只能按这一条来（见 [TvMainActivity.lastStreamHost]）。
        lastStreamHost = playbackSource.host(streamInfo)
        stage("stream ${streamInfo.quality}")
        // CDN 缺档：实际选中的档位与请求上限不一致时提示一次。
        // 去重键带集与档位：连播一百集时同一部剧的同一个缺档只弹一次，
        // 换一集真的降到别的档位才会再弹（见 `com.hgtv.star.core.ToastDeduper`）。
        if (streamInfo.actualQuality > 0 && streamInfo.actualQuality != request.maxQuality) {
            val toastKey = "${request.requestedId}:select:${streamInfo.actualQuality}"
            val text = if (streamInfo.actualQuality < request.maxQuality) {
                "CDN 没有 ${request.maxQuality}P，已用 ${streamInfo.actualQuality}P"
            } else {
                "CDN 没有 ≤${request.maxQuality}P 的片源，已用 ${streamInfo.actualQuality}P 兼容资源"
            }
            main.post {
                if (isDestroyed || screen != "player") return@post
                if (playbackToasts.shown(toastKey)) runCatching { tvTools.toast(text) }
            }
        }

        // 索引缓存键：**只跟「哪一集 + 实际档位」有关**，与播放地址无关。
        // 地址不按时间主动失效；索引只要文件没换就一直有效（见 `PlaybackCache`）。
        //
        // 用**实际档位**而不是请求上限：CDN 在「只有兼容 1080」与「有 720」之间变动时，
        // 请求上限没变、文件却换了。按上限做键的话，旧索引会撞上新文件，
        // 只能靠 `VideoChangedException` 兜一次（白等一轮）才自愈。
        // 「取地址」与「本地准备」分开包：前者失败是没有资源 / 没有可用清晰度，
        // 后者是容器不认、索引不在文件头、加密索引读不出来——后者与设备无关，
        // 但界面上同样说「解码失败」。换成 [PlaybackPrepareException]，上报里就能分开。
        setFailureLayer(RecoveryLayer.PREPARE)
        val prepareStarted = PlaybackStartupTrace.begin(
            "prepare",
            "episode=${request.requestedId} recommend=${request.recommendEntry}",
        )
        try {
            val remote = StageDeadline("playback.prepare", StartupBudgets.PREPARE_MS).use { deadline ->
                deadline.run {
                    activeSource.prepare(request.requestedId, streamInfo) {
                        // 调试包的故障注入：本地准备阶段直接失败（见 `DebugFaults`）。
                        if (BuildConfig.DEBUG &&
                            DebugFaults.mode(this@loadEpisodeSource) == DebugFaults.Mode.PREPARE_FAIL
                        ) {
                            throw PlaybackPrepareException("调试注入：视频索引不可用")
                        }
                    }
                }
            }
            stage("prepare ${remote.total / 1024}KB")
            remote
        } catch (e: PlaybackPrepareException) {
            throw e
        } catch (e: StreamExpiredException) {
            // 服务端明确拒绝这条地址：原样抛出去，让外面换成新地址重来一次
            // （见 `playerFailure` 里的 `streamExpiredOf`）。
            throw e
        } catch (e: VideoChangedException) {
            // 这一集的文件换过了（旧索引 / 旧首块对不上新文件）：同样要原样抛出去，
            // 由 `playerFailure` 丢掉索引重来一次——包进 [PlaybackPrepareException] 之后
            // 只会在界面上变成一句「本地准备失败」，救不回来。
            throw e
        } catch (e: java.io.IOException) {
            // 网络层没通（DNS 解析不出来 / 连接超时 / 连不上）：这不是「本地准备失败」，
            // 包成 [PlaybackPrepareException] 会把上报阶段记成 `playback_prepare`，
            // 下一步的排查方向就全错了（现场那次真因是视频 CDN 域名解析不出来）。
            // 原样抛出，让它落到 `playback_io`，并由 `playerFailure` 换一条地址重来。
            if (networkFailureOf(e) != null) throw e
            throw PlaybackPrepareException(e.message ?: "播放准备失败", e)
        } finally {
            PlaybackStartupTrace.done(
                "prepare",
                prepareStarted,
                "episode=${request.requestedId}",
            )
        }
    }
}
