// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 页面用到的常量，数值与 ExoPlayer 对齐。 */
public final class C {
    public static final long TIME_UNSET = Long.MIN_VALUE + 1;
    public static final int LENGTH_UNSET = -1;
    public static final int RESULT_END_OF_INPUT = -1;
    public static final int BUFFER_FLAG_KEY_FRAME = 1;
    public static final int TRACK_TYPE_VIDEO = 1;
    public static final int TRACK_TYPE_AUDIO = 2;
    public static final int USAGE_MEDIA = 1;
    public static final int AUDIO_CONTENT_TYPE_MOVIE = 2;
    public static final int WAKE_MODE_NONE = 0;
    public static final int WAKE_MODE_NETWORK = 1;
    public static final int VIDEO_SCALING_MODE_SCALE_TO_FIT = 1;
    public static final int VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING = 2;

    private C() {
    }
}
