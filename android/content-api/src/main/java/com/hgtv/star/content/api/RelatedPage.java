// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 相关作品页：普通相关作品 + 同剧各季两个分组。
 *
 * 主流平台的详情页「相关作品」不只是一种：同一部剧的其它季要排在最前面并单独分组，
 * 其余相关作品排在后面。只有 {@link RelatedProvider#related(String)} 单列表能力的平台
 * 可以把全部条目放进 {@code items}、{@code seasons} 留空。
 */
public final class RelatedPage {
    private final List<MediaCard> items;
    private final List<MediaCard> seasons;

    public RelatedPage(List<MediaCard> items, List<MediaCard> seasons) {
        this.items = items == null || items.isEmpty()
            ? Collections.<MediaCard>emptyList()
            : Collections.unmodifiableList(new ArrayList<>(items));
        this.seasons = seasons == null || seasons.isEmpty()
            ? Collections.<MediaCard>emptyList()
            : Collections.unmodifiableList(new ArrayList<>(seasons));
    }

    public List<MediaCard> getItems() { return items; }

    public List<MediaCard> getSeasons() { return seasons; }
}
