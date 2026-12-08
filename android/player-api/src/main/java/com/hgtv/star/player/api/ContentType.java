// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 片源容器类型。内核可以据此选择 MediaSource / extractor。 */
public final class ContentType {
    public static final String MP4 = "mp4";
    public static final String HLS = "hls";
    public static final String DASH = "dash";
    public static final String SMOOTH_STREAMING = "smooth";
    public static final String MKV = "mkv";
    public static final String OTHER = "other";

    private ContentType() {
    }
}
