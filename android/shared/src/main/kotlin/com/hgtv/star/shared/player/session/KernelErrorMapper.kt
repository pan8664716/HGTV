// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.player.api.KernelError
import com.hgtv.star.player.api.KernelErrorCode
import com.hgtv.star.player.api.PlaybackException
import com.hgtv.star.player.api.Format

/** P1-01：内核错误码 → Exo 错误码映射 + [PlaybackException] 构造，从 SessionPlaybackPlayer 拆出。 */
internal fun toPlaybackException(error: KernelError, videoFormat: Format): PlaybackException =
        PlaybackException(
            error.message(),
            error.cause(),
            exoCode(error.canonicalCode()),
            error.canonicalCode(),
            videoFormat,
            error.diagnostics(),
        )

internal fun exoCode(canonical: String): Int = when (canonical) {
        KernelErrorCode.NET_TIMEOUT, KernelErrorCode.PLAYER_TIMEOUT -> PlaybackException.ERROR_CODE_TIMEOUT
        KernelErrorCode.NET_CONNECT, KernelErrorCode.NET_TLS, KernelErrorCode.NET_DNS ->
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
        KernelErrorCode.NET_IO, KernelErrorCode.PLAYER_IO_UNSPECIFIED ->
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        KernelErrorCode.HTTP_401, KernelErrorCode.HTTP_403, KernelErrorCode.HTTP_404,
        KernelErrorCode.HTTP_416, KernelErrorCode.HTTP_429, KernelErrorCode.HTTP_5XX,
        KernelErrorCode.HTTP_OTHER -> PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        KernelErrorCode.PLAYER_CONTAINER_MALFORMED, KernelErrorCode.PLAYER_MANIFEST_MALFORMED ->
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
        KernelErrorCode.PLAYER_CONTAINER_UNSUPPORTED, KernelErrorCode.PLAYER_MANIFEST_UNSUPPORTED ->
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
        KernelErrorCode.PLAYER_DECODER_INIT_FAILED -> PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        KernelErrorCode.PLAYER_DECODER_QUERY_FAILED -> PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED
        KernelErrorCode.PLAYER_DECODING_FAILED -> PlaybackException.ERROR_CODE_DECODING_FAILED
        KernelErrorCode.PLAYER_FORMAT_EXCEEDS_CAPABILITIES ->
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
        KernelErrorCode.PLAYER_FORMAT_UNSUPPORTED, KernelErrorCode.PLAYER_UNSUPPORTED ->
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
        KernelErrorCode.PLAYER_AUDIO_INIT_FAILED -> PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
        KernelErrorCode.PLAYER_AUDIO_WRITE_FAILED -> PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
        else -> PlaybackException.ERROR_CODE_UNSPECIFIED
    }

