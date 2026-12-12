// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.kernel.ijk;

import android.annotation.TargetApi;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;

import tv.danmaku.ijk.media.player.IMediaPlayer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/**
 * IJK 解码器选择器：ijk 内建 DefaultMediaCodecSelector 早于 Codec2 时代，
 * API 29+ 上会漏掉全部 `c2.*` 硬解——真机上表现为解码器挑错/挑不到后
 * 静默降级成纯音频（黑屏）。这里保留 ijk 传统选择结果，未中时在
 * REGULAR_CODECS 里补挑「c2.* + 硬件加速 + 非编码器 + 非安全/隧道」的解码器。
 *
 * <p>机制来源：GSYVideoPlayer（Apache-2.0）GSYIjkMediaCodecSelector，按本仓库
 * 约定重写；本仓库整体为 GPL-3.0-only。</p>
 */
final class IjkMediaCodecSelector implements IjkMediaPlayer.OnMediaCodecSelectListener {

    static final IjkMediaCodecSelector INSTANCE = new IjkMediaCodecSelector();

    private IjkMediaCodecSelector() {
    }

    @Override
    public String onMediaCodecSelect(IMediaPlayer player, String mime, int profile, int level) {
        String legacy = IjkMediaPlayer.DefaultMediaCodecSelector.sInstance
                .onMediaCodecSelect(player, mime, profile, level);
        if (legacy != null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                || mime == null || mime.isEmpty()) {
            return legacy;
        }
        return Api29.select(mime);
    }

    @TargetApi(29)
    private static final class Api29 {

        static String select(String mime) {
            try {
                for (MediaCodecInfo codec : new MediaCodecList(MediaCodecList.REGULAR_CODECS)
                        .getCodecInfos()) {
                    try {
                        String name = codec.getName();
                        if (name == null || !name.startsWith("c2.") || codec.isEncoder()
                                || !codec.isHardwareAccelerated() || codec.isSoftwareOnly()) {
                            continue;
                        }
                        String[] types = codec.getSupportedTypes();
                        if (types == null) {
                            continue;
                        }
                        for (String type : types) {
                            if (type == null || !mime.equalsIgnoreCase(type)) {
                                continue;
                            }
                            MediaCodecInfo.CodecCapabilities caps = codec.getCapabilitiesForType(type);
                            if (caps != null
                                    && !caps.isFeatureRequired(
                                            MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback)
                                    && !caps.isFeatureRequired(
                                            MediaCodecInfo.CodecCapabilities.FEATURE_TunneledPlayback)) {
                                return name;
                            }
                        }
                    } catch (RuntimeException ignored) {
                        // 单个候选能力读取失败不拖垮整体；继续挑下一个。
                    }
                }
            } catch (RuntimeException ignored) {
            }
            return null;
        }
    }
}
