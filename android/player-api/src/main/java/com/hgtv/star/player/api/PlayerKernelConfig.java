// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 宿主创建内核时给出的运行参数。 */
public final class PlayerKernelConfig {
    private final String userAgent;
    private final Map<String, String> defaultHeaders;
    private final KernelHttpHeaders headerProvider;
    private final int decoderMode;
    private final int bufferProfile;
    private final boolean audioFocus;
    private final boolean wakeLock;
    private final int logLevel;
    private final String appVersion;
    private final long appVersionCode;
    private final Map<String, String> extras;
    private final KernelLogger logger;

    private PlayerKernelConfig(Builder builder) {
        this.userAgent = builder.userAgent;
        this.defaultHeaders = Collections.unmodifiableMap(new LinkedHashMap<>(builder.defaultHeaders));
        this.headerProvider = builder.headerProvider;
        this.decoderMode = builder.decoderMode;
        this.bufferProfile = builder.bufferProfile;
        this.audioFocus = builder.audioFocus;
        this.wakeLock = builder.wakeLock;
        this.logLevel = builder.logLevel;
        this.appVersion = builder.appVersion;
        this.appVersionCode = builder.appVersionCode;
        this.extras = Collections.unmodifiableMap(new LinkedHashMap<>(builder.extras));
        this.logger = builder.logger;
    }

    public String userAgent() {
        return userAgent;
    }

    public Map<String, String> defaultHeaders() {
        return defaultHeaders;
    }

    public KernelHttpHeaders headerProvider() {
        return headerProvider;
    }

    public int decoderMode() {
        return decoderMode;
    }

    public int bufferProfile() {
        return bufferProfile;
    }

    public boolean audioFocus() {
        return audioFocus;
    }

    public boolean wakeLock() {
        return wakeLock;
    }

    public int logLevel() {
        return logLevel;
    }

    public String appVersion() {
        return appVersion;
    }

    public long appVersionCode() {
        return appVersionCode;
    }

    public Map<String, String> extras() {
        return extras;
    }

    public KernelLogger logger() {
        return logger;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String userAgent;
        private final Map<String, String> defaultHeaders = new LinkedHashMap<>();
        private KernelHttpHeaders headerProvider;
        private int decoderMode = DecoderMode.AUTO;
        private int bufferProfile = BufferProfile.BALANCED;
        private boolean audioFocus = true;
        private boolean wakeLock = true;
        private int logLevel = KernelLogger.INFO;
        private String appVersion;
        private long appVersionCode;
        private final Map<String, String> extras = new LinkedHashMap<>();
        private KernelLogger logger;

        public Builder userAgent(String userAgent) {
            this.userAgent = userAgent;
            return this;
        }

        public Builder defaultHeader(String name, String value) {
            if (name != null && value != null) {
                defaultHeaders.put(name, value);
            }
            return this;
        }

        public Builder defaultHeaders(Map<String, String> values) {
            if (values != null) {
                defaultHeaders.putAll(values);
            }
            return this;
        }

        public Builder headerProvider(KernelHttpHeaders headerProvider) {
            this.headerProvider = headerProvider;
            return this;
        }

        public Builder decoderMode(int decoderMode) {
            this.decoderMode = decoderMode;
            return this;
        }

        public Builder bufferProfile(int bufferProfile) {
            this.bufferProfile = bufferProfile;
            return this;
        }

        public Builder audioFocus(boolean audioFocus) {
            this.audioFocus = audioFocus;
            return this;
        }

        public Builder wakeLock(boolean wakeLock) {
            this.wakeLock = wakeLock;
            return this;
        }

        public Builder logLevel(int logLevel) {
            this.logLevel = logLevel;
            return this;
        }

        public Builder appVersion(String appVersion) {
            this.appVersion = appVersion;
            return this;
        }

        public Builder appVersionCode(long appVersionCode) {
            this.appVersionCode = appVersionCode;
            return this;
        }

        public Builder extra(String name, String value) {
            if (name != null && value != null) {
                extras.put(name, value);
            }
            return this;
        }

        public Builder logger(KernelLogger logger) {
            this.logger = logger;
            return this;
        }

        public PlayerKernelConfig build() {
            return new PlayerKernelConfig(this);
        }
    }
}
