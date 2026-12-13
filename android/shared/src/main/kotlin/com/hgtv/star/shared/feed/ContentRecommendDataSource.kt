// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.feed

import com.hgtv.star.core.CategorySelection
import com.hgtv.star.core.RecommendCellCursor
import com.hgtv.star.core.RecommendDataSource
import com.hgtv.star.core.RecommendFeed
import com.hgtv.star.core.RecommendStatData
import com.hgtv.star.shared.content.ContentService

/**
 * 把通用推荐 SPI 接到现有 `RecommendStore`。
 *
 * 红果推荐流仍由 `ContentRepository` 驱动；插件源走这里。Store / 页面不需要知道
 * 当前是哪一个实现，只认 `RecommendDataSource`。
 */
class ContentRecommendDataSource(
    private val platformId: String,
) : RecommendDataSource {
    override fun recommendFeed(
        selection: CategorySelection,
        sessionId: String,
        offset: Int,
        limit: Int,
        genres: List<String>,
        filterIds: String,
        tabId: String,
        horizontalOnly: Boolean,
        cell: RecommendCellCursor,
    ): RecommendFeed = ContentService.recommend(
        sourceId = platformId,
        tabId = tabId,
        sessionId = sessionId,
        offset = offset,
        limit = limit,
        genres = genres,
        filterIds = filterIds,
        horizontalOnly = horizontalOnly,
        cell = cell,
    )

    override fun reportRecommendStats(events: List<RecommendStatData>) {
        ContentService.reportRecommend(platformId, events)
    }
}
