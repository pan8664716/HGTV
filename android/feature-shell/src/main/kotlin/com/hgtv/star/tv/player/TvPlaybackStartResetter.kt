// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.player

import com.hgtv.star.core.Detail
import com.hgtv.star.tv.*

/**
 * 换剧 / 首次进入正片的会话现场重置。
 *
 * 这个方法必须在 Planner 之后调用：`sameSeriesEntry` 表示「进函数前是否已在播这一部」，
 * 不能先写入 `sessionSeriesId` 再让 Planner 误判成同剧续播。
 */
internal fun TvMainActivity.resetPlaybackStartContext(
    data: Detail,
    plan: TvPlaybackStartPlan,
) {
    if (!plan.sameSeriesEntry) {
        sessionSeriesId = data.series.id
        playbackSessionState.onUserManualChange()
        playbackToasts.clear()
    }
    // 从详情页 / 首页 / 搜索结果进的正片：返回键回原来的页面，不是「推荐那条路」。
    // 只有「推荐页确定 / 自动连播」进来的那一次才置位（见 [enterFormalPlayback]）；
    // 在正片内部换集 / 重试 / 换清晰度时 `screen` 已经是 `player`，标记原样保留。
    if (!plan.recommendEntry && screen != "player") {
        playbackFromRecommend = false
    }
}
