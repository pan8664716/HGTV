// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/**
 * 内核行为差异。
 *
 * <p>格式能力用 capabilities 表达；这里只描述“怎么用”的差异，避免宿主在
 * KernelExoPlayer 里按 id/version 写特判。</p>
 */
public final class PlayerKernelBehavior {
    private final boolean usesFactEvents;
    private final boolean reportsFirstFrame;
    private final boolean reportsBuffering;
    private final boolean requiresSurfaceBeforePrepare;
    private final boolean supportsConcurrentInstances;
    private final boolean seekBeforePrepare;
    private final boolean selfManagedAudioFocus;
    private final boolean selfManagedWakeLock;
    private final boolean emitsEndedOnStop;
    private final PlayerSeamlessMode seamlessMode;
    private final boolean supportsDirectStreamProvider;

    private PlayerKernelBehavior(Builder builder) {
        this.usesFactEvents = builder.usesFactEvents;
        this.reportsFirstFrame = builder.reportsFirstFrame;
        this.reportsBuffering = builder.reportsBuffering;
        this.requiresSurfaceBeforePrepare = builder.requiresSurfaceBeforePrepare;
        this.supportsConcurrentInstances = builder.supportsConcurrentInstances;
        this.seekBeforePrepare = builder.seekBeforePrepare;
        this.selfManagedAudioFocus = builder.selfManagedAudioFocus;
        this.selfManagedWakeLock = builder.selfManagedWakeLock;
        this.emitsEndedOnStop = builder.emitsEndedOnStop;
        this.seamlessMode = builder.seamlessMode;
        this.supportsDirectStreamProvider = builder.supportsDirectStreamProvider;
    }

    public static PlayerKernelBehavior defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public boolean usesFactEvents() {
        return usesFactEvents;
    }

    public boolean reportsFirstFrame() {
        return reportsFirstFrame;
    }

    public boolean reportsBuffering() {
        return reportsBuffering;
    }

    public boolean requiresSurfaceBeforePrepare() {
        return requiresSurfaceBeforePrepare;
    }

    public boolean supportsConcurrentInstances() {
        return supportsConcurrentInstances;
    }

    public boolean seekBeforePrepare() {
        return seekBeforePrepare;
    }

    public boolean selfManagedAudioFocus() {
        return selfManagedAudioFocus;
    }

    public boolean selfManagedWakeLock() {
        return selfManagedWakeLock;
    }

    public boolean emitsEndedOnStop() {
        return emitsEndedOnStop;
    }

    public boolean supportsDirectStreamProvider() {
        return supportsDirectStreamProvider;
    }

    public PlayerSeamlessMode seamlessMode() {
        return seamlessMode;
    }

    public static final class Builder {
        private boolean usesFactEvents;
        private boolean reportsFirstFrame = true;
        private boolean reportsBuffering = true;
        private boolean requiresSurfaceBeforePrepare;
        private boolean supportsConcurrentInstances = true;
        private boolean seekBeforePrepare = true;
        private boolean selfManagedAudioFocus = true;
        private boolean selfManagedWakeLock = true;
        private boolean emitsEndedOnStop;
        private PlayerSeamlessMode seamlessMode = PlayerSeamlessMode.UNSPECIFIED;
        private boolean supportsDirectStreamProvider = false;

        public Builder usesFactEvents(boolean value) {
            this.usesFactEvents = value;
            return this;
        }

        public Builder reportsFirstFrame(boolean value) {
            this.reportsFirstFrame = value;
            return this;
        }

        public Builder reportsBuffering(boolean value) {
            this.reportsBuffering = value;
            return this;
        }

        public Builder requiresSurfaceBeforePrepare(boolean value) {
            this.requiresSurfaceBeforePrepare = value;
            return this;
        }

        public Builder supportsConcurrentInstances(boolean value) {
            this.supportsConcurrentInstances = value;
            return this;
        }

        public Builder seekBeforePrepare(boolean value) {
            this.seekBeforePrepare = value;
            return this;
        }

        public Builder selfManagedAudioFocus(boolean value) {
            this.selfManagedAudioFocus = value;
            return this;
        }

        public Builder selfManagedWakeLock(boolean value) {
            this.selfManagedWakeLock = value;
            return this;
        }

        public Builder emitsEndedOnStop(boolean value) {
            this.emitsEndedOnStop = value;
            return this;
        }

        public Builder supportsDirectStreamProvider(boolean value) {
            this.supportsDirectStreamProvider = value;
            return this;
        }

        public Builder seamlessMode(PlayerSeamlessMode value) {
            this.seamlessMode = value != null ? value : PlayerSeamlessMode.UNSPECIFIED;
            return this;
        }

        public PlayerKernelBehavior build() {
            return new PlayerKernelBehavior(this);
        }
    }
}
