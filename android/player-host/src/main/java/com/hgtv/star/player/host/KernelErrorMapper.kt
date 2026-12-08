// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import com.hgtv.star.core.PlaybackStage
import com.hgtv.star.core.error.AppFailure
import com.hgtv.star.core.error.FailureCodes
import com.hgtv.star.core.error.FailureDomain
import com.hgtv.star.core.error.FailureSeverity
import com.hgtv.star.player.api.KernelError
import com.hgtv.star.player.api.KernelErrorCode

/**
 * 内核错误 → 应用统一错误事实。
 *
 * 这是“一套错误模型”的落点：ExoPlayer、MediaPlayer、IJK、VLC 各自把错误翻译成
 * [KernelError]，这里再统一成 [AppFailure]；页面只认 canonical code 和 stage，
 * 不再按引擎分支。
 */
object KernelErrorMapper {

    fun toAppFailure(error: KernelError, operation: String = "playback"): AppFailure {
        val canonical = canonicalCode(error.canonicalCode())
        return AppFailure(
            domain = if (canonical.startsWith("DRM_")) FailureDomain.DRM else FailureDomain.PLAYBACK,
            canonicalCode = canonical,
            operation = operation,
            stage = stageOf(canonical),
            endpoint = operation,
            severity = severityOf(canonical),
            httpStatus = error.httpStatus() ?: httpStatusOf(canonical),
            upstreamCode = error.upstreamCode(),
            upstreamMessage = error.upstreamMessage() ?: error.message()?.take(220),
            debugDetail = error.diagnostics().entries.joinToString(" ") { "${it.key}=${it.value}" }
                .takeIf { it.isNotBlank() },
            cause = error.cause(),
        )
    }

    fun canonicalCode(code: String?): String = when (code) {
        null, "" -> FailureCodes.PLAYER_UNKNOWN
        KernelErrorCode.HTTP_5XX -> FailureCodes.HTTP_OTHER_5XX
        KernelErrorCode.HTTP_OTHER -> FailureCodes.HTTP_OTHER_4XX
        KernelErrorCode.PLAYER_UNSUPPORTED -> FailureCodes.PLAYER_FORMAT_UNSUPPORTED
        KernelErrorCode.KERNEL_NOT_INSTALLED,
        KernelErrorCode.KERNEL_INCOMPATIBLE,
        KernelErrorCode.KERNEL_API_MISMATCH,
        KernelErrorCode.KERNEL_ABI_MISMATCH,
        KernelErrorCode.KERNEL_SDK_MISMATCH,
        KernelErrorCode.KERNEL_LOAD_FAILED,
        KernelErrorCode.KERNEL_INIT_FAILED,
        KernelErrorCode.KERNEL_INTERNAL,
        KernelErrorCode.KERNEL_CATALOG_FAILED,
        KernelErrorCode.KERNEL_DOWNLOAD_FAILED,
        KernelErrorCode.KERNEL_CHECKSUM_FAILED,
        KernelErrorCode.KERNEL_INSTALL_FAILED,
        -> FailureCodes.PLAYER_UNKNOWN
        else -> code
    }

    fun stageOf(canonicalCode: String): String = when (canonicalCode) {
        FailureCodes.NET_DNS,
        FailureCodes.NET_CONNECT,
        FailureCodes.NET_TIMEOUT,
        FailureCodes.NET_TLS,
        FailureCodes.NET_IO,
        FailureCodes.NET_OFFLINE,
        FailureCodes.PLAYER_IO_UNSPECIFIED,
        FailureCodes.PLAYER_HTTP_CONTENT_TYPE,
        FailureCodes.PLAYER_HTTP_STATUS,
        FailureCodes.HTTP_401,
        FailureCodes.HTTP_403,
        FailureCodes.HTTP_404,
        FailureCodes.HTTP_408,
        FailureCodes.HTTP_416,
        FailureCodes.HTTP_429,
        FailureCodes.HTTP_OTHER_4XX,
        FailureCodes.HTTP_OTHER_5XX,
        -> PlaybackStage.IO

        FailureCodes.PLAYER_TIMEOUT -> PlaybackStage.TIMEOUT
        FailureCodes.PLAYER_CONTAINER_MALFORMED,
        FailureCodes.PLAYER_CONTAINER_UNSUPPORTED,
        FailureCodes.PLAYER_MANIFEST_MALFORMED,
        FailureCodes.PLAYER_MANIFEST_UNSUPPORTED,
        FailureCodes.PLAYER_RANGE_INVALID,
        -> PlaybackStage.PARSE

        FailureCodes.PLAYER_DECODER_INIT_FAILED -> PlaybackStage.DECODER_INIT
        FailureCodes.PLAYER_DECODER_QUERY_FAILED -> PlaybackStage.DECODER_QUERY
        FailureCodes.PLAYER_DECODING_FAILED -> PlaybackStage.DECODING
        FailureCodes.PLAYER_FORMAT_EXCEEDS_CAPABILITIES -> PlaybackStage.DECODER_LIMITS
        FailureCodes.PLAYER_FORMAT_UNSUPPORTED -> PlaybackStage.DECODER_UNSUPPORTED
        FailureCodes.PLAYER_AUDIO_INIT_FAILED,
        FailureCodes.PLAYER_AUDIO_WRITE_FAILED,
        -> PlaybackStage.AUDIO_OUTPUT
        FailureCodes.PLAYER_VIDEO_FRAME_PROCESSOR_INIT_FAILED,
        FailureCodes.PLAYER_VIDEO_FRAME_PROCESSING_FAILED,
        -> PlaybackStage.FRAME_PROCESSOR

        FailureCodes.PLAYER_RUNTIME_CHECK -> PlaybackStage.RUNTIME
        FailureCodes.PLAYER_LIVE_WINDOW,
        FailureCodes.PLAYER_REMOTE_ERROR,
        FailureCodes.MEDIA_STREAM_EXPIRED,
        FailureCodes.MEDIA_CHANGED,
        FailureCodes.MEDIA_RANGE_INVALID,
        FailureCodes.MEDIA_RANGE_NOT_SATISFIABLE,
        FailureCodes.MEDIA_DECRYPT_FAILED,
        -> PlaybackStage.SOURCE
        else -> if (canonicalCode.startsWith("DRM_")) PlaybackStage.DRM else PlaybackStage.OTHER
    }

    fun retryable(canonicalCode: String): Boolean = when (canonicalCode) {
        FailureCodes.NET_OFFLINE,
        FailureCodes.NET_DNS,
        FailureCodes.NET_CONNECT,
        FailureCodes.NET_TIMEOUT,
        FailureCodes.NET_TLS,
        FailureCodes.NET_IO,
        FailureCodes.PLAYER_TIMEOUT,
        FailureCodes.PLAYER_IO_UNSPECIFIED,
        FailureCodes.PLAYER_HTTP_STATUS,
        FailureCodes.PLAYER_AUDIO_INIT_FAILED,
        FailureCodes.PLAYER_AUDIO_WRITE_FAILED,
        FailureCodes.PLAYER_VIDEO_FRAME_PROCESSOR_INIT_FAILED,
        FailureCodes.PLAYER_VIDEO_FRAME_PROCESSING_FAILED,
        FailureCodes.HTTP_408,
        FailureCodes.HTTP_429,
        FailureCodes.HTTP_OTHER_5XX,
        -> true
        else -> false
    }

    fun severityOf(canonicalCode: String): FailureSeverity = when (canonicalCode) {
        FailureCodes.NET_CONNECT,
        FailureCodes.NET_TIMEOUT,
        FailureCodes.NET_OFFLINE,
        FailureCodes.PLAYER_TIMEOUT,
        -> FailureSeverity.WARN
        FailureCodes.PLAYER_FORMAT_UNSUPPORTED,
        FailureCodes.PLAYER_FORMAT_EXCEEDS_CAPABILITIES,
        FailureCodes.PLAYER_DECODER_INIT_FAILED,
        FailureCodes.PLAYER_DECODER_QUERY_FAILED,
        -> FailureSeverity.ERROR
        else -> if (canonicalCode.startsWith("DRM_")) FailureSeverity.FATAL else FailureSeverity.ERROR
    }

    fun httpStatusOf(canonicalCode: String): Int? = when (canonicalCode) {
        FailureCodes.HTTP_401 -> 401
        FailureCodes.HTTP_403 -> 403
        FailureCodes.HTTP_404 -> 404
        FailureCodes.HTTP_416 -> 416
        FailureCodes.HTTP_429 -> 429
        else -> null
    }
}
