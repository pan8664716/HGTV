// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import java.util.Arrays;

/**
 * 内核的静态描述。宿主在**创建实例之前**就能用它做兼容性判断与设置页展示。
 */
public final class PlayerKernelDescriptor {
    private final String id;
    private final String displayName;
    private final String versionName;
    private final long versionCode;
    private final int apiVersion;
    private final int minSdk;
    private final String[] abis;
    private final String entryClass;
    private final String vendor;
    private final PlayerKernelCapabilities capabilities;
    private final PlayerKernelBehavior behavior;
    private final boolean builtIn;
    private final long sizeBytes;
    private final String sha256;

    private PlayerKernelDescriptor(Builder builder) {
        this.id = builder.id;
        this.displayName = builder.displayName;
        this.versionName = builder.versionName;
        this.versionCode = builder.versionCode;
        this.apiVersion = builder.apiVersion;
        this.minSdk = builder.minSdk;
        this.abis = builder.abis == null ? new String[0] : builder.abis.clone();
        this.entryClass = builder.entryClass;
        this.vendor = builder.vendor;
        this.capabilities = builder.capabilities == null
                ? PlayerKernelCapabilities.of()
                : builder.capabilities;
        this.behavior = builder.behavior == null
                ? PlayerKernelBehavior.defaults()
                : builder.behavior;
        this.builtIn = builder.builtIn;
        this.sizeBytes = builder.sizeBytes;
        this.sha256 = builder.sha256;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName == null || displayName.isEmpty() ? id : displayName;
    }

    public String versionName() {
        return versionName;
    }

    public long versionCode() {
        return versionCode;
    }

    public int apiVersion() {
        return apiVersion;
    }

    public int minSdk() {
        return minSdk;
    }

    public String[] abis() {
        return abis.clone();
    }

    public String entryClass() {
        return entryClass;
    }

    public String vendor() {
        return vendor;
    }

    public PlayerKernelCapabilities capabilities() {
        return capabilities;
    }

    public PlayerKernelBehavior behavior() {
        return behavior;
    }

    public boolean builtIn() {
        return builtIn;
    }

    public long sizeBytes() {
        return sizeBytes;
    }

    public String sha256() {
        return sha256;
    }

    @Override
    public String toString() {
        return "PlayerKernelDescriptor{" +
                "id='" + id + '\'' +
                ", versionName='" + versionName + '\'' +
                ", versionCode=" + versionCode +
                ", apiVersion=" + apiVersion +
                ", minSdk=" + minSdk +
                ", abis=" + Arrays.toString(abis) +
                ", builtIn=" + builtIn +
                '}';
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String id;
        private String displayName;
        private String versionName;
        private long versionCode;
        private int apiVersion = PlayerApi.VERSION;
        private int minSdk = 19;
        private String[] abis = new String[0];
        private String entryClass;
        private String vendor;
        private PlayerKernelCapabilities capabilities;
        private PlayerKernelBehavior behavior;
        private boolean builtIn;
        private long sizeBytes;
        private String sha256;

        public Builder id(String id) {
            this.id = id;
            return this;
        }

        public Builder displayName(String displayName) {
            this.displayName = displayName;
            return this;
        }

        public Builder versionName(String versionName) {
            this.versionName = versionName;
            return this;
        }

        public Builder versionCode(long versionCode) {
            this.versionCode = versionCode;
            return this;
        }

        public Builder apiVersion(int apiVersion) {
            this.apiVersion = apiVersion;
            return this;
        }

        public Builder minSdk(int minSdk) {
            this.minSdk = minSdk;
            return this;
        }

        public Builder abis(String[] abis) {
            this.abis = abis;
            return this;
        }

        public Builder entryClass(String entryClass) {
            this.entryClass = entryClass;
            return this;
        }

        public Builder vendor(String vendor) {
            this.vendor = vendor;
            return this;
        }

        public Builder capabilities(PlayerKernelCapabilities capabilities) {
            this.capabilities = capabilities;
            return this;
        }

        public Builder behavior(PlayerKernelBehavior behavior) {
            this.behavior = behavior;
            return this;
        }

        public Builder builtIn(boolean builtIn) {
            this.builtIn = builtIn;
            return this;
        }

        public Builder sizeBytes(long sizeBytes) {
            this.sizeBytes = sizeBytes;
            return this;
        }

        public Builder sha256(String sha256) {
            this.sha256 = sha256;
            return this;
        }

        public PlayerKernelDescriptor build() {
            return new PlayerKernelDescriptor(this);
        }
    }
}
