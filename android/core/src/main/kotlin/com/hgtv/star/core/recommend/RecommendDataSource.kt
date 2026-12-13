// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

/**
 * 推荐 Store 依赖的窄接口。
 *
 * Store 只认识取流与上报这两件事，不再直接依赖完整的 `ContentRepository`。
 * 推荐页 tab 的协议映射（tabType / genre）由各内容平台插件自持；
 * 壳层通过 SPI 的 `RecommendTabDescriptor` 获取 tabId 与 genre。
 */
interface RecommendFeedSource {
    fun recommendFeed(
        selection: CategorySelection,
        sessionId: String,
        offset: Int,
        limit: Int = 20,
        genres: List<String> = emptyList(),
        filterIds: String = "",
        tabId: String = "",
        horizontalOnly: Boolean = false,
        cell: RecommendCellCursor = RecommendCellCursor(),
    ): RecommendFeed
}

interface RecommendReportSink {
    fun reportRecommendStats(events: List<RecommendStatData>)
}

interface RecommendDataSource : RecommendFeedSource,RecommendReportSink
