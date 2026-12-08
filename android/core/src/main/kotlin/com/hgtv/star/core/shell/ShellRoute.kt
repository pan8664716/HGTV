// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.shell

/**
 * 壳应用的路由契约（纯 JVM）。
 *
 * TV 与手机各自把 [ShellRoute] 翻译成自己的页面切换 / Intent；
 * 页面之间不再直接引用对方的 `TAB_*` 或 Activity 类。P6.2 合并
 * `feature-tv` / `feature-phone` 时，这一份路由是唯一的导航语义。
 */
sealed interface ShellRoute {
    data object Home : ShellRoute
    data object Search : ShellRoute
    data object Category : ShellRoute
    data object Rank : ShellRoute
    data object Settings : ShellRoute
    data object Profile : ShellRoute
    data class Detail(
        val seriesId: String,
        val title: String = "",
        val platformId: String = "",
    ) : ShellRoute
    data class Player(
        val seriesId: String,
        val episodeId: String = "",
        val positionMs: Long = 0L,
    ) : ShellRoute
    data class PluginPage(
        val platformId: String,
        val pageId: String,
        val title: String = "",
        val params: Map<String, String> = emptyMap(),
    ) : ShellRoute

    /** 顶层页面在 [ShellLayouts] 里的 key；首页 / 详情 / 播放 / 插件扩展页没有固定内置入口。 */
    fun pageKey(): String? = when (this) {
        Search -> "search"
        Category -> "category"
        Rank -> "rank"
        Settings -> "settings"
        Profile -> "profile"
        Home, is Detail, is Player, is PluginPage -> null
    }
}

/** 平台导航器：TV 用标签切换，手机用 Activity / 标签切换。 */
interface ShellNavigator {
    fun open(route: ShellRoute)
    /** 返回 true 表示本次返回已被消费。 */
    fun back(): Boolean
}
