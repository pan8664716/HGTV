// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shell

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.hgtv.star.core.shell.CardSpacing
import com.hgtv.star.core.shell.CardSpec
import com.hgtv.star.core.shell.DetailModule
import com.hgtv.star.core.shell.DetailModules
import com.hgtv.star.core.shell.ShellEntry
import com.hgtv.star.core.shell.ShellForm
import com.hgtv.star.core.shell.ShellLayoutResolver
import com.hgtv.star.core.shell.ShellSection
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneType
import com.hgtv.star.phone.ui.dp as phoneDp
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.shared.compat.drawRoundRectCompat
import com.hgtv.star.shared.data.Library
import com.hgtv.star.shared.ui.DialogLayout
import com.hgtv.star.shared.ui.Soft
import com.hgtv.star.shared.ui.SoftDrawable
import com.hgtv.star.shared.ui.SoftPalette
import com.hgtv.star.shared.ui.SoftStyle
import com.hgtv.star.shared.ui.TvTheme
import com.hgtv.star.shared.ui.TvThemeStore
import com.hgtv.star.tv.TvStyle
import com.hgtv.star.tv.designPx
import com.hgtv.star.tv.designTextSize

/**
 * 「界面定制」弹窗：三端共用一套新拟态编辑器（TV / 手机竖屏 / 手机横屏）。
 *
 * 跟随当前 20 套主题的 `TvTheme` 配色与 `SoftDrawable` 材质，并按运行形态对齐
 * TV（1280×720 画布 + `TvStyle`）与手机（`PhoneTheme` 缩放 + `PhoneStyle`）的
 * 圆角、柔光带、按钮高度、字阶与弹窗宽度。
 */
object ShellCustomizeDialog {

    /** 按运行形态映射到对应画布的尺寸 / 字阶 / 材质令牌，避免与主界面割裂。 */
    private class FormMetrics(
        private val context: Context,
        val form: ShellForm,
    ) {
        val isTv = form == ShellForm.TV
        val isLandscape = form == ShellForm.PHONE_LANDSCAPE

        fun px(dpValue: Float): Int =
            if (isTv) context.designPx(dpValue) else context.phoneDp(dpValue)

        fun px(dpValue: Int): Int = px(dpValue.toFloat())

        fun titleSize(view: TextView) {
            if (isTv) view.designTextSize(TvStyle.DIALOG_TITLE_TEXT)
            else view.phoneSize(PhoneType.title(isLandscape))
        }

        fun subtitleSize(view: TextView) {
            if (isTv) view.designTextSize(16f)
            else view.phoneSize(PhoneType.subtitle(isLandscape))
        }

        fun bodySize(view: TextView) {
            if (isTv) view.designTextSize(TvStyle.BUTTON_TEXT_DIALOG)
            else view.phoneSize(PhoneType.body(isLandscape))
        }

        fun captionSize(view: TextView) {
            if (isTv) view.designTextSize(TvStyle.DIALOG_SUB_TEXT)
            else view.phoneSize(PhoneType.caption(isLandscape))
        }

        val panelRadius: Float
            get() = if (isTv) TvStyle.RADIUS_DIALOG_PANEL.toFloat() else PhoneStyle.RADIUS_DIALOG

        val pillRadius: Float
            get() = if (isTv) TvStyle.RADIUS_PILL.toFloat() else PhoneStyle.RADIUS_PILL

        val bandLarge: Float
            get() = if (isTv) TvStyle.SOFT_BAND_LARGE.toFloat() else PhoneStyle.SOFT_BAND_LARGE

        val band: Float
            get() = if (isTv) TvStyle.SOFT_BAND.toFloat() else PhoneStyle.SOFT_BAND

        val rowHeight: Int
            get() = px(if (isTv) TvStyle.BUTTON_NORMAL.toFloat() else PhoneDimen.rowHeight(isLandscape))

        val buttonHeight: Int
            get() = px(if (isTv) (TvStyle.BUTTON_DIALOG + 2 * TvStyle.SOFT_BAND).toFloat() else PhoneDimen.rowHeight(isLandscape))

        val gapXs: Int get() = px(if (isTv) 4f else PhoneDimen.GAP_XS)
        val gapSm: Int get() = px(if (isTv) TvStyle.GAP_TIGHT.toFloat() else PhoneDimen.GAP_SM)
        val gapMd: Int get() = px(if (isTv) TvStyle.GAP_INLINE.toFloat() else PhoneDimen.GAP_MD)
        val padSide: Int get() = px(if (isTv) TvStyle.DIALOG_PAD_SIDE.toFloat() else PhoneDimen.pageInset(isLandscape))
        val padTop: Int get() = px(if (isTv) TvStyle.DIALOG_PAD_TOP.toFloat() else if (isLandscape) PhoneDimen.GAP_LG else PhoneDimen.GAP_XL)
        val padBottom: Int get() = px(if (isTv) TvStyle.DIALOG_PAD_BOTTOM.toFloat() else if (isLandscape) PhoneDimen.GAP_LG else PhoneDimen.GAP_XL)
        val ringWidth: Float get() = px(if (isTv) TvStyle.RING else 2).toFloat()

        fun mainDialogWidth(activity: Activity): Int {
            val screenWidth = activity.resources.displayMetrics.widthPixels
            return if (isTv) {
                DialogLayout.cappedWidthPx(screenWidth, px(680), px(24))
            } else {
                val viewport = DialogLayout.phoneViewport(
                    screenWidth,
                    activity.resources.displayMetrics.heightPixels,
                    isLandscape,
                    px(PhoneDimen.GAP_XS),
                )
                viewport.widthPx
            }
        }

        fun subDialogWidth(activity: Activity, tvPreferredDp: Int): Int {
            val screenWidth = activity.resources.displayMetrics.widthPixels
            return if (isTv) {
                DialogLayout.cappedWidthPx(screenWidth, px(tvPreferredDp), px(24))
            } else {
                DialogLayout.phoneViewport(
                    screenWidth,
                    activity.resources.displayMetrics.heightPixels,
                    isLandscape,
                    px(PhoneDimen.GAP_XS),
                ).widthPx
            }
        }
    }

    private fun currentTheme(context: Context): TvTheme {
        val theme = TvThemeStore.load(context)
        if (SoftPalette.themeId != theme.ordinal) {
            SoftPalette.themeId = theme.ordinal
            SoftPalette.shadowDark = theme.shadowDark
            SoftPalette.shadowLight = theme.shadowLight
            SoftPalette.innerDark = theme.innerDark
            SoftPalette.innerLight = theme.innerLight
            SoftPalette.bevelLight = theme.bevelLight
            SoftPalette.bevelDark = theme.bevelDark
            Soft.trim()
        }
        return theme
    }

    fun show(
        activity: Activity,
        form: ShellForm,
        library: Library,
        onDismiss: () -> Unit = {},
    ) {
        if (activity.isFinishing) return
        val theme = currentTheme(activity)
        val m = FormMetrics(activity, form)
        val store = ShellConfigStore.get(activity)
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(m.padSide, m.padTop, m.padSide, m.padBottom)
            applyPlate(
                m = m,
                style = SoftStyle.RAISED,
                fill = theme.surface,
                radiusDp = m.panelRadius,
                bandDp = m.bandLarge,
            )
        }
        root.addView(TextView(activity).apply {
            text = "界面定制"
            m.titleSize(this)
            setTextColor(theme.text)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(m.gapXs, 0, m.gapXs, 0)
        })
        root.addView(TextView(activity).apply {
            text = "改动即时保存；显示开关与设置页原有开关同步。"
            m.captionSize(this)
            setTextColor(theme.textDim)
            setPadding(m.gapXs, m.gapXs, m.gapXs, m.gapMd)
        })

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(m.px(2), m.px(2), m.px(2), m.px(2))
        }
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(content)
        }
        val screenHeight = activity.resources.displayMetrics.heightPixels
        val maxHeight = minOf(
            (screenHeight * 0.60f).toInt(),
            (screenHeight - m.px(160)).coerceAtLeast(m.px(110)),
        )
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxHeight))

        lateinit var rebuild: () -> Unit
        rebuild = {
            content.removeAllViews()
            val layout = store.layout(form)
            section(activity, m, theme, content, "页面入口", "关掉的入口不显示；「设置」与手机「我的」固定显示。")
            layout.pages.forEachIndexed { index, entry ->
                content.addView(
                    entryRow(
                        activity, m, theme, form, library, store, entry, ShellSection.PAGE,
                        index, layout.pages.size,
                    ) { rebuild() }
                )
            }
            section(activity, m, theme, content, "首页栏目", "关掉的栏目不铺首页；记录本身不会删除。")
            layout.homeColumns.forEachIndexed { index, entry ->
                content.addView(
                    entryRow(
                        activity, m, theme, form, library, store, entry, ShellSection.HOME_COLUMN,
                        index, layout.homeColumns.size,
                    ) { rebuild() }
                )
            }
            section(activity, m, theme, content, "详情页模块", "关掉的模块不在详情页出现；播放与选集始终保留。")
            DetailModules.CONFIGURABLE.forEach { module ->
                content.addView(moduleRow(activity, m, theme, form, store, module))
            }
            section(activity, m, theme, content, "卡片样式", "回到首页 / 列表后生效；只影响海报卡。")
            val cardSpec = store.cardSpec()
            content.addView(cardCornerRow(activity, m, theme, store, cardSpec) { rebuild() })
            content.addView(cardAspectRow(activity, m, theme, store, cardSpec) { rebuild() })
            content.addView(cardTitleLinesRow(activity, m, theme, store, cardSpec) { rebuild() })
            content.addView(cardSpacingRow(activity, m, theme, store, cardSpec) { rebuild() })
            content.addView(cardTagsRow(activity, m, theme, store, cardSpec.showTags))
        }
        rebuild()

        val bottom = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, m.gapMd, 0, 0)
        }
        bottom.addView(
            button(activity, m, theme, "恢复默认") {
                store.reset(form)
                store.setCardCorner(CardSpec.DEFAULT_CORNER_DP)
                store.setCardAspect(CardSpec.DEFAULT_ASPECT)
                store.setCardTitleLines(1)
                store.setCardSpacing(CardSpacing.NORMAL)
                store.setCardTags(true)
                rebuild()
            },
            LinearLayout.LayoutParams(0, m.buttonHeight, 1f),
        )
        bottom.addView(
            button(activity, m, theme, "关闭", primary = true) { dialog.dismiss() },
            LinearLayout.LayoutParams(0, m.buttonHeight, 1f).apply {
                leftMargin = m.gapMd
            },
        )
        root.addView(bottom)

        val host = FrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(m.gapXs, m.gapXs, m.gapXs, m.gapXs)
            addView(root, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        dialog.setContentView(host)
        dialog.setOnDismissListener {
            if (!activity.isFinishing) onDismiss()
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(.66f)
            setLayout(m.mainDialogWidth(activity), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        root.post { focusFirst(root) }
    }

    private fun focusFirst(parent: ViewGroup): Boolean {
        for (index in 0 until parent.childCount) {
            val child = parent.getChildAt(index)
            if (child.visibility != View.VISIBLE) continue
            if (child.isFocusable && child.requestFocus()) return true
            if (child is ViewGroup && focusFirst(child)) return true
        }
        return false
    }

    private fun entryRow(
        activity: Activity,
        m: FormMetrics,
        theme: TvTheme,
        form: ShellForm,
        library: Library,
        store: ShellConfigStore,
        entry: ShellEntry,
        section: ShellSection,
        index: Int,
        count: Int,
        rebuild: () -> Unit,
    ): View {
        val h = m.rowHeight
        val arrowW = m.px(if (m.isTv) 48 else 40)
        val renameW = m.px(if (m.isTv) 64 else 52)
        val switchW = m.px(if (m.isTv) 68 else 58)
        val line = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, m.px(2), 0, m.px(2))
        }
        line.addView(
            button(activity, m, theme, "↑", index > 0) {
                store.move(form, section, entry.key, -1)
                rebuild()
            },
            LinearLayout.LayoutParams(arrowW, h),
        )
        line.addView(
            button(activity, m, theme, "↓", index < count - 1) {
                store.move(form, section, entry.key, 1)
                rebuild()
            },
            LinearLayout.LayoutParams(arrowW, h).apply {
                leftMargin = m.gapXs
            },
        )
        line.addView(
            button(activity, m, theme, entry.title, alignStart = true) {
                rename(activity, m, theme, form, entry, store, rebuild)
            },
            LinearLayout.LayoutParams(0, h, 1f).apply {
                leftMargin = m.gapSm
            },
        )
        line.addView(
            button(activity, m, theme, "改名") {
                rename(activity, m, theme, form, entry, store, rebuild)
            },
            LinearLayout.LayoutParams(renameW, h).apply {
                leftMargin = m.gapXs
            },
        )
        if (entry.locked) {
            line.addView(
                TextView(activity).apply {
                    text = "固定"
                    m.captionSize(this)
                    setTextColor(theme.textDim)
                    gravity = Gravity.CENTER
                },
                LinearLayout.LayoutParams(switchW, h).apply {
                    leftMargin = m.gapXs
                },
            )
        } else {
            val visible = if (section == ShellSection.PAGE) {
                !library.navHidden(legacyNavKey(form, entry.key))
            } else {
                !library.homeHidden(entry.key)
            }
            line.addView(
                softSwitch(activity, m, theme, visible, "${entry.title} 显示") { checked ->
                    if (section == ShellSection.PAGE) {
                        library.setNavHidden(legacyNavKey(form, entry.key), !checked)
                    } else {
                        library.setHomeHidden(entry.key, !checked)
                    }
                },
                LinearLayout.LayoutParams(switchW, h).apply {
                    leftMargin = m.gapXs
                },
            )
        }
        return line
    }

    private fun moduleRow(
        activity: Activity,
        m: FormMetrics,
        theme: TvTheme,
        form: ShellForm,
        store: ShellConfigStore,
        module: DetailModule,
    ): View {
        val h = m.rowHeight
        val switchW = m.px(if (m.isTv) 68 else 58)
        val line = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, m.px(2), 0, m.px(2))
        }
        line.addView(
            TextView(activity).apply {
                text = module.title
                m.subtitleSize(this)
                setTextColor(theme.text)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(m.gapSm, 0, m.gapSm, 0)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        line.addView(
            softSwitch(activity, m, theme, store.moduleVisible(form, module.key), "${module.title} 显示") { checked ->
                store.setModuleVisible(form, module.key, checked)
            },
            LinearLayout.LayoutParams(switchW, h),
        )
        return line
    }

    private fun cardCornerRow(
        activity: Activity,
        m: FormMetrics,
        theme: TvTheme,
        store: ShellConfigStore,
        spec: CardSpec,
        rebuild: () -> Unit,
    ): View {
        val line = cardChoiceLine(activity, m, theme, "卡片圆角")
        val options = CardSpec.CORNER_OPTIONS
        val selectedIndex = options.indexOf(spec.cornerRadiusDp).coerceAtLeast(0)
        line.addView(
            button(activity, m, theme, cornerLabel(spec.cornerRadiusDp)) {
                showChoiceDialog(activity, m, theme, "卡片圆角", options.map(::cornerLabel), selectedIndex) { index ->
                    store.setCardCorner(options[index])
                    rebuild()
                }
            },
            LinearLayout.LayoutParams(m.px(if (m.isTv) 104 else 88), m.rowHeight),
        )
        return line
    }

    private fun cardAspectRow(
        activity: Activity,
        m: FormMetrics,
        theme: TvTheme,
        store: ShellConfigStore,
        spec: CardSpec,
        rebuild: () -> Unit,
    ): View {
        val line = cardChoiceLine(activity, m, theme, "海报比例")
        val options = CardSpec.ASPECT_OPTIONS
        val currentIndex = options.indices
            .minByOrNull { kotlin.math.abs(options[it].first - spec.posterAspect) }
            ?: 0
        line.addView(
            button(activity, m, theme, options[currentIndex].second) {
                showChoiceDialog(activity, m, theme, "海报比例", options.map { it.second }, currentIndex) { index ->
                    store.setCardAspect(options[index].first)
                    rebuild()
                }
            },
            LinearLayout.LayoutParams(m.px(if (m.isTv) 104 else 88), m.rowHeight),
        )
        return line
    }

    private fun cardTitleLinesRow(
        activity: Activity,
        m: FormMetrics,
        theme: TvTheme,
        store: ShellConfigStore,
        spec: CardSpec,
        rebuild: () -> Unit,
    ): View {
        val line = cardChoiceLine(activity, m, theme, "剧名行数")
        val selectedIndex = if (spec.titleLines > 1) 1 else 0
        line.addView(
            button(activity, m, theme, if (spec.titleLines > 1) "2 行" else "1 行") {
                showChoiceDialog(activity, m, theme, "剧名行数", listOf("1 行", "2 行"), selectedIndex) { index ->
                    store.setCardTitleLines(index + 1)
                    rebuild()
                }
            },
            LinearLayout.LayoutParams(m.px(if (m.isTv) 104 else 88), m.rowHeight),
        )
        return line
    }

    private fun cardChoiceLine(
        activity: Activity,
        m: FormMetrics,
        theme: TvTheme,
        label: String,
    ): LinearLayout {
        val line = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, m.px(2), 0, m.px(2))
        }
        line.addView(
            TextView(activity).apply {
                text = label
                m.subtitleSize(this)
                setTextColor(theme.text)
                setPadding(m.gapSm, 0, m.gapSm, 0)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        return line
    }

    private fun cardSpacingRow(
        activity: Activity,
        m: FormMetrics,
        theme: TvTheme,
        store: ShellConfigStore,
        spec: CardSpec,
        rebuild: () -> Unit,
    ): View {
        val line = cardChoiceLine(activity, m, theme, "卡片间距")
        val options = CardSpacing.entries
        val selectedIndex = options.indexOf(spec.spacing).coerceAtLeast(0)
        line.addView(
            button(activity, m, theme, spec.spacing.label) {
                showChoiceDialog(activity, m, theme, "卡片间距", options.map { it.label }, selectedIndex) { index ->
                    store.setCardSpacing(options[index])
                    rebuild()
                }
            },
            LinearLayout.LayoutParams(m.px(if (m.isTv) 104 else 88), m.rowHeight),
        )
        return line
    }

    private fun cardTagsRow(
        activity: Activity,
        m: FormMetrics,
        theme: TvTheme,
        store: ShellConfigStore,
        showTags: Boolean,
    ): View {
        val h = m.rowHeight
        val switchW = m.px(if (m.isTv) 68 else 58)
        val line = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, m.px(2), 0, m.px(2))
        }
        line.addView(
            TextView(activity).apply {
                text = "显示类型标签"
                m.subtitleSize(this)
                setTextColor(theme.text)
                setPadding(m.gapSm, 0, m.gapSm, 0)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        line.addView(
            softSwitch(activity, m, theme, showTags, "显示类型标签") { checked ->
                store.setCardTags(checked)
            },
            LinearLayout.LayoutParams(switchW, h),
        )
        return line
    }

    private fun cornerLabel(radiusDp: Int): String =
        if (radiusDp == 0) "直角" else "${radiusDp}dp"

    private fun showChoiceDialog(
        activity: Activity,
        m: FormMetrics,
        theme: TvTheme,
        title: String,
        labels: List<String>,
        selected: Int,
        onPick: (Int) -> Unit,
    ) {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(m.padSide, m.padTop, m.padSide, m.padBottom)
            applyPlate(m, SoftStyle.RAISED, theme.surface, m.panelRadius, m.bandLarge)
        }
        panel.addView(TextView(activity).apply {
            text = title
            m.titleSize(this)
            setTextColor(theme.text)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(m.gapXs, 0, m.gapXs, m.gapMd)
        })
        labels.forEachIndexed { index, label ->
            val on = index == selected
            panel.addView(TextView(activity).apply {
                text = label
                m.bodySize(this)
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(if (on) theme.accent else theme.text)
                setTypeface(typeface, if (on) Typeface.BOLD else Typeface.NORMAL)
                setPadding(m.gapMd, 0, m.gapMd, 0)
                isClickable = true
                isFocusable = true
                val drawable = applyPlate(
                    m = m,
                    style = if (on) SoftStyle.INSET else SoftStyle.RAISED,
                    fill = if (on) theme.well else theme.surface,
                    radiusDp = m.pillRadius,
                    bandDp = m.band,
                )
                setOnFocusChangeListener { _, focused ->
                    drawable.restyle(
                        style = if (focused) SoftStyle.RAISED else if (on) SoftStyle.INSET else SoftStyle.RAISED,
                        fill = when {
                            focused -> theme.lit
                            on -> theme.well
                            else -> theme.surface
                        },
                        ring = if (focused) theme.focusRing else Color.TRANSPARENT,
                        ringWidth = m.ringWidth,
                        glow = if (focused) theme.litGlow else Color.TRANSPARENT,
                    )
                    setTextColor(when {
                        focused -> theme.onLit
                        on -> theme.accent
                        else -> theme.text
                    })
                }
                setOnClickListener {
                    dialog.dismiss()
                    onPick(index)
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, m.rowHeight).apply {
                bottomMargin = m.gapSm
            })
        }
        panel.addView(
            button(activity, m, theme, "取消") { dialog.dismiss() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, m.buttonHeight).apply {
                topMargin = m.gapXs
            },
        )
        dialog.setContentView(FrameLayout(activity).apply {
            setPadding(m.gapXs, m.gapXs, m.gapXs, m.gapXs)
            addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(.66f)
            setLayout(m.subDialogWidth(activity, TvStyle.DIALOG_WIDTH), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        panel.post { focusFirst(panel) }
    }

    private fun rename(
        activity: Activity,
        m: FormMetrics,
        theme: TvTheme,
        form: ShellForm,
        entry: ShellEntry,
        store: ShellConfigStore,
        rebuild: () -> Unit,
    ) {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(m.padSide, m.padTop, m.padSide, m.padBottom)
            applyPlate(m, SoftStyle.RAISED, theme.surface, m.panelRadius, m.bandLarge)
        }
        panel.addView(TextView(activity).apply {
            text = "重命名「${entry.title}」"
            m.titleSize(this)
            setTextColor(theme.text)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(m.gapXs, 0, m.gapXs, m.gapMd)
        })
        val input = EditText(activity).apply {
            setText(entry.title)
            setSelection(text.length)
            setTextColor(theme.text)
            setHintTextColor(theme.textDim)
            m.subtitleSize(this)
            background = null
            setPadding(m.gapMd, 0, m.gapMd, 0)
            filters = arrayOf(InputFilter.LengthFilter(ShellLayoutResolver.MAX_TITLE_LENGTH))
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        val box = FrameLayout(activity).apply {
            applyPlate(m, SoftStyle.INSET, theme.well, m.pillRadius, m.band)
            addView(input, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        panel.addView(box, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, m.rowHeight
        ).apply { bottomMargin = m.gapMd })

        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        row.addView(button(activity, m, theme, "取消") { dialog.dismiss() },
            LinearLayout.LayoutParams(0, m.buttonHeight, 1f))
        row.addView(button(activity, m, theme, "保存", primary = true) {
            store.rename(form, entry.key, input.text.toString())
            dialog.dismiss()
            rebuild()
        }, LinearLayout.LayoutParams(0, m.buttonHeight, 1f).apply { leftMargin = m.gapMd })
        panel.addView(row)

        dialog.setContentView(FrameLayout(activity).apply {
            setPadding(m.gapXs, m.gapXs, m.gapXs, m.gapXs)
            addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(.66f)
            setLayout(m.subDialogWidth(activity, TvStyle.DIALOG_WIDTH), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        input.requestFocus()
    }

    private fun section(
        activity: Activity,
        m: FormMetrics,
        theme: TvTheme,
        parent: LinearLayout,
        title: String,
        hint: String,
    ) {
        parent.addView(TextView(activity).apply {
            text = title
            m.subtitleSize(this)
            setTextColor(theme.accent)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(m.gapXs, m.gapMd, m.gapXs, m.px(2))
        })
        parent.addView(TextView(activity).apply {
            text = hint
            m.captionSize(this)
            setTextColor(theme.textDim)
            setPadding(m.gapXs, 0, m.gapXs, m.gapSm)
        })
    }

    private fun legacyNavKey(form: ShellForm, key: String): String =
        if (form != ShellForm.TV && key == "mine") "profile" else key

    private fun button(
        context: Context,
        m: FormMetrics,
        theme: TvTheme,
        label: String,
        enabled: Boolean = true,
        primary: Boolean = false,
        alignStart: Boolean = false,
        action: () -> Unit,
    ): TextView = TextView(context).apply {
        text = label
        m.bodySize(this)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = if (alignStart) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.CENTER
        setPadding(m.px(if (alignStart) 10 else 6), 0, m.px(if (alignStart) 10 else 6), 0)
        setTypeface(typeface, if (primary) Typeface.BOLD else Typeface.NORMAL)
        val restFill = when {
            !enabled -> theme.wellDeep
            primary -> theme.lit
            else -> theme.surface
        }
        val restStyle = if (enabled) SoftStyle.RAISED else SoftStyle.INSET
        val restText = when {
            !enabled -> theme.textDim
            primary -> theme.onLit
            else -> theme.text
        }
        setTextColor(restText)
        isFocusable = enabled
        isClickable = enabled
        val drawable = applyPlate(
            m = m,
            style = restStyle,
            fill = restFill,
            radiusDp = m.pillRadius,
            bandDp = m.band,
        )
        if (enabled) {
            setOnFocusChangeListener { _, focused ->
                drawable.restyle(
                    style = SoftStyle.RAISED,
                    fill = if (focused) theme.lit else restFill,
                    ring = if (focused) theme.focusRing else Color.TRANSPARENT,
                    ringWidth = m.ringWidth,
                    glow = if (focused) theme.litGlow else Color.TRANSPARENT,
                )
                setTextColor(if (focused) theme.onLit else restText)
            }
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN ->
                        drawable.restyle(style = SoftStyle.INSET, fill = theme.well)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val focused = v.isFocused
                        drawable.restyle(
                            style = SoftStyle.RAISED,
                            fill = if (focused) theme.lit else restFill,
                            ring = if (focused) theme.focusRing else Color.TRANSPARENT,
                            glow = if (focused) theme.litGlow else Color.TRANSPARENT,
                        )
                    }
                }
                false
            }
            setOnClickListener { action() }
        }
    }

    private fun softSwitch(
        context: Context,
        m: FormMetrics,
        theme: TvTheme,
        initial: Boolean,
        description: String,
        onToggle: (Boolean) -> Unit,
    ): View = object : View(context) {
        private var checked = initial
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.shadowDark }
        private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.lit }
        private val plate = applyPlate(m, SoftStyle.RAISED, theme.surface, m.pillRadius, m.band)

        init {
            isClickable = true
            isFocusable = true
            contentDescription = description + if (checked) "，开启" else "，关闭"
            setOnFocusChangeListener { _, focused ->
                plate.restyle(
                    fill = if (focused) theme.lit else theme.surface,
                    ring = if (focused) theme.focusRing else Color.TRANSPARENT,
                    ringWidth = m.ringWidth,
                    glow = if (focused) theme.litGlow else Color.TRANSPARENT,
                )
                invalidate()
            }
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN ->
                        plate.restyle(style = SoftStyle.INSET, fill = theme.well)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        plate.restyle(
                            style = SoftStyle.RAISED,
                            fill = if (isFocused) theme.lit else theme.surface,
                            ring = if (isFocused) theme.focusRing else Color.TRANSPARENT,
                            glow = if (isFocused) theme.litGlow else Color.TRANSPARENT,
                        )
                }
                false
            }
            setOnClickListener {
                checked = !checked
                contentDescription = description + if (checked) "，开启" else "，关闭"
                invalidate()
                onToggle(checked)
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val trackW = m.px(if (m.isTv) 38 else 32).toFloat()
            val trackH = m.px(if (m.isTv) 20 else 18).toFloat()
            val left = (width - trackW) / 2f
            val top = (height - trackH) / 2f
            val right = left + trackW
            val bottom = top + trackH
            trackPaint.color = theme.wellDeep
            drawRoundRectCompat(canvas, left, top, right, bottom, trackH / 2f, trackPaint)
            if (checked) {
                trackPaint.color = (theme.accent and 0x00FFFFFF) or (0x99 shl 24)
                drawRoundRectCompat(canvas, left + 1f, top + 1f, right - 1f, bottom - 1f, trackH / 2f, trackPaint)
            }
            val inset = m.px(2).toFloat()
            val radius = (trackH - inset * 2f) / 2f
            val cx = if (checked) right - inset - radius else left + inset + radius
            val cy = top + trackH / 2f
            canvas.drawCircle(cx + m.px(1), cy + m.px(1), radius, shadowPaint)
            canvas.drawCircle(cx, cy, radius, knobPaint)
        }
    }

    private fun View.applyPlate(
        m: FormMetrics,
        style: SoftStyle,
        fill: Int,
        radiusDp: Float,
        bandDp: Float,
    ): SoftDrawable {
        val band = m.px(bandDp)
        val drawable = SoftDrawable(
            fill = fill,
            radiusPx = m.px(radiusDp).toFloat(),
            bandPx = band.toFloat(),
            style = style,
        )
        background = drawable
        setPadding(paddingLeft + band, paddingTop + band, paddingRight + band, paddingBottom + band)
        return drawable
    }
}
