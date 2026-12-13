// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** 平台能力标签；宿主据此决定是否展示搜索、筛选、弹幕等入口。 */
public final class PlatformCapabilities {
    public static final String HOME = "home";
    public static final String CATALOG = "catalog";
    public static final String DETAIL = "detail";
    public static final String SEARCH = "search";
    public static final String SUGGEST = "suggest";
    public static final String HOT_SEARCH = "hot_search";
    public static final String FILTERS = "filters";
    public static final String RELATED = "related";
    public static final String PLAYBACK = "playback";
    public static final String DANMAKU = "danmaku";
    public static final String ACCOUNT = "account";
    public static final String RECOMMEND = "recommend";
    public static final String RANK = "rank";
    public static final String AUTHOR = "author";
    public static final String RESERVATION = "reservation";
    public static final String SETTINGS = "settings";
    /** 平台使用宿主侧设备注册与凭据存储（SessionGateway 管理），而非插件自持会话。 */
    public static final String SESSION = "session";
    public static final String CUSTOM_PAGES = "custom_pages";
    public static final String DETAIL_EXTENSIONS = "detail_extensions";

    private PlatformCapabilities() {}

    public static Set<String> of(String... values) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (values != null) {
            for (String value : values) {
                if (value != null && !value.trim().isEmpty()) result.add(value.trim());
            }
        }
        return Collections.unmodifiableSet(result);
    }

    public static boolean has(Set<String> capabilities, String capability) {
        return capabilities != null && capability != null && capabilities.contains(capability);
    }
}
