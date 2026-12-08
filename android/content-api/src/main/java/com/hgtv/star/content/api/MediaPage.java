// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 通用分页；游标由平台定义，宿主原样回传。 */
public final class MediaPage {
    private final List<MediaCard> items;
    private final boolean hasMore;
    private final String cursor;
    private final Map<String, String> extras;

    public MediaPage(List<MediaCard> items, boolean hasMore, String cursor, Map<String, String> extras) {
        this.items = items == null || items.isEmpty()
            ? Collections.<MediaCard>emptyList()
            : Collections.unmodifiableList(new ArrayList<>(items));
        this.hasMore = hasMore;
        this.cursor = cursor == null ? "" : cursor;
        this.extras = extras == null || extras.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(extras));
    }

    public static MediaPage empty() {
        return new MediaPage(null, false, "", null);
    }

    public List<MediaCard> getItems() { return items; }
    public boolean hasMore() { return hasMore; }
    public String getCursor() { return cursor; }
    public Map<String, String> getExtras() { return extras; }

    public String extra(String key) {
        String value = extras.get(key);
        return value == null ? "" : value;
    }
}
