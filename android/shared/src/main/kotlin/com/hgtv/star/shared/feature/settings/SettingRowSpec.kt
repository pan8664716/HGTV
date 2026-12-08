// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.feature.settings

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 设置页的行结构。只描述“有什么行、当前值是什么”，不携带平台控件与回调。
 * TV / Phone 各自把这些 spec 渲染成自己的按钮、开关、滑杆或对话框。
 */
sealed interface SettingRowSpec {
    val id: String

    data class Section(
        val title: String,
    ) : SettingRowSpec {
        override val id: String = "section:$title"
    }

    data class Choice(
        override val id: String,
        val title: String,
        val value: String,
        val options: List<String>,
        val optionIds: List<String> = options,
        val selectedId: String = value,
        val enabled: Boolean = true,
        val subtitle: String = "",
        val confirmTitle: String = "",
        val confirmMessage: String = "",
    ) : SettingRowSpec

    data class Switch(
        override val id: String,
        val title: String,
        val checked: Boolean,
        /** TV 的低配设备会强制开启「减少动画」；手机端也同步读取禁用状态。 */
        val enabled: Boolean = true,
        val subtitle: String = "",
        val confirmTitle: String = "",
        val confirmMessage: String = "",
    ) : SettingRowSpec

    data class Slider(
        override val id: String,
        val title: String,
        val value: Float,
        val min: Float,
        val max: Float,
        val step: Float,
        val valueLabel: String,
        val enabled: Boolean = true,
        val subtitle: String = "",
        val unit: String = "",
    ) : SettingRowSpec {
        fun formatValue(candidate: Float): String {
            if (abs(candidate - value) < 0.001f && valueLabel.isNotBlank()) return valueLabel
            val formatted = if (step >= 1f && abs(step - step.roundToInt()) < 0.001f) {
                candidate.roundToInt().toString()
            } else {
                String.format(Locale.US, "%.1f", candidate).trimEnd('0').trimEnd('.')
            }
            return if (unit.isBlank()) formatted else "$formatted$unit"
        }
    }

    data class Action(
        override val id: String,
        val title: String,
        val subtitle: String = "",
        val badge: Boolean = false,
        val enabled: Boolean = true,
        val confirmTitle: String = "",
        val confirmMessage: String = "",
    ) : SettingRowSpec

    /** 一行说明文字；不参与交互，只负责把设置项的后果讲清楚。 */
    data class Hint(
        override val id: String,
        val text: String,
    ) : SettingRowSpec

    data class ThemeGrid(
        override val id: String = "theme-grid",
        val selected: String,
    ) : SettingRowSpec
}
