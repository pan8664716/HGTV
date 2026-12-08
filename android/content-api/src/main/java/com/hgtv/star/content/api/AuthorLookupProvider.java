// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;
import java.util.Map;

/**
 * 可选能力：按剧集 ID 批量查作者名。
 *
 * 详情主体先上屏（{@link DetailOptionsProvider} 的 includeAuthor=false）之后，
 * 宿主用本接口在后台补作者并合并回详情。没实现本接口的平台不参与后台补查——
 * 它们的详情要么自带作者，要么不显示作者。
 */
public interface AuthorLookupProvider {
    Map<String, String> authorsOf(List<String> mediaIds) throws ContentException;
}
