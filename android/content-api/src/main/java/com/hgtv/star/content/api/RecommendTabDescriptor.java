// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 推荐页顶部的一个入口；插件决定入口数量、顺序、标题与体裁。 */
public final class RecommendTabDescriptor {
    private final String id;
    private final String label;
    private final String genre;
    private final String tabType;
    private final String description;

    public RecommendTabDescriptor(String id, String label, String genre, String tabType, String description) {
        if (id == null || id.trim().isEmpty()) throw new IllegalArgumentException("RecommendTabDescriptor.id 不能为空");
        this.id = id.trim();
        this.label = label == null ? "" : label.trim();
        this.genre = genre == null ? "" : genre.trim();
        this.tabType = tabType == null ? "" : tabType.trim();
        this.description = description == null ? "" : description.trim();
    }

    public String getId() { return id; }
    public String getLabel() { return label; }
    public String getGenre() { return genre; }
    public String getTabType() { return tabType; }
    public String getDescription() { return description; }
}
