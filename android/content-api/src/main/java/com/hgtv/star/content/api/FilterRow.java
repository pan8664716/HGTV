// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 筛选面板的一行；type 是请求 filters 的键。 */
public final class FilterRow {
    private final String type;
    private final String title;
    private final List<FilterOption> options;

    public FilterRow(String type, String title, List<FilterOption> options) {
        if (type == null || type.trim().isEmpty()) throw new IllegalArgumentException("FilterRow.type 不能为空");
        this.type = type.trim();
        this.title = title == null ? "" : title.trim();
        this.options = options == null || options.isEmpty()
            ? Collections.<FilterOption>emptyList()
            : Collections.unmodifiableList(new ArrayList<>(options));
    }

    public String getType() { return type; }
    public String getTitle() { return title; }
    public List<FilterOption> getOptions() { return options; }
}
