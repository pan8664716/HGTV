// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

/**
 * 封面**解码宽度**计算（与平台无关的通用逻辑）。
 *
 * 平台 CDN 的**请求地址改写**（域名族识别 / 模板参数 / 免签镜像）是协议规则，
 * 已下沉到内容插件（`ImageUrlRewriteProvider`，见架构审核 C1）；
 * 这里只保留「卡片框要多宽的位图」这条 UI 语义。
 */
object ArtworkUrl {
    /** 解码宽度下限：比这更小的图在电视上会明显发虚，不如多花几 KB。 */
    const val MIN_WIDTH = AppConfig.Artwork.URL_MIN_WIDTH

    /** 解码宽度上限：再大就是浪费——一屏最多六列，1080p 下卡片也就 300 出头。 */
    const val MAX_WIDTH = AppConfig.Artwork.URL_MAX_WIDTH

    /** 宽度取整的档位：档位固定，同一张图在不同槽位之间才能复用同一份位图。 */
    private const val STEP = AppConfig.Artwork.URL_WIDTH_STEP

    /** 平台封面长宽比下限（百分比）：竖版海报实测约 70%（如 240×343）。 */
    private const val MIN_ASPECT = AppConfig.Artwork.URL_MIN_ASPECT_PERCENT

    /**
     * 这张封面**解码**目标宽度。
     *
     * 界面把封面整张等比放进卡片的框里（FIT_CENTER，不裁切），
     * 清晰度要求：源图宽度不小于框宽度。高度只在「框特别高」时成为约束，
     * 用 [MIN_ASPECT] 反推；向上取整到 [STEP] 的倍数再夹进上下限。
     */
    fun decodeWidth(width: Int, height: Int): Int {
        val need = maxOf(width, height * MIN_ASPECT / 100, MIN_WIDTH)
        val rounded = (need + STEP - 1) / STEP * STEP
        return rounded.coerceIn(MIN_WIDTH, MAX_WIDTH)
    }
}
