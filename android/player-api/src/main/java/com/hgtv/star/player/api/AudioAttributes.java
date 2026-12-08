// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 音频用途。页面只用到 USAGE_MEDIA + CONTENT_TYPE_MOVIE。 */
public final class AudioAttributes {
    public static final AudioAttributes DEFAULT = new Builder().build();

    public final int usage;
    public final int contentType;

    private AudioAttributes(int usage, int contentType) {
        this.usage = usage;
        this.contentType = contentType;
    }

    public static final class Builder {
        private int usage = 1;
        private int contentType = 0;

        public Builder setUsage(int usage) {
            this.usage = usage;
            return this;
        }

        public Builder setContentType(int contentType) {
            this.contentType = contentType;
            return this;
        }

        public AudioAttributes build() {
            return new AudioAttributes(usage, contentType);
        }
    }
}
