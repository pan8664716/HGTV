// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.shared.ui.UiText
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import com.hgtv.star.phone.ui.PhoneControls
import com.hgtv.star.phone.ui.PhoneDialog
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneSettingSlider
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneSwitchRow
import com.hgtv.star.phone.ui.PhoneType
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.attachSoftPress
import com.hgtv.star.shared.ui.SoftStyle

internal fun PhoneSettingsActivity.targetHostImpl(): LinearLayout {
    // 整宽项（说明、主题网格、自定义编辑器）会打断当前半行；
    // 后续设置项从下一行重新开始，避免跨过整宽项继续填另一半。
    settingsFlowRow = null
    return settingsSectionHost ?: settingsContainer
}

/**
 * 横屏设置项按半宽自动排列：一行两个，第二个填进当前行，满两项后下一次自动换行。
 * 竖屏 `settingsFlow` 为 null，设置项直接整宽一行一个。
 *
 * 说明、主题网格等整宽项走 [targetHostImpl]，会清掉当前半行，
 * 避免后续设置项跨过整宽内容继续填另一半。
 */
internal fun PhoneSettingsActivity.addSettingCell(view: View, height: Int) {
    val flow = settingsFlow
    if (flow == null) {
        targetHostImpl().addView(view, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, height
        ).apply { bottomMargin = settingRowGapImpl() })
        return
    }
    val row = settingsFlowRow
    val spacer = row?.findViewWithTag<View>(PhoneSettingsActivity.TAG_SETTINGS_FLOW_SPACER)
    if (row != null && spacer != null) {
        row.removeView(spacer)
        row.addView(view, LinearLayout.LayoutParams(0, height, 1f).apply {
            leftMargin = settingRowGapImpl()
        })
        return
    }
    val nextRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        tag = PhoneSettingsActivity.TAG_SETTINGS_FLOW_ROW
    }
    flow.addView(nextRow, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = settingRowGapImpl() })
    nextRow.addView(view, LinearLayout.LayoutParams(0, height, 1f))
    nextRow.addView(Space(this).apply { tag = PhoneSettingsActivity.TAG_SETTINGS_FLOW_SPACER },
        LinearLayout.LayoutParams(0, 1, 1f))
    settingsFlowRow = nextRow
}

internal fun PhoneSettingsActivity.sectionImpl(title: String) {
    if (settingsLandscape) {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            tag = anchorKeyImpl("section", title)
            setPadding(
                settingsDpImpl(PhoneDimen.GAP_LG),
                settingsDpImpl(PhoneDimen.GAP_MD),
                settingsDpImpl(PhoneDimen.GAP_LG),
                settingsDpImpl(PhoneDimen.GAP_MD),
            )
            applySoft(
                SoftStyle.RAISED,
                PhoneStyle.surface,
                PhoneStyle.RADIUS_CARD,
                PhoneStyle.SOFT_BAND,
            )
        }
        panel.addView(TextView(this).apply {
            text = title
            setTextColor(PhoneStyle.text)
            settingsTextSizeImpl(PhoneType.subtitle(true))
            setTypeface(typeface, Typeface.BOLD)
            setPadding(settingsDpImpl(2), 0, settingsDpImpl(2), settingsDpImpl(PhoneDimen.GAP_SM))
        })
        settingsContainer.addView(panel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = settingsDpImpl(PhoneDimen.GAP_MD) })
        val flow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        panel.addView(flow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        settingsSectionHost = flow
        settingsFlow = flow
        settingsFlowRow = null
        return
    }
    settingsContainer.addView(
        PhoneControls.sectionTitle(this, title, settingsLandscape).apply {
            tag = anchorKeyImpl("section", title)
        }
    )
    // 竖屏保持一行一个：不建半宽流式容器，普通设置项直接整宽加到页容器。
    settingsSectionHost = null
    settingsFlow = null
    settingsFlowRow = null
}

internal fun PhoneSettingsActivity.hintImpl(text: String) {
    targetHostImpl().addView(PhoneControls.hintText(this, text, settingsLandscape))
}

internal fun PhoneSettingsActivity.rowImpl(
    title: String,
    value: String,
    badge: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val activity = this
    val line = LinearLayout(this).apply {
        tag = anchorKeyImpl("row", title)
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(settingsDpImpl(PhoneDimen.GAP_LG), 0, settingsDpImpl(PhoneDimen.GAP_LG), 0)
        applySoft(
            SoftStyle.RAISED,
            PhoneStyle.surface,
            PhoneStyle.RADIUS_PILL,
            PhoneStyle.SOFT_BAND,
        )
        if (enabled) attachSoftPress()
        val titleSlot=LinearLayout(activity).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
        }
        titleSlot.addView(TextView(activity).apply {
            text = title
            setTextColor(PhoneStyle.text)
            settingsTextSizeImpl(PhoneType.subtitle(settingsLandscape))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if(badge) {
            titleSlot.addView(View(activity).apply {
                background=GradientDrawable().apply {
                    shape=GradientDrawable.OVAL
                    setColor(PhoneStyle.danger)
                }
            }, LinearLayout.LayoutParams(
                settingsDpImpl(6), settingsDpImpl(6)
            ).apply { leftMargin=settingsDpImpl(PhoneDimen.GAP_SM) })
        }
        addView(titleSlot, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(TextView(activity).apply {
            text = value
            setTextColor(PhoneStyle.textDim)
            settingsTextSizeImpl(PhoneType.caption(settingsLandscape))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        addView(TextView(activity).apply {
            text = "›"
            setTextColor(PhoneStyle.textFaint)
            settingsTextSizeImpl(PhoneType.body(settingsLandscape))
            setPadding(settingsDpImpl(PhoneDimen.GAP_SM), 0, 0, 0)
        })
        isEnabled = enabled
        isClickable = enabled
        alpha = if (enabled) 1f else .55f
        if (enabled) setOnClickListener { onClick() }
    }
    addSettingCell(line, settingRowHeightImpl())
}

internal fun PhoneSettingsActivity.switchImpl(
    title: String,
    checked: Boolean,
    enabled: Boolean = true,
    onToggle: (Boolean) -> Unit,
) {
    val line = PhoneSwitchRow(
        this, title, checked,
        densityScale=SETTINGS_DENSITY_SCALE,
        textScale=SETTINGS_TEXT_SCALE,
        onToggle=onToggle,
    ).apply {
        tag = anchorKeyImpl("row", title)
        isEnabled = enabled
        isClickable = enabled
        isFocusable = enabled
        alpha = if (enabled) 1f else .55f
    }
    addSettingCell(line, settingRowHeightImpl())
}

internal fun PhoneSettingsActivity.actionImpl(
    title: String,
    subtitle: String,
    badge: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) = rowImpl(title, subtitle, badge, enabled, onClick)

internal fun PhoneSettingsActivity.sliderImpl(
    title: String,
    min: Float,
    max: Float,
    step: Float,
    value: Float,
    format: (Float) -> String,
    enabled: Boolean = true,
    onChange: (Float) -> Unit,
) {
    val control = PhoneSettingSlider(
        this, title, min, max, step, value, onChange, format,
        densityScale=SETTINGS_DENSITY_SCALE,
        textScale=SETTINGS_TEXT_SCALE,
    ).apply {
        tag = anchorKeyImpl("row", title)
        isEnabled = enabled
        isClickable = enabled
        alpha = if (enabled) 1f else .55f
    }
    addSettingCell(control, settingRowHeightImpl())
}

internal fun PhoneSettingsActivity.pickImpl(
    title: String,
    labels: List<String>,
    selected: Int,
    onPick: (Int) -> Unit,
) {
    PhoneDialog(this, title)
        .choices(labels, selected, onChoice = onPick)
        .button(UiText.get(com.hgtv.star.shared.R.string.ui_0046))
        .show()
}

internal fun PhoneSettingsActivity.confirmImpl(
    title: String,
    message: String,
    danger: Boolean,
    onOk: () -> Unit,
) {
    PhoneDialog(this, title)
        .message(message)
        .button(UiText.get(com.hgtv.star.shared.R.string.ui_0046))
        .button(if (danger) UiText.get(com.hgtv.star.shared.R.string.ui_0168) else UiText.get(com.hgtv.star.shared.R.string.ui_0195), primary = true, danger = danger, run = onOk)
        .show()
}

internal fun PhoneSettingsActivity.toastImpl(text: String) =
    Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
