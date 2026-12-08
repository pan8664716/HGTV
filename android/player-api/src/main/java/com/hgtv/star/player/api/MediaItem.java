// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import android.net.Uri;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 页面与宿主之间的统一媒体项。字段是 Exo MediaItem 的最小子集。 */
public class MediaItem {
    public final String mediaId;
    public final LocalConfiguration localConfiguration;

    private MediaItem(Builder builder) {
        this.mediaId = builder.mediaId == null ? "" : builder.mediaId;
        this.localConfiguration = new LocalConfiguration(
                builder.uri,
                builder.mimeType,
                builder.tag,
                builder.headers);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class LocalConfiguration {
        public final Uri uri;
        public final String mimeType;
        public final Object tag;
        public final Map<String, String> headers;

        LocalConfiguration(Uri uri, String mimeType, Object tag, Map<String, String> headers) {
            this.uri = uri;
            this.mimeType = mimeType;
            this.tag = tag;
            this.headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
        }
    }

    public static final class Builder {
        private String mediaId;
        private Uri uri;
        private String mimeType;
        private Object tag;
        private final Map<String, String> headers = new LinkedHashMap<>();

        public Builder setMediaId(String mediaId) {
            this.mediaId = mediaId;
            return this;
        }

        public Builder setUri(String uri) {
            this.uri = uri == null ? null : Uri.parse(uri);
            return this;
        }

        public Builder setUri(Uri uri) {
            this.uri = uri;
            return this;
        }

        public Builder setMimeType(String mimeType) {
            this.mimeType = mimeType;
            return this;
        }

        public Builder setTag(Object tag) {
            this.tag = tag;
            return this;
        }

        public Builder setDefaultRequestHeaders(Map<String, String> headers) {
            if (headers != null) {
                this.headers.putAll(headers);
            }
            return this;
        }

        public MediaItem build() {
            return new MediaItem(this);
        }
    }
}
