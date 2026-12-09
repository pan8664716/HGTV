// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.ui

import android.view.View

/**
 * PlaybackView 的首帧比例控制器。
 *
 * 输出面 View 只负责创建 / 绑定 Surface；比例、快门和首帧前的冻结状态交给这里。
 */
internal class PlaybackAspectRatioController(
    private val contentFrame: AspectRatioFrameLayout,
    private val shutter: View,
    private val onApplied: () -> Unit,
) {
    var hold = false
        private set
    var ratioReady = false
        private set
    private var pendingRatio = 0f
    private var appliedRatio = 0f

    fun resetForNewSource() {
        hold = true
        ratioReady = false
        pendingRatio = 0f
    }

    fun forceShutterVisible() {
        ratioReady = false
        shutter.visibility = View.VISIBLE
    }

    fun forceShutterHidden() {
        shutter.visibility = View.INVISIBLE
    }

    fun markReady() {
        ratioReady = true
    }

    fun prime(ratio: Float) {
        pendingRatio = ratio
        if (!hold) return
        contentFrame.aspectRatio = ratio
        contentFrame.requestLayout()
    }

    fun primeWidthHeight(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        prime(width.toFloat() / height)
    }

    fun complete() {
        if (!hold) {
            forceShutterHidden()
            return
        }
        if (pendingRatio <= 0f) {
            // 首帧已经上屏，但内核没上报尺寸：不要为了等比例把画面一直盖住。
            hold = false
            forceShutterHidden()
            return
        }
        hold = false
        appliedRatio = pendingRatio
        pendingRatio = 0f
        shutter.visibility = View.VISIBLE
        contentFrame.aspectRatio = appliedRatio
        contentFrame.requestLayout()
        onApplied()
    }

    fun updateSize(ratio: Float) {
        appliedRatio = ratio
        contentFrame.aspectRatio = ratio
        contentFrame.requestLayout()
    }
}
