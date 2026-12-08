// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 预约 / 追更写入请求。 */
public final class ReservationRequest {
    private final String platformId;
    private final String mediaId;
    private final boolean reserved;
    private final Map<String, String> extras;

    public ReservationRequest(
        String platformId,
        String mediaId,
        boolean reserved,
        Map<String, String> extras
    ) {
        if (mediaId == null || mediaId.trim().isEmpty()) throw new IllegalArgumentException("mediaId 不能为空");
        this.platformId = platformId == null ? "" : platformId;
        this.mediaId = mediaId.trim();
        this.reserved = reserved;
        this.extras = extras == null || extras.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(extras));
    }

    public String getPlatformId() { return platformId; }
    public String getMediaId() { return mediaId; }
    public boolean isReserved() { return reserved; }
    public Map<String, String> getExtras() { return extras; }
}
