// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/**
 * 可选能力：按搜索来源（App 接口 / 官网）取联想词与热搜。
 *
 * 有的平台同时提供两套搜索（App 签名接口 + 免签官网页），搜索页允许用户切换来源；
 * 联想词与热搜也应跟随来源。宿主调用 {@link SuggestProvider} 时会优先探测本接口：
 * 实现了它就按来源分发，没实现就回落到来源无关的默认实现，旧插件不受影响。
 *
 * {@code source} 取值约定：{@code "app"} / {@code "web"}；空串或未知值一律按默认来源处理。
 */
public interface SuggestSourceProvider {
    List<SearchHint> suggest(String keyword, int count, String source) throws ContentException;

    List<String> hotSearches(int limit, String source) throws ContentException;
}
