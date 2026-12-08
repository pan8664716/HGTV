// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 插件声明的一种登录方式；宿主只按 kind 渲染通用表单。 */
public final class LoginMethod {
    public static final String QR = "qr";
    public static final String PHONE = "phone";
    public static final String WEB = "web";
    public static final String IMPORT = "import";

    private final String id;
    private final String title;
    private final String kind;
    private final String description;

    public LoginMethod(String id, String title, String kind, String description) {
        if (id == null || id.trim().isEmpty()) throw new IllegalArgumentException("LoginMethod.id 不能为空");
        this.id = id.trim();
        this.title = title == null ? "" : title.trim();
        this.kind = kind == null ? "" : kind.trim();
        this.description = description == null ? "" : description.trim();
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public String getKind() { return kind; }
    public String getDescription() { return description; }
}
