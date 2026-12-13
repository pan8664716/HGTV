// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

/**
 * 推荐曝光上报的**通用策略**：是否上报 + 上报节流时长。
 *
 * 这是平台无关的壳侧状态；平台专属的配置 key 与解析（如红果
 * `short_video_recommend_stat_report_duration`）在内容插件里，插件解析完成后
 * 调 [apply] 把值灌进来。默认值按壳约定兜底。
 */
object RecommendReportPolicy {
    @Volatile var enabled: Boolean = true
    @Volatile var durationMs: Long = AppConfig.Recommend.REPORT_DEFAULT_DURATION_MS

    fun apply(enabled: Boolean, durationMs: Long) {
        this.enabled = enabled
        this.durationMs = durationMs.coerceAtLeast(0L)
    }
}
