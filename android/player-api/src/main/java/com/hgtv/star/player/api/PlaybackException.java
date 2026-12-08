// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 页面看到的统一播放错误。错误码数值与 ExoPlayer 对齐，便于旧恢复链迁移。 */
public class PlaybackException extends Exception {
    public static final int CUSTOM_ERROR_CODE_BASE = 1000000;

    public static final int ERROR_CODE_UNSPECIFIED = 1000;
    public static final int ERROR_CODE_REMOTE_ERROR = 1001;
    public static final int ERROR_CODE_BEHIND_LIVE_WINDOW = 1002;
    public static final int ERROR_CODE_TIMEOUT = 1003;
    public static final int ERROR_CODE_FAILED_RUNTIME_CHECK = 1004;
    public static final int ERROR_CODE_IO_UNSPECIFIED = 2000;
    public static final int ERROR_CODE_IO_NETWORK_CONNECTION_FAILED = 2001;
    public static final int ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT = 2002;
    public static final int ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE = 2003;
    public static final int ERROR_CODE_IO_BAD_HTTP_STATUS = 2004;
    public static final int ERROR_CODE_IO_FILE_NOT_FOUND = 2005;
    public static final int ERROR_CODE_IO_NO_PERMISSION = 2006;
    public static final int ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED = 2007;
    public static final int ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE = 2008;
    public static final int ERROR_CODE_PARSING_CONTAINER_MALFORMED = 3001;
    public static final int ERROR_CODE_PARSING_MANIFEST_MALFORMED = 3002;
    public static final int ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED = 3003;
    public static final int ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED = 3004;
    public static final int ERROR_CODE_DECODER_INIT_FAILED = 4001;
    public static final int ERROR_CODE_DECODER_QUERY_FAILED = 4002;
    public static final int ERROR_CODE_DECODING_FAILED = 4003;
    public static final int ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES = 4004;
    public static final int ERROR_CODE_DECODING_FORMAT_UNSUPPORTED = 4005;
    public static final int ERROR_CODE_AUDIO_TRACK_INIT_FAILED = 5001;
    public static final int ERROR_CODE_AUDIO_TRACK_WRITE_FAILED = 5002;
    public static final int ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED = 6001;
    public static final int ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED = 6002;
    public static final int ERROR_CODE_DRM_UNSPECIFIED = 6000;
    public static final int ERROR_CODE_DRM_SCHEME_UNSUPPORTED = 6001;
    public static final int ERROR_CODE_DRM_PROVISIONING_FAILED = 6002;
    public static final int ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED = 6003;
    public static final int ERROR_CODE_DRM_LICENSE_EXPIRED = 6004;
    public static final int ERROR_CODE_DRM_DEVICE_REVOKED = 6005;
    public static final int ERROR_CODE_DRM_DISALLOWED_OPERATION = 6006;
    public static final int ERROR_CODE_DRM_SYSTEM_ERROR = 6007;
    public static final int ERROR_CODE_DRM_CONTENT_ERROR = 6008;

    public final int errorCode;
    public final String canonicalCode;
    public final Format rendererFormat;
    public final Map<String, String> diagnostics;

    public PlaybackException(String message, Throwable cause, int errorCode) {
        this(message, cause, errorCode, "", null, Collections.emptyMap());
    }

    public PlaybackException(
            String message,
            Throwable cause,
            int errorCode,
            String canonicalCode,
            Format rendererFormat,
            Map<String, String> diagnostics) {
        super(message, cause);
        this.errorCode = errorCode;
        this.canonicalCode = canonicalCode == null ? "" : canonicalCode;
        this.rendererFormat = rendererFormat;
        this.diagnostics = diagnostics == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(diagnostics));
    }

    public int errorCode() {
        return errorCode;
    }

    public String canonicalCode() {
        return canonicalCode;
    }

    public Format rendererFormat() {
        return rendererFormat;
    }

    public Map<String, String> diagnostics() {
        return diagnostics;
    }

    public String getErrorCodeName() {
        switch (errorCode) {
            case ERROR_CODE_UNSPECIFIED: return "ERROR_CODE_UNSPECIFIED";
            case ERROR_CODE_REMOTE_ERROR: return "ERROR_CODE_REMOTE_ERROR";
            case ERROR_CODE_BEHIND_LIVE_WINDOW: return "ERROR_CODE_BEHIND_LIVE_WINDOW";
            case ERROR_CODE_TIMEOUT: return "ERROR_CODE_TIMEOUT";
            case ERROR_CODE_FAILED_RUNTIME_CHECK: return "ERROR_CODE_FAILED_RUNTIME_CHECK";
            case ERROR_CODE_IO_UNSPECIFIED: return "ERROR_CODE_IO_UNSPECIFIED";
            case ERROR_CODE_IO_NETWORK_CONNECTION_FAILED: return "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED";
            case ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT: return "ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT";
            case ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE: return "ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE";
            case ERROR_CODE_IO_BAD_HTTP_STATUS: return "ERROR_CODE_IO_BAD_HTTP_STATUS";
            case ERROR_CODE_IO_FILE_NOT_FOUND: return "ERROR_CODE_IO_FILE_NOT_FOUND";
            case ERROR_CODE_IO_NO_PERMISSION: return "ERROR_CODE_IO_NO_PERMISSION";
            case ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED: return "ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED";
            case ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE: return "ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE";
            case ERROR_CODE_PARSING_CONTAINER_MALFORMED: return "ERROR_CODE_PARSING_CONTAINER_MALFORMED";
            case ERROR_CODE_PARSING_MANIFEST_MALFORMED: return "ERROR_CODE_PARSING_MANIFEST_MALFORMED";
            case ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED: return "ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED";
            case ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED: return "ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED";
            case ERROR_CODE_DECODER_INIT_FAILED: return "ERROR_CODE_DECODER_INIT_FAILED";
            case ERROR_CODE_DECODER_QUERY_FAILED: return "ERROR_CODE_DECODER_QUERY_FAILED";
            case ERROR_CODE_DECODING_FAILED: return "ERROR_CODE_DECODING_FAILED";
            case ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES:
                return "ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES";
            case ERROR_CODE_DECODING_FORMAT_UNSUPPORTED: return "ERROR_CODE_DECODING_FORMAT_UNSUPPORTED";
            case ERROR_CODE_AUDIO_TRACK_INIT_FAILED: return "ERROR_CODE_AUDIO_TRACK_INIT_FAILED";
            case ERROR_CODE_AUDIO_TRACK_WRITE_FAILED: return "ERROR_CODE_AUDIO_TRACK_WRITE_FAILED";
            default: return errorCode >= CUSTOM_ERROR_CODE_BASE
                    ? "CUSTOM_ERROR_CODE_" + errorCode
                    : "ERROR_CODE_" + errorCode;
        }
    }
}
