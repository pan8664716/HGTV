// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/**
 * 插件申请挂载到宿主的自定义页面描述。
 */
public final class PageDescriptor {
    public static final String MOUNT_NAV_TAB = "nav_tab";
    public static final String MOUNT_MINE_SHORTCUT = "mine_shortcut";
    public static final String MOUNT_HOME_BANNER = "home_banner";

    public static final int FORM_TV = 1;
    public static final int FORM_PHONE = 2;
    public static final int FORM_ALL = FORM_TV | FORM_PHONE;

    private final String id;
    private final String title;
    private final String subtitle;
    private final String iconName;
    private final String mountTarget;
    private final int order;
    private final int forms;

    public PageDescriptor(
        String id,
        String title,
        String subtitle,
        String iconName,
        String mountTarget,
        int order,
        int forms
    ) {
        this.id = id == null ? "" : id;
        this.title = title == null ? "" : title;
        this.subtitle = subtitle == null ? "" : subtitle;
        this.iconName = iconName == null ? "" : iconName;
        this.mountTarget = mountTarget == null || mountTarget.isEmpty() ? MOUNT_MINE_SHORTCUT : mountTarget;
        this.order = order;
        this.forms = forms <= 0 ? FORM_ALL : forms;
    }

    public String id() { return id; }
    public String title() { return title; }
    public String subtitle() { return subtitle; }
    public String iconName() { return iconName; }
    public String mountTarget() { return mountTarget; }
    public int order() { return order; }
    public int forms() { return forms; }

    public boolean supportsTv() { return (forms & FORM_TV) != 0; }
    public boolean supportsPhone() { return (forms & FORM_PHONE) != 0; }
}
