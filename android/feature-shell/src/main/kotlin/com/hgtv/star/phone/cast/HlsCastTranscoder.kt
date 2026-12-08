// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.cast

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.core.cast.CastHlsSession
import com.hgtv.star.core.cast.CastHlsTranscoder
import com.hgtv.star.core.cast.CastSessionRequest
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.LinkedHashMap
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.ceil

internal const val H264_MIN_SOURCE_BITRATE = 500_000

/**
 * 将手机端已解密的媒体转成可边转边播的 HLS。
 *
 * 视频由 MediaCodec 解成 Surface，再编码为 H.264；音频保留 AAC 样本并补 ADTS 头。
 * 分片容器使用 MPEG-TS，PlaybackPlayer HLS 可直接读取；首个约 3 秒分片写完后会话即可返回。
 */
class HlsCastTranscoder(
    private val onEvent: (String) -> Unit = {},
) : CastHlsTranscoder {
    override fun start(
        remote: RemoteVideo,
        request: CastSessionRequest,
        workDir: File,
    ): CastHlsSession {
        val directory = File(
            File(workDir, "hgtv-cast-hls"),
            "session-${UUID.randomUUID()}",
        ).apply {
            if (!exists() && !mkdirs()) throw IOException("无法创建 HLS 缓存目录")
        }
        return HlsJob(directory, remote, request, onEvent).also { it.start() }
    }
}

