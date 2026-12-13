// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/**
 * 可选能力：带当前剧名的相关作品请求。
 *
 * {@code title} 是正在查看的剧名；平台用它把「同一部剧的各季」从相关作品里挑出来
 * 分组（{@link RelatedPage#getSeasons()}），并按季号排在最前。宿主在详情页总是能拿到
 * 当前剧名，因此优先走本接口；平台没实现时回落到 {@link RelatedProvider} 的单列表。
 */
public interface RelatedTitleProvider {
    RelatedPage related(String mediaId, String title) throws ContentException;

    /**
     * 带作者名的相关作品请求。
     *
     * 作者只用于 `tag_info` 缺失时兜底判断「同系列各季」，旧插件实现 2 参方法即可，
     * 宿主默认回落到 {@link #related(String, String)}。
     */
    default RelatedPage related(String mediaId, String title, String author) throws ContentException {
        return related(mediaId, title);
    }
}
