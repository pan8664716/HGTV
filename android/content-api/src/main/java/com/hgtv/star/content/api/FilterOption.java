// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 筛选面板的一枚选项。 */
public final class FilterOption {
    private final String id;
    private final String label;

    public FilterOption(String id, String label) {
        if (id == null || id.trim().isEmpty()) throw new IllegalArgumentException("FilterOption.id 不能为空");
        this.id = id.trim();
        this.label = label == null ? "" : label.trim();
    }

    public String getId() { return id; }
    public String getLabel() { return label; }
}
