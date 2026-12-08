// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 画面缩放方式，与 ExoPlayer 的 RESIZE_MODE_* 数值保持一致，便于桥接。 */
public final class VideoScalingMode {
    public static final int FIT = 0;
    public static final int FILL = 3;
    public static final int ZOOM = 4;

    private VideoScalingMode() {
    }
}
