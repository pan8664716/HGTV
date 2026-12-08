// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.Set;

/** 一个内容平台的静态描述；界面、设置与诊断面板只认这一份。 */
public final class PlatformDescriptor {
    private final String id;
    private final String name;
    private final String version;
    private final int apiVersion;
    private final int minSdk;
    private final Set<String> capabilities;
    private final String description;
    private final String homepage;
    private final boolean builtIn;

    private PlatformDescriptor(Builder builder) {
        this.id = builder.id;
        this.name = builder.name;
        this.version = builder.version;
        this.apiVersion = builder.apiVersion;
        this.minSdk = builder.minSdk;
        this.capabilities = builder.capabilities;
        this.description = builder.description;
        this.homepage = builder.homepage;
        this.builtIn = builder.builtIn;
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public String getVersion() { return version; }
    public int getApiVersion() { return apiVersion; }
    public int getMinSdk() { return minSdk; }
    public Set<String> getCapabilities() { return capabilities; }
    public String getDescription() { return description; }
    public String getHomepage() { return homepage; }
    public boolean isBuiltIn() { return builtIn; }

    public boolean supports(String capability) {
        return PlatformCapabilities.has(capabilities, capability);
    }

    public static Builder builder(String id, String name) {
        return new Builder(id, name);
    }

    public static final class Builder {
        private final String id;
        private final String name;
        private String version = "1.0.0";
        private int apiVersion = ContentApi.VERSION;
        private int minSdk = 19;
        private Set<String> capabilities = Collections.emptySet();
        private String description = "";
        private String homepage = "";
        private boolean builtIn;

        private Builder(String id, String name) {
            if (id == null || !id.matches("[a-z0-9][a-z0-9._-]{0,63}")) {
                throw new IllegalArgumentException("平台 id 非法: " + id);
            }
            if (name == null || name.trim().isEmpty()) {
                throw new IllegalArgumentException("平台名称不能为空");
            }
            this.id = id;
            this.name = name.trim();
        }

        public Builder version(String value) {
            this.version = value == null ? "" : value.trim();
            return this;
        }

        public Builder apiVersion(int value) {
            this.apiVersion = value;
            return this;
        }

        public Builder minSdk(int value) {
            this.minSdk = value;
            return this;
        }

        public Builder capabilities(Set<String> value) {
            this.capabilities = value == null
                ? Collections.<String>emptySet()
                : Collections.unmodifiableSet(new java.util.LinkedHashSet<>(value));
            return this;
        }

        public Builder description(String value) {
            this.description = value == null ? "" : value.trim();
            return this;
        }

        public Builder homepage(String value) {
            this.homepage = value == null ? "" : value.trim();
            return this;
        }

        public Builder builtIn(boolean value) {
            this.builtIn = value;
            return this;
        }

        public PlatformDescriptor build() {
            return new PlatformDescriptor(this);
        }
    }
}
