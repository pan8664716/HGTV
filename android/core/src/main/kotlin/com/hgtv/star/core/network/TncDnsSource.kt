// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import java.net.InetAddress

/**
 * TNC 的 DNS / 域名表来源钩子。
 *
 * `HgtvDns` 与 `HgtvTls` 是壳级网络基础设施（宿主 core），但 TNC 表是平台协议
 * 的一部分（红果插件持有 `TncConfigStore`）。宿主装配时把这里的函数接到
 * 当前平台实现；未接线时全部返回空——DNS 退回系统解析，域名表退回静态清单。
 */
object TncDnsSource {
    /** HTTP DNS 表：返回该域名当前应直连的 IP（allowStale = 允许用过期表兜底）。 */
    @Volatile var httpDnsAddresses: (hostname: String, allowStale: Boolean) -> List<InetAddress>? =
        { _, _ -> null }

    /** 冷启动预热域名表（内容接口 / 图片 / 视频 Referer / 日志与安全接口）。 */
    @Volatile var bootHosts: () -> List<String> = { emptyList() }

    /** TNC 下发的 API 业务入口。 */
    @Volatile var apiHosts: () -> List<String> = { emptyList() }

    /** TNC 下发的 local_host_filter 入口。 */
    @Volatile var localHosts: () -> List<String> = { emptyList() }

    /** TNC 下发的预连接入口。 */
    @Volatile var preconnectHosts: () -> List<String> = { emptyList() }
}
