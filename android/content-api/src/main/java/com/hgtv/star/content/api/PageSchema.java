// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 插件自定义页面的一次加载结果。
 */
public final class PageSchema {
    private final String pageId;
    private final String title;
    private final String subtitle;
    private final List<PageBlock> blocks;
    private final boolean hasMore;
    private final String nextCursor;

    public PageSchema(
        String pageId,
        String title,
        String subtitle,
        List<PageBlock> blocks,
        boolean hasMore,
        String nextCursor
    ) {
        this.pageId = pageId == null ? "" : pageId;
        this.title = title == null ? "" : title;
        this.subtitle = subtitle == null ? "" : subtitle;
        this.blocks = blocks == null || blocks.isEmpty()
            ? Collections.emptyList()
            : Collections.unmodifiableList(new ArrayList<>(blocks));
        this.hasMore = hasMore;
        this.nextCursor = nextCursor == null ? "" : nextCursor;
    }

    public String pageId() { return pageId; }
    public String title() { return title; }
    public String subtitle() { return subtitle; }
    public List<PageBlock> blocks() { return blocks; }
    public boolean hasMore() { return hasMore; }
    public String nextCursor() { return nextCursor; }
}
