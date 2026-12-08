// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.device

import android.app.Activity
import android.content.res.Configuration
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.hgtv.star.core.DanmakuMode
import com.hgtv.star.core.DanmakuSpeed
import com.hgtv.star.core.DanmakuStyle
import com.hgtv.star.core.PlaybackQuality
import com.hgtv.star.core.PlaybackSpeed
import com.hgtv.star.core.cast.CastRemoteActions
import com.hgtv.star.core.cast.CastRemoteState
import com.hgtv.star.phone.cast.PhoneCastRuntime
import com.hgtv.star.phone.ui.PhoneControls
import com.hgtv.star.phone.ui.PhoneDialog
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneSettingSlider
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.attachSoftPress
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneSwitchRow
import com.hgtv.star.phone.ui.PhoneType
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.shared.ui.SoftStyle
import com.hgtv.star.shared.ui.UiText
import kotlin.math.roundToInt

/**
 * 控制页「播放与弹幕设置」底部抽屉：
 * 内部所有选项行、开关行、滑块行与设置页（`PhoneSettingsWidgets`）使用完全一致的
 * `PhoneDimen.rowHeight(landscape)` 行高、`RADIUS_PILL` 胶囊底板、`SOFT_BAND` 柔光带、
 * `GAP_SM` 行间距与 `PhoneType` 字阶。
 */
internal class PhoneDeviceLinkPlaybackSheet(
    private val activity: Activity,
) : FrameLayout(activity) {

    private val landscape =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private var bottomInsetPx = 0

    private val panel = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        clipChildren = false
        clipToPadding = false
        applySoft(
            SoftStyle.RAISED,
            PhoneStyle.surfaceHigh,
            PhoneStyle.RADIUS_SHEET,
            PhoneStyle.SOFT_BAND_LARGE,
            bottomRadiusDp = 0f,
        )
    }
    private val maxSheetHeight = (resources.displayMetrics.heightPixels * .75f)
        .toInt()
        .coerceAtMost(dp(680))
        .coerceAtLeast(dp(340))
    private val scroll = PhoneBottomSheetScrollView(activity, maxSheetHeight).apply {
        isVerticalScrollBarEnabled = false
        isClickable = true
        clipToPadding = true
        setOnClickListener { }
        addView(panel, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    private var qualityValueView: TextView? = null
    private var modeValueView: TextView? = null
    private var currentQuality: Int? = null
    private var currentMode: DanmakuMode = DanmakuMode.THREE
    private var playbackSpeedSlider: PhoneSettingSlider? = null
    private var decoderSwitch: PhoneSwitchRow? = null
    private var danmakuSwitch: PhoneSwitchRow? = null
    private var danmakuSpeedSlider: PhoneSettingSlider? = null
    private var danmakuScaleSlider: PhoneSettingSlider? = null
    private var danmakuAlphaSlider: PhoneSettingSlider? = null
    private var avoidInfoSwitch: PhoneSwitchRow? = null
    private var choiceDialog: PhoneDialog? = null

    init {
        visibility = GONE
        setBackgroundColor((PhoneStyle.shadowDark and 0x00FFFFFF) or (0x66 shl 24))
        setOnClickListener { hide() }
        val sheetWidth = if (landscape) {
            minOf(resources.displayMetrics.widthPixels - 2 * dp(PhoneDimen.pageInset(true)), dp(640))
        } else {
            LayoutParams.MATCH_PARENT
        }
        addView(
            scroll,
            LayoutParams(
                sheetWidth,
                LayoutParams.WRAP_CONTENT,
                if (landscape) Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL else Gravity.BOTTOM,
            ),
        )
        applyPanelPadding()
    }

    fun setBottomInset(bottomPx: Int) {
        if (bottomInsetPx == bottomPx) return
        bottomInsetPx = bottomPx
        applyPanelPadding()
    }

    private fun applyPanelPadding() {
        val insetH = dp(PhoneDimen.pageInset(landscape))
        val padV = dp(PhoneDimen.GAP_LG)
        panel.setPadding(
            insetH,
            padV,
            insetH,
            padV + if (landscape) 0 else bottomInsetPx,
        )
    }

    fun show(remote: CastRemoteState) {
        panel.removeAllViews()
        panel.addView(
            buildLinkSheetHeader(activity, "播放与弹幕设置", landscape, ::hide),
            activity.matchLinkWidth(),
        )
        val rowHeight = dp(PhoneDimen.rowHeight(landscape))
        val rowGap = dp(PhoneDimen.GAP_SM)

        panel.addView(
            PhoneControls.sectionTitle(activity, "基础播放", landscape, topGapDp = PhoneDimen.GAP_MD),
            activity.matchLinkWidth(),
        )

        currentQuality = nearestQuality(remote.quality)
        val (qualityRow, qualityValue) = choiceRow("清晰度", formatQuality(currentQuality)) {
            pickChoice(
                title = "清晰度",
                options = PlaybackQuality.options,
                selected = currentQuality,
                labelOf = { "${it}P" },
            ) { picked ->
                currentQuality = picked
                qualityValueView?.text = "${picked}P"
                send(CastRemoteActions.SET_QUALITY, picked.toDouble())
            }
        }
        qualityValueView = qualityValue
        panel.addView(qualityRow, rowParams(rowHeight, topGap = 0))

        val playbackSpeed = PhoneSettingSlider(
            activity,
            "倍速播放",
            PlaybackSpeed.MIN,
            PlaybackSpeed.MAX,
            PlaybackSpeed.STEP,
            PlaybackSpeed.normalize(remote.speed),
            onValue = { value ->
                send(CastRemoteActions.SET_SPEED, value.toDouble())
            },
            format = PlaybackSpeed::label,
            inlineLabel = true,
        )
        playbackSpeedSlider = playbackSpeed
        panel.addView(playbackSpeed, rowParams(rowHeight, topGap = rowGap))

        val decoder = PhoneSwitchRow(
            activity,
            "设备硬解码",
            !remote.decoder.equals("software", true),
            onToggle = { enabled ->
                send(CastRemoteActions.SET_DECODER, if (enabled) 0.0 else 1.0)
            },
        )
        decoderSwitch = decoder
        panel.addView(decoder, rowParams(rowHeight, topGap = rowGap))

        panel.addView(
            PhoneControls.sectionTitle(activity, "弹幕设置", landscape, topGapDp = PhoneDimen.GAP_LG),
            activity.matchLinkWidth(),
        )
        val danmaku = PhoneSwitchRow(
            activity,
            "显示弹幕",
            remote.danmakuEnabled,
            onToggle = { enabled -> send(CastRemoteActions.SET_DANMAKU_ENABLED, if (enabled) 1.0 else 0.0) },
        )
        danmakuSwitch = danmaku
        panel.addView(danmaku, rowParams(rowHeight, topGap = 0))

        currentMode = nearestDanmakuMode(remote.danmakuMode)
        val (modeRow, modeValue) = choiceRow("显示行数", modeLabel(currentMode)) {
            pickChoice(
                title = "显示行数",
                options = DANMAKU_MODE_OPTIONS,
                selected = currentMode,
                labelOf = ::modeLabel,
            ) { picked ->
                currentMode = picked
                modeValueView?.text = modeLabel(picked)
                send(CastRemoteActions.SET_DANMAKU_MODE, picked.ordinal.toDouble())
            }
        }
        modeValueView = modeValue
        panel.addView(modeRow, rowParams(rowHeight, topGap = rowGap))

        val speeds = DanmakuSpeed.entries
        val speedSlider = PhoneSettingSlider(
            activity,
            "弹幕速度",
            0f,
            speeds.lastIndex.toFloat(),
            1f,
            DanmakuSpeed.fromStored(remote.danmakuSpeed).ordinal.toFloat(),
            onValue = { value ->
                send(CastRemoteActions.SET_DANMAKU_SPEED, value.roundToInt().toDouble())
            },
            format = { value -> speeds[value.roundToInt().coerceIn(0, speeds.lastIndex)].label },
        )
        danmakuSpeedSlider = speedSlider
        panel.addView(speedSlider, rowParams(rowHeight, topGap = rowGap))

        val scaleSlider = PhoneSettingSlider(
            activity,
            "弹幕大小",
            DanmakuStyle.SCALE_MIN,
            DanmakuStyle.SCALE_MAX,
            DanmakuStyle.SCALE_STEP,
            remote.danmakuScale,
            onValue = { value -> send(CastRemoteActions.SET_DANMAKU_SCALE, value.toDouble()) },
        )
        danmakuScaleSlider = scaleSlider
        panel.addView(scaleSlider, rowParams(rowHeight, topGap = rowGap))

        val alphaSlider = PhoneSettingSlider(
            activity,
            "弹幕透明度",
            DanmakuStyle.ALPHA_MIN,
            DanmakuStyle.ALPHA_MAX,
            DanmakuStyle.ALPHA_STEP,
            remote.danmakuAlpha,
            onValue = { value -> send(CastRemoteActions.SET_DANMAKU_ALPHA, value.toDouble()) },
        )
        danmakuAlphaSlider = alphaSlider
        panel.addView(alphaSlider, rowParams(rowHeight, topGap = rowGap))

        val avoidInfo = PhoneSwitchRow(
            activity,
            "避开播放信息",
            remote.danmakuAvoidInfo,
            onToggle = { enabled -> send(CastRemoteActions.SET_DANMAKU_AVOID_INFO, if (enabled) 1.0 else 0.0) },
        )
        avoidInfoSwitch = avoidInfo
        panel.addView(avoidInfo, rowParams(rowHeight, topGap = rowGap))
        showFromBottom(scroll)
    }

    fun update(remote: CastRemoteState?) {
        if (visibility != VISIBLE || remote == null) return
        currentQuality = nearestQuality(remote.quality)
        qualityValueView?.text = formatQuality(currentQuality)
        playbackSpeedSlider?.setValue(PlaybackSpeed.normalize(remote.speed))
        decoderSwitch?.setChecked(!remote.decoder.equals("software", true))
        danmakuSwitch?.setChecked(remote.danmakuEnabled)
        currentMode = nearestDanmakuMode(remote.danmakuMode)
        modeValueView?.text = modeLabel(currentMode)
        danmakuSpeedSlider?.setValue(DanmakuSpeed.fromStored(remote.danmakuSpeed).ordinal.toFloat())
        danmakuScaleSlider?.setValue(remote.danmakuScale)
        danmakuAlphaSlider?.setValue(remote.danmakuAlpha)
        avoidInfoSwitch?.setChecked(remote.danmakuAvoidInfo)
    }

    fun hide() {
        choiceDialog?.dismiss()
        choiceDialog = null
        hideToBottom(scroll)
    }

    private fun rowParams(heightPx: Int, topGap: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heightPx).apply {
            topMargin = topGap
        }

    /** 与设置页 `rowImpl` 完全一致的选择行样式。 */
    private fun choiceRow(
        label: String,
        value: String,
        onClick: () -> Unit,
    ): Pair<LinearLayout, TextView> {
        lateinit var valueView: TextView
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = label
            setPadding(dp(PhoneDimen.GAP_LG), 0, dp(PhoneDimen.GAP_LG), 0)
            applySoft(SoftStyle.RAISED, PhoneStyle.surface, PhoneStyle.RADIUS_PILL, PhoneStyle.SOFT_BAND)
            attachSoftPress()
            addView(TextView(activity).apply {
                text = label
                setTextColor(PhoneStyle.text)
                phoneSize(PhoneType.subtitle(landscape))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            valueView = TextView(activity).apply {
                text = value
                setTextColor(PhoneStyle.textDim)
                phoneSize(PhoneType.caption(landscape))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            addView(valueView)
            addView(TextView(activity).apply {
                text = "›"
                setTextColor(PhoneStyle.textFaint)
                phoneSize(PhoneType.body(landscape))
                setPadding(dp(PhoneDimen.GAP_SM), 0, 0, 0)
            })
            setOnClickListener { onClick() }
        }
        return row to valueView
    }

    private fun <T> pickChoice(
        title: String,
        options: List<T>,
        selected: T?,
        labelOf: (T) -> String,
        onPick: (T) -> Unit,
    ) {
        choiceDialog?.dismiss()
        val selectedIndex = options.indexOf(selected).coerceAtLeast(0)
        val dialog = PhoneDialog(activity, title)
            .choices(options.map(labelOf), selectedIndex) { index ->
                options.getOrNull(index)?.let(onPick)
            }
            .button(UiText.get(com.hgtv.star.shared.R.string.ui_0046))
        choiceDialog = dialog
        dialog.show { if (choiceDialog === dialog) choiceDialog = null }
    }

    private fun formatQuality(value: Int?): String =
        value?.let { "${it}P" } ?: "自动"

    private fun modeLabel(mode: DanmakuMode): String = when (mode) {
        DanmakuMode.SINGLE -> "1行"
        DanmakuMode.THREE -> "3行"
        else -> "全屏"
    }

    private fun nearestQuality(value: Int): Int? =
        if (value <= 0) null
        else PlaybackQuality.options.minByOrNull { kotlin.math.abs(it - value) }

    private fun nearestDanmakuMode(value: String): DanmakuMode {
        val target = DanmakuMode.fromStored(value)
        return DANMAKU_MODE_OPTIONS.minByOrNull {
            kotlin.math.abs(it.ordinal - target.ordinal)
        } ?: DanmakuMode.THREE
    }

    private fun send(action: String, value: Double) {
        PhoneCastRuntime.sendRemoteCommand(action, value)
    }

    private companion object {
        val DANMAKU_MODE_OPTIONS = listOf(DanmakuMode.SINGLE, DanmakuMode.THREE, DanmakuMode.SIX)
    }
}
