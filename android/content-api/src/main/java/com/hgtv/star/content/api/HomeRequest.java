// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 首页请求；filters 是平台自定义的开关（例如只推荐横屏）。 */
public final class HomeRequest {
    private final String platformId;
    private final int page;
    private final int pageSize;
    private final Map<String, String> filters;
    private final Map<String, String> extras;

    public HomeRequest(
        String platformId,
        int page,
        int pageSize,
        Map<String, String> filters,
        Map<String, String> extras
    ) {
        this.platformId = platformId == null ? "" : platformId;
        this.page = Math.max(1, page);
        this.pageSize = Math.max(1, pageSize);
        this.filters = immutable(filters);
        this.extras = immutable(extras);
    }

    public static HomeRequest firstPage(String platformId) {
        return new HomeRequest(platformId, 1, 20, null, null);
    }

    private static Map<String, String> immutable(Map<String, String> value) {
        return value == null || value.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(value));
    }

    public String getPlatformId() { return platformId; }
    public int getPage() { return page; }
    public int getPageSize() { return pageSize; }
    public Map<String, String> getFilters() { return filters; }
    public Map<String, String> getExtras() { return extras; }
}
