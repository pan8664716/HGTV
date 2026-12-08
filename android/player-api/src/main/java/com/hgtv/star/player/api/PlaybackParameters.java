// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 播放倍速。 */
public final class PlaybackParameters {
    public static final PlaybackParameters DEFAULT = new PlaybackParameters(1f);

    public final float speed;

    public PlaybackParameters(float speed) {
        this.speed = speed;
    }

    public float speed() {
        return speed;
    }
}
