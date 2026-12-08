// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 分类 / 榜单 / 剧架翻页请求。 */
public final class CatalogRequest {
    private final String platformId;
    private final String catalogId;
    private final int page;
    private final int pageSize;
    private final String cursor;
    private final Map<String, String> filters;
    private final Map<String, String> extras;

    public CatalogRequest(
        String platformId,
        String catalogId,
        int page,
        int pageSize,
        String cursor,
        Map<String, String> filters,
        Map<String, String> extras
    ) {
        this.platformId = platformId == null ? "" : platformId;
        this.catalogId = catalogId == null ? "" : catalogId.trim();
        this.page = Math.max(1, page);
        this.pageSize = Math.max(1, pageSize);
        this.cursor = cursor == null ? "" : cursor;
        this.filters = value(filters);
        this.extras = value(extras);
    }

    public static CatalogRequest firstPage(String platformId, String catalogId) {
        return new CatalogRequest(platformId, catalogId, 1, 20, "", null, null);
    }

    private static Map<String, String> value(Map<String, String> source) {
        return source == null || source.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }

    public String getPlatformId() { return platformId; }
    public String getCatalogId() { return catalogId; }
    public int getPage() { return page; }
    public int getPageSize() { return pageSize; }
    public String getCursor() { return cursor; }
    public Map<String, String> getFilters() { return filters; }
    public Map<String, String> getExtras() { return extras; }
}
