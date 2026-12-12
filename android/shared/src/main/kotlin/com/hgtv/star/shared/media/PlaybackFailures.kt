// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.media

import com.hgtv.star.core.FailureAttribution
import com.hgtv.star.core.MediaKind
import com.hgtv.star.core.PlaybackStage
import com.hgtv.star.core.RecoveryLayer
import com.hgtv.star.core.RecoveryRequest
import com.hgtv.star.core.RecoverySurface
import com.hgtv.star.core.StreamInfo
import com.hgtv.star.core.VideoDecoderMode
import com.hgtv.star.player.api.PlaybackException
import com.hgtv.star.player.host.KernelErrorMapper

/** 一次播放失败的归因与恢复判据。页面只认统一 PlaybackException。 */
object PlaybackFailures {
    fun mediaKind(problem: Throwable?): MediaKind {
        var current = problem
        var guard = 0
        while (current != null && guard++ < 8) {
            if (current is PlaybackException) {
                val mime = current.rendererFormat?.sampleMimeType.orEmpty()
                if (mime.startsWith("audio/")) return MediaKind.AUDIO
                if (mime.startsWith("video/")) return MediaKind.VIDEO
            }
            val simple = current.javaClass.simpleName
            if (simple == "DecoderInitializationException") {
                val mime = runCatching {
                    current.javaClass.getMethod("mimeType").invoke(current) as? String
                }.getOrNull().orEmpty()
                if (mime.startsWith("audio/")) return MediaKind.AUDIO
                if (mime.startsWith("video/")) return MediaKind.VIDEO
            }
            current = current.cause
        }
        return MediaKind.VIDEO
    }

    fun attribution(
        problem: Throwable?,
        code: Int,
        info: StreamInfo?,
        fallbackQuality: Int,
        mode: VideoDecoderMode,
    ): FailureAttribution {
        val quality = info?.actualQuality?.takeIf { it > 0 } ?: fallbackQuality
        val available = info?.available?.takeIf { it.isNotEmpty() } ?: listOf(quality)
        return FailureAttribution(
            media = mediaKind(problem),
            errorCode = code,
            currentQuality = quality,
            currentMode = mode,
            available = available,
        )
    }

    fun recoveryRequest(
        problem: Throwable?,
        layer: RecoveryLayer,
        surface: RecoverySurface,
        info: StreamInfo?,
        fallbackQuality: Int,
        mode: VideoDecoderMode,
        networkAvailable: Boolean,
        queued: Boolean = false,
        queuedNearEnd: Boolean = false,
        stageOverride: String? = null,
        recommendFailures: Int = 0,
    ): RecoveryRequest {
        val attr = attribution(
            problem = problem,
            code = (problem as? PlaybackException)?.errorCode ?: 0,
            info = info,
            fallbackQuality = fallbackQuality,
            mode = mode,
        )
        return RecoveryRequest(
            layer = layer,
            surface = surface,
            errorCode = attr.errorCode,
            stage = stageOverride ?: stageOf(problem),
            media = attr.media,
            retryable = isRetryable(problem),
            streamExpired = expired(problem),
            videoChanged = videoChanged(problem),
            hostUnresolved = hostUnresolved(problem),
            transportDead = transportDead(problem),
            currentQuality = attr.currentQuality,
            available = attr.available,
            currentMode = attr.currentMode,
            networkAvailable = networkAvailable,
            queued = queued,
            queuedNearEnd = queuedNearEnd,
            recommendFailures = recommendFailures,
        )
    }

    fun stageOf(problem: Throwable?): String {
        val playback = problem as? PlaybackException
        if (playback != null) {
            val canonical = playback.canonicalCode
            if (canonical.isNotBlank()) {
                return KernelErrorMapper.stageOf(KernelErrorMapper.canonicalCode(canonical))
            }
            return when (playback.errorCode) {
                PlaybackException.ERROR_CODE_TIMEOUT -> PlaybackStage.TIMEOUT
                in 2000..2999 -> PlaybackStage.IO
                in 3000..3999 -> PlaybackStage.PARSE
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> PlaybackStage.DECODER_INIT
                PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> PlaybackStage.DECODER_QUERY
                PlaybackException.ERROR_CODE_DECODING_FAILED -> PlaybackStage.DECODING
                in 5001..5002 -> PlaybackStage.AUDIO_OUTPUT
                else -> PlaybackStage.OTHER
            }
        }
        return when (problem) {
            is java.io.IOException -> PlaybackStage.IO
            is OutOfMemoryError -> PlaybackStage.OOM
            else -> PlaybackStage.OTHER
        }
    }

    fun titleOf(stage: String): String = PlaybackStage.titleOf(stage)

    fun isRetryable(problem: Throwable?): Boolean {
        val playback = problem as? PlaybackException
        if (playback != null && playback.canonicalCode.isNotBlank()) {
            return KernelErrorMapper.retryable(playback.canonicalCode)
        }
        val code = playback?.errorCode ?: return problem is java.io.IOException
        return isRetryableCode(code)
    }

    fun isRetryableCode(code: Int): Boolean = when (code) {
        PlaybackException.ERROR_CODE_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
        -> true
        in 2000..2999 -> true
        else -> false
    }

    fun expired(problem: Throwable?): Boolean =
        hasCause(problem) { it is com.hgtv.star.core.StreamExpiredException }

    fun videoChanged(problem: Throwable?): Boolean =
        hasCause(problem) { it is com.hgtv.star.core.VideoChangedException }

    fun hostUnresolved(problem: Throwable?): Boolean =
        hasCause(problem) { it is java.net.UnknownHostException }

    fun transportDead(problem: Throwable?): Boolean = hasCause(problem) { it.isDeadTransport() }

    fun timedOut(problem: Throwable?): Boolean = hasCause(problem) {
        it is com.hgtv.star.core.AddressTimeoutException ||
            it is java.net.SocketTimeoutException ||
            (it is java.io.InterruptedIOException &&
                it.message.orEmpty().contains("timeout", ignoreCase = true))
    }

    fun dropTransportCaches(hosts: Collection<String>) {
        for (host in hosts) {
            if (host.isEmpty()) continue
            runCatching { com.hgtv.star.core.HgtvDns.invalidate(host) }
        }
        runCatching { com.hgtv.star.shared.data.PlaybackTransport.evictIdleConnections() }
    }

    private fun hasCause(problem: Throwable?, predicate: (Throwable) -> Boolean): Boolean {
        var current = problem
        var depth = 0
        while (current != null && depth < 8) {
            if (predicate(current)) return true
            current = current.cause
            depth++
        }
        return false
    }

    private fun Throwable.isDeadTransport(): Boolean = when (this) {
        is com.hgtv.star.core.AddressTimeoutException,
        is java.net.SocketTimeoutException,
        is java.net.ConnectException,
        is java.net.NoRouteToHostException,
        is javax.net.ssl.SSLException -> true
        is java.io.InterruptedIOException -> message.orEmpty().contains("timeout", ignoreCase = true)
        else -> false
    }
}
