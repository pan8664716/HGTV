// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 逐帧回调；用于画面停滞看门狗。 */
public interface VideoFrameMetadataListener {
    void onVideoFrameAboutToBeRendered(
            long presentationTimeUs,
            long releaseTimeNs,
            Format format,
            Object mediaFormat);
}
