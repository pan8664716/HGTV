// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.attachSoftPress
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneType
import com.hgtv.star.shared.ui.SoftStyle
import com.hgtv.star.shared.ui.TvTheme
import com.hgtv.star.shared.ui.TvThemeStore

/**
 * 二十套主题网格与主题即时切换（竖屏两列、横屏四列）。
 *
 * 复用全站统一的 `rowHeight`、`GAP_SM`、`RADIUS_PILL`、`SOFT_BAND` 与 `PhoneType`。
 */
internal fun PhoneSettingsActivity.themeGrid() {
    val columns = if (settingsLandscape) 4 else 2
    val chipHeight = settingRowHeightImpl()
    val gap = settingRowGapImpl()
    val grid = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
        tag = PhoneSettingsActivity.TAG_THEME_GRID
    }
    TvTheme.entries.chunked(columns).forEach { line ->
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, gap, 0, 0)
        }
        repeat(columns) { index ->
            val option = line.getOrNull(index)
            if (option == null) {
                row.addView(View(this), LinearLayout.LayoutParams(0, chipHeight, 1f).apply {
                    if (index > 0) leftMargin = gap
                })
                return@repeat
            }
            val active = option == PhoneStyle.theme
            val dotColor = option.accent
            val chip = TextView(this).apply {
                text = SpannableString("●  ${option.label}").apply {
                    setSpan(ForegroundColorSpan(dotColor), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(RelativeSizeSpan(.78f), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                settingsTextSizeImpl(PhoneType.body(settingsLandscape))
                gravity = Gravity.CENTER_VERTICAL
                setPadding(settingsDpImpl(PhoneDimen.GAP_LG), 0, settingsDpImpl(PhoneDimen.GAP_MD), 0)
                setTextColor(if (active) PhoneStyle.accent else PhoneStyle.text)
                setTypeface(
                    typeface,
                    if (active) Typeface.BOLD else Typeface.NORMAL,
                )
                applySoft(
                    if (active) SoftStyle.INSET else SoftStyle.RAISED,
                    if (active) PhoneStyle.well else PhoneStyle.surface,
                    PhoneStyle.RADIUS_PILL,
                    PhoneStyle.SOFT_BAND,
                    glow = if (active) (option.accent and 0x00FFFFFF) or (0x44 shl 24) else 0,
                    depth = if (active) 1.15f else 1f,
                )
                attachSoftPress(
                    restFill = { if (active) PhoneStyle.well else PhoneStyle.surface },
                    pressedFill = { PhoneStyle.well },
                    restStyle = { if (active) SoftStyle.INSET else SoftStyle.RAISED },
                )
                contentDescription = option.label + "，" + option.scene +
                    if (active) "，当前主题" else ""
                setOnClickListener { switchThemeImpl(option) }
            }
            row.addView(chip, LinearLayout.LayoutParams(0, chipHeight, 1f).apply {
                if (index > 0) leftMargin = gap
            })
        }
        grid.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
    }
    targetHostImpl().addView(grid, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = settingsDpImpl(PhoneDimen.GAP_XS) })
}

/**
 * 换主题：落盘 → 换色（顺带丢掉柔光位图缓存）→ 重建这一页。
 *
 * 与 TV 的 switchTheme 同一套动作。整页重建不能省：已建好的 View 上挂着旧材质的
 * Drawable，只改静态色值不会作用到它们。
 */
private fun PhoneSettingsActivity.switchThemeImpl(option: TvTheme) {
    if (option == PhoneStyle.theme) return
    TvThemeStore.save(this, option)
    PhoneStyle.applyTheme(option)
    window.setBackgroundDrawable(ColorDrawable(PhoneStyle.background))
    recreate()
}
