// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 首页的一条剧架；style 由宿主映射成横排 / 网格 / 轮播。 */
public final class HomeSection {
    public static final String STYLE_RAIL = "rail";
    public static final String STYLE_GRID = "grid";
    public static final String STYLE_BANNER = "banner";

    private final String id;
    private final String title;
    private final String style;
    private final List<MediaCard> items;
    private final boolean hasMore;
    private final String cursor;
    private final Map<String, String> extras;

    public HomeSection(
        String id,
        String title,
        String style,
        List<MediaCard> items,
        boolean hasMore,
        String cursor,
        Map<String, String> extras
    ) {
        if (id == null || id.trim().isEmpty()) throw new IllegalArgumentException("HomeSection.id 不能为空");
        this.id = id.trim();
        this.title = title == null ? "" : title.trim();
        this.style = style == null || style.trim().isEmpty() ? STYLE_RAIL : style.trim();
        this.items = items == null || items.isEmpty()
            ? Collections.<MediaCard>emptyList()
            : Collections.unmodifiableList(new ArrayList<>(items));
        this.hasMore = hasMore;
        this.cursor = cursor == null ? "" : cursor;
        this.extras = extras == null || extras.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(extras));
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public String getStyle() { return style; }
    public List<MediaCard> getItems() { return items; }
    public boolean hasMore() { return hasMore; }
    public String getCursor() { return cursor; }
    public Map<String, String> getExtras() { return extras; }
}
