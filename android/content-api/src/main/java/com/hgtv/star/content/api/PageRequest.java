// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 加载插件自定义页面时的请求参数。
 */
public final class PageRequest {
    public static final String FORM_TV = "tv";
    public static final String FORM_PHONE_PORTRAIT = "phone_portrait";
    public static final String FORM_PHONE_LANDSCAPE = "phone_landscape";

    private final String pageId;
    private final String cursor;
    private final String formFactor;
    private final Map<String, String> params;

    public PageRequest(
        String pageId,
        String cursor,
        String formFactor,
        Map<String, String> params
    ) {
        this.pageId = pageId == null ? "" : pageId;
        this.cursor = cursor == null ? "" : cursor;
        this.formFactor = formFactor == null || formFactor.isEmpty() ? FORM_PHONE_PORTRAIT : formFactor;
        this.params = params == null || params.isEmpty()
            ? Collections.emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(params));
    }

    public String pageId() { return pageId; }
    public String cursor() { return cursor; }
    public String formFactor() { return formFactor; }
    public Map<String, String> params() { return params; }
}
