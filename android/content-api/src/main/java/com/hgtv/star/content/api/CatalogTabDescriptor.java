// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 分类页顶部的一个入口；插件决定入口数量、顺序、标题与对应 catalogId。 */
public final class CatalogTabDescriptor {
    private final String id;
    private final String label;
    private final String catalogId;
    private final String description;

    public CatalogTabDescriptor(String id, String label, String catalogId, String description) {
        if (id == null || id.trim().isEmpty()) throw new IllegalArgumentException("CatalogTabDescriptor.id 不能为空");
        this.id = id.trim();
        this.label = label == null ? "" : label.trim();
        this.catalogId = catalogId == null ? "" : catalogId.trim();
        this.description = description == null ? "" : description.trim();
    }

    public String getId() { return id; }
    public String getLabel() { return label; }
    public String getCatalogId() { return catalogId; }
    public String getDescription() { return description; }
}
