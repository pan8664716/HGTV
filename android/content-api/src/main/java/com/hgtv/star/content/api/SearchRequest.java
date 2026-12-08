// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 搜索请求；source 由平台解释（APP / WEB / 其他）。 */
public final class SearchRequest {
    private final String platformId;
    private final String keyword;
    private final int page;
    private final int pageSize;
    private final String source;
    private final Map<String, String> extras;

    public SearchRequest(
        String platformId,
        String keyword,
        int page,
        int pageSize,
        String source,
        Map<String, String> extras
    ) {
        if (keyword == null || keyword.trim().isEmpty()) throw new IllegalArgumentException("keyword 不能为空");
        this.platformId = platformId == null ? "" : platformId;
        this.keyword = keyword.trim();
        this.page = Math.max(1, page);
        this.pageSize = Math.max(1, pageSize);
        this.source = source == null ? "" : source.trim();
        this.extras = extras == null || extras.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(extras));
    }

    public String getPlatformId() { return platformId; }
    public String getKeyword() { return keyword; }
    public int getPage() { return page; }
    public int getPageSize() { return pageSize; }
    public String getSource() { return source; }
    public Map<String, String> getExtras() { return extras; }
}
