// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一条与引擎无关的播放源。
 *
 * <p>加密片源由宿主先转成本地回环 HTTP（明文 MP4），因此内核拿到的通常是
 * {@code http://127.0.0.1:.../stream.mp4}；HLS / DASH 直链则原样带请求头传进来。</p>
 */
public final class PlaybackSource {
    private final String uri;
    private final String mediaId;
    private final String mimeType;
    private final String contentType;
    private final long startPositionMs;
    private final boolean live;
    private final Map<String, String> headers;
    private final Map<String, String> extras;
    private final DrmConfig drm;
    private final KernelStreamProvider streamProvider;

    private PlaybackSource(Builder builder) {
        this.uri = builder.uri;
        this.mediaId = builder.mediaId;
        this.mimeType = builder.mimeType;
        this.contentType = builder.contentType;
        this.startPositionMs = builder.startPositionMs;
        this.live = builder.live;
        this.headers = Collections.unmodifiableMap(new LinkedHashMap<>(builder.headers));
        this.extras = Collections.unmodifiableMap(new LinkedHashMap<>(builder.extras));
        this.drm = builder.drm;
        this.streamProvider = builder.streamProvider;
    }

    public String uri() {
        return uri;
    }

    public String mediaId() {
        return mediaId;
    }

    public String mimeType() {
        return mimeType;
    }

    public String contentType() {
        return contentType == null ? ContentType.OTHER : contentType;
    }

    public long startPositionMs() {
        return startPositionMs;
    }

    public boolean live() {
        return live;
    }

    public Map<String, String> headers() {
        return headers;
    }

    public Map<String, String> extras() {
        return extras;
    }

    public DrmConfig drm() {
        return drm;
    }

    public KernelStreamProvider streamProvider() {
        return streamProvider;
    }

    public static Builder builder(String uri) {
        return new Builder(uri);
    }

    public static final class Builder {
        private final String uri;
        private String mediaId;
        private String mimeType;
        private String contentType = ContentType.OTHER;
        private long startPositionMs;
        private boolean live;
        private final Map<String, String> headers = new LinkedHashMap<>();
        private final Map<String, String> extras = new LinkedHashMap<>();
        private DrmConfig drm;
        private KernelStreamProvider streamProvider;

        private Builder(String uri) {
            this.uri = uri;
        }

        public Builder mediaId(String mediaId) {
            this.mediaId = mediaId;
            return this;
        }

        public Builder mimeType(String mimeType) {
            this.mimeType = mimeType;
            return this;
        }

        public Builder contentType(String contentType) {
            this.contentType = contentType;
            return this;
        }

        public Builder startPositionMs(long startPositionMs) {
            this.startPositionMs = Math.max(0L, startPositionMs);
            return this;
        }

        public Builder live(boolean live) {
            this.live = live;
            return this;
        }

        public Builder header(String name, String value) {
            if (name != null && value != null) {
                headers.put(name, value);
            }
            return this;
        }

        public Builder headers(Map<String, String> values) {
            if (values != null) {
                headers.putAll(values);
            }
            return this;
        }

        public Builder extra(String name, String value) {
            if (name != null && value != null) {
                extras.put(name, value);
            }
            return this;
        }

        public Builder drm(DrmConfig drm) {
            this.drm = drm;
            return this;
        }

        public Builder streamProvider(KernelStreamProvider streamProvider) {
            this.streamProvider = streamProvider;
            return this;
        }

        public PlaybackSource build() {
            return new PlaybackSource(this);
        }
    }
}
