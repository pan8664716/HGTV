// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import com.hgtv.star.shared.ui.UiText
import android.app.Activity
import android.graphics.Typeface
import android.view.*
import android.widget.*
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import com.hgtv.star.shared.player.ui.PlaybackView
import com.hgtv.star.core.*
import com.hgtv.star.tv.ButtonSize
import com.hgtv.star.tv.ButtonTone
import com.hgtv.star.tv.SettingSlider
import com.hgtv.star.tv.IconButton
import com.hgtv.star.tv.ToggleChip
import com.hgtv.star.tv.TvButton
import com.hgtv.star.tv.TvDialog
import com.hgtv.star.tv.TvSettingButton
import com.hgtv.star.tv.TvSwitchRow
import com.hgtv.star.tv.TvStyle
import com.hgtv.star.shared.ui.TvTheme
import com.hgtv.star.tv.list.showCatalog
import com.hgtv.star.tv.findTagged
import com.hgtv.star.shared.compat.attachedToWindow
import com.hgtv.star.shared.compat.DeviceForm
import com.hgtv.star.shared.compat.DeviceFormSelection
import com.hgtv.star.shared.compat.lowEndTv
import com.hgtv.star.content.api.PlatformSettingGroup
import com.hgtv.star.content.api.PlatformSettingResult
import com.hgtv.star.content.api.PlatformSettingsProvider
import com.hgtv.star.shared.ProjectInfo
import com.hgtv.star.shared.feature.settings.SettingRowSpec
import com.hgtv.star.shared.content.PlatformSettingGroupSpec
import com.hgtv.star.shared.content.PlatformSettingsCoordinator
import com.hgtv.star.shared.content.SettingDispatchOutcome
import com.hgtv.star.shared.content.SettingIntent
import com.hgtv.star.shared.content.SettingUiEffect
import com.hgtv.star.shell.R


fun TvMainActivity.settings(parent: LinearLayout) {
    val active=settingsTab.coerceIn(0,SETTINGS_TABS.lastIndex)
    settingsTab=active
    parent.addView(
        text(UiText.get(com.hgtv.star.shared.R.string.ui_0298), AppConfig.Ui.Tv.TEXT_CAPTION, TvStyle.muted)
            .apply { setPadding(0, dp(AppConfig.Ui.Tv.PAD_10), 0, dp(AppConfig.Ui.Tv.PAD_20)) },
    )
    val groupBand=dp(TvStyle.SOFT_BAND_LARGE)
    fun groupPanel(group: LinearLayout) {
        group.setPadding(
            dp(AppConfig.Ui.Tv.GAP_GROUP) + groupBand,
            dp(AppConfig.Ui.Tv.PAD_20) + groupBand,
            dp(AppConfig.Ui.Tv.GAP_GROUP) + groupBand,
            dp(AppConfig.Ui.Tv.PAD_20) + groupBand,
        )
        group.background=softPanel(TvStyle.surfaceHigh,TvStyle.RADIUS_DIALOG,band=TvStyle.SOFT_BAND_LARGE,depth=1.05f)
    }
    fun pageColumn(index: Int)=column().apply {
        clipChildren=false; clipToPadding=false
        tag=SETTINGS_TAG_PAGE_PREFIX+index
        visibility=if(index==active) View.VISIBLE else View.GONE
    }
    fun panel(page: LinearLayout,gap: Int=TvStyle.GAP_GROUP): LinearLayout {
        val group=column()
        groupPanel(group)
        page.addView(group,lp(-1,-2).apply { topMargin=dp(gap) })
        return group
    }
    fun heading(group: LinearLayout,title: String,subtitle: String) {
        group.addView(text(title,18f,TvStyle.text).apply { setTypeface(null,Typeface.BOLD) },lp(-2,-2))
        group.addView(text(subtitle,14f,TvStyle.muted).apply { setPadding(0,dp(TvStyle.GAP_TIGHT),0,dp(TvStyle.GAP_BLOCK)) })
    }
    fun setting(group: LinearLayout,label: String,action: ()->Unit): TvButton {
        val view=TvSettingButton(this,label,ButtonSize.NORMAL,ButtonTone.SECONDARY,action=action)
        group.addView(view,lp(-1,-2).apply { if(group.childCount>1) topMargin=dp(TvStyle.GAP_INLINE) })
        return view
    }
    fun switchSetting(group: LinearLayout,view: TvSwitchRow): TvSwitchRow {
        group.addView(view,lp(-1,-2).apply { if(group.childCount>1) topMargin=dp(TvStyle.GAP_INLINE) })
        return view
    }
    fun lineRow(group: LinearLayout,gap: Int=TvStyle.GAP_INLINE): LinearLayout {
        val line=row().apply { clipChildren=false; clipToPadding=false }
        group.addView(line,lp(-1,-2).apply { if(group.childCount>1) topMargin=dp(gap) })
        return line
    }
    fun padLine(line: LinearLayout,count: Int) {
        repeat(count) { index ->
            line.addView(Space(this),lp(0,1).apply {
                weight=1f
                if(line.childCount>1) leftMargin=dp(TvStyle.GAP_INLINE)
            })
        }
    }
    fun fullSlider(
        group: LinearLayout,label: String,min: Float,max: Float,step: Float,value: Float,
        format: (Float)->String = DanmakuStyle::percent,
        onValue: (Float)->Unit
    ): SettingSlider {
        val slider=SettingSlider(this,label,min,max,step,value,onValue,format)
        group.addView(slider,lp(-1,-2).apply { topMargin=dp(TvStyle.GAP_INLINE) })
        return slider
    }
    val pageRows=Array(SETTINGS_TABS.size) { mutableListOf<MutableList<View>>() }
    fun track(index: Int,vararg views: View) {
        pageRows[index].add(views.filter { it.isFocusable }.toMutableList())
    }
    fun wireRows(index: Int) {
        val rows=pageRows[index]
        rows.forEachIndexed { r,line ->
            if(line.isEmpty()) return@forEachIndexed
            val above=rows.getOrNull(r-1)?.takeIf { it.isNotEmpty() }
            val below=rows.getOrNull(r+1)?.takeIf { it.isNotEmpty() }
            line.forEachIndexed { c,view ->
                view.nextFocusLeftId=(line.getOrNull(c-1) ?: view).id
                view.nextFocusRightId=(line.getOrNull(c+1) ?: view).id
                view.nextFocusUpId=(above?.let { it.getOrNull(c) ?: it.last() } ?: view).id
                view.nextFocusDownId=(below?.let { it.getOrNull(c) ?: it.last() } ?: view).id
            }
        }
    }

    fun sidePanel(container: LinearLayout): LinearLayout {
        val group=column()
        groupPanel(group)
        container.addView(group,lp(0,-2).apply {
            weight=1f
            if(container.childCount>1) leftMargin=dp(TvStyle.GAP_GROUP)
        })
        return group
    }
    fun cellSetting(line: LinearLayout,label: String,action: ()->Unit): TvSettingButton {
        val view=TvSettingButton(this,label,ButtonSize.NORMAL,ButtonTone.SECONDARY,action=action)
        line.addView(view,lp(0,-2).apply { weight=1f; if(line.childCount>0) leftMargin=dp(TvStyle.GAP_INLINE) })
        return view
    }
    fun cellSlider(
        line: LinearLayout,label: String,min: Float,max: Float,step: Float,value: Float,
        format: (Float)->String,
        commitDelayMs: Long=0L,
        onValue: (Float)->Unit
    ): SettingSlider {
        val slider=SettingSlider(this,label,min,max,step,value,onValue,format,commitDelayMs)
        line.addView(slider,lp(0,-2).apply { weight=1f; if(line.childCount>0) leftMargin=dp(TvStyle.GAP_INLINE) })
        return slider
    }
    fun cellSwitch(line: LinearLayout,view: TvSwitchRow): TvSwitchRow {
        line.addView(view,lp(0,-2).apply { weight=1f; if(line.childCount>0) leftMargin=dp(TvStyle.GAP_INLINE) })
        return view
    }
    /** 主题网格：Schema 里的 ThemeGrid 行，选中即切换主题。 */
    fun renderThemeGrid(host: LinearLayout, pageIndex: Int) {
        val grid = column().apply { clipChildren = false; clipToPadding = false }
        host.addView(grid, lp(-1, -2))
        themeRows.clear()
        TvTheme.entries.chunked(THEME_GRID_COLUMNS).forEachIndexed { rowIndex, line ->
            val row = row().apply {
                if (rowIndex > 0) setPadding(0, dp(TvStyle.GAP_INLINE), 0, 0)
            }
            line.forEachIndexed { index, option ->
                val active = option == TvStyle.theme
                val chip = TvButton(
                    this,
                    option.label,
                    ButtonSize.COMPACT,
                    ButtonTone.SECONDARY,
                    action = { switchTheme(option) },
                )
                chip.text = SpannableString("●  ${option.label}").apply {
                    setSpan(
                        ForegroundColorSpan(option.accent),
                        0,
                        1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    setSpan(RelativeSizeSpan(.78f), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                chip.setSelectedState(active)
                chip.contentDescription = option.label + "，" + option.scene +
                    if (active) UiText.get(com.hgtv.star.shared.R.string.ui_0280) else ""
                row.addView(chip, lp(0, -2).apply {
                    weight = 1f
                    if (index > 0) leftMargin = dp(TvStyle.GAP_INLINE)
                })
                themeRows[option] = chip
            }
            padLine(row, THEME_GRID_COLUMNS - line.size)
            track(pageIndex, *line.mapNotNull { themeRows[it] }.toTypedArray())
            grid.addView(row, lp(-1, -2))
        }
    }

    /**
     * TV 设置页的 Schema 渲染器：把 [SettingRowSpec] 落成 TV 的等宽行 / 滑杆 / 开关。
     *
     * 只负责「怎么画」，取值与动作由调用方按 id 回调；这样新增一个设置项只改
     * Schema 一处，不再手写一行布局与焦点链。
     */
    fun renderSchemaRows(
        group: LinearLayout,
        pageIndex: Int,
        specs: List<SettingRowSpec>,
        onAction: (String, View) -> Unit = { _, _ -> },
        onChoice: (String, View) -> Unit = { _, _ -> },
        onSwitch: (String, Boolean) -> Unit = { _, _ -> },
        onSlider: (String, Float) -> Unit = { _, _ -> },
        format: (String, Float) -> String = { _, value -> value.toInt().toString() },
        commitDelayMs: (String) -> Long = { 0L },
        tags: Map<String, String> = emptyMap(),
        columns: Int = 2,
        binders: MutableMap<String, (SettingRowSpec) -> Unit>? = null,
    ): List<View> {
        val cells = mutableListOf<View>()
        val perRow = columns.coerceAtLeast(1)
        var line: LinearLayout? = null
        var lineCells = mutableListOf<View>()

        fun tagFor(id: String): String = tags[id] ?: if (id.startsWith("play.")) {
            SETTINGS_TAG_PLAY_PREFIX + id.removePrefix("play.")
        } else {
            "settings-schema-$id"
        }

        fun applyEnabled(view: View, enabled: Boolean, disabledDesc: String? = null) {
            view.isEnabled = enabled
            view.isFocusable = enabled
            view.isFocusableInTouchMode = enabled
            view.alpha = if (enabled) 1f else .72f
            if (!enabled && disabledDesc != null) {
                view.contentDescription = disabledDesc
            }
            (view as? TvButton)?.refresh()
        }

        fun flush() {
            val current = line ?: return
            if (lineCells.isNotEmpty()) {
                padLine(current, perRow - lineCells.size)
                track(pageIndex, *lineCells.toTypedArray())
            }
            line = null
            lineCells = mutableListOf()
        }

        fun currentLine(): LinearLayout {
            line?.let { if (lineCells.size < perRow) return it }
            flush()
            return lineRow(group).also { line = it }
        }

        fun addCell(cell: View) {
            lineCells += cell
            cells += cell
            if (lineCells.size >= perRow) flush()
        }

        specs.forEach { spec ->
            when (spec) {
                is SettingRowSpec.Section -> {
                    flush()
                    heading(group, spec.title, "")
                }
                is SettingRowSpec.Hint -> {
                    flush()
                    group.addView(
                        text(spec.text, 14f, TvStyle.muted).apply {
                            setPadding(0, dp(TvStyle.GAP_TIGHT), 0, dp(TvStyle.GAP_INLINE))
                        },
                        lp(-1, -2),
                    )
                }
                is SettingRowSpec.Switch -> {
                    val switch = TvSwitchRow(this, spec.title, spec.checked) { checked ->
                        onSwitch(spec.id, checked)
                    }
                    if (!spec.enabled) {
                        applyEnabled(
                            switch,
                            false,
                            UiText.get(com.hgtv.star.shared.R.string.ui_0037),
                        )
                    }
                    val cell = cellSwitch(currentLine(), switch)
                    cell.tag = tagFor(spec.id)
                    binders?.set(spec.id) { updated ->
                        if (updated is SettingRowSpec.Switch) {
                            switch.setChecked(updated.checked)
                            applyEnabled(switch, updated.enabled)
                        }
                    }
                    addCell(cell)
                }
                is SettingRowSpec.Choice -> {
                    val row = currentLine()
                    lateinit var cell: TvSettingButton
                    cell = cellSetting(row, "${spec.title}  ·  ${spec.value}") {
                        onChoice(spec.id, cell)
                    }
                    if (!spec.enabled) applyEnabled(cell, false)
                    cell.tag = tagFor(spec.id)
                    binders?.set(spec.id) { updated ->
                        if (updated is SettingRowSpec.Choice) {
                            cell.setLabel("${updated.title}  ·  ${updated.value}")
                            applyEnabled(cell, updated.enabled)
                        }
                    }
                    addCell(cell)
                }
                is SettingRowSpec.Action -> {
                    val row = currentLine()
                    val label = if (spec.subtitle.isBlank()) {
                        spec.title
                    } else {
                        "${spec.title}  ·  ${spec.subtitle}"
                    }
                    lateinit var cell: TvSettingButton
                    cell = cellSetting(row, label) { onAction(spec.id, cell) }
                    if (!spec.enabled) applyEnabled(cell, false)
                    cell.tag = tagFor(spec.id)
                    if (spec.badge) cell.setBadge(true)
                    binders?.set(spec.id) { updated ->
                        if (updated is SettingRowSpec.Action) {
                            val nextLabel = if (updated.subtitle.isBlank()) {
                                updated.title
                            } else {
                                "${updated.title}  ·  ${updated.subtitle}"
                            }
                            cell.setLabel(nextLabel)
                            cell.setBadge(updated.badge)
                            applyEnabled(cell, updated.enabled)
                        }
                    }
                    addCell(cell)
                }
                is SettingRowSpec.Slider -> {
                    val row = currentLine()
                    val cell = cellSlider(
                        row,
                        spec.title,
                        spec.min,
                        spec.max,
                        spec.step,
                        spec.value,
                        { value -> format(spec.id, value) },
                        commitDelayMs = commitDelayMs(spec.id),
                    ) { value -> onSlider(spec.id, value) }
                    if (!spec.enabled) applyEnabled(cell, false)
                    cell.tag = tagFor(spec.id)
                    binders?.set(spec.id) { updated ->
                        if (updated is SettingRowSpec.Slider) {
                            cell.value = updated.value
                            applyEnabled(cell, updated.enabled)
                        }
                    }
                    addCell(cell)
                }
                is SettingRowSpec.ThemeGrid -> {
                    flush()
                    renderThemeGrid(group, pageIndex)
                }
            }
        }
        flush()
        return cells
    }

    /** 把一组 Switch 按 TV 的等宽格排成多列（导航显隐这类紧凑开关用）。 */
    fun renderSchemaSwitchGrid(
        group: LinearLayout,
        pageIndex: Int,
        specs: List<SettingRowSpec.Switch>,
        columns: Int,
        tags: Map<String, String> = emptyMap(),
        onSwitch: (String, Boolean) -> Unit,
    ) {
        specs.chunked(columns.coerceAtLeast(1)).forEachIndexed { rowIndex, lineSpecs ->
            val line = lineRow(
                group,
                gap = if (rowIndex == 0) TvStyle.GAP_INLINE else TvStyle.GAP_TIGHT,
            )
            val cells = lineSpecs.mapIndexed { index, spec ->
                val cell = TvSwitchRow(this, spec.title, spec.checked) { checked ->
                    onSwitch(spec.id, checked)
                }
                cell.tag = tags[spec.id] ?: "settings-schema-${spec.id}"
                line.addView(cell, lp(0, -2).apply {
                    weight = 1f
                    if (index > 0) leftMargin = dp(TvStyle.GAP_INLINE)
                })
                cell
            }
            padLine(line, columns - lineSpecs.size)
            track(pageIndex, *cells.toTypedArray())
        }
    }

    fun equalHeights(container: LinearLayout,panels: List<LinearLayout>) {
        container.addOnLayoutChangeListener(object: View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View,left: Int,top: Int,right: Int,bottom: Int,oldLeft: Int,oldTop: Int,oldRight: Int,oldBottom: Int) {
                val height=panels.maxOfOrNull { it.height } ?: 0
                if(height<=0) return
                v.removeOnLayoutChangeListener(this)
                panels.forEach { panel ->
                    val params=panel.layoutParams as? LinearLayout.LayoutParams ?: return@forEach
                    if(params.height!=height) { params.height=height; panel.layoutParams=params }
                }
            }
        })
    }
    var rewireSidePanels: ()->Unit={}

    val playbackPage=pageColumn(0)
    parent.addView(playbackPage,lp(-1,-2))
    val playback=panel(playbackPage,gap=TvStyle.GAP_INLINE)
    heading(playback,"播放偏好","所有剧集共用，播放中也可调整")
    // 系统内核的硬解档仍由 MediaPlayer 决定；软解档由内置 Exo 软件选择器接管
    //（见 `effectiveEngineKernel`）。设置页按实际生效的方式写，避免把「硬件解码」
    // 误读成已经强制 MediaPlayer 用硬解。
    val decoderLabel=when {
        library.playerKernel.isSystem && library.decoderMode==VideoDecoderMode.HARDWARE -> "系统决定"
        library.playerKernel.isSystem -> "软件解码（内置软解）"
        else -> library.decoderMode.label
    }
    renderSchemaRows(
        playback,
        0,
        listOf(
            SettingRowSpec.Choice(
                "playback.quality",
                "默认清晰度",
                "${library.maxQuality}P",
                PlaybackQuality.options.map { "$it P" },
            ),
            SettingRowSpec.Slider(
                "playback.speed",
                "默认倍速",
                library.playbackSpeed,
                PlaybackSpeed.MIN,
                PlaybackSpeed.MAX,
                PlaybackSpeed.STEP,
                PlaybackSpeed.label(library.playbackSpeed),
            ),
            SettingRowSpec.Choice(
                "playback.frame",
                "画面模式",
                library.frameMode.label,
                VideoFrameMode.entries.map { it.label },
            ),
            SettingRowSpec.Slider(
                "playback.scale",
                "画面缩放",
                library.videoScale,
                1f,
                100f,
                1f,
                "${library.videoScale.toInt()}%",
            ),
            SettingRowSpec.Choice(
                "playback.decoder",
                "视频解码",
                decoderLabel,
                VideoDecoderMode.entries.map { it.label },
            ),
            SettingRowSpec.Slider(
                "playback.seekStep",
                "快进快退",
                library.seekStep.toFloat(),
                2f,
                20f,
                1f,
                "${library.seekStep} 秒",
            ),
            SettingRowSpec.Choice(
                "playback.kernel",
                "播放内核",
                com.hgtv.star.shared.player.PlayerKernels.label(this, library.playerKernel),
                listOf(com.hgtv.star.shared.player.PlayerKernels.label(this, library.playerKernel)),
            ),
            SettingRowSpec.Action(
                "kernel.manager",
                "内核管理",
                badge = com.hgtv.star.shared.player.PlayerKernels.hasUpdates(this),
            ),
            SettingRowSpec.Switch(
                "playback.autoNext",
                "自动连播",
                library.autoNext,
            ),
        ),
        onChoice = { id, anchor ->
            when (id) {
                "playback.quality" -> showQualityPicker(anchor as TextView, false)
                "playback.frame" -> showFramePicker(anchor as TextView, false)
                "playback.decoder" -> showDecoderPicker(anchor as TextView, false)
                "playback.kernel" -> showPlayerKernelPicker(anchor as TextView, false)
            }
        },
        onAction = { id, anchor ->
            if (id == "kernel.manager") showKernelManager(anchor as TextView)
        },
        onSwitch = { id, on ->
            if (id == "playback.autoNext") {
                library.autoNext = on
                if (!on) dropQueuedEpisode()
            }
        },
        onSlider = { id, value ->
            when (id) {
                "playback.speed" -> {
                    library.playbackSpeed = value
                    if (onPlaybackPage()) {
                        player?.setPlaybackSpeed(value)
                        updatePlaybackText()
                    }
                }
                "playback.scale" -> {
                    library.videoScale = value
                    if (onPlaybackPage()) applyVideoScale()
                }
                "playback.seekStep" -> library.seekStep = value.toInt()
            }
        },
        format = { id, value ->
            when (id) {
                "playback.speed" -> PlaybackSpeed.label(value)
                "playback.scale" -> "${value.toInt()}%"
                "playback.seekStep" -> "${value.toInt()} 秒"
                else -> value.toInt().toString()
            }
        },
        commitDelayMs = { id -> if (id == "playback.speed") 500L else 0L },
    )
    playback.findViewWithTag<TvSettingButton>("settings-schema-kernel.manager")?.postDelayed({
        val cell = playback.findViewWithTag<TvSettingButton>("settings-schema-kernel.manager")
        if (cell != null && cell.isAttachedToWindow) {
            com.hgtv.star.shared.player.PlayerKernels.refreshCatalog(this) { result ->
                if (result.isSuccess) {
                    cell.setBadge(com.hgtv.star.shared.player.PlayerKernels.hasUpdates(this))
                }
            }
        }
    }, 1_500L)

    val playInfoPanel=panel(playbackPage)
    heading(playInfoPanel,"播放显示","默认全关 · 唤出菜单或轻点时四项全部显示")
    val playCells = renderSchemaRows(
        playInfoPanel,
        0,
        listOf(
            SettingRowSpec.Switch("play.title", "剧名", library.playerTitle),
            SettingRowSpec.Switch("play.episode", "剧集", library.playerEpisode),
            SettingRowSpec.Switch("play.speed", "网速", library.playerSpeed),
            SettingRowSpec.Switch("play.clock", "时间", library.playerClock),
            SettingRowSpec.Hint(
                "play.info.hint",
                "播放设置、选集面板、底部控制条无操作后自动收起，与按返回键相同。",
            ),
            SettingRowSpec.Slider(
                "play.panelTimeout",
                "播放界面自动消失",
                library.playerPanelTimeout.toFloat(),
                PLAYER_PANEL_TIMEOUT_RANGE.first.toFloat(),
                PLAYER_PANEL_TIMEOUT_RANGE.last.toFloat(),
                1f,
                "${library.playerPanelTimeout} 秒",
            ),
        ),
        onSwitch = { id, on ->
            when (id) {
                "play.title" -> library.playerTitle = on
                "play.episode" -> library.playerEpisode = on
                "play.speed" -> library.playerSpeed = on
                "play.clock" -> library.playerClock = on
            }
            syncPlaybackInfo()
        },
        onSlider = { id, value ->
            if (id == "play.panelTimeout") library.playerPanelTimeout = value.toInt()
        },
        format = { id, value ->
            if (id == "play.panelTimeout") "${value.toInt()} 秒" else value.toInt().toString()
        },
    )

    val mid=row().apply { gravity=Gravity.TOP; clipChildren=false; clipToPadding=false }
    playbackPage.addView(mid,lp(-1,-2).apply { topMargin=dp(TvStyle.GAP_GROUP) })
    val headHeight=dp(TvStyle.BUTTON_COMPACT+2*TvStyle.SOFT_BAND)
    fun panelHead(group: LinearLayout,title: String,subtitle: String,trailing: View?=null) {
        val head=row().apply { gravity=Gravity.CENTER_VERTICAL }
        head.addView(text(title,18f,TvStyle.text).apply { setTypeface(null,Typeface.BOLD) },lp(0,-2).apply { weight=1f })
        if(trailing!=null) head.addView(trailing,lp(-2,-2))
        group.addView(head,lp(-1,headHeight))
        group.addView(text(subtitle,14f,TvStyle.muted).apply {
            minLines=2; maxLines=2; ellipsize=TextUtils.TruncateAt.END
            setPadding(0,dp(TvStyle.GAP_TIGHT),0,dp(TvStyle.GAP_BLOCK))
        },lp(-1,-2))
    }
    val keys=sidePanel(mid)
    var restoreAction: ()->Unit={}
    val restore=IconButton(
        this,R.drawable.ic_action_restore,restoreKeysLabel(),TvStyle.BUTTON_COMPACT
    ) { restoreAction() }
    panelHead(keys,"按键设置","播放界面：六个键各做什么",restore)
    var keyCells: List<TvButton> = emptyList()
    fun refreshKeyLabels() {
        keyCells.forEachIndexed { index,cell ->
            val label=keyRowLabel(PlayerKey.entries[index])
            cell.setLabel(label); cell.contentDescription=label
        }
        restore.contentDescription=restoreKeysLabel()
    }
    fun keyCell(key: PlayerKey): TvButton {
        val cell=setting(keys,"") {}
        cell.setOnClickListener { showKeyActionPicker(key,cell) { refreshKeyLabels() } }
        return cell
    }
    keyCells=PlayerKey.entries.map { keyCell(it) }
    restoreAction={
        library.keyMap=KeyMap.DEFAULT
        refreshKeyLabels()
        showHint("已恢复默认按键")
    }
    refreshKeyLabels()
    val danmaku=sidePanel(mid)
    panelHead(danmaku,"弹幕设置","显示方式 / 速度 / 聚合 / 特效 / 字号 / 透明度 / 顶部避让")
    val danmakuCells=renderSchemaRows(
        danmaku,
        0,
        listOf(
            SettingRowSpec.Slider(
                "danmaku.mode",
                "弹幕显示",
                library.danmakuMode.sliderValue,
                0f,
                DanmakuMode.entries.lastIndex.toFloat(),
                1f,
                library.danmakuMode.optionLabel,
            ),
            SettingRowSpec.Choice(
                "danmaku.speed",
                "弹幕速度",
                library.danmakuSpeed.label,
                DanmakuSpeed.entries.map { it.label },
            ),
            SettingRowSpec.Switch(
                "danmaku.merge",
                "相同弹幕聚合",
                library.danmakuMerge,
            ),
            SettingRowSpec.Switch(
                "danmaku.effects",
                "开启弹幕特效",
                library.danmakuEffects,
            ),
            SettingRowSpec.Switch(
                "danmaku.avoidInfo",
                "避开顶部播放显示",
                library.danmakuAvoidPlaybackInfo,
            ),
            SettingRowSpec.Slider(
                "danmaku.mergeMin",
                "聚合条数",
                library.danmakuMergeMin.toFloat(),
                DANMAKU_MERGE_MIN_RANGE.first.toFloat(),
                DANMAKU_MERGE_MIN_RANGE.last.toFloat(),
                1f,
                "${library.danmakuMergeMin} 条",
            ),
            SettingRowSpec.Slider(
                "danmaku.scale",
                "弹幕大小",
                library.danmakuScale,
                DanmakuStyle.SCALE_MIN,
                DanmakuStyle.SCALE_MAX,
                DanmakuStyle.SCALE_STEP,
                DanmakuStyle.percent(library.danmakuScale),
            ),
            SettingRowSpec.Slider(
                "danmaku.alpha",
                "弹幕透明度",
                library.danmakuAlpha,
                DanmakuStyle.ALPHA_MIN,
                DanmakuStyle.ALPHA_MAX,
                DanmakuStyle.ALPHA_STEP,
                DanmakuStyle.percent(library.danmakuAlpha),
            ),
        ),
        onChoice = { id, anchor ->
            if (id == "danmaku.speed") showDanmakuSpeedPicker(anchor as TextView, false)
        },
        onSwitch = { id, on ->
            when (id) {
                "danmaku.merge" -> {
                    library.danmakuMerge = on
                    danmakuView?.mergeRepeats = on
                }
                "danmaku.effects" -> {
                    library.danmakuEffects = on
                    danmakuView?.effectsEnabled = on
                }
                "danmaku.avoidInfo" -> {
                    library.danmakuAvoidPlaybackInfo = on
                    applyDanmakuTopProtection()
                }
            }
        },
        onSlider = { id, value ->
            when (id) {
                "danmaku.mode" -> {
                    val selected = DanmakuMode.fromSlider(value)
                    library.danmakuMode = selected
                    danmakuView?.mode = selected
                }
                "danmaku.mergeMin" -> {
                    library.danmakuMergeMin = value.toInt()
                    danmakuView?.mergeMinCount = value.toInt()
                }
                "danmaku.scale" -> {
                    library.danmakuScale = value
                    danmakuView?.textScale = value
                }
                "danmaku.alpha" -> {
                    library.danmakuAlpha = value
                    danmakuView?.textAlpha = value
                }
            }
        },
        format = { id, value ->
            when (id) {
                "danmaku.mode" -> DanmakuMode.fromSlider(value).optionLabel
                "danmaku.mergeMin" -> "${value.toInt()} 条"
                "danmaku.scale", "danmaku.alpha" -> DanmakuStyle.percent(value)
                else -> value.toInt().toString()
            }
        },
        columns = 1,
    )
    equalHeights(mid,listOf(keys,danmaku))
    val danmakuColumn=danmakuCells
    val keyColumn=listOf<View>(restore)+keyCells
    keyColumn.forEachIndexed { i,v -> track(0,*listOfNotNull(v,danmakuColumn.getOrNull(i)).toTypedArray()) }
    danmakuColumn.drop(keyColumn.size).forEach { track(0,it) }
    rewireSidePanels={
        keyColumn.forEachIndexed { i,v ->
            v.nextFocusUpId=if(i==0) playCells.first().id else keyColumn[i-1].id
            v.nextFocusDownId=keyColumn.getOrNull(i+1)?.id ?: v.id
            v.nextFocusLeftId=v.id
        }
        danmakuColumn.forEachIndexed { i,v ->
            v.nextFocusUpId=if(i==0) playCells.last().id else danmakuColumn[i-1].id
            v.nextFocusDownId=danmakuColumn.getOrNull(i+1)?.id ?: v.id
            v.nextFocusRightId=v.id
        }
        keyColumn.forEachIndexed { i,left ->
            val right=danmakuColumn.getOrNull(i) ?: return@forEachIndexed
            left.nextFocusRightId=right.id
            right.nextFocusLeftId=left.id
        }
    }

    val appearancePage=pageColumn(1)
    parent.addView(appearancePage,lp(-1,-2))
    val layoutPanel=panel(appearancePage,gap=TvStyle.GAP_INLINE)
    heading(layoutPanel,"布局启动","列表怎么排、历史点击、默认输入法、启动落点与回到顶部")
    renderSchemaRows(
        layoutPanel,
        1,
        listOf(
            SettingRowSpec.Choice(
                "appearance.columns",
                "每行卡片",
                "${library.homeColumns} 张",
                (4..8).map { "$it 张" },
            ),
            SettingRowSpec.Switch(
                "appearance.launchRecommend",
                "打开应用进入推荐",
                library.launchRecommend,
            ),
            SettingRowSpec.Choice(
                "appearance.backToTop",
                "返回顶部",
                backToTopShort(library.backToTop),
                com.hgtv.star.core.BACK_TO_TOP_MODES.map { backToTopShort(it) },
            ),
            SettingRowSpec.Switch(
                "appearance.historyPreferDetail",
                "优先进入简介",
                library.historyPreferDetail,
            ),
            SettingRowSpec.Choice(
                "appearance.keyboard",
                "默认输入法",
                library.searchKeyboard.label,
                com.hgtv.star.core.SearchKeyboard.entries.map { it.label },
            ),
        ),
        onChoice = { id, anchor ->
            when (id) {
                "appearance.columns" -> showHomeColumnsPicker(anchor as TextView)
                "appearance.backToTop" -> showBackToTopPicker(anchor as TextView)
                "appearance.keyboard" -> showDefaultKeyboardPicker(anchor as TextView)
            }
        },
        onSwitch = { id, on ->
            when (id) {
                "appearance.launchRecommend" -> {
                    library.launchRecommend = on
                    settingsPendingFocus = SETTINGS_TAG_LAUNCH_RECOMMEND
                    showCatalog()
                }
                "appearance.historyPreferDetail" -> library.historyPreferDetail = on
            }
        },
        tags = mapOf(
            "appearance.launchRecommend" to SETTINGS_TAG_LAUNCH_RECOMMEND,
            "appearance.backToTop" to SETTINGS_TAG_BACK_TO_TOP,
        ),
    )

    val navPanel=panel(appearancePage)
    heading(navPanel,"导航显隐","关掉的入口不建控件、关掉的栏目不铺首页，设置始终显示")
    val navSpecs=NAV_ENTRIES.map { (key,name) ->
        SettingRowSpec.Switch("nav.$key", name, key !in library.hiddenNav)
    } + HOME_ENTRIES.map { (key,name) ->
        SettingRowSpec.Switch("home.$key", name, key !in library.hiddenHome)
    }
    val navTags=NAV_ENTRIES.associate { (key,_) -> "nav.$key" to SETTINGS_TAG_NAV_PREFIX+key } +
        HOME_ENTRIES.associate { (key,_) -> "home.$key" to SETTINGS_TAG_HOME_PREFIX+key }
    renderSchemaSwitchGrid(
        navPanel,
        1,
        navSpecs,
        NAV_GRID_COLUMNS,
        tags=navTags,
        onSwitch={ id,shown ->
            if(id.startsWith("nav.")) {
                val key=id.removePrefix("nav.")
                library.setNavHidden(key,!shown)
                settingsPendingFocus=SETTINGS_TAG_NAV_PREFIX+key
                showCatalog()
            } else {
                library.setHomeHidden(id.removePrefix("home."),!shown)
            }
        },
    )

    val appearance=panel(appearancePage)
    heading(appearance,"主题外观","${TvTheme.entries.size} 套新拟态材质，选中即生效")
    renderSchemaRows(
        appearance,
        1,
        listOf(SettingRowSpec.ThemeGrid(selected = TvStyle.theme.storedValue)),
    )
    appearance.addView(
        text(UiText.get(com.hgtv.star.shared.R.string.ui_0315, TvStyle.theme.label, TvStyle.theme.scene),13f,TvStyle.textDim)
            .apply { setPadding(0,dp(TvStyle.GAP_BLOCK),0,0) },
        lp(-1,-2)
    )

    val recommendPage=pageColumn(2)
    parent.addView(recommendPage,lp(-1,-2))
    val content=panel(recommendPage)
    heading(content,"内容管理与来源","恢复隐藏的剧集、换搜索接口、选集分页与翻页")
    val activeSourceName=com.hgtv.star.shared.content.ContentService
        .source(com.hgtv.star.shared.content.ContentService.activeSourceId())?.name ?: "红果"
    val activePlatformName=com.hgtv.star.shared.content.ContentPlatforms.platforms()
        .firstOrNull {
            it.id == com.hgtv.star.shared.content.ContentPlatforms.activePlatformId()
        }?.name ?: "未安装"
    renderSchemaRows(
        content,
        2,
        listOf(
            SettingRowSpec.Action(
                "recommend.hidden",
                "恢复隐藏的剧集",
                "${library.hidden().size} 部",
            ),
            SettingRowSpec.Choice(
                "recommend.pageSize",
                "选集分页",
                "每页 ${library.episodePageSize} 集",
                EpisodePageSize.tvOptions.map { "每页 $it 集" },
            ),
            SettingRowSpec.Switch(
                "recommend.edgeTurn",
                "选集页面边缘翻页",
                library.episodeEdgeTurn,
            ),
            SettingRowSpec.Choice(
                "recommend.sources",
                "内容来源",
                activeSourceName,
                listOf(activeSourceName),
            ),
            SettingRowSpec.Action(
                "recommend.platform",
                "内容平台管理",
                activePlatformName,
                badge = com.hgtv.star.shared.content.ContentPlatforms.hasUpdates(this),
            ),
        ),
        onAction = { id, anchor ->
            when (id) {
                "recommend.hidden" -> {
                    library.unhideAll()
                    showCatalog()
                }
                "recommend.platform" -> showContentPlatformPicker(anchor as TvButton)
            }
        },
        onChoice = { id, anchor ->
            when (id) {
                "recommend.pageSize" -> showEpisodePageSizePicker(anchor as TextView)
                "recommend.sources" -> showSourcesPicker(anchor as TvButton)
            }
        },
        onSwitch = { id, on ->
            if (id == "recommend.edgeTurn") library.episodeEdgeTurn = on
        },
    )
    content.findViewWithTag<TvSettingButton>("settings-schema-recommend.platform")?.postDelayed({
        val cell = content.findViewWithTag<TvSettingButton>("settings-schema-recommend.platform")
        if (cell != null && cell.isAttachedToWindow) {
            com.hgtv.star.shared.content.ContentPlatforms.refreshCatalog(this) { result ->
                if (result.isSuccess) {
                    cell.setBadge(com.hgtv.star.shared.content.ContentPlatforms.hasUpdates(this))
                }
            }
        }
    }, 4_000L)

    val mountedCoordinator = PlatformSettingsCoordinator.forLibrary(library)
    val mountedBinders = mutableMapOf<String, (SettingRowSpec) -> Unit>()
    val mountedSpecs = mutableMapOf<String, SettingRowSpec>()

    fun applyMountedEffects(
        outcome: SettingDispatchOutcome,
        anchor: View?,
        pageKey: String,
    ) {
        outcome.groups.forEach { group ->
            group.specs.forEach { spec ->
                mountedSpecs[spec.id] = spec
                mountedBinders[spec.id]?.invoke(spec)
            }
        }
        outcome.effects.forEach { effect ->
            when (effect) {
                is SettingUiEffect.Toast -> showHint(effect.message)
                is SettingUiEffect.Invalidate -> {
                    if (PlatformSettingResult.INVALIDATE_RECOMMEND in effect.scopes) {
                        invalidateRecommendForFilterChange()
                        recommendSession = ""
                        val resume = library.recommendCursor
                            .substringAfter('|', "0").toIntOrNull()
                            ?.coerceAtLeast(0) ?: 0
                        recommendNext = resume
                        library.recommendCursor = if (resume > 0) "|$resume" else ""
                    }
                }
                is SettingUiEffect.OpenDeviceIdSettings -> {
                    showDeviceIdSettings(anchor ?: parent) {
                        mountedCoordinator.groupsFor(pageKey)
                            .asSequence()
                            .flatMap { it.specs.asSequence() }
                            .forEach { spec ->
                                mountedSpecs[spec.id] = spec
                                mountedBinders[spec.id]?.invoke(spec)
                            }
                    }
                }
                is SettingUiEffect.RequestTextInput -> {
                    val form = PhoneSearchServer.Form(
                        effect.title,
                        effect.message.ifBlank { effect.title },
                        "value",
                        effect.hint.ifBlank { "请输入内容" },
                        "发送到电视",
                        "已发送到电视",
                        512,
                        4096,
                    )
                    tvTools.phoneInput(
                        anchor = anchor,
                        title = effect.title,
                        instructions = effect.message.ifBlank { "用手机扫码后填写并发送到电视" },
                        form = form,
                    ) { raw ->
                        val nextOutcome = mountedCoordinator.dispatch(
                            effect.specId,
                            SettingIntent.SubmitInput(raw),
                            pageKey,
                        )
                        applyMountedEffects(nextOutcome, anchor, pageKey)
                    }
                }
            }
        }
    }

    fun dispatchMounted(
        specId: String,
        intent: SettingIntent,
        anchor: View?,
        pageKey: String,
    ) {
        val outcome = mountedCoordinator.dispatch(specId, intent, pageKey)
        applyMountedEffects(outcome, anchor, pageKey)
    }

    fun confirmMountedIfNeeded(
        confirmTitle: String,
        confirmMessage: String,
        title: String,
        anchor: View?,
        onConfirmed: () -> Unit,
    ) {
        if (confirmMessage.isBlank()) {
            onConfirmed()
            return
        }
        tvTools.confirm(
            confirmTitle.ifBlank { title },
            confirmMessage,
            anchor,
            action = onConfirmed,
        )
    }

    fun renderMountedPanels(
        targetColumn: LinearLayout,
        pageIndex: Int,
        pageKey: String,
        columns: Int,
    ) {
        mountedCoordinator.groupsFor(pageKey).forEach { group ->
            group.specs.forEach { spec -> mountedSpecs[spec.id] = spec }
            val hostPanel = panel(targetColumn)
            val ownerName = group.sourceName.ifBlank { activeSourceName }
            heading(
                hostPanel,
                group.title.ifBlank { "${ownerName}平台设置" },
                "由${ownerName}插件挂载",
            )
            renderSchemaRows(
                hostPanel,
                pageIndex,
                group.specs,
                onAction = { id, anchor ->
                    val current = mountedSpecs[id] as? SettingRowSpec.Action ?: return@renderSchemaRows
                    confirmMountedIfNeeded(
                        current.confirmTitle,
                        current.confirmMessage,
                        current.title,
                        anchor,
                    ) {
                        dispatchMounted(id, SettingIntent.Action, anchor, pageKey)
                    }
                },
                onChoice = { id, anchor ->
                    val current = mountedSpecs[id] as? SettingRowSpec.Choice ?: return@renderSchemaRows
                    val selected = current.optionIds.indexOf(current.selectedId)
                        .takeIf { it >= 0 }
                        ?: current.options.indexOf(current.value).coerceAtLeast(0)
                    val picker = TvDialog(this, current.title)
                    if (current.subtitle.isNotBlank()) picker.message(current.subtitle)
                    else picker.message("当前：${current.value}")
                    picker.choices(current.options, selected) { index ->
                        val optionId = current.optionIds.getOrElse(index) { "" }
                        val label = current.options.getOrElse(index) { "" }
                        confirmMountedIfNeeded(
                            current.confirmTitle,
                            current.confirmMessage,
                            current.title,
                            anchor,
                        ) {
                            dispatchMounted(
                                id,
                                SettingIntent.Choice(index, optionId, label),
                                anchor,
                                pageKey,
                            )
                        }
                    }
                    picker.button(UiText.get(com.hgtv.star.shared.R.string.ui_0046))
                    tvTools.show(picker, anchor)
                },
                onSwitch = { id, on ->
                    val current = mountedSpecs[id] as? SettingRowSpec.Switch
                    if (current != null && current.confirmMessage.isNotBlank()) {
                        mountedBinders[id]?.invoke(current)
                        confirmMountedIfNeeded(
                            current.confirmTitle,
                            current.confirmMessage,
                            current.title,
                            findTagged(hostPanel, "settings-schema-$id"),
                        ) {
                            dispatchMounted(id, SettingIntent.Switch(on), null, pageKey)
                        }
                    } else {
                        dispatchMounted(id, SettingIntent.Switch(on), null, pageKey)
                    }
                },
                onSlider = { id, value ->
                    dispatchMounted(id, SettingIntent.Slider(value), null, pageKey)
                },
                format = { id, value ->
                    (mountedSpecs[id] as? SettingRowSpec.Slider)?.formatValue(value)
                        ?: value.toInt().toString()
                },
                commitDelayMs = { 250L },
                columns = columns,
                binders = mountedBinders,
            )
        }
    }

    renderMountedPanels(recommendPage, 2, PlatformSettingGroup.PAGE_CONTENT, columns = 2)

    val systemPage=pageColumn(3)
    parent.addView(systemPage,lp(-1,-2))
    val data=panel(systemPage,gap=TvStyle.GAP_INLINE)
    heading(data,"数据维护","收藏与进度存在本机，可通过手机备份或清空应用数据")
    renderSchemaRows(
        data,
        3,
        listOf(
            SettingRowSpec.Action("system.backup", "手机备份与恢复"),
            SettingRowSpec.Action("system.reset", resetLabel()),
        ),
        onAction = { id, anchor ->
            when (id) {
                "system.backup" -> runCatching {
                    LibraryBackup.encode(library.snapshot())
                }.onSuccess { encoded ->
                    tvTools.libraryTransfer(encoded, anchor) { payload, restoreSettings ->
                        applyLibraryBackup(payload, restoreSettings)
                    }
                }.onFailure {
                    tvTools.info("无法生成备份", "本机记录暂时无法导出，请重试。", anchor)
                }
                "system.reset" -> clearLocalData(anchor)
            }
        },
    )

    val forcedReduce=lowEndTv()
    val perf=panel(systemPage)
    heading(perf,"设备与性能",
        if(forcedReduce) "低配设备固定开启「减少动画」，不可更改" else "动画开销与现场面板")
    renderSchemaRows(
        perf,
        3,
        listOf(
            SettingRowSpec.Action("system.connectivity", "设备与互联"),
            SettingRowSpec.Switch(
                "system.reduceAnim",
                "减少动画优化性能",
                forcedReduce || library.reduceAnim,
                enabled = !forcedReduce,
            ),
            SettingRowSpec.Switch(
                "system.debug",
                "调试模式",
                library.debugMode,
            ),
            SettingRowSpec.Action("system.about", "关于"),
            SettingRowSpec.Action(
                "system.update",
                "检查更新",
                if (updateState.hasUpdate) "发现新版本" else "手动检查",
                badge = updateState.hasUpdate,
            ),
            SettingRowSpec.Choice(
                "system.deviceForm",
                "设备类型",
                deviceFormSettingLabel(),
                com.hgtv.star.shared.compat.DeviceForm.entries.map { it.label },
            ),
        ),
        onAction = { id, anchor ->
            when (id) {
                "system.connectivity" -> showDeviceConnectivitySettings(anchor)
                "system.about" -> showAboutDialog(anchor)
                "system.update" -> showUpdateDialog(anchor)
            }
        },
        onChoice = { id, _ ->
            if (id == "system.deviceForm") openDeviceFormSelector()
        },
        onSwitch = { id, on ->
            when (id) {
                "system.reduceAnim" -> {
                    library.reduceAnim = on
                    applyPerformanceProfile()
                    settingsPendingFocus = SETTINGS_TAG_REDUCE_ANIM
                    showCatalog()
                }
                "system.debug" -> {
                    library.debugMode = on
                    syncDebugOverlay()
                }
            }
        },
        tags = mapOf(
            "system.reduceAnim" to SETTINGS_TAG_REDUCE_ANIM,
            "system.debug" to SETTINGS_TAG_DEBUG,
        ),
    )
    settingsUpdateButton =
        perf.findViewWithTag<TvSettingButton>("settings-schema-system.update")

    renderMountedPanels(systemPage, 3, PlatformSettingGroup.PAGE_SYSTEM, columns = 3)

    val observedSourceId = com.hgtv.star.shared.content.ContentService.activeSourceId()
    val settingsObserver = PlatformSettingsProvider.Observer {
        main.post {
            if (isDestroyed || !parent.isAttachedToWindow) return@post
            listOf(PlatformSettingGroup.PAGE_CONTENT, PlatformSettingGroup.PAGE_SYSTEM).forEach { pageKey ->
                mountedCoordinator.groupsFor(pageKey, observedSourceId).forEach { group ->
                    group.specs.forEach { spec ->
                        mountedSpecs[spec.id] = spec
                        mountedBinders[spec.id]?.invoke(spec)
                    }
                }
            }
        }
    }
    com.hgtv.star.shared.content.ContentService.observePlatformSettings(observedSourceId, settingsObserver)
    parent.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            com.hgtv.star.shared.content.ContentService.observePlatformSettings(observedSourceId, null)
            v.removeOnAttachStateChangeListener(this)
        }
    })

    SETTINGS_TABS.indices.forEach { wireRows(it) }
    rewireSidePanels()
    settingsTopRows={ index -> pageRows.getOrNull(index)?.firstOrNull { it.isNotEmpty() }.orEmpty() }
    parent.addView(
        text(UiText.get(com.hgtv.star.shared.R.string.ui_0291, AppVersion.name), AppConfig.Ui.Tv.TEXT_BADGE, muted)
            .apply { setPadding(dp(AppConfig.Ui.Tv.GAP_INLINE), dp(AppConfig.Ui.Tv.PAD_20), 0, dp(AppConfig.Ui.Tv.PAD_10)) },
    )
    parent.post {
        refreshSettingsTabLanding()
        val pending=settingsPendingFocus
        if(pending!=null) {
            settingsPendingFocus=null
            val target=findTagged(root,pending)
            if(target!=null) {
                val page=settingsPageIndexOf(target)
                if(page!=null && page!=settingsTab) switchSettingsTab(page)
                target.takeIf { it.attachedToWindow }?.let(::focusHead)
                return@post
            }
        }
        if(root.findFocus()==null) {
            val landing=findTagged(root,SETTINGS_TAG_PAGE_PREFIX+settingsTab)?.let(::firstFocusableIn)
            (settingsTabChips.getOrNull(settingsTab) ?: landing)?.takeIf { it.attachedToWindow }?.requestFocus()
        }
    }
}

