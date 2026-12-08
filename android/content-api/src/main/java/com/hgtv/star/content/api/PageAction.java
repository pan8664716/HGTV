// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 插件自定义界面与详情扩展块上声明的可触发动作。
 *
 * <p>插件只需返回语义化动作与参数，不持有 Android View，由 TV / 手机宿主按当前端交互原生响应。
 */
public final class PageAction {
    public static final String TYPE_OPEN_DETAIL = "open_detail";
    public static final String TYPE_PLAY_EPISODE = "play_episode";
    public static final String TYPE_OPEN_PAGE = "open_page";
    public static final String TYPE_FILTER_CATALOG = "filter_catalog";
    public static final String TYPE_RUN_COMMAND = "run_command";
    public static final String TYPE_OPEN_URL = "open_url";

    private final String type;
    private final String targetId;
    private final String title;
    private final Map<String, String> params;

    private PageAction(String type, String targetId, String title, Map<String, String> params) {
        this.type = nonNull(type);
        this.targetId = nonNull(targetId);
        this.title = nonNull(title);
        this.params = params == null || params.isEmpty()
            ? Collections.emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(params));
    }

    public static PageAction openDetail(String seriesId, String title) {
        return new PageAction(TYPE_OPEN_DETAIL, seriesId, title, Collections.emptyMap());
    }

    public static PageAction playEpisode(String seriesId, String title, Map<String, String> params) {
        return new PageAction(TYPE_PLAY_EPISODE, seriesId, title, params);
    }

    public static PageAction openPage(String pageId, String title, Map<String, String> params) {
        return new PageAction(TYPE_OPEN_PAGE, pageId, title, params);
    }

    public static PageAction filterCatalog(String genreId, String title, Map<String, String> params) {
        return new PageAction(TYPE_FILTER_CATALOG, genreId, title, params);
    }

    public static PageAction runCommand(String commandId, String title, Map<String, String> params) {
        return new PageAction(TYPE_RUN_COMMAND, commandId, title, params);
    }

    public static PageAction openUrl(String url, String title) {
        return new PageAction(TYPE_OPEN_URL, url, title, Collections.emptyMap());
    }

    public static PageAction of(String type, String targetId, String title, Map<String, String> params) {
        return new PageAction(type, targetId, title, params);
    }

    public String type() { return type; }
    public String targetId() { return targetId; }
    public String title() { return title; }
    public Map<String, String> params() { return params; }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }
}
