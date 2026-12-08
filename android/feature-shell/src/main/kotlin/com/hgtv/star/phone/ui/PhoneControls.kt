// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.attachSoftPress
import com.hgtv.star.shared.ui.SoftStyle

/**
 * 手机端统一新拟态组件工厂。
 *
 * 所有二级页面（设置 / 账号 / 插件来源 / 搜索 / 详情 / 设备互联 / 弹窗）共用同一套
 * 顶栏、分节标题、说明文字、主/次/危险胶囊按钮与主题徽标圆点，消除各页尺寸和边距孤立感。
 */
object PhoneControls {

    /**
     * 统一的二级页面顶部栏（左右边距 [PhoneDimen.pageInset]、字号 [PhoneType.title]）。
     *
     * [trailing] 可放置页签条（设置页）、模式切换芯片（横屏账号页）或自定义操作；
     * 返回值为顶栏根容器，调用方可通过 `addOnLayoutChangeListener` 让滚动内容精确贴合顶栏底边。
     */
    fun headerBar(
        context: Context,
        titleText: String,
        landscape: Boolean,
        trailing: View? = null,
        trailingWeight: Float = 1f,
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
        val inset = context.dp(PhoneDimen.pageInset(landscape))
        val topPad = if (landscape) {
            context.dp(PhoneDimen.GAP_SM)
        } else {
            context.phoneStatusBarHeight() + context.dp(PhoneDimen.GAP_SM)
        }
        val bottomPad = context.dp(PhoneDimen.GAP_SM)
        setPadding(inset, topPad, inset, bottomPad)
        val titleView = TextView(context).apply {
            text = titleText
            setTextColor(PhoneStyle.text)
            phoneSize(PhoneType.title(landscape))
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        if (trailing == null) {
            addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        } else {
            addView(titleView, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
            val trailingParams = if (trailingWeight > 0f) {
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, trailingWeight)
            } else {
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            trailingParams.leftMargin = context.dp(PhoneDimen.GAP_LG)
            addView(trailing, trailingParams)
        }
    }

    /** 将内容容器（通常是 ScrollView）的 topMargin 贴合到 [header] 测量后的底边。 */
    fun bindHeaderInset(header: View, contentHost: View) {
        header.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, _ ->
            if (bottom <= 0) return@addOnLayoutChangeListener
            val lp = contentHost.layoutParams as? FrameLayout.LayoutParams ?: return@addOnLayoutChangeListener
            if (lp.topMargin != bottom) {
                lp.topMargin = bottom
                contentHost.layoutParams = lp
            }
        }
    }

    /** 统一分节标题：左对齐留出微距，上下留白遵循间距阶梯。 */
    fun sectionTitle(
        context: Context,
        title: String,
        landscape: Boolean,
        topGapDp: Float = PhoneDimen.GAP_XL,
    ): TextView = TextView(context).apply {
        text = title
        setTextColor(PhoneStyle.textDim)
        phoneSize(PhoneType.caption(landscape))
        setTypeface(typeface, Typeface.BOLD)
        setPadding(
            context.dp(PhoneDimen.GAP_XS),
            context.dp(topGapDp),
            context.dp(PhoneDimen.GAP_XS),
            context.dp(PhoneDimen.GAP_SM),
        )
    }

    /** 统一辅助说明文字。 */
    fun hintText(
        context: Context,
        text: String,
        landscape: Boolean,
    ): TextView = TextView(context).apply {
        this.text = text
        setTextColor(PhoneStyle.textFaint)
        phoneSize(PhoneType.caption(landscape))
        setLineSpacing(context.dp(if (landscape) 2 else 3).toFloat(), 1f)
        setPadding(
            context.dp(PhoneDimen.GAP_XS),
            context.dp(if (landscape) 1 else 2),
            context.dp(PhoneDimen.GAP_XS),
            context.dp(PhoneDimen.GAP_XS),
        )
    }

    /** 统一新拟态胶囊按钮（主操作 / 次操作 / 危险操作）。 */
    fun pillButton(
        context: Context,
        label: String,
        landscape: Boolean,
        primary: Boolean = false,
        danger: Boolean = false,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        phoneSize(PhoneType.body(landscape))
        val padH = context.dp(PhoneDimen.GAP_LG)
        setPadding(padH, 0, padH, 0)
        minimumHeight = context.dp(PhoneDimen.rowHeight(landscape))
        when {
            danger -> {
                setTextColor(PhoneStyle.danger)
                setTypeface(typeface, Typeface.BOLD)
                applySoft(
                    SoftStyle.RAISED,
                    PhoneStyle.surface,
                    PhoneStyle.RADIUS_PILL,
                    PhoneStyle.SOFT_BAND,
                    glow = PhoneStyle.dangerSoft,
                )
                attachSoftPress(
                    restFill = { PhoneStyle.surface },
                    restGlow = { PhoneStyle.dangerSoft },
                )
            }
            primary -> {
                setTextColor(PhoneStyle.onLit)
                setTypeface(typeface, Typeface.BOLD)
                applySoft(
                    SoftStyle.RAISED,
                    PhoneStyle.lit,
                    PhoneStyle.RADIUS_PILL,
                    PhoneStyle.SOFT_BAND,
                )
                attachSoftPress(
                    restFill = { PhoneStyle.lit },
                    pressedFill = { PhoneStyle.well },
                )
            }
            else -> {
                setTextColor(PhoneStyle.text)
                applySoft(
                    SoftStyle.RAISED,
                    PhoneStyle.surface,
                    PhoneStyle.RADIUS_PILL,
                    PhoneStyle.SOFT_BAND,
                )
                attachSoftPress()
            }
        }
        contentDescription = label
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    /** 统一主题语义红点（更新提示 / 徽标）。 */
    fun badgeDot(context: Context): View = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(PhoneStyle.danger)
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}
