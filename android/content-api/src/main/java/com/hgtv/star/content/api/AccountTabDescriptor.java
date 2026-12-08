// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 账号页的一个 tab；插件决定显示哪些、顺序与标题。 */
public final class AccountTabDescriptor {
    public static final String FAVORITES = "favorites";
    public static final String HISTORY = "history";
    public static final String LIKES = "likes";
    public static final String RESERVES = "reserves";
    public static final String PROFILE = "profile";

    private final String id;
    private final String title;
    private final String kind;

    public AccountTabDescriptor(String id, String title, String kind) {
        if (id == null || id.trim().isEmpty()) throw new IllegalArgumentException("AccountTabDescriptor.id 不能为空");
        this.id = id.trim();
        this.title = title == null ? "" : title.trim();
        this.kind = kind == null ? "" : kind.trim();
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public String getKind() { return kind; }
}
