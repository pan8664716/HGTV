// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 推荐流请求；平台可忽略不认识的字段。 */
public final class RecommendRequest {
    private final String platformId;
    private final String tab;
    private final String sessionId;
    private final int offset;
    private final int limit;
    private final List<String> genres;
    private final String filterIds;
    private final boolean horizontalOnly;
    private final Map<String, String> extras;

    public RecommendRequest(
        String platformId,
        String tab,
        String sessionId,
        int offset,
        int limit,
        List<String> genres,
        String filterIds,
        boolean horizontalOnly,
        Map<String, String> extras
    ) {
        this.platformId = platformId == null ? "" : platformId;
        this.tab = tab == null ? "" : tab.trim();
        this.sessionId = sessionId == null ? "" : sessionId;
        this.offset = Math.max(0, offset);
        this.limit = Math.max(1, limit);
        this.genres = genres == null || genres.isEmpty()
            ? Collections.<String>emptyList()
            : Collections.unmodifiableList(new ArrayList<>(genres));
        this.filterIds = filterIds == null ? "" : filterIds;
        this.horizontalOnly = horizontalOnly;
        this.extras = extras == null || extras.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(extras));
    }

    public String getPlatformId() { return platformId; }
    public String getTab() { return tab; }
    public String getSessionId() { return sessionId; }
    public int getOffset() { return offset; }
    public int getLimit() { return limit; }
    public List<String> getGenres() { return genres; }
    public String getFilterIds() { return filterIds; }
    public boolean isHorizontalOnly() { return horizontalOnly; }
    public Map<String, String> getExtras() { return extras; }
}
