// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 可选：解析播放地址。 */
public interface PlaybackProvider {
    PlaybackSource resolve(PlaybackRequest request) throws ContentException;
}
