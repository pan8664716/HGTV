// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 内核能力标签。
 *
 * <p>用字符串集合而不是一堆布尔字段：新增一种能力（AV1、HDR10+、字幕轨、直播回看）
 * 不需要改 ABI，也不会让旧插件因为多了一个字段而反序列化失败。</p>
 */
public final class PlayerKernelCapabilities {
    public static final String MP4 = "mp4";
    public static final String HLS = "hls";
    public static final String DASH = "dash";
    public static final String SMOOTH_STREAMING = "smooth";
    public static final String MKV = "mkv";
    public static final String HEVC = "hevc";
    public static final String AV1 = "av1";
    public static final String HDR = "hdr";
    public static final String DOLBY_VISION = "dolby_vision";
    public static final String DOLBY_AUDIO = "dolby_audio";
    public static final String FOUR_K = "4k";
    public static final String SUBTITLE = "subtitle";
    public static final String SPEED = "speed";
    public static final String LIVE = "live";
    public static final String DRM = "drm";
    public static final String SURFACE = "surface";
    public static final String TEXTURE = "texture";
    public static final String BACKGROUND = "background";
    public static final String AUDIO_FOCUS = "audio_focus";

    private final Set<String> values;

    private PlayerKernelCapabilities(Set<String> values) {
        this.values = Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }

    public boolean supports(String capability) {
        return capability != null && values.contains(capability);
    }

    public Set<String> values() {
        return values;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static PlayerKernelCapabilities of(String... capabilities) {
        Builder builder = builder();
        if (capabilities != null) {
            for (String capability : capabilities) {
                builder.add(capability);
            }
        }
        return builder.build();
    }

    public static final class Builder {
        private final Set<String> values = new LinkedHashSet<>();

        public Builder add(String capability) {
            if (capability != null && !capability.trim().isEmpty()) {
                values.add(capability.trim());
            }
            return this;
        }

        public Builder addAll(Set<String> capabilities) {
            if (capabilities != null) {
                for (String capability : capabilities) {
                    add(capability);
                }
            }
            return this;
        }

        public PlayerKernelCapabilities build() {
            return new PlayerKernelCapabilities(values);
        }
    }
}
