// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.ui

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * 按视频比例摆放单个子 View 的容器。
 *
 * 只实现页面用到的五种模式；语义与 ExoPlayer 的 AspectRatioFrameLayout 一致。
 */
open class AspectRatioFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {
    companion object {
        const val RESIZE_MODE_FIT = 0
        const val RESIZE_MODE_FIXED_WIDTH = 1
        const val RESIZE_MODE_FIXED_HEIGHT = 2
        const val RESIZE_MODE_FILL = 3
        const val RESIZE_MODE_ZOOM = 4
    }

    var resizeMode: Int = RESIZE_MODE_FIT
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    var aspectRatio: Float = 0f
        set(value) {
            if (abs(field - value) > 0.0001f) {
                field = value
                requestLayout()
            }
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (childCount == 0 || aspectRatio <= 0f) return
        val width = measuredWidth
        val height = measuredHeight
        if (width <= 0 || height <= 0) return
        val view = getChildAt(0)
        val ratio = aspectRatio
        when (resizeMode) {
            RESIZE_MODE_FILL -> {
                view.measure(
                    MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
                )
            }
            RESIZE_MODE_FIXED_WIDTH -> {
                view.measure(
                    MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec((width / ratio).toInt(), MeasureSpec.EXACTLY),
                )
            }
            RESIZE_MODE_FIXED_HEIGHT -> {
                view.measure(
                    MeasureSpec.makeMeasureSpec((height * ratio).toInt(), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
                )
            }
            RESIZE_MODE_ZOOM -> {
                val scaledWidth: Int
                val scaledHeight: Int
                if (width / height > ratio) {
                    scaledWidth = (height * ratio).toInt()
                    scaledHeight = height
                } else {
                    scaledWidth = width
                    scaledHeight = (width / ratio).toInt()
                }
                view.measure(
                    MeasureSpec.makeMeasureSpec(scaledWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(scaledHeight, MeasureSpec.EXACTLY),
                )
            }
            else -> {
                val scaledWidth: Int
                val scaledHeight: Int
                if (width / height > ratio) {
                    scaledWidth = (height * ratio).toInt()
                    scaledHeight = height
                } else {
                    scaledWidth = width
                    scaledHeight = (width / ratio).toInt()
                }
                view.measure(
                    MeasureSpec.makeMeasureSpec(scaledWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(scaledHeight, MeasureSpec.EXACTLY),
                )
            }
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (childCount == 0) return
        val view = getChildAt(0)
        val width = view.measuredWidth
        val height = view.measuredHeight
        val x = ((right - left - width) / 2).coerceAtLeast(0)
        val y = ((bottom - top - height) / 2).coerceAtLeast(0)
        view.layout(x, y, x + width, y + height)
    }

}
