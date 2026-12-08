// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 视频尺寸与像素比。 */
public final class VideoSize {
    public final int width;
    public final int height;
    public final int unappliedRotationDegrees;
    public final float pixelWidthHeightRatio;

    public VideoSize(int width, int height) {
        this(width, height, 0, 1f);
    }

    public VideoSize(
            int width,
            int height,
            int unappliedRotationDegrees,
            float pixelWidthHeightRatio) {
        this.width = width;
        this.height = height;
        this.unappliedRotationDegrees = unappliedRotationDegrees;
        this.pixelWidthHeightRatio = pixelWidthHeightRatio;
    }
}
