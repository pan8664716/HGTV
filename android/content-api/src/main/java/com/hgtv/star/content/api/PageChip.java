// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/**
 * 筛选芯片 / 快捷入口芯片项的不可变声明。
 */
public final class PageChip {
    private final String id;
    private final String label;
    private final boolean selected;
    private final PageAction action;

    public PageChip(String id, String label, boolean selected, PageAction action) {
        this.id = id == null ? "" : id;
        this.label = label == null ? "" : label;
        this.selected = selected;
        this.action = action;
    }

    public String id() { return id; }
    public String label() { return label; }
    public boolean selected() { return selected; }
    public PageAction action() { return action; }
}
