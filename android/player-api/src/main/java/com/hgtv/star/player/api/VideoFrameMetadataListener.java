// SPDX-License-Identifier: MIT
package com.hgtv.star.player.api;

/** 逐帧回调；用于画面停滞看门狗。 */
public interface VideoFrameMetadataListener {
    void onVideoFrameAboutToBeRendered(
            long presentationTimeUs,
            long releaseTimeNs,
            Format format,
            Object mediaFormat);
}
