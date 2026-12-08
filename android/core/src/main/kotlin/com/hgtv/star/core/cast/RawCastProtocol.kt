// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.cast

import com.hgtv.star.core.RemoteVideo
import java.io.Closeable

/**
 * 手机到电视的原始 H.264/AAC 帧协议。
 *
 * 帧头固定 16 字节：type(1) + flags(1) + reserved(2) + length(4) + ptsUs(8)。
 * TCP/HTTP 的可靠性由传输层保证，帧体不做额外校验。
 */
object RawCastProtocol {
    const val HEADER_SIZE = 16
    const val TYPE_CONFIG = 0x02
    const val TYPE_VIDEO = 0x03
    const val TYPE_AUDIO = 0x04
    const val TYPE_EOS = 0x06
    const val TYPE_ERROR = 0x07
    const val FLAG_KEY_FRAME = 0x01
    const val FLAG_HAS_PTS = 0x02
}

data class RawCodecConfig(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val videoCsd0: ByteArray?,
    val videoCsd1: ByteArray?,
    val audioCsd0: ByteArray?,
    val sampleRate: Int,
    val channelCount: Int,
)

interface RawFrameSink {
    fun sendConfig(config: RawCodecConfig)
    fun sendVideo(data: ByteArray, presentationTimeUs: Long, keyFrame: Boolean)
    fun sendAudio(data: ByteArray, presentationTimeUs: Long)
    fun sendEos()
    fun sendError(message: String)
    val isClosed: Boolean
}

interface CastRawSession : Closeable {
    fun await()
}

fun interface CastRawTranscoder {
    fun start(
        remote: RemoteVideo,
        request: CastSessionRequest,
        startPositionMs: Long,
        sink: RawFrameSink,
    ): CastRawSession
}
