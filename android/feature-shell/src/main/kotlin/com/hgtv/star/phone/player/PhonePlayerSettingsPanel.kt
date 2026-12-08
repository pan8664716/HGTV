// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.dp

internal object PhonePlayerSettingsPanel {
    fun showLandscape(
        activity: Activity,
        root: FrameLayout,
        buildRows: (LinearLayout) -> Unit,
        dismiss: () -> Unit,
    ): FrameLayout {
        val container = FrameLayout(activity)
        val screenW = activity.resources.displayMetrics.widthPixels
        val rightW = (screenW * .42f).toInt().coerceAtLeast(activity.dp(220))
        val leftW = screenW - rightW

        val leftDismiss = View(activity).apply {
            setOnClickListener { dismiss() }
        }

        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(activity.dp(12), activity.dp(12), activity.dp(12), activity.dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor((PhoneStyle.background and 0x00FFFFFF) or (0xF5 shl 24))
                cornerRadius = 0f
            }
            // 面板本身吃掉点击：否则点在两行之间会穿到左侧的「收起」上。
            isClickable = true
        }
        val inner = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        buildRows(inner)
        panel.addView(ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(inner, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        container.addView(leftDismiss, FrameLayout.LayoutParams(
            leftW, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START
        ))
        container.addView(panel, FrameLayout.LayoutParams(
            rightW, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END
        ))
        root.addView(container, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        return container
    }
}
