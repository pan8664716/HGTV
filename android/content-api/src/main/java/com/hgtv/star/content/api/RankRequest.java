// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 榜单翻页请求；游标 / 上一页状态放 extras，由平台原样解释。 */
public final class RankRequest {
    private final String platformId;
    private final String rankId;
    private final int page;
    private final int pageSize;
    private final String cursor;
    private final Map<String, String> extras;

    public RankRequest(
        String platformId,
        String rankId,
        int page,
        int pageSize,
        String cursor,
        Map<String, String> extras
    ) {
        if (rankId == null || rankId.trim().isEmpty()) throw new IllegalArgumentException("rankId 不能为空");
        this.platformId = platformId == null ? "" : platformId;
        this.rankId = rankId.trim();
        this.page = Math.max(1, page);
        this.pageSize = Math.max(1, pageSize);
        this.cursor = cursor == null ? "" : cursor;
        this.extras = extras == null || extras.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(extras));
    }

    public String getPlatformId() { return platformId; }
    public String getRankId() { return rankId; }
    public int getPage() { return page; }
    public int getPageSize() { return pageSize; }
    public String getCursor() { return cursor; }
    public Map<String, String> getExtras() { return extras; }
}
