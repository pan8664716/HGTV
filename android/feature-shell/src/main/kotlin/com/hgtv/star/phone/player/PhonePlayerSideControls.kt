// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.hgtv.star.core.AppConfig
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneGlyph
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.phone.ui.roundedBackground
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class PhonePlayerSideControlMode {
    VOLUME,
    BRIGHTNESS,
}

/**
 * 正式播放页两侧的音量 / 亮度入口。
 *
 * 只有手指按在图标上时才进入调节状态；按住上下滑立即调节，抬手或取消触摸后
 * 立刻退出选中状态并收起进度条。
 */
internal class PhonePlayerSideControlsState {
    var host: FrameLayout? = null
    var volumeButton: FrameLayout? = null
    var brightnessButton: FrameLayout? = null
    var volumeGlyph: PhoneGlyph? = null
    var brightnessGlyph: PhoneGlyph? = null
    var volumeProgress: PhonePlayerSideProgressBar? = null
    var brightnessProgress: PhonePlayerSideProgressBar? = null
    var indicator: TextView? = null
}

internal fun PhonePlayerActivity.buildPlayerSideControls() {
    val state = playerSideControlsState
    val host = FrameLayout(this)

    val (volumeButton, volumeGlyph) = sideButton(
        mode = PhonePlayerSideControlMode.VOLUME,
        kind = PhoneGlyph.Kind.VOLUME,
        description = "调节音量",
    )
    val (brightnessButton, brightnessGlyph) = sideButton(
        mode = PhonePlayerSideControlMode.BRIGHTNESS,
        kind = PhoneGlyph.Kind.BRIGHTNESS,
        description = "调节亮度",
    )
    val volumeProgress = PhonePlayerSideProgressBar(this).apply {
        visibility = View.GONE
    }
    val brightnessProgress = PhonePlayerSideProgressBar(this).apply {
        visibility = View.GONE
    }
    host.addView(volumeProgress, FrameLayout.LayoutParams(
        dp(AppConfig.Ui.Phone.Player.SIDE_PROGRESS_WIDTH_DP),
        dp(AppConfig.Ui.Phone.Player.SIDE_PROGRESS_HEIGHT_DP),
        Gravity.END or Gravity.CENTER_VERTICAL,
    ).apply {
        rightMargin = dp(AppConfig.Ui.Phone.Player.SIDE_PROGRESS_OFFSET_DP)
    })
    host.addView(brightnessProgress, FrameLayout.LayoutParams(
        dp(AppConfig.Ui.Phone.Player.SIDE_PROGRESS_WIDTH_DP),
        dp(AppConfig.Ui.Phone.Player.SIDE_PROGRESS_HEIGHT_DP),
        Gravity.START or Gravity.CENTER_VERTICAL,
    ).apply {
        leftMargin = dp(AppConfig.Ui.Phone.Player.SIDE_PROGRESS_OFFSET_DP)
    })
    host.addView(volumeButton, FrameLayout.LayoutParams(
        dp(AppConfig.Ui.Phone.Player.SIDE_TOUCH_WIDTH_DP),
        dp(AppConfig.Ui.Phone.Player.SIDE_TOUCH_WIDTH_DP),
        Gravity.END or Gravity.CENTER_VERTICAL,
    ).apply {
        rightMargin = dp(PhoneDimen.GAP_XS)
    })
    host.addView(brightnessButton, FrameLayout.LayoutParams(
        dp(AppConfig.Ui.Phone.Player.SIDE_TOUCH_WIDTH_DP),
        dp(AppConfig.Ui.Phone.Player.SIDE_TOUCH_WIDTH_DP),
        Gravity.START or Gravity.CENTER_VERTICAL,
    ).apply {
        leftMargin = dp(PhoneDimen.GAP_XS)
    })
    val indicator = TextView(this).apply {
        setTextColor(Color.WHITE)
        phoneSize(AppConfig.Ui.Phone.TEXT_BODY_DP)
        gravity = Gravity.CENTER
        setPadding(
            dp(PhoneDimen.GAP_XL),
            dp(AppConfig.Ui.Phone.PAD_9_DP),
            dp(PhoneDimen.GAP_XL),
            dp(AppConfig.Ui.Phone.PAD_9_DP),
        )
        background = roundedBackground(0xCC000000.toInt(), dp(AppConfig.Ui.Phone.RADIUS_ACTION_CARD_DP).toFloat())
        visibility = View.GONE
    }
    host.addView(indicator, FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
        Gravity.CENTER,
    ))
    root.addView(host, FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    ))

    state.host = host
    state.volumeButton = volumeButton
    state.brightnessButton = brightnessButton
    state.volumeGlyph = volumeGlyph
    state.brightnessGlyph = brightnessGlyph
    state.volumeProgress = volumeProgress
    state.brightnessProgress = brightnessProgress
    state.indicator = indicator
    styleSideButton(PhonePlayerSideControlMode.VOLUME)
    styleSideButton(PhonePlayerSideControlMode.BRIGHTNESS)
    bindPlayerSideControlsCutoutInsets(host)
    syncPlayerSideControlsVisibility()
}

internal fun PhonePlayerActivity.syncPlayerSideControlsVisibility() {
    val state = playerSideControlsState
    val host = state.host ?: return
    val wasVisible = host.visibility == View.VISIBLE
    val visible = playerChromeVisible &&
        !playerControlsLocked &&
        !isInPictureInPictureNow()
    host.visibility = if (visible) View.VISIBLE else View.GONE
    if (visible && !wasVisible) host.translationY = 0f
    if (!visible) clearPlayerSideControl()
}

internal fun PhonePlayerActivity.followPlayerSideControls(offsetY: Float) {
    playerSideControlsState.host?.translationY = offsetY
}

private fun PhonePlayerActivity.bindPlayerSideControlsCutoutInsets(host: FrameLayout) {
    val state = playerSideControlsState
    fun apply(insets: WindowInsetsCompat) {
        val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
        val buttonBase = dp(PhoneDimen.GAP_XS)
        val progressBase = dp(AppConfig.Ui.Phone.Player.SIDE_PROGRESS_OFFSET_DP)
        (state.volumeButton?.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
            val target = buttonBase + cutout.right
            if (params.rightMargin != target) {
                params.rightMargin = target
                state.volumeButton?.layoutParams = params
            }
        }
        (state.volumeProgress?.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
            val target = progressBase + cutout.right
            if (params.rightMargin != target) {
                params.rightMargin = target
                state.volumeProgress?.layoutParams = params
            }
        }
        (state.brightnessButton?.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
            val target = buttonBase + cutout.left
            if (params.leftMargin != target) {
                params.leftMargin = target
                state.brightnessButton?.layoutParams = params
            }
        }
        (state.brightnessProgress?.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
            val target = progressBase + cutout.left
            if (params.leftMargin != target) {
                params.leftMargin = target
                state.brightnessProgress?.layoutParams = params
            }
        }
    }
    ViewCompat.setOnApplyWindowInsetsListener(host) { _, insets ->
        apply(insets)
        insets
    }
    ViewCompat.getRootWindowInsets(host)?.let(::apply)
    ViewCompat.requestApplyInsets(host)
}

private fun PhonePlayerActivity.sideButton(
    mode: PhonePlayerSideControlMode,
    kind: PhoneGlyph.Kind,
    description: String,
): Pair<FrameLayout, PhoneGlyph> {
    val glyph = PhoneGlyph(this, kind).apply {
        tint = Color.WHITE
    }
    val button = FrameLayout(this).apply {
        isClickable = true
        isFocusable = true
        contentDescription = description
        addView(
            glyph,
            FrameLayout.LayoutParams(
                dp(AppConfig.Ui.Phone.Player.SIDE_ICON_SIZE_DP),
                dp(AppConfig.Ui.Phone.Player.SIDE_ICON_SIZE_DP),
                Gravity.CENTER,
            ),
        )
        setOnTouchListener(playerSideButtonTouch(mode))
    }
    return button to glyph
}

private fun PhonePlayerActivity.playerSideButtonTouch(
    mode: PhonePlayerSideControlMode,
): View.OnTouchListener {
    val slop = ViewConfiguration.get(this).scaledTouchSlop
    var downY = 0f
    var startValue = 0f
    return View.OnTouchListener { view, event ->
        if (playerControlsLocked) return@OnTouchListener false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = event.rawY
                startValue = currentSideControlValue(mode)
                showPlayerSideControlHint(mode, startValue)
                view.parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.rawY - downY
                if (abs(dy) > slop) {
                    applyPlayerSideControlDelta(mode, startValue, dy)
                }
            }
            MotionEvent.ACTION_UP -> {
                view.parent?.requestDisallowInterceptTouchEvent(false)
                clearPlayerSideControl()
            }
            MotionEvent.ACTION_CANCEL -> {
                view.parent?.requestDisallowInterceptTouchEvent(false)
                clearPlayerSideControl()
            }
        }
        true
    }
}

private fun PhonePlayerActivity.clearPlayerSideControl() {
    val state = playerSideControlsState
    state.volumeButton?.contentDescription = "调节音量"
    state.brightnessButton?.contentDescription = "调节亮度"
    state.volumeProgress?.visibility = View.GONE
    state.brightnessProgress?.visibility = View.GONE
    state.indicator?.visibility = View.GONE
}

private fun PhonePlayerActivity.styleSideButton(mode: PhonePlayerSideControlMode) {
    val state = playerSideControlsState
    val button = when (mode) {
        PhonePlayerSideControlMode.VOLUME -> state.volumeButton
        PhonePlayerSideControlMode.BRIGHTNESS -> state.brightnessButton
    } ?: return
    val glyph = when (mode) {
        PhonePlayerSideControlMode.VOLUME -> state.volumeGlyph
        PhonePlayerSideControlMode.BRIGHTNESS -> state.brightnessGlyph
    } ?: return
    button.background = null
    glyph.tint = Color.WHITE
    glyph.alpha = .7f
}

private fun PhonePlayerActivity.applyPlayerSideControlDelta(
    mode: PhonePlayerSideControlMode,
    startValue: Float,
    dy: Float,
) {
    val span = (root.height.takeIf { it > 0 }?.toFloat()
        ?: resources.displayMetrics.heightPixels.toFloat()).coerceAtLeast(1f)
    val next = (startValue - dy / (span * .65f)).coerceIn(0f, 1f)
    when (mode) {
        PhonePlayerSideControlMode.VOLUME -> setMusicVolumeFraction(next)
        PhonePlayerSideControlMode.BRIGHTNESS -> setWindowBrightnessFraction(next)
    }
    showPlayerSideControlHint(mode, next)
}

private fun PhonePlayerActivity.currentSideControlValue(mode: PhonePlayerSideControlMode): Float =
    when (mode) {
        PhonePlayerSideControlMode.VOLUME -> currentMusicVolumeFraction()
        PhonePlayerSideControlMode.BRIGHTNESS -> currentWindowBrightnessFraction()
    }

private fun PhonePlayerActivity.showPlayerSideControlHint(
    mode: PhonePlayerSideControlMode,
    value: Float,
) {
    val state = playerSideControlsState
    val percent = (value.coerceIn(0f, 1f) * 100f).roundToInt()
    val label = when (mode) {
        PhonePlayerSideControlMode.VOLUME -> "音量"
        PhonePlayerSideControlMode.BRIGHTNESS -> "亮度"
    }
    val indicator = state.indicator ?: return
    indicator.text = "$label $percent%"
    indicator.visibility = View.VISIBLE
    indicator.bringToFront()
    val progress = when (mode) {
        PhonePlayerSideControlMode.VOLUME -> state.volumeProgress
        PhonePlayerSideControlMode.BRIGHTNESS -> state.brightnessProgress
    }
    progress?.value = value
    progress?.visibility = View.VISIBLE
    val description = "$label，当前 $percent%"
    state.volumeButton?.contentDescription =
        if (mode == PhonePlayerSideControlMode.VOLUME) description else "调节音量"
    state.brightnessButton?.contentDescription =
        if (mode == PhonePlayerSideControlMode.BRIGHTNESS) description else "调节亮度"
}

private fun PhonePlayerActivity.currentWindowBrightnessFraction(): Float {
    val override = window.attributes.screenBrightness
    if (override >= 0f) return override.coerceIn(0f, 1f)
    val system = runCatching {
        Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
    }.getOrDefault(128)
    return (system / 255f).coerceIn(0f, 1f)
}

private fun PhonePlayerActivity.setWindowBrightnessFraction(value: Float) {
    val attrs = window.attributes
    attrs.screenBrightness = value.coerceIn(0f, 1f)
    window.attributes = attrs
}

private fun PhonePlayerActivity.audioManager(): AudioManager? =
    getSystemService(Context.AUDIO_SERVICE) as? AudioManager

private fun PhonePlayerActivity.currentMusicVolumeFraction(): Float {
    val audio = audioManager() ?: return 0f
    val min = audio.minMusicVolume()
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    if (max <= min) return 0f
    val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    return ((current - min).toFloat() / (max - min)).coerceIn(0f, 1f)
}

private fun PhonePlayerActivity.setMusicVolumeFraction(value: Float) {
    val audio = audioManager() ?: return
    val min = audio.minMusicVolume()
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    if (max <= min) return
    val target = (min + (max - min) * value.coerceIn(0f, 1f))
        .roundToInt()
        .coerceIn(min, max)
    runCatching {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
    }
}

private fun AudioManager.minMusicVolume(): Int =
    if (Build.VERSION.SDK_INT >= 28) {
        getStreamMinVolume(AudioManager.STREAM_MUSIC)
    } else {
        0
    }

internal class PhonePlayerSideProgressBar(context: Context) : View(context) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66FFFFFF
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = PhoneStyle.accent
    }
    private val rect = RectF()

    var value: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val radius = width / 2f
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, radius, radius, track)
        val filledHeight = height * value
        if (filledHeight > 0f) {
            rect.set(0f, height - filledHeight, width.toFloat(), height.toFloat())
            canvas.drawRoundRect(rect, radius, radius, fill)
        }
    }
}
