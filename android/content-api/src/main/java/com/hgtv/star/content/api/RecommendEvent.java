// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 推荐曝光 / 划走 / 收藏等行为上报。 */
public final class RecommendEvent {
    private final String platformId;
    private final String type;
    private final String mediaId;
    private final String episodeId;
    private final long positionMs;
    private final Map<String, String> extras;

    public RecommendEvent(
        String platformId,
        String type,
        String mediaId,
        String episodeId,
        long positionMs,
        Map<String, String> extras
    ) {
        this.platformId = platformId == null ? "" : platformId;
        this.type = type == null ? "" : type.trim();
        this.mediaId = mediaId == null ? "" : mediaId.trim();
        this.episodeId = episodeId == null ? "" : episodeId.trim();
        this.positionMs = Math.max(0L, positionMs);
        this.extras = extras == null || extras.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(extras));
    }

    public String getPlatformId() { return platformId; }
    public String getType() { return type; }
    public String getMediaId() { return mediaId; }
    public String getEpisodeId() { return episodeId; }
    public long getPositionMs() { return positionMs; }
    public Map<String, String> getExtras() { return extras; }
}
