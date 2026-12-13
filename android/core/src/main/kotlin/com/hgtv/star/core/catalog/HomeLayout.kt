// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

/**
 * 首页的一栏本机记录（收藏 / 历史 / 稍后观看）。
 *
 * [key] 同时是剧架的 key 与卡片焦点 key 的前缀（界面按 `key:剧集 ID` 记住焦点），
 * 因此它必须稳定：改 key 会让用户回到首页时丢掉原来的焦点位置。
 * 插件剧架由内容网关返回（`HomeShelf`），不经过这里。
 */
data class HomeColumn(val key: String, val title: String)

/**
 * 首页本机三栏的固定顺序：历史记录 → 我的收藏 → 稍后观看。
 *
 * 顺序与名字收敛成一个纯函数（不依赖 Android）的原因和 [CardMenu] 一样：
 * 界面上「有哪些栏、谁在前」是一眼可查的需求，散在 `TvMainActivity` 里的 if 分支一旦顺序写错
 * 只能靠人眼看出来，而这里可以被单元测试钉住。
 *
 * 插件剧架（榜单、推荐、分类等）由内容平台插件通过 `HomeFeed` 返回，
 * 壳层统一追加在本机三栏之后，不在这里声明。
 */
object HomeLayout {
    private val localColumns = listOf(
        HomeColumn("history", "历史记录"),
        HomeColumn("favorites", "我的收藏"),
        HomeColumn("later", "稍后观看"),
    ).associateBy { it.key }

    /** 首页栏目顺序由 [AppConfig.Navigation.HOME_COLUMN_KEYS] 决定。 */
    val columns: List<HomeColumn> = AppConfig.Navigation.HOME_COLUMN_KEYS.mapNotNull { key ->
        localColumns[key]
    }

    /** 栏目名，按 key 查（界面上不重复写一遍中文，避免两处名字对不上）。 */
    fun title(key: String) = columns.firstOrNull { it.key == key }?.title ?: key
}
