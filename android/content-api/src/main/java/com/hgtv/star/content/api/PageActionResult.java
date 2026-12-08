// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 插件执行 {@link PageAction#TYPE_RUN_COMMAND} 后的响应结果。
 */
public final class PageActionResult {
    private final boolean handled;
    private final String message;
    private final String navigatePageId;
    private final String navigateTitle;
    private final Map<String, String> navigateParams;
    private final boolean reloadPage;

    private PageActionResult(
        boolean handled,
        String message,
        String navigatePageId,
        String navigateTitle,
        Map<String, String> navigateParams,
        boolean reloadPage
    ) {
        this.handled = handled;
        this.message = message == null ? "" : message;
        this.navigatePageId = navigatePageId == null ? "" : navigatePageId;
        this.navigateTitle = navigateTitle == null ? "" : navigateTitle;
        this.navigateParams = navigateParams == null || navigateParams.isEmpty()
            ? Collections.emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(navigateParams));
        this.reloadPage = reloadPage;
    }

    public static PageActionResult unhandled() {
        return new PageActionResult(false, "", "", "", Collections.emptyMap(), false);
    }

    public static PageActionResult ok(String message, boolean reloadPage) {
        return new PageActionResult(true, message, "", "", Collections.emptyMap(), reloadPage);
    }

    public static PageActionResult navigate(
        String pageId,
        String title,
        Map<String, String> params,
        String message
    ) {
        return new PageActionResult(true, message, pageId, title, params, false);
    }

    public boolean handled() { return handled; }
    public String message() { return message; }
    public String navigatePageId() { return navigatePageId; }
    public String navigateTitle() { return navigateTitle; }
    public Map<String, String> navigateParams() { return navigateParams; }
    public boolean reloadPage() { return reloadPage; }
}
