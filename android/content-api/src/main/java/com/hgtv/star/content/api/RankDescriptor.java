// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 一个榜单的静态描述；没有榜单能力的平台不实现 RankProvider。 */
public final class RankDescriptor {
    private final String id;
    private final String title;
    private final String subtitle;
    private final String style;

    public RankDescriptor(String id, String title, String subtitle, String style) {
        if (id == null || id.trim().isEmpty()) throw new IllegalArgumentException("RankDescriptor.id 不能为空");
        this.id = id.trim();
        this.title = title == null ? "" : title.trim();
        this.subtitle = subtitle == null ? "" : subtitle.trim();
        this.style = style == null || style.trim().isEmpty() ? "rank" : style.trim();
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public String getSubtitle() { return subtitle; }
    public String getStyle() { return style; }
}
