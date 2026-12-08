// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 作者作品请求；seed 是当前作品，平台可用它补作者/版权方信息。 */
public final class AuthorRequest {
    private final String platformId;
    private final String author;
    private final MediaCard seed;
    private final int page;
    private final int pageSize;
    private final Map<String, String> extras;

    public AuthorRequest(
        String platformId,
        String author,
        MediaCard seed,
        int page,
        int pageSize,
        Map<String, String> extras
    ) {
        this.platformId = platformId == null ? "" : platformId;
        this.author = author == null ? "" : author.trim();
        this.seed = seed;
        this.page = Math.max(1, page);
        this.pageSize = Math.max(1, pageSize);
        this.extras = extras == null || extras.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(extras));
    }

    public String getPlatformId() { return platformId; }
    public String getAuthor() { return author; }
    public MediaCard getSeed() { return seed; }
    public int getPage() { return page; }
    public int getPageSize() { return pageSize; }
    public Map<String, String> getExtras() { return extras; }
}
