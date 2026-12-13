// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.session

/**
 * 心跳 / 会话请求要带的通用设备头。
 *
 * `User-Agent` 由平台插件通过 `SessionProvider.userAgent()` 提供；
 * 壳层不再拼任何平台私有的 UA 模板。平台未声明时回落到通用值。
 */
object SessionHeaders {
    /** @param device 设备档案；UA 由平台 SPI 提供，这里只拼通用头。 */
    fun build(device: Map<String,String>, userAgent: String): Map<String,String> = linkedMapOf(
        "User-Agent" to userAgent,
        "X-VC-Bdturing-Sdk-Version" to "4.0.3.cn",
        "Lc" to "101",
        "Accept-Language" to "zh-CN,zh;q=0.9"
    )
}
