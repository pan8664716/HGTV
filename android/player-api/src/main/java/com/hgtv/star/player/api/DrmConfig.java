// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 可选的 DRM 配置。普通 CENC 直链由宿主的本地解密代理转成明文后不会用到它。 */
public final class DrmConfig {
    private final String schemeUuid;
    private final String licenseUrl;
    private final Map<String, String> licenseHeaders;
    private final boolean multiSession;

    private DrmConfig(Builder builder) {
        this.schemeUuid = builder.schemeUuid;
        this.licenseUrl = builder.licenseUrl;
        this.licenseHeaders = Collections.unmodifiableMap(new LinkedHashMap<>(builder.licenseHeaders));
        this.multiSession = builder.multiSession;
    }

    public String schemeUuid() {
        return schemeUuid;
    }

    public String licenseUrl() {
        return licenseUrl;
    }

    public Map<String, String> licenseHeaders() {
        return licenseHeaders;
    }

    public boolean multiSession() {
        return multiSession;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String schemeUuid;
        private String licenseUrl;
        private final Map<String, String> licenseHeaders = new LinkedHashMap<>();
        private boolean multiSession;

        public Builder schemeUuid(String schemeUuid) {
            this.schemeUuid = schemeUuid;
            return this;
        }

        public Builder licenseUrl(String licenseUrl) {
            this.licenseUrl = licenseUrl;
            return this;
        }

        public Builder licenseHeader(String name, String value) {
            if (name != null && value != null) {
                licenseHeaders.put(name, value);
            }
            return this;
        }

        public Builder multiSession(boolean multiSession) {
            this.multiSession = multiSession;
            return this;
        }

        public DrmConfig build() {
            return new DrmConfig(this);
        }
    }
}
