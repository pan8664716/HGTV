// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 平台设置分组；一个分组渲染为设置页里的一个标题块。 */
public final class PlatformSettingGroup {
    public static final String PAGE_CONTENT = "content";
    public static final String PAGE_SYSTEM = "system";

    private final String id;
    private final String title;
    private final String page;
    private final int order;
    private final List<PlatformSettingItem> items;

    public PlatformSettingGroup(String title, List<PlatformSettingItem> items) {
        this("", PAGE_CONTENT, title, 0, items);
    }

    public PlatformSettingGroup(String page, String title, List<PlatformSettingItem> items) {
        this("", page, title, 0, items);
    }

    public PlatformSettingGroup(
        String id,
        String page,
        String title,
        int order,
        List<PlatformSettingItem> items
    ) {
        this.id = id == null ? "" : id.trim();
        this.page = normalizePage(page);
        this.title = title == null ? "" : title.trim();
        this.order = order;
        this.items = items == null
            ? Collections.<PlatformSettingItem>emptyList()
            : Collections.unmodifiableList(new ArrayList<>(items));
    }

    private static String normalizePage(String page) {
        return PAGE_SYSTEM.equals(page) ? PAGE_SYSTEM : PAGE_CONTENT;
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public String getPage() { return page; }
    public int getOrder() { return order; }
    public List<PlatformSettingItem> getItems() { return items; }
}
