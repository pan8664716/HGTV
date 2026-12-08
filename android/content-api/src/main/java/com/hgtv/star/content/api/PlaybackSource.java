// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 与播放器无关的播放源；宿主只认这一份。 */
public final class PlaybackSource {
    private final String url;
    private final List<String> backupUrls;
    private final Map<String, String> headers;
    private final String qualityLabel;
    private final int requestedQuality;
    private final int actualQuality;
    private final List<Integer> availableQualities;
    private final int width;
    private final int height;
    private final long durationMs;
    private final long contentLength;
    private final boolean hls;
    private final boolean raw;
    private final boolean plainText;
    private final String cacheKey;
    private final byte[] drmKey;
    private final String drmScheme;
    private final long expiresAtMs;
    private final Map<String, String> extras;

    private PlaybackSource(Builder builder) {
        this.url = builder.url;
        this.backupUrls = builder.backupUrls;
        this.headers = builder.headers;
        this.qualityLabel = builder.qualityLabel;
        this.requestedQuality = builder.requestedQuality;
        this.actualQuality = builder.actualQuality;
        this.availableQualities = builder.availableQualities;
        this.width = builder.width;
        this.height = builder.height;
        this.durationMs = builder.durationMs;
        this.contentLength = builder.contentLength;
        this.hls = builder.hls;
        this.raw = builder.raw;
        this.plainText = builder.plainText;
        this.cacheKey = builder.cacheKey;
        this.drmKey = builder.drmKey;
        this.drmScheme = builder.drmScheme;
        this.expiresAtMs = builder.expiresAtMs;
        this.extras = builder.extras;
    }

    public String getUrl() { return url; }
    public List<String> getBackupUrls() { return backupUrls; }
    public Map<String, String> getHeaders() { return headers; }
    public String getQualityLabel() { return qualityLabel; }
    public int getRequestedQuality() { return requestedQuality; }
    public int getActualQuality() { return actualQuality; }
    public List<Integer> getAvailableQualities() { return availableQualities; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public long getDurationMs() { return durationMs; }
    public long getContentLength() { return contentLength; }
    public boolean isHls() { return hls; }
    public boolean isRaw() { return raw; }
    public boolean isPlainText() { return plainText; }
    public String getCacheKey() { return cacheKey; }
    public byte[] getDrmKey() { return drmKey; }
    public String getDrmScheme() { return drmScheme; }
    public long getExpiresAtMs() { return expiresAtMs; }
    public Map<String, String> getExtras() { return extras; }

    public String extra(String key) {
        String value = extras.get(key);
        return value == null ? "" : value;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String url = "";
        private List<String> backupUrls = Collections.emptyList();
        private Map<String, String> headers = Collections.emptyMap();
        private String qualityLabel = "";
        private int requestedQuality;
        private int actualQuality;
        private List<Integer> availableQualities = Collections.emptyList();
        private int width;
        private int height;
        private long durationMs;
        private long contentLength;
        private boolean hls;
        private boolean raw;
        private boolean plainText;
        private String cacheKey;
        private byte[] drmKey;
        private String drmScheme = "";
        private long expiresAtMs;
        private Map<String, String> extras = Collections.emptyMap();

        public Builder url(String value) { this.url = value == null ? "" : value.trim(); return this; }
        public Builder backupUrls(List<String> value) {
            this.backupUrls = value == null || value.isEmpty()
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(value));
            return this;
        }
        public Builder headers(Map<String, String> value) {
            this.headers = value == null || value.isEmpty()
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(value));
            return this;
        }
        public Builder qualityLabel(String value) { this.qualityLabel = value == null ? "" : value.trim(); return this; }
        public Builder requestedQuality(int value) { this.requestedQuality = Math.max(0, value); return this; }
        public Builder actualQuality(int value) { this.actualQuality = Math.max(0, value); return this; }
        public Builder availableQualities(List<Integer> value) {
            this.availableQualities = value == null || value.isEmpty()
                ? Collections.<Integer>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(value));
            return this;
        }
        public Builder width(int value) { this.width = Math.max(0, value); return this; }
        public Builder height(int value) { this.height = Math.max(0, value); return this; }
        public Builder durationMs(long value) { this.durationMs = Math.max(0L, value); return this; }
        public Builder contentLength(long value) { this.contentLength = Math.max(0L, value); return this; }
        public Builder hls(boolean value) { this.hls = value; return this; }
        public Builder raw(boolean value) { this.raw = value; return this; }
        public Builder plainText(boolean value) { this.plainText = value; return this; }
        public Builder cacheKey(String value) { this.cacheKey = value; return this; }
        public Builder drmKey(byte[] value) { this.drmKey = value; return this; }
        public Builder drmScheme(String value) { this.drmScheme = value == null ? "" : value; return this; }
        public Builder expiresAtMs(long value) { this.expiresAtMs = Math.max(0L, value); return this; }
        public Builder extras(Map<String, String> value) {
            this.extras = value == null || value.isEmpty()
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(value));
            return this;
        }

        public PlaybackSource build() {
            if (url.isEmpty()) throw new IllegalArgumentException("PlaybackSource.url 不能为空");
            return new PlaybackSource(this);
        }
    }
}
