// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.phone.ui.PhoneTopBar

/**
 * 手机设置页顶部导航页签：直接复用 [PhoneTopBar.setTabs]，
 * 使横竖屏设置页签的字号、内边距、圆角、柔光带和选中凹陷态与推荐 / 分类 / 榜单页完全一致。
 */
internal fun PhoneSettingsActivity.buildPageTabs() {
    if (!settingsTopBarInitialized) return
    val pages = PhoneSettingsPage.entries
    val selected = pages.indexOf(settingsPage).coerceAtLeast(0)
    settingsTopBar.setTabs(
        labels = pages.map { it.label },
        selected = selected,
        descriptions = pages.map { "${it.label}，${it.hint}" },
        activeSuffix = if (settingsLandscape) "，当前分区" else "，当前页",
    ) { index ->
        val option = pages.getOrNull(index) ?: return@setTabs
        if (settingsPage == option) return@setTabs
        settingsPage = option
        renderSettings(resetScroll = true)
    }
}

/** 只更新选中态，不重建页签；切换页面后的滚动位置由 renderSettings 处理。 */
internal fun PhoneSettingsActivity.applyPageTabSelection() {
    if (!settingsTopBarInitialized) return
    val selected = PhoneSettingsPage.entries.indexOf(settingsPage).coerceAtLeast(0)
    settingsTopBar.applyTabSelection(selected)
}

/** 渲染时只刷新页签选中态；竖屏不再往内容区插 2×2 按钮网格。 */
internal fun PhoneSettingsActivity.renderPageSelector() {
    applyPageTabSelection()
}
