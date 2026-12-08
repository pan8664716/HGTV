// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 视频轨道的可观测格式。字段与页面诊断面板使用的那部分 Exo Format 对齐。 */
public final class Format {
    public final String sampleMimeType;
    public final String codecs;
    public final String containerMimeType;
    public final int width;
    public final int height;
    public final float frameRate;
    public final int bitrate;
    public final int rotationDegrees;

    public Format(
            String sampleMimeType,
            String codecs,
            String containerMimeType,
            int width,
            int height,
            float frameRate,
            int bitrate,
            int rotationDegrees) {
        this.sampleMimeType = sampleMimeType;
        this.codecs = codecs;
        this.containerMimeType = containerMimeType;
        this.width = width;
        this.height = height;
        this.frameRate = frameRate;
        this.bitrate = bitrate;
        this.rotationDegrees = rotationDegrees;
    }

    public String sampleMimeType() {
        return sampleMimeType;
    }

    public String codecs() {
        return codecs;
    }

    public String containerMimeType() {
        return containerMimeType;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public float frameRate() {
        return frameRate;
    }

    public int bitrate() {
        return bitrate;
    }

    public int rotationDegrees() {
        return rotationDegrees;
    }
}
