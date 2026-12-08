// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.shell

/**
 * 海报卡的全局样式。
 *
 * 只放两端都能安全落地的两项：
 * - 圆角：卡片底板与海报井同步收放；
 * - 类型标签：第二行左侧的标签是否显示。
 *
 * 比例与标题行数仍由各页的排版预算决定（TV 网格按屏高反推海报高度，
 * 手机按列宽求 3:4），不在这一层强行覆盖，避免卡片被裁切。
 */
/** 卡片间距档位；基础间距由各容器给出，这里只决定缩放。 */
enum class CardSpacing(val label: String, val scale: Float) {
    COMPACT("紧凑", 0.7f),
    NORMAL("标准", 1f),
    LOOSE("宽松", 1.3f);

    companion object {
        fun fromStored(value: String?): CardSpacing =
            entries.firstOrNull { it.name == value } ?: NORMAL
    }
}

data class CardSpec(
    val cornerRadiusDp: Int = DEFAULT_CORNER_DP,
    val showTags: Boolean = true,
    /** 海报宽高比（宽 / 高）：3:4 = 0.75，7:10 = 0.70。 */
    val posterAspect: Float = DEFAULT_ASPECT,
    /** 剧名行数：1 或 2。 */
    val titleLines: Int = 1,
    /** 卡片间距档位，作用于 Grid / Shelf / Rail 三种容器。 */
    val spacing: CardSpacing = CardSpacing.NORMAL,
) {
    companion object {
        const val DEFAULT_CORNER_DP = 11
        const val DEFAULT_ASPECT = 3f / 4f

        /** 可选圆角档位：8–14dp 细档。 */
        val CORNER_OPTIONS = listOf(8, 9, 10, 11, 12, 13, 14)

        /** 可选海报比例；竖版海报只放常用的两档。 */
        val ASPECT_OPTIONS = listOf(
            3f / 4f to "3:4",
            7f / 10f to "7:10",
        )

        fun normalizeCorner(value: Int): Int =
            if (value in CORNER_OPTIONS) value else DEFAULT_CORNER_DP

        fun normalizeAspect(value: Float): Float {
            if (value.isNaN() || value !in 0.6f..0.9f) return DEFAULT_ASPECT
            return ASPECT_OPTIONS.map { it.first }.minByOrNull { kotlin.math.abs(it - value) }
                ?: DEFAULT_ASPECT
        }

        fun normalizeTitleLines(value: Int): Int = value.coerceIn(1, 2)
    }
}
