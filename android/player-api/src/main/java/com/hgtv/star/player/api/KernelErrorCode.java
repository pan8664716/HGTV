// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/**
 * 跨内核的 canonical 错误码。
 *
 * <p>取值与 `:core` 的 `FailureCodes` 对齐；宿主用 {@code KernelErrorMapper}
 * 直接映射成 `AppFailure`，页面不需要为每个内核写一套错误页。</p>
 *
 * <p>插件必须优先使用这里的常量；确实无法归类时用 {@link #PLAYER_UNKNOWN}，
 * 并在 {@link KernelError#upstreamCode()} / {@link KernelError#upstreamMessage()}
 * 里保留引擎原始错误，方便诊断。</p>
 */
public final class KernelErrorCode {
    // 网络 / IO
    public static final String NET_OFFLINE = "NET_OFFLINE";
    public static final String NET_DNS = "NET_DNS";
    public static final String NET_CONNECT = "NET_CONNECT";
    public static final String NET_TIMEOUT = "NET_TIMEOUT";
    public static final String NET_TLS = "NET_TLS";
    public static final String NET_IO = "NET_IO";

    // HTTP
    public static final String HTTP_401 = "HTTP_401";
    public static final String HTTP_403 = "HTTP_403";
    public static final String HTTP_404 = "HTTP_404";
    public static final String HTTP_416 = "HTTP_416";
    public static final String HTTP_429 = "HTTP_429";
    public static final String HTTP_5XX = "HTTP_5XX";
    public static final String HTTP_OTHER = "HTTP_OTHER";

    // 媒体 / 容器
    public static final String MEDIA_NOT_FOUND = "MEDIA_NOT_FOUND";
    public static final String MEDIA_STREAM_EXPIRED = "MEDIA_STREAM_EXPIRED";
    public static final String MEDIA_CHANGED = "MEDIA_CHANGED";
    public static final String MEDIA_RANGE_INVALID = "MEDIA_RANGE_INVALID";
    public static final String MEDIA_DECRYPT_FAILED = "MEDIA_DECRYPT_FAILED";
    public static final String PLAYER_CONTAINER_MALFORMED = "PLAYER_CONTAINER_MALFORMED";
    public static final String PLAYER_CONTAINER_UNSUPPORTED = "PLAYER_CONTAINER_UNSUPPORTED";
    public static final String PLAYER_MANIFEST_MALFORMED = "PLAYER_MANIFEST_MALFORMED";
    public static final String PLAYER_MANIFEST_UNSUPPORTED = "PLAYER_MANIFEST_UNSUPPORTED";
    public static final String PLAYER_RANGE_INVALID = "PLAYER_RANGE_INVALID";

    // 解码 / 渲染
    public static final String PLAYER_DECODER_INIT_FAILED = "PLAYER_DECODER_INIT_FAILED";
    public static final String PLAYER_DECODER_QUERY_FAILED = "PLAYER_DECODER_QUERY_FAILED";
    public static final String PLAYER_DECODING_FAILED = "PLAYER_DECODING_FAILED";
    public static final String PLAYER_FORMAT_EXCEEDS_CAPABILITIES = "PLAYER_FORMAT_EXCEEDS_CAPABILITIES";
    public static final String PLAYER_FORMAT_UNSUPPORTED = "PLAYER_FORMAT_UNSUPPORTED";
    public static final String PLAYER_AUDIO_INIT_FAILED = "PLAYER_AUDIO_INIT_FAILED";
    public static final String PLAYER_AUDIO_WRITE_FAILED = "PLAYER_AUDIO_WRITE_FAILED";
    public static final String PLAYER_VIDEO_FRAME_PROCESSOR_INIT_FAILED = "PLAYER_VIDEO_FRAME_PROCESSOR_INIT_FAILED";
    public static final String PLAYER_VIDEO_FRAME_PROCESSING_FAILED = "PLAYER_VIDEO_FRAME_PROCESSING_FAILED";

    // DRM
    public static final String DRM_UNSPECIFIED = "DRM_UNSPECIFIED";
    public static final String DRM_SCHEME_UNSUPPORTED = "DRM_SCHEME_UNSUPPORTED";
    public static final String DRM_PROVISIONING_FAILED = "DRM_PROVISIONING_FAILED";
    public static final String DRM_LICENSE_ACQUISITION_FAILED = "DRM_LICENSE_ACQUISITION_FAILED";
    public static final String DRM_LICENSE_EXPIRED = "DRM_LICENSE_EXPIRED";
    public static final String DRM_DEVICE_REVOKED = "DRM_DEVICE_REVOKED";

    // 播放器通用
    public static final String PLAYER_UNKNOWN = "PLAYER_UNKNOWN";
    public static final String PLAYER_TIMEOUT = "PLAYER_TIMEOUT";
    public static final String PLAYER_IO_UNSPECIFIED = "PLAYER_IO_UNSPECIFIED";
    public static final String PLAYER_RUNTIME_CHECK = "PLAYER_RUNTIME_CHECK";
    public static final String PLAYER_LIVE_WINDOW = "PLAYER_LIVE_WINDOW";
    public static final String PLAYER_REMOTE_ERROR = "PLAYER_REMOTE_ERROR";
    public static final String PLAYER_UNSUPPORTED = "PLAYER_UNSUPPORTED";

    // 内核宿主 / 插件生命周期（不会从引擎里抛出来，只由宿主产生）
    public static final String KERNEL_NOT_INSTALLED = "KERNEL_NOT_INSTALLED";
    public static final String KERNEL_INCOMPATIBLE = "KERNEL_INCOMPATIBLE";
    public static final String KERNEL_API_MISMATCH = "KERNEL_API_MISMATCH";
    public static final String KERNEL_ABI_MISMATCH = "KERNEL_ABI_MISMATCH";
    public static final String KERNEL_SDK_MISMATCH = "KERNEL_SDK_MISMATCH";
    public static final String KERNEL_LOAD_FAILED = "KERNEL_LOAD_FAILED";
    public static final String KERNEL_INIT_FAILED = "KERNEL_INIT_FAILED";
    public static final String KERNEL_INTERNAL = "KERNEL_INTERNAL";
    public static final String KERNEL_CATALOG_FAILED = "KERNEL_CATALOG_FAILED";
    public static final String KERNEL_DOWNLOAD_FAILED = "KERNEL_DOWNLOAD_FAILED";
    public static final String KERNEL_CHECKSUM_FAILED = "KERNEL_CHECKSUM_FAILED";
    public static final String KERNEL_INSTALL_FAILED = "KERNEL_INSTALL_FAILED";

    private KernelErrorCode() {
    }
}
