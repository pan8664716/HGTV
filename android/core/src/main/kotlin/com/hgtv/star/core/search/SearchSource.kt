// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

/**
 * 搜索页的数据源（设置里可选）。
 *
 * 只影响**搜索**：结果列表、联想词，以及热搜榜失败时的兜底热词。
 * 具体端点由内容平台插件实现；壳层只区分「注册接口」和「公开接口」两条路。
 *
 * * [APP]：注册接口——结果全、能翻页，要求设备已在服务端注册；
 * * [WEB]：公开接口——免签名免登录，适合注册接口暂时没数据时换路。
 *
 * [storedValue] 写进本机设置与备份文件，**取值不能改**。
 */
enum class SearchSource(val storedValue: String,val label: String,val hint: String) {
    APP("app","App","App 搜索接口 · 结果全，可一直翻页"),
    WEB("web","官网","官网搜索 · 免登录，结果略少");

    companion object {
        fun fromStored(value: String?) = entries.firstOrNull { it.storedValue==value } ?: APP
    }
}
