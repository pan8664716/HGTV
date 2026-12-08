// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 详情请求；cached=true 时允许平台先返回落盘缓存。 */
public final class DetailRequest {
    private final String platformId;
    private final String mediaId;
    private final boolean cached;

    public DetailRequest(String platformId, String mediaId, boolean cached) {
        if (mediaId == null || mediaId.trim().isEmpty()) throw new IllegalArgumentException("mediaId 不能为空");
        this.platformId = platformId == null ? "" : platformId;
        this.mediaId = mediaId.trim();
        this.cached = cached;
    }

    public String getPlatformId() { return platformId; }
    public String getMediaId() { return mediaId; }
    public boolean isCached() { return cached; }
}
