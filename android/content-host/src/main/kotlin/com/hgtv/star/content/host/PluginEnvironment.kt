// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.host

import com.hgtv.star.content.api.ContentHostBridge
import com.hgtv.star.content.api.ProviderLogger

/**
 * 宿主注入给插件的运行环境；设备档案与 host 由 `:shared` 提供，插件宿主不反向依赖它。
 *
 * [host] 对官方红果插件是进程内唯一的 `ContentRepository`，插件据此复用登录态、
 * 设备身份与播放缓存；第三方插件不要强转，只使用 [com.hgtv.star.content.api.ProviderContext]。
 */
data class PluginEnvironment(
    val appVersion: String,
    val deviceProfile: Map<String, String>,
    val logger: ProviderLogger,
    val host: ContentHostBridge? = null,
)
