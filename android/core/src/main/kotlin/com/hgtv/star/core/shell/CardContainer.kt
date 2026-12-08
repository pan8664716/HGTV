// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.shell

import kotlin.math.roundToInt

/** 卡片容器的三种形态：网格、横向剧架、横排列表。 */
enum class CardContainer { GRID, SHELF, RAIL }

/**
 * 卡片容器的统一描述。
 *
 * 页面只负责给出「这一屏有几列、基础间距多少」，间距的缩放由 [CardSpacing]
 * 统一决定；TV / 手机 / 详情页相关剧集因此不会再各写一套 4 / 6 / 10dp。
 */
data class CardContainerSpec(
    val container: CardContainer,
    val columns: Int,
    val gapDp: Int,
)

object CardContainers {
    fun grid(columns: Int, baseGapDp: Int, spacing: CardSpacing): CardContainerSpec =
        CardContainerSpec(CardContainer.GRID, columns, scaleGap(baseGapDp, spacing))

    fun shelf(columns: Int, baseGapDp: Int, spacing: CardSpacing): CardContainerSpec =
        CardContainerSpec(CardContainer.SHELF, columns, scaleGap(baseGapDp, spacing))

    fun rail(baseGapDp: Int, spacing: CardSpacing): CardContainerSpec =
        CardContainerSpec(CardContainer.RAIL, 0, scaleGap(baseGapDp, spacing))

    private fun scaleGap(baseGapDp: Int, spacing: CardSpacing): Int {
        if (baseGapDp <= 0) return 0
        return (baseGapDp * spacing.scale).roundToInt().coerceAtLeast(1)
    }
}
