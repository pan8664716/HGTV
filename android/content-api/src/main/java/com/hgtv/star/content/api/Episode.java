// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 通用分集；id 由平台定义，宿主只负责原样回传。 */
public final class Episode {
    private final String id;
    private final int index;
    private final String title;
    private final String cover;
    private final long durationMs;
    private final boolean locked;
    private final Map<String, String> extras;

    public Episode(
        String id,
        int index,
        String title,
        String cover,
        long durationMs,
        boolean locked,
        Map<String, String> extras
    ) {
        if (id == null || id.trim().isEmpty()) throw new IllegalArgumentException("Episode.id 不能为空");
        this.id = id.trim();
        this.index = Math.max(0, index);
        this.title = title == null ? "" : title.trim();
        this.cover = cover == null ? "" : cover.trim();
        this.durationMs = Math.max(0L, durationMs);
        this.locked = locked;
        this.extras = extras == null || extras.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(extras));
    }

    public static Episode of(String id, int index, String title) {
        return new Episode(id, index, title, "", 0L, false, null);
    }

    public String getId() { return id; }
    public int getIndex() { return index; }
    public String getTitle() { return title; }
    public String getCover() { return cover; }
    public long getDurationMs() { return durationMs; }
    public boolean isLocked() { return locked; }
    public Map<String, String> getExtras() { return extras; }
}
