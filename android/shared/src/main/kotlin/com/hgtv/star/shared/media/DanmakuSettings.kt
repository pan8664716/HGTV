// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.media

import com.hgtv.star.core.DanmakuMode
import com.hgtv.star.core.DanmakuSpeed
import com.hgtv.star.shared.data.Library

/**
 * 弹幕层的用户设置快照。
 *
 * TV 播放页、手机播放页、手机信息流原先各写一遍「mode / scale / alpha / speed /
 * merge / effects」的赋值；现在只在这一处落值，宿主只负责传入自己的字号基准
 * （电视用落盘的 `danmakuScale`，手机用 `PhoneDanmakuSize.renderScale`）。
 */
data class DanmakuSettings(
    val mode: DanmakuMode,
    val textScale: Float,
    val textAlpha: Float,
    val speed: DanmakuSpeed,
    val mergeRepeats: Boolean,
    val mergeMinCount: Int,
    val effectsEnabled: Boolean,
) {
    fun applyTo(layer: DanmakuLayer) {
        layer.mode = mode
        layer.textScale = textScale
        layer.textAlpha = textAlpha
        layer.speed = speed
        layer.mergeRepeats = mergeRepeats
        layer.mergeMinCount = mergeMinCount
        layer.effectsEnabled = effectsEnabled
    }

    companion object {
        fun from(
            library: Library,
            textScale: Float = library.danmakuScale,
            modeOverride: DanmakuMode? = null,
        ): DanmakuSettings = DanmakuSettings(
            mode = modeOverride ?: library.danmakuMode,
            textScale = textScale,
            textAlpha = library.danmakuAlpha,
            speed = library.danmakuSpeed,
            mergeRepeats = library.danmakuMerge,
            mergeMinCount = library.danmakuMergeMin,
            effectsEnabled = library.danmakuEffects,
        )
    }
}

/**
 * 弹幕层挂载时的几何参数。
 *
 * 与用户设置分开：这些值由宿主版面决定（电视设计画布、手机 density、长边字号基准），
 * 不随设置页变化；null 表示保持层自己的默认值。
 */
data class DanmakuMountSpec(
    val unitScale: Float? = null,
    val minTextSizeDp: Float? = null,
    val topGapDp: Float? = null,
    val sizeFollowsLongEdge: Boolean? = null,
) {
    fun applyTo(layer: DanmakuLayer) {
        unitScale?.let { layer.unitScale = it }
        minTextSizeDp?.let { layer.minTextSizeDp = it }
        topGapDp?.let { layer.topGapDp = it }
        sizeFollowsLongEdge?.let { layer.sizeFollowsLongEdge = it }
    }
}
