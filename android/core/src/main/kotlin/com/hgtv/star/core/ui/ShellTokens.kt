// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.ui

import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.shell.ShellForm

/**
 * 壳应用的三态设计 token（纯 JVM）。
 *
 * 只放**与平台无关的语义值**：间距、字号层级、圆角与触控目标。
 * 颜色仍由各端的主题映射（二十套配色不能在这一层写死），页面也不直接读像素。
 *
 * 数值来源：`docs/架构改造-壳应用UI设计规范.md` 的 360×640dp / 1280×720dp /
 * 800×360dp 基准。P6 合并 `feature-tv` 与 `feature-phone` 时，三态 renderer
 * 从这里取间距与字号，不再各自写 8 / 16 / 24。
 */
data class ShellSpacing(
    val page: Int,
    val section: Int,
    val gap: Int,
    val card: Int,
)

data class ShellTypography(
    val display: Float,
    val title: Float,
    val body: Float,
    val caption: Float,
)

data class ShellMetrics(
    val minTouchTarget: Int,
    val minFocusTarget: Int,
    val cardRadius: Int,
    val dialogRadius: Int,
)

data class ShellTokens(
    val spacing: ShellSpacing,
    val typography: ShellTypography,
    val metrics: ShellMetrics,
)

object ShellTokenSets {
    private val TV = ShellTokens(
        spacing = ShellSpacing(
            page = AppConfig.Ui.Shell.TV_SPACING_PAGE,
            section = AppConfig.Ui.Shell.TV_SPACING_SECTION,
            gap = AppConfig.Ui.Shell.TV_SPACING_GAP,
            card = AppConfig.Ui.Shell.TV_SPACING_CARD,
        ),
        typography = ShellTypography(
            display = AppConfig.Ui.Shell.TV_TYPE_DISPLAY,
            title = AppConfig.Ui.Shell.TV_TYPE_TITLE,
            body = AppConfig.Ui.Shell.TV_TYPE_BODY,
            caption = AppConfig.Ui.Shell.TV_TYPE_CAPTION,
        ),
        metrics = ShellMetrics(
            minTouchTarget = AppConfig.Ui.Shell.TV_MIN_TOUCH_TARGET,
            minFocusTarget = AppConfig.Ui.Shell.TV_MIN_FOCUS_TARGET,
            cardRadius = AppConfig.Ui.Shell.TV_CARD_RADIUS,
            dialogRadius = AppConfig.Ui.Shell.TV_DIALOG_RADIUS,
        ),
    )

    private val PHONE_PORTRAIT = ShellTokens(
        spacing = ShellSpacing(
            page = AppConfig.Ui.Shell.PHONE_PORTRAIT_SPACING_PAGE,
            section = AppConfig.Ui.Shell.PHONE_PORTRAIT_SPACING_SECTION,
            gap = AppConfig.Ui.Shell.PHONE_PORTRAIT_SPACING_GAP,
            card = AppConfig.Ui.Shell.PHONE_PORTRAIT_SPACING_CARD,
        ),
        typography = ShellTypography(
            display = AppConfig.Ui.Shell.PHONE_TYPE_DISPLAY,
            title = AppConfig.Ui.Shell.PHONE_TYPE_TITLE,
            body = AppConfig.Ui.Shell.PHONE_TYPE_BODY,
            caption = AppConfig.Ui.Shell.PHONE_TYPE_CAPTION,
        ),
        metrics = ShellMetrics(
            minTouchTarget = AppConfig.Ui.Shell.PHONE_MIN_TOUCH_TARGET,
            minFocusTarget = AppConfig.Ui.Shell.PHONE_MIN_FOCUS_TARGET,
            cardRadius = AppConfig.Ui.Shell.PHONE_PORTRAIT_CARD_RADIUS,
            dialogRadius = AppConfig.Ui.Shell.PHONE_DIALOG_RADIUS,
        ),
    )

    private val PHONE_LANDSCAPE = ShellTokens(
        spacing = ShellSpacing(
            page = AppConfig.Ui.Shell.PHONE_LANDSCAPE_SPACING_PAGE,
            section = AppConfig.Ui.Shell.PHONE_LANDSCAPE_SPACING_SECTION,
            gap = AppConfig.Ui.Shell.PHONE_LANDSCAPE_SPACING_GAP,
            card = AppConfig.Ui.Shell.PHONE_LANDSCAPE_SPACING_CARD,
        ),
        typography = ShellTypography(
            display = AppConfig.Ui.Shell.PHONE_TYPE_DISPLAY,
            title = AppConfig.Ui.Shell.PHONE_TYPE_TITLE,
            body = AppConfig.Ui.Shell.PHONE_TYPE_BODY,
            caption = AppConfig.Ui.Shell.PHONE_TYPE_CAPTION,
        ),
        metrics = ShellMetrics(
            minTouchTarget = AppConfig.Ui.Shell.PHONE_MIN_TOUCH_TARGET,
            minFocusTarget = AppConfig.Ui.Shell.PHONE_MIN_FOCUS_TARGET,
            cardRadius = AppConfig.Ui.Shell.PHONE_LANDSCAPE_CARD_RADIUS,
            dialogRadius = AppConfig.Ui.Shell.PHONE_DIALOG_RADIUS,
        ),
    )

    fun of(form: ShellForm): ShellTokens = when (form) {
        ShellForm.TV -> TV
        ShellForm.PHONE_PORTRAIT -> PHONE_PORTRAIT
        ShellForm.PHONE_LANDSCAPE -> PHONE_LANDSCAPE
    }
}
