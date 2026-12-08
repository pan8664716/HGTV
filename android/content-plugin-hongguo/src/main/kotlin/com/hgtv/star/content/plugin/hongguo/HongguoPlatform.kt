// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.hongguo

import com.hgtv.star.content.api.PlatformCapabilities
import com.hgtv.star.content.api.PlatformDescriptor
import com.hgtv.star.core.Series

/**
 * 红果插件的静态描述；id 与历史数据里的默认 platformId 一致。
 *
 * `builtIn=false`：红果只以 `.hgtvc` 插件包分发，由用户在内容平台页下载安装，
 * 不再随 APK 打包，也没有宿主内置注册。
 */
object HongguoPlatform {
    const val ID = Series.PLATFORM_HONGGUO

    val descriptor: PlatformDescriptor = PlatformDescriptor.builder(ID, "红果短剧")
        .version("1.0.0")
        .builtIn(false)
        .description("红果短剧内容源；首页、分类、详情、搜索、播放、弹幕与账号能力由插件实现。")
        .capabilities(
            PlatformCapabilities.of(
                PlatformCapabilities.HOME,
                PlatformCapabilities.CATALOG,
                PlatformCapabilities.DETAIL,
                PlatformCapabilities.SEARCH,
                PlatformCapabilities.SUGGEST,
                PlatformCapabilities.HOT_SEARCH,
                PlatformCapabilities.FILTERS,
                PlatformCapabilities.RELATED,
                PlatformCapabilities.PLAYBACK,
                PlatformCapabilities.DANMAKU,
                PlatformCapabilities.ACCOUNT,
                PlatformCapabilities.RECOMMEND,
                PlatformCapabilities.RANK,
                PlatformCapabilities.AUTHOR,
                PlatformCapabilities.RESERVATION,
                PlatformCapabilities.SETTINGS,
            )
        )
        .build()
}
