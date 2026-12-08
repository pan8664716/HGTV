// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 取播放地址请求。episodeId 为空时由平台决定从哪一集开始。 */
public final class PlaybackRequest {
    private final String platformId;
    private final String mediaId;
    private final String episodeId;
    private final int maxQuality;
    private final boolean direct;
    private final Map<String, String> extras;

    public PlaybackRequest(
        String platformId,
        String mediaId,
        String episodeId,
        int maxQuality,
        boolean direct,
        Map<String, String> extras
    ) {
        if (mediaId == null || mediaId.trim().isEmpty()) throw new IllegalArgumentException("mediaId 不能为空");
        this.platformId = platformId == null ? "" : platformId;
        this.mediaId = mediaId.trim();
        this.episodeId = episodeId == null ? "" : episodeId.trim();
        this.maxQuality = Math.max(0, maxQuality);
        this.direct = direct;
        this.extras = extras == null || extras.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(extras));
    }

    public String getPlatformId() { return platformId; }
    public String getMediaId() { return mediaId; }
    public String getEpisodeId() { return episodeId; }
    public int getMaxQuality() { return maxQuality; }
    public boolean isDirect() { return direct; }
    public Map<String, String> getExtras() { return extras; }
}
