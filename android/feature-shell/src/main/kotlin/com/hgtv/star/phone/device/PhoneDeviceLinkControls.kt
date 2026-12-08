// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.device

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.hgtv.star.core.AppConfig
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.attachSoftPress
import com.hgtv.star.phone.ui.PhoneSoft.restyleSoft
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneType
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.shared.compat.drawRoundRectCompat
import com.hgtv.star.shared.ui.SoftStyle
import com.hgtv.star.shared.ui.UiText

internal class PhoneBottomSheetScrollView(
    context: Context,
    private val maxHeightPx: Int,
) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            maxHeightPx
        } else {
            MeasureSpec.getSize(heightMeasureSpec)
        }
        val boundedHeight = MeasureSpec.makeMeasureSpec(
            minOf(maxHeightPx, available).coerceAtLeast(1),
            MeasureSpec.AT_MOST,
        )
        super.onMeasure(widthMeasureSpec, boundedHeight)
    }
}

internal fun FrameLayout.showFromBottom(content: View) {
    animate().cancel()
    content.animate().cancel()
    visibility = View.VISIBLE
    bringToFront()
    alpha = 0f
    content.translationY = resources.displayMetrics.heightPixels.toFloat()
    content.viewTreeObserver.addOnPreDrawListener(
        object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                content.viewTreeObserver.removeOnPreDrawListener(this)
                if (visibility != View.VISIBLE) return true
                content.translationY = content.height.coerceAtLeast(context.dp(1)).toFloat()
                content.animate()
                    .translationY(0f)
                    .setDuration(240L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
                animate()
                    .alpha(1f)
                    .setDuration(180L)
                    .start()
                return true
            }
        },
    )
}

internal fun FrameLayout.hideToBottom(content: View) {
    if (visibility != View.VISIBLE) return
    animate().cancel()
    content.animate().cancel()
    content.animate()
        .translationY(content.height.coerceAtLeast(context.dp(1)).toFloat())
        .setDuration(200L)
        .setInterpolator(AccelerateInterpolator())
        .start()
    animate()
        .alpha(0f)
        .setDuration(160L)
        .withEndAction {
            visibility = View.GONE
            content.translationY = 0f
            alpha = 1f
        }
        .start()
}

internal class PhoneLinkSeekBar(context: Context) : View(context) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbShadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumb = Paint(Paint.ANTI_ALIAS_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private var progressValue = 0
    private var dragging = false

    var onProgressChanged: ((Int) -> Unit)? = null
    var onDragChanged: ((Boolean) -> Unit)? = null
    var onSeek: ((Int) -> Unit)? = null

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "播放进度"
    }

    fun setProgress(value: Int) {
        val next = value.coerceIn(0, MAX)
        if (progressValue == next) return
        progressValue = next
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                onDragChanged?.invoke(true)
                updateAt(event.x)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) updateAt(event.x)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging) return false
                updateAt(event.x)
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                onSeek?.invoke(progressValue)
                onDragChanged?.invoke(false)
                invalidate()
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return false
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                onDragChanged?.invoke(false)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = dp(if (dragging) 6.5f else 5.5f).toFloat()
        val endMargin = dp(7.5f).toFloat()
        val left = paddingLeft + endMargin
        val right = width - paddingRight - endMargin
        if (right <= left) return
        val middle = height / 2f
        val trackHeight = dp(3.5f).toFloat()
        val trackTop = middle - trackHeight / 2f
        val fraction = progressValue.toFloat() / MAX
        val filled = left + (right - left) * fraction

        track.color = PhoneStyle.wellDeep
        drawRoundRectCompat(
            canvas,
            left,
            trackTop,
            right,
            trackTop + trackHeight,
            trackHeight / 2f,
            track,
        )
        if (fraction > 0f) {
            fill.color = PhoneStyle.accent
            drawRoundRectCompat(
                canvas,
                left,
                trackTop,
                filled.coerceAtLeast(left + trackHeight / 2f),
                trackTop + trackHeight,
                trackHeight / 2f,
                fill,
            )
        }
        if (dragging) {
            halo.color = PhoneStyle.litGlow
            canvas.drawCircle(filled, middle, radius + dp(AppConfig.Ui.Phone.PAD_3_DP.toFloat()), halo)
        }
        thumbShadow.color = PhoneStyle.shadowDark
        canvas.drawCircle(
            filled + dp(AppConfig.Ui.Phone.PAD_1_DP),
            middle + dp(AppConfig.Ui.Phone.PAD_1_DP),
            radius,
            thumbShadow,
        )
        thumb.color = PhoneStyle.lit
        canvas.drawCircle(filled, middle, radius, thumb)
        thumb.color = PhoneStyle.accent
        canvas.drawCircle(filled, middle, radius * 0.42f, thumb)
        contentDescription = "播放进度 ${progressValue / 10}%"
    }

    private fun updateAt(x: Float) {
        val endMargin = dp(AppConfig.Ui.Phone.Account.LINK_SEEK_END_MARGIN_DP).toFloat()
        val left = paddingLeft + endMargin
        val right = width - paddingRight - endMargin
        if (right <= left) return
        val next = (((x - left) / (right - left)).coerceIn(0f, 1f) * MAX).toInt()
        if (next == progressValue) return
        progressValue = next
        invalidate()
        onProgressChanged?.invoke(next)
    }

    private companion object {
        const val MAX = 1_000
    }
}

/** 与 PhoneSwitchRow 保持同源配色、圆钮阴影与比例的自绘开关轨道。 */
internal class PhoneToggleTrack(
    context: Context,
    checked: Boolean,
    private val onToggle: (Boolean) -> Unit,
) : View(context) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobShadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private var checkedValue = checked

    init {
        isClickable = true
        isFocusable = true
        contentDescription = if (checked) "已开启" else "已关闭"
        setOnClickListener {
            checkedValue = !checkedValue
            contentDescription = if (checkedValue) "已开启" else "已关闭"
            invalidate()
            onToggle(checkedValue)
        }
    }

    fun setChecked(value: Boolean) {
        if (checkedValue == value) return
        checkedValue = value
        contentDescription = if (value) "已开启" else "已关闭"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val h = height.toFloat()
        val w = width.toFloat()
        val trackHeight = h.coerceAtMost(context.dp(AppConfig.Ui.Phone.Account.LINK_SWITCH_TRACK_HEIGHT_DP).toFloat())
        val top = (h - trackHeight) / 2f
        val bottom = top + trackHeight

        track.color = PhoneStyle.wellDeep
        drawRoundRectCompat(canvas, 0f, top, w, bottom, trackHeight / 2f, track)
        if (checkedValue) {
            val pad = context.dp(AppConfig.Ui.Phone.PAD_1_DP).toFloat()
            track.color = (PhoneStyle.accent and 0x00FFFFFF) or (0x99 shl 24)
            drawRoundRectCompat(canvas, pad, top + pad, w - pad, bottom - pad, trackHeight / 2f, track)
        }
        val inset = context.dp(AppConfig.Ui.Phone.PAD_2_DP.toFloat()).toFloat()
        val diameter = trackHeight - inset * 2
        val radius = diameter / 2f
        val cx = if (checkedValue) w - inset - radius else inset + radius
        val cy = h / 2f
        knobShadow.color = PhoneStyle.shadowDark
        canvas.drawCircle(
            cx + context.dp(AppConfig.Ui.Phone.PAD_1_DP),
            cy + context.dp(AppConfig.Ui.Phone.PAD_1_DP),
            radius,
            knobShadow,
        )
        knob.color = PhoneStyle.lit
        canvas.drawCircle(cx, cy, radius, knob)
    }
}

/** 控制页双列胶囊开关：紧凑高度对齐全站芯片规格。 */
internal class PhoneLinkToggleRow(
    context: Context,
    label: String,
    checked: Boolean,
    landscape: Boolean,
    onToggle: (Boolean) -> Unit,
) : LinearLayout(context) {
    private val toggle = PhoneToggleTrack(context, checked, onToggle)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        setPadding(
            context.dp(PhoneDimen.GAP_MD),
            0,
            context.dp(PhoneDimen.GAP_MD),
            0,
        )
        applySoft(
            SoftStyle.RAISED,
            PhoneStyle.surface,
            PhoneStyle.RADIUS_PILL,
            PhoneStyle.SOFT_BAND_COMPACT,
        )
        attachSoftPress()
        addView(TextView(context).apply {
            text = label
            setTextColor(PhoneStyle.text)
            phoneSize(PhoneType.caption(landscape))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val trackW = context.dp(if (landscape) 26 else 30)
        val trackH = context.dp(if (landscape) 15 else 17)
        addView(toggle, LayoutParams(trackW, trackH).apply {
            leftMargin = context.dp(PhoneDimen.GAP_XS)
        })
        setOnClickListener { toggle.performClick() }
    }

    fun setChecked(value: Boolean) = toggle.setChecked(value)
}

/** 同步内容勾选块：统一 CHIP 圆角、紧凑尺寸与矢量对勾绘制。 */
internal class PhoneCheckRow(
    context: Context,
    private val label: String,
    checked: Boolean,
    landscape: Boolean,
    private val onToggle: (Boolean) -> Unit,
) : LinearLayout(context) {
    private var checkedValue = checked
    private val checkBox = CheckGlyphView(context)
    private val titleView = TextView(context).apply {
        text = label
        phoneSize(PhoneType.caption(landscape))
        setPadding(context.dp(PhoneDimen.GAP_XS), 0, 0, 0)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    val checked: Boolean get() = checkedValue

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        setPadding(
            context.dp(PhoneDimen.GAP_SM),
            0,
            context.dp(PhoneDimen.GAP_SM),
            0,
        )
        applySoft(
            SoftStyle.RAISED,
            PhoneStyle.surface,
            PhoneStyle.RADIUS_CHIP,
            PhoneStyle.SOFT_BAND_COMPACT,
        )
        attachSoftPress(
            restFill = { if (checkedValue) PhoneStyle.well else PhoneStyle.surface },
            pressedFill = { PhoneStyle.well },
            restStyle = { if (checkedValue) SoftStyle.INSET else SoftStyle.RAISED },
        )
        val boxSize = context.dp(if (landscape) 12 else 14)
        addView(checkBox, LayoutParams(boxSize, boxSize))
        addView(titleView, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        refresh()
        setOnClickListener {
            checkedValue = !checkedValue
            refresh()
            onToggle(checkedValue)
        }
    }

    fun setChecked(value: Boolean) {
        if (checkedValue == value) return
        checkedValue = value
        refresh()
    }

    private fun refresh() {
        checkBox.checked = checkedValue
        restyleSoft(
            style = if (checkedValue) SoftStyle.INSET else SoftStyle.RAISED,
            fill = if (checkedValue) PhoneStyle.well else PhoneStyle.surface,
        )
        titleView.setTextColor(if (checkedValue) PhoneStyle.text else PhoneStyle.textDim)
        titleView.setTypeface(Typeface.DEFAULT, if (checkedValue) Typeface.BOLD else Typeface.NORMAL)
        contentDescription = "$label：${if (checkedValue) "已选择" else "未选择"}"
    }

    private class CheckGlyphView(context: Context) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val checkPath = Path()

        var checked: Boolean = false
            set(value) {
                if (field == value) return
                field = value
                invalidate()
            }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val radius = dp(AppConfig.Ui.Phone.Account.LINK_RING_RADIUS_DP).toFloat()
            if (checked) {
                bgPaint.color = PhoneStyle.accent
                drawRoundRectCompat(canvas, 0f, 0f, w, h, radius, bgPaint)
                strokePaint.color = PhoneStyle.onLit
                strokePaint.strokeWidth = dp(AppConfig.Ui.Phone.Account.LINK_RING_STROKE_DP).toFloat()
                checkPath.reset()
                checkPath.moveTo(w * 0.25f, h * 0.52f)
                checkPath.lineTo(w * 0.43f, h * 0.70f)
                checkPath.lineTo(w * 0.76f, h * 0.32f)
                canvas.drawPath(checkPath, strokePaint)
            } else {
                bgPaint.color = PhoneStyle.wellDeep
                drawRoundRectCompat(canvas, 0f, 0f, w, h, radius, bgPaint)
            }
        }
    }
}

/** 通用新拟态分段胶囊选择器（凹槽底轨 + 凸起选中滑块），复用于同步方式与底部浮层选项行。 */
internal class PhoneSegmentedSwitch<T>(
    context: Context,
    values: List<T>,
    selected: T?,
    landscape: Boolean,
    private val labelOf: (T) -> String,
    private val onChoose: (T) -> Unit,
) : LinearLayout(context) {
    private val chips = linkedMapOf<T, TextView>()
    private var selectedValue: T? = selected

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val pad = context.dp(AppConfig.Ui.Phone.PAD_2_DP)
        setPadding(pad, pad, pad, pad)
        applyDeviceLinkWell(
            fill = PhoneStyle.well,
            radiusDp = PhoneStyle.RADIUS_PILL,
            bandDp = PhoneStyle.SOFT_BAND_COMPACT,
        )
        val chipHeight = context.dp(
            if (landscape) AppConfig.Ui.Phone.Account.LINK_CHIP_ROW_LANDSCAPE_DP
            else AppConfig.Ui.Phone.Account.LINK_CHIP_ROW_DP,
        )
        values.forEachIndexed { index, value ->
            val chip = TextView(context).apply {
                text = labelOf(value)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                phoneSize(PhoneType.caption(landscape))
                setPadding(context.dp(PhoneDimen.GAP_SM), 0, context.dp(PhoneDimen.GAP_SM), 0)
                applySoft(
                    SoftStyle.RAISED,
                    Color.TRANSPARENT,
                    PhoneStyle.RADIUS_PILL,
                    PhoneStyle.SOFT_BAND_COMPACT,
                )
                attachSoftPress(
                    restFill = { if (value == selectedValue) PhoneStyle.surface else Color.TRANSPARENT },
                    pressedFill = { PhoneStyle.wellDeep },
                    restStyle = { SoftStyle.RAISED },
                )
                setOnClickListener {
                    setSelected(value)
                    onChoose(value)
                }
            }
            chips[value] = chip
            addView(chip, LayoutParams(0, chipHeight, 1f).apply {
                if (index > 0) leftMargin = context.dp(AppConfig.Ui.Phone.PAD_2_DP)
            })
        }
        renderSelection()
    }

    fun setSelected(value: T?) {
        if (value == selectedValue) return
        selectedValue = value
        renderSelection()
    }

    private fun renderSelection() {
        chips.forEach { (value, chip) ->
            val on = value == selectedValue
            chip.restyleSoft(
                style = SoftStyle.RAISED,
                fill = if (on) PhoneStyle.surface else Color.TRANSPARENT,
            )
            chip.setTextColor(if (on) PhoneStyle.accent else PhoneStyle.textDim)
            chip.setTypeface(Typeface.DEFAULT, if (on) Typeface.BOLD else Typeface.NORMAL)
            chip.contentDescription = "${chip.text}${if (on) "，已选中" else ""}"
        }
    }
}

/** 统一底部抽屉标题栏（与 PhoneSheet 保持同款标题 + 右上角胶囊关闭键）。 */
internal fun buildLinkSheetHeader(
    activity: Activity,
    title: String,
    landscape: Boolean,
    onClose: () -> Unit,
): LinearLayout = LinearLayout(activity).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    clipChildren = false
    clipToPadding = false
    addView(TextView(activity).apply {
        text = title
        setTextColor(PhoneStyle.text)
        phoneSize(PhoneType.title(landscape))
        setTypeface(typeface, Typeface.BOLD)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    addView(TextView(activity).apply {
        text = UiText.get(com.hgtv.star.shared.R.string.ui_0035)
        setTextColor(PhoneStyle.textDim)
        phoneSize(PhoneType.caption(landscape))
        gravity = Gravity.CENTER
        setPadding(
            activity.dp(AppConfig.Ui.Phone.PAD_10_DP),
            activity.dp(PhoneDimen.GAP_XS),
            activity.dp(AppConfig.Ui.Phone.PAD_10_DP),
            activity.dp(PhoneDimen.GAP_XS),
        )
        applySoft(SoftStyle.RAISED, PhoneStyle.surface, PhoneStyle.RADIUS_PILL, PhoneStyle.SOFT_BAND_COMPACT)
        attachSoftPress()
        setOnClickListener { onClose() }
    })
}

/** 卡片内紧凑行动胶囊按钮（使用 `PhoneDimen.chipHeight` 高度，与全站芯片及卡片操作协调）。 */
internal fun Context.compactLinkButton(
    label: String,
    landscape: Boolean,
    primary: Boolean = false,
    onClick: () -> Unit,
): TextView = TextView(this).apply {
    text = label
    gravity = Gravity.CENTER
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
    phoneSize(PhoneType.caption(landscape))
    val padH = dp(PhoneDimen.GAP_MD)
    setPadding(padH, 0, padH, 0)
    minimumHeight = dp(PhoneDimen.chipHeight(landscape))
    if (primary) {
        setTextColor(PhoneStyle.onLit)
        setTypeface(typeface, Typeface.BOLD)
        applySoft(
            SoftStyle.RAISED,
            PhoneStyle.lit,
            PhoneStyle.RADIUS_PILL,
            PhoneStyle.SOFT_BAND_COMPACT,
        )
        attachSoftPress(
            restFill = { PhoneStyle.lit },
            pressedFill = { PhoneStyle.well },
        )
    } else {
        setTextColor(PhoneStyle.text)
        applySoft(
            SoftStyle.RAISED,
            PhoneStyle.surface,
            PhoneStyle.RADIUS_PILL,
            PhoneStyle.SOFT_BAND_COMPACT,
        )
        attachSoftPress()
    }
    setOnClickListener { onClick() }
}

internal fun Context.linkText(
    text: String,
    size: Float,
    color: Int = PhoneStyle.text,
    bold: Boolean = false,
    gravity: Int = Gravity.START,
): TextView = TextView(this).apply {
    this.text = text
    setTextColor(color)
    phoneSize(size)
    this.gravity = gravity
    if (bold) setTypeface(typeface, Typeface.BOLD)
}

internal fun Context.linkCard(
    radius: Float = PhoneStyle.RADIUS_CARD,
    fill: Int = PhoneStyle.surface,
    band: Float = PhoneStyle.SOFT_BAND,
    padH: Float = PhoneDimen.GAP_LG,
    padV: Float = PhoneDimen.GAP_LG,
): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    clipChildren = false
    clipToPadding = false
    setPadding(dp(padH), dp(padV), dp(padH), dp(padV))
    applySoft(SoftStyle.RAISED, fill, radius, band)
}

internal fun Context.linkWell(
    radius: Float = PhoneStyle.RADIUS_CARD,
    band: Float = PhoneStyle.SOFT_BAND_COMPACT,
): FrameLayout = FrameLayout(this).apply {
    applyDeviceLinkWell(PhoneStyle.well, radius, band)
}

internal fun View.applyDeviceLinkWell(
    fill: Int = PhoneStyle.well,
    radiusDp: Float = PhoneStyle.RADIUS_CARD,
    bandDp: Float = PhoneStyle.SOFT_BAND,
) {
    applySoft(
        SoftStyle.INSET,
        fill,
        radiusDp,
        bandDp,
    )
}

internal fun Context.matchLinkWidth(): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    )
