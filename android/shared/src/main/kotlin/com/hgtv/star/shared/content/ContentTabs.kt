// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.content

import com.hgtv.star.content.api.AccountTabDescriptor
import com.hgtv.star.content.api.CatalogTabDescriptor
import com.hgtv.star.content.api.RankDescriptor
import com.hgtv.star.content.api.RecommendTabDescriptor
import com.hgtv.star.core.RankBoard

/** 榜单页顶部的一个入口；由插件声明，宿主只负责画与翻页。 */
data class RankTab(
    val id: String,
    val label: String,
    val title: String,
    val sourceId: String,
)

/** 推荐页顶部的一个入口。 */
data class RecommendTabInfo(
    val id: String,
    val label: String,
    val genre: String,
    val tabType: String,
)

/** 账号页的一个 tab。 */
data class AccountTabInfo(
    val id: String,
    val title: String,
    val kind: String,
)

/** 分类页顶部的一个入口；由插件声明，宿主只负责画与筛选。 */
data class CatalogTabInfo(
    val id: String,
    val label: String,
    val catalogId: String,
    val sourceId: String,
)

fun CatalogTabDescriptor.toTabInfo(sourceId: String) = CatalogTabInfo(
    id = id,
    label = label.ifBlank { id },
    catalogId = catalogId,
    sourceId = sourceId,
)

fun RankDescriptor.toRankTab(sourceId: String) = RankTab(
    id = id,
    label = subtitle.ifBlank { title.ifBlank { id } },
    title = title.ifBlank { subtitle.ifBlank { id } },
    sourceId = sourceId,
)

fun RecommendTabDescriptor.toTabInfo() = RecommendTabInfo(id, label, genre, tabType)

fun AccountTabDescriptor.toTabInfo() = AccountTabInfo(id, title, kind)

/** 红果旧榜单项转成通用 tab；首页剧架的“更多”仍按旧枚举跳转。 */
fun RankBoard.toRankTab(sourceId: String = ContentService.activeSourceId()) = RankTab(
    id = storedValue,
    label = label,
    title = homeTitle,
    sourceId = sourceId,
)

/** 当前来源没有声明榜单时的兜底。 */
fun defaultRankTab(): RankTab =
    ContentService.rankTabs().firstOrNull() ?: RankTab("", "", "", "")

/** 插件没有声明时的兜底：保持旧版红果四栏，避免旧插件打开就是空页。 */
val DEFAULT_RECOMMEND_TABS = listOf(
    RecommendTabInfo("recommend", "推荐", "", "16"),
    RecommendTabInfo("comic", "漫剧", "comic_series", "36"),
    RecommendTabInfo("ai", "AI剧", "ai_series", ""),
    RecommendTabInfo("real", "真人", "short_play", "39"),
)

val DEFAULT_ACCOUNT_TABS = listOf(
    AccountTabInfo(AccountTabDescriptor.FAVORITES, "收藏", AccountTabDescriptor.FAVORITES),
    AccountTabInfo(AccountTabDescriptor.HISTORY, "历史", AccountTabDescriptor.HISTORY),
    AccountTabInfo(AccountTabDescriptor.LIKES, "点赞", AccountTabDescriptor.LIKES),
    AccountTabInfo(AccountTabDescriptor.RESERVES, "预约", AccountTabDescriptor.RESERVES),
)
