// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.device

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.cast.CastRemoteActions
import com.hgtv.star.core.cast.CastRemoteState
import com.hgtv.star.phone.cast.PhoneCastRuntime
import com.hgtv.star.phone.ui.PhoneControls
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneGlyph
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.attachSoftPress
import com.hgtv.star.phone.ui.PhoneSoft.restyleSoft
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneType
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.shared.cast.CastEndpoint
import com.hgtv.star.shared.ui.SoftStyle

internal class PhoneDeviceLinkControlView(
    context: Context,
    private val onStart: () -> Unit,
    private val onConnect: (CastEndpoint) -> Unit,
    private val onStop: () -> Unit,
    private val onToggleDecrypt: (Boolean) -> Unit,
    private val onToggleH264: (Boolean) -> Unit,
    private val onPlaybackSettings: (CastRemoteState) -> Unit,
    private val onBackgroundSettings: () -> Unit,
    private val onPairedTvs: () -> Unit,
    private val landscape: Boolean =
        context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
) : FrameLayout(context) {

    private var bottomInsetPx = 0

    // ---------------------------------------------------------------- 未连接态（Hero 卡片）

    private val unconnectedScroll = ScrollView(context).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        clipChildren = true
        clipToPadding = true
    }
    private val unconnectedStage = FrameLayout(context).apply {
        val insetH = dp(PhoneDimen.pageInset(landscape))
        setPadding(insetH, dp(PhoneDimen.GAP_LG), insetH, dp(PhoneDimen.GAP_XL))
        clipChildren = false
        clipToPadding = false
    }
    private val unconnectedCard = context.linkCard(
        radius = PhoneStyle.RADIUS_CARD,
        fill = PhoneStyle.surfaceHigh,
        band = PhoneStyle.SOFT_BAND,
        padH = PhoneDimen.GAP_LG,
        padV = PhoneDimen.GAP_LG,
    ).apply {
        gravity = Gravity.CENTER_HORIZONTAL
    }
    private val unconnectedIcon = PhoneGlyph(context, PhoneGlyph.Kind.DEVICE_LINK).apply {
        tint = PhoneStyle.accent
    }
    private val unconnectedActionCore = FrameLayout(context).apply {
        isClickable = true
        isFocusable = true
        contentDescription = "查找电视"
        applySoft(
            SoftStyle.RAISED,
            PhoneStyle.surface,
            PhoneStyle.RADIUS_PILL,
            PhoneStyle.SOFT_BAND_COMPACT,
        )
        attachSoftPress()
        val glyphSize = dp(if (landscape) 14 else 16)
        addView(unconnectedIcon, LayoutParams(glyphSize, glyphSize, Gravity.CENTER))
    }
    private val unconnectedHalo = FrameLayout(context).apply {
        applyDeviceLinkWell(
            fill = PhoneStyle.well,
            radiusDp = PhoneStyle.RADIUS_PILL,
            bandDp = PhoneStyle.SOFT_BAND_COMPACT,
        )
        val coreSize = dp(if (landscape) 32 else 38)
        addView(unconnectedActionCore, LayoutParams(coreSize, coreSize, Gravity.CENTER))
    }
    private val unconnectedTitle = context.linkText(
        "设备互联",
        PhoneType.subtitle(landscape),
        PhoneStyle.text,
        bold = true,
        gravity = Gravity.CENTER,
    )
    private val unconnectedHint = context.linkText(
        "同局域网连接电视后，可手机遥控播放并同步记录",
        PhoneType.caption(landscape),
        PhoneStyle.textDim,
        gravity = Gravity.CENTER,
    ).apply {
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        setLineSpacing(dp(AppConfig.Ui.Phone.PAD_2_DP).toFloat(), 1f)
    }
    private val startButton = context.compactLinkButton(
        "查找电视",
        landscape,
        primary = true,
    ) { onStart() }
    private val tvList = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }

    // ---------------------------------------------------------------- 已启用态

    private val connectedScroll = ScrollView(context).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        clipChildren = true
        clipToPadding = true
    }
    private val connectedContent = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val deviceCard = context.linkCard(
        radius = PhoneStyle.RADIUS_CARD,
        fill = PhoneStyle.surface,
        band = PhoneStyle.SOFT_BAND,
        padH = PhoneDimen.GAP_LG,
        padV = PhoneDimen.GAP_SM,
    )
    private val deviceGlyph = PhoneGlyph(context, PhoneGlyph.Kind.TV).apply {
        tint = PhoneStyle.textDim
    }
    private val deviceGlyphWell = context.linkWell(
        radius = PhoneStyle.RADIUS_PILL,
        band = PhoneStyle.SOFT_BAND_COMPACT,
    ).apply {
        val iconSize = dp(if (landscape) AppConfig.Ui.Phone.Account.LINK_ICON_DP else AppConfig.Ui.Phone.PAD_14_DP)
        addView(deviceGlyph, LayoutParams(iconSize, iconSize, Gravity.CENTER))
    }
    private val deviceName = context.linkText(
        "等待电视连接",
        PhoneType.body(landscape),
        PhoneStyle.text,
        bold = true,
    ).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val statusDot = View(context).apply {
        applySoft(SoftStyle.RAISED, PhoneStyle.textDim, PhoneStyle.RADIUS_PILL, 0f)
    }
    private val deviceSubline = context.linkText(
        "局域网服务已就绪",
        PhoneType.micro(landscape),
        PhoneStyle.textDim,
    ).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val stopLink = context.linkText(
        "断开",
        PhoneType.caption(landscape),
        PhoneStyle.danger,
        bold = true,
        gravity = Gravity.CENTER,
    ).apply {
        contentDescription = "断开设备互联"
        setPadding(
            dp(AppConfig.Ui.Phone.PAD_10_DP),
            dp(PhoneDimen.GAP_XS),
            dp(AppConfig.Ui.Phone.PAD_10_DP),
            dp(PhoneDimen.GAP_XS),
        )
        applySoft(
            SoftStyle.RAISED,
            PhoneStyle.surface,
            PhoneStyle.RADIUS_PILL,
            PhoneStyle.SOFT_BAND_COMPACT,
            glow = PhoneStyle.dangerSoft,
        )
        attachSoftPress(
            restFill = { PhoneStyle.surface },
            pressedFill = { PhoneStyle.well },
            restGlow = { PhoneStyle.dangerSoft },
        )
        setOnClickListener { onStop() }
    }

    // ---------------------------------------------------------------- 媒体主控卡（屏幕视窗 + 进度 + 播控 + 快捷开关）

    private val consoleCard = context.linkCard(
        radius = PhoneStyle.RADIUS_CARD,
        fill = PhoneStyle.surfaceHigh,
        band = PhoneStyle.SOFT_BAND,
        padH = PhoneDimen.GAP_LG,
        padV = if (landscape) PhoneDimen.GAP_MD else 10f,
    )
    private val tvScreen = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(
            dp(AppConfig.Ui.Phone.PAD_10_DP),
            dp(PhoneDimen.GAP_SM),
            dp(AppConfig.Ui.Phone.PAD_10_DP),
            dp(PhoneDimen.GAP_SM),
        )
        applyDeviceLinkWell(
            fill = PhoneStyle.well,
            radiusDp = PhoneStyle.RADIUS_CARD,
            bandDp = PhoneStyle.SOFT_BAND_COMPACT,
        )
    }
    private val screenDot = View(context).apply {
        applySoft(SoftStyle.RAISED, PhoneStyle.textDim, PhoneStyle.RADIUS_PILL, 0f)
    }
    private val screenEyebrow = context.linkText(
        "待机中",
        PhoneType.micro(landscape),
        PhoneStyle.textDim,
        bold = true,
    )
    private val screenBadge = context.linkText(
        "未播放",
        PhoneType.micro(landscape),
        PhoneStyle.textFaint,
        gravity = Gravity.END,
    )
    private val tvTitle = context.linkText(
        "等待电视播放",
        PhoneType.subtitle(landscape),
        PhoneStyle.text,
        bold = true,
        gravity = Gravity.START,
    ).apply {
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.MARQUEE
        marqueeRepeatLimit = -1
        setHorizontallyScrolling(true)
        isSelected = true
    }
    private val tvStatus = context.linkText(
        "服务已开启",
        PhoneType.micro(landscape),
        PhoneStyle.textDim,
        gravity = Gravity.START,
    ).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private val decryptToggle = PhoneLinkToggleRow(context, "手机解密", false, landscape, onToggleDecrypt)
    private val h264Toggle = PhoneLinkToggleRow(context, "H264转码", false, landscape, onToggleH264)

    private val positionText = context.linkText(
        "00:00",
        PhoneType.micro(landscape),
        PhoneStyle.textDim,
        gravity = Gravity.START,
    )
    private val durationText = context.linkText(
        "00:00",
        PhoneType.micro(landscape),
        PhoneStyle.textDim,
        gravity = Gravity.END,
    )
    private val progress = PhoneLinkSeekBar(context)
    private val playPauseGlyph = PhoneGlyph(context, PhoneGlyph.Kind.PLAY).apply {
        tint = PhoneStyle.onLit
    }
    private val playPause = FrameLayout(context).apply {
        isClickable = true
        isFocusable = true
        contentDescription = "播放"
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
        val iconSize = dp(if (landscape) AppConfig.Ui.Phone.Account.LINK_ICON_DP else AppConfig.Ui.Phone.PAD_14_DP)
        addView(playPauseGlyph, LayoutParams(iconSize, iconSize, Gravity.CENTER))
        setOnClickListener { send(CastRemoteActions.PLAY_PAUSE) }
    }

    private val episodeRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val episodeScroller = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        clipChildren = false
    }
    private val episodeKey = context.linkText(
        "等待剧集信息",
        PhoneType.caption(landscape),
        PhoneStyle.textDim,
        gravity = Gravity.END,
    )

    private val playbackSettings = settingRow(
        "播放与弹幕设置",
        "清晰度 / 倍速 / 弹幕",
    ) {
        if (connectedValue) onPlaybackSettings(remoteState ?: CastRemoteState())
    }
    private val backgroundSettings = settingRow(
        "后台运行配置",
        "权限与保活",
        onBackgroundSettings,
    )
    private val pairedTvs = settingRow(
        "管理已配对电视",
        "切换与撤销授权",
        onPairedTvs,
    )

    private var remoteState: CastRemoteState? = null
    private var draggingProgress = false
    private var connectedValue = false
    private var pageVisible = false
    private var pendingEpisodeScroll = false

    init {
        clipChildren = true
        clipToPadding = true
        buildUnconnected()
        buildConnected()
        progress.onProgressChanged = { value ->
            if (draggingProgress) positionText.text = formatTime(previewPosition(value))
        }
        progress.onDragChanged = { dragging ->
            draggingProgress = dragging
        }
        progress.onSeek = { value ->
            send(CastRemoteActions.SEEK, value = previewPosition(value).toDouble())
        }
        applyPaddingForInsets()
    }

    fun applyBottomInset(bottomPx: Int) {
        if (bottomInsetPx == bottomPx) return
        bottomInsetPx = bottomPx
        applyPaddingForInsets()
    }

    private fun applyPaddingForInsets() {
        val insetH = dp(PhoneDimen.pageInset(landscape))
        val navClearance = if (landscape) dp(PhoneDimen.GAP_LG) else dp(AppConfig.Ui.Phone.BOTTOM_CLEARANCE_DP) + bottomInsetPx
        connectedContent.setPadding(
            insetH,
            dp(PhoneDimen.GAP_SM),
            insetH,
            navClearance,
        )
        unconnectedStage.setPadding(
            insetH,
            dp(PhoneDimen.GAP_LG),
            insetH,
            dp(PhoneDimen.GAP_LG) + bottomInsetPx,
        )
    }

    fun update(state: PhoneCastRuntime.State, remote: CastRemoteState?) {
        remoteState = remote
        val showControl = state.active
        connectedValue = state.active && (state.connectedClients > 0 || remote != null)
        unconnectedScroll.visibility = if (showControl) GONE else VISIBLE
        connectedScroll.visibility = if (showControl) VISIBLE else GONE
        if (!showControl) renderUnconnected(state) else renderConnected(state, remote)
    }

    fun setPageVisible(visible: Boolean) {
        if (pageVisible == visible) return
        pageVisible = visible
        pendingEpisodeScroll = visible
        if (visible) scrollToCurrentEpisodeIfReady()
    }

    private fun buildUnconnected() {
        val haloSize = dp(if (landscape) 44 else 52)
        unconnectedCard.addView(unconnectedHalo, LinearLayout.LayoutParams(haloSize, haloSize))
        unconnectedCard.addView(
            unconnectedTitle,
            context.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_MD) },
        )
        unconnectedCard.addView(
            unconnectedHint,
            context.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_XS) },
        )
        unconnectedCard.addView(
            tvList,
            context.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_MD) },
        )
        unconnectedCard.addView(
            startButton,
            context.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_LG) },
        )

        val quickRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        val bgBtn = context.compactLinkButton("后台保活", landscape, onClick = onBackgroundSettings)
        val tvBtn = context.compactLinkButton("已配对电视", landscape, onClick = onPairedTvs)
        quickRow.addView(bgBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        quickRow.addView(
            tvBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(PhoneDimen.GAP_SM)
            },
        )
        unconnectedCard.addView(
            quickRow,
            context.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_SM) },
        )

        val cardWidth = if (landscape) {
            minOf(
                resources.displayMetrics.widthPixels - 2 * dp(PhoneDimen.pageInset(true)),
                dp(AppConfig.Ui.Phone.Account.LINK_CARD_MAX_WIDTH_DP),
            )
        } else {
            LayoutParams.MATCH_PARENT
        }
        unconnectedStage.addView(
            unconnectedCard,
            LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
        unconnectedScroll.addView(
            unconnectedStage,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        addView(unconnectedScroll, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    }

    private fun buildConnected() {
        // 顶部设备连接状态栏
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val glyphBoxSize = dp(if (landscape) AppConfig.Ui.Phone.Account.LINK_CHIP_ROW_DP else 30)
        headerRow.addView(
            deviceGlyphWell,
            LinearLayout.LayoutParams(glyphBoxSize, glyphBoxSize).apply {
                rightMargin = dp(PhoneDimen.GAP_SM)
            },
        )
        val infoCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(deviceName, context.matchLinkWidth())
            val subRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    statusDot,
                    LinearLayout.LayoutParams(dp(PhoneDimen.GAP_SM), dp(PhoneDimen.GAP_SM)).apply { rightMargin = dp(PhoneDimen.GAP_XS) },
                )
                addView(deviceSubline, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            addView(subRow, context.matchLinkWidth().apply { topMargin = dp(AppConfig.Ui.Phone.PAD_2_DP) })
        }
        headerRow.addView(infoCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(
            stopLink,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { leftMargin = dp(PhoneDimen.GAP_SM) },
        )
        deviceCard.addView(headerRow, context.matchLinkWidth())
        connectedContent.addView(deviceCard, context.matchLinkWidth())

        // 电视视窗内容
        val eyebrowRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                screenDot,
                LinearLayout.LayoutParams(dp(AppConfig.Ui.Phone.PAD_5_DP), dp(AppConfig.Ui.Phone.PAD_5_DP)).apply { rightMargin = dp(PhoneDimen.GAP_XS) },
            )
            addView(screenEyebrow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(screenBadge)
        }
        tvScreen.addView(eyebrowRow, context.matchLinkWidth())
        tvScreen.addView(tvTitle, context.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_XS) })
        tvScreen.addView(tvStatus, context.matchLinkWidth().apply { topMargin = dp(AppConfig.Ui.Phone.PAD_2_DP) })

        // 主控制台卡片组装
        consoleCard.addView(tvScreen, context.matchLinkWidth())
        consoleCard.addView(buildProgressRow(), context.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_SM) })
        consoleCard.addView(buildTransportControls(), context.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_XS) })

        val switches = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val toggleHeight = dp(PhoneDimen.chipHeight(landscape))
        switches.addView(decryptToggle, LinearLayout.LayoutParams(0, toggleHeight, 1f))
        switches.addView(
            h264Toggle,
            LinearLayout.LayoutParams(0, toggleHeight, 1f).apply { leftMargin = dp(PhoneDimen.GAP_SM) },
        )
        consoleCard.addView(switches, context.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_SM) })

        if (landscape) buildLandscapeConnected() else buildPortraitConnected()

        connectedScroll.addView(
            connectedContent,
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        addView(connectedScroll, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    }

    private fun buildPortraitConnected() {
        connectedContent.addView(consoleCard, context.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_MD) })
        connectedContent.addView(buildEpisodeSection(), context.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_SM) })
        connectedContent.addView(buildSettingsSection(), context.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_SM) })
    }

    private fun buildLandscapeConnected() {
        val columns = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            clipChildren = false
            clipToPadding = false
        }
        val primary = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val secondary = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        primary.addView(consoleCard, context.matchLinkWidth())
        secondary.addView(buildEpisodeSection(topGap = 0f), context.matchLinkWidth())
        secondary.addView(
            buildSettingsSection(topGap = PhoneDimen.GAP_MD),
            context.matchLinkWidth(),
        )
        columns.addView(
            primary,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        columns.addView(
            secondary,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(PhoneDimen.GAP_LG)
            },
        )
        connectedContent.addView(columns, context.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_MD) })
    }

    private fun buildProgressRow(): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                positionText,
                LinearLayout.LayoutParams(dp(AppConfig.Ui.Phone.Account.LINK_TIME_LABEL_WIDTH_DP), ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            addView(
                progress,
                LinearLayout.LayoutParams(
                    0,
                    dp(
                        if (landscape) AppConfig.Ui.Phone.Account.LINK_PROGRESS_BAR_LANDSCAPE_HEIGHT_DP
                        else AppConfig.Ui.Phone.Account.LINK_PROGRESS_BAR_HEIGHT_DP,
                    ),
                    1f,
                ).apply {
                    leftMargin = dp(PhoneDimen.GAP_XS)
                    rightMargin = dp(PhoneDimen.GAP_XS)
                },
            )
            addView(
                durationText,
                LinearLayout.LayoutParams(dp(AppConfig.Ui.Phone.Account.LINK_TIME_LABEL_WIDTH_DP), ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

    private fun buildTransportControls(): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(AppConfig.Ui.Phone.PAD_2_DP), 0, dp(AppConfig.Ui.Phone.PAD_2_DP))
            addView(controlButton(PhoneGlyph.Kind.PREV_EPISODE, "上一集") {
                send(CastRemoteActions.PREVIOUS)
            }, controlParams())
            addView(controlButton(PhoneGlyph.Kind.REWIND, "快退") {
                send(CastRemoteActions.REWIND)
            }, controlParams())
            addView(playPause, controlParams(large = true))
            addView(controlButton(PhoneGlyph.Kind.FORWARD, "快进") {
                send(CastRemoteActions.FORWARD)
            }, controlParams())
            addView(controlButton(PhoneGlyph.Kind.NEXT_EPISODE, "下一集") {
                send(CastRemoteActions.NEXT)
            }, controlParams())
        }

    private fun buildEpisodeSection(topGap: Float = PhoneDimen.GAP_MD): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    PhoneControls.sectionTitle(context, "选集", landscape, topGapDp = topGap),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(
                    episodeKey,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = dp(topGap) / 2
                        rightMargin = dp(PhoneDimen.GAP_XS)
                    },
                )
            }
            addView(header, context.matchLinkWidth())
            episodeScroller.addView(
                episodeRow,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            addView(episodeScroller, context.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_XS) })
        }

    private fun buildSettingsSection(topGap: Float = PhoneDimen.GAP_LG): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            addView(
                PhoneControls.sectionTitle(context, "设备与播放设置", landscape, topGapDp = topGap),
                context.matchLinkWidth(),
            )
            addView(playbackSettings, settingRowParams(topGap = dp(PhoneDimen.GAP_XS)))
            addView(backgroundSettings, settingRowParams(topGap = dp(PhoneDimen.GAP_SM)))
            addView(pairedTvs, settingRowParams(topGap = dp(PhoneDimen.GAP_SM)))
        }

    private fun settingRowParams(topGap: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(PhoneDimen.rowHeight(landscape)),
    ).apply { topMargin = topGap }

    private fun renderUnconnected(state: PhoneCastRuntime.State) {
        renderTvList(state)
        when {
            state.connecting || state.starting -> {
                unconnectedIcon.kind = PhoneGlyph.Kind.DEVICE_LINK
                unconnectedIcon.tint = PhoneStyle.textDim
                unconnectedTitle.text = "正在连接电视"
                unconnectedHint.text = state.connectedClientName.ifBlank { "正在建立设备互联" }
                unconnectedActionCore.isEnabled = false
                unconnectedActionCore.alpha = .6f
                unconnectedActionCore.setOnClickListener(null)
                startButton.text = "正在连接..."
                startButton.isEnabled = false
                startButton.alpha = .55f
                startButton.setOnClickListener(null)
            }
            state.error.isNotBlank() -> {
                unconnectedIcon.kind = PhoneGlyph.Kind.DEVICE_LINK
                unconnectedIcon.tint = PhoneStyle.danger
                unconnectedTitle.text = "连接电视失败"
                unconnectedHint.text = state.error
                unconnectedActionCore.isEnabled = true
                unconnectedActionCore.alpha = 1f
                unconnectedActionCore.setOnClickListener { onStart() }
                startButton.text = "重新查找"
                startButton.isEnabled = true
                startButton.alpha = 1f
                startButton.setOnClickListener { onStart() }
            }
            state.discovering -> {
                unconnectedIcon.kind = PhoneGlyph.Kind.DEVICE_LINK
                unconnectedIcon.tint = PhoneStyle.accent
                unconnectedTitle.text = "正在查找电视"
                unconnectedHint.text = "请确认电视与手机连接同一 Wi-Fi，且电视端应用已打开"
                unconnectedActionCore.isEnabled = false
                unconnectedActionCore.alpha = .6f
                unconnectedActionCore.setOnClickListener(null)
                startButton.text = "正在查找..."
                startButton.isEnabled = false
                startButton.alpha = .55f
                startButton.setOnClickListener(null)
            }
            state.tvs.isEmpty() -> {
                unconnectedIcon.kind = PhoneGlyph.Kind.DEVICE_LINK
                unconnectedIcon.tint = PhoneStyle.accent
                unconnectedTitle.text = "没有发现电视"
                unconnectedHint.text = "电视默认开启设备互联服务。请确认同一 Wi-Fi、电视应用已打开后重新查找。"
                unconnectedActionCore.isEnabled = true
                unconnectedActionCore.alpha = 1f
                unconnectedActionCore.setOnClickListener { onStart() }
                startButton.text = "重新查找"
                startButton.isEnabled = true
                startButton.alpha = 1f
                startButton.setOnClickListener { onStart() }
            }
            else -> {
                unconnectedIcon.kind = PhoneGlyph.Kind.DEVICE_LINK
                unconnectedIcon.tint = PhoneStyle.accent
                unconnectedTitle.text = "设备互联"
                unconnectedHint.text = "选择同一 Wi-Fi 下的电视，即可遥控播放、推送剧集与同步记录"
                unconnectedActionCore.isEnabled = true
                unconnectedActionCore.alpha = 1f
                unconnectedActionCore.setOnClickListener { onStart() }
                startButton.text = "重新查找"
                startButton.isEnabled = true
                startButton.alpha = 1f
                startButton.setOnClickListener { onStart() }
            }
        }
    }

    private fun renderTvList(state: PhoneCastRuntime.State) {
        tvList.removeAllViews()
        if (state.tvs.isEmpty()) return
        state.tvs.forEachIndexed { index, endpoint ->
            tvList.addView(
                buildTvRow(endpoint),
                context.matchLinkWidth().apply {
                    if (index > 0) topMargin = dp(PhoneDimen.GAP_SM)
                },
            )
        }
    }

    private fun buildTvRow(endpoint: CastEndpoint): View {
        val row = context.linkCard(
            radius = PhoneStyle.RADIUS_CARD,
            fill = PhoneStyle.surface,
            band = PhoneStyle.SOFT_BAND,
            padH = PhoneDimen.GAP_MD,
            padV = PhoneDimen.GAP_SM,
        ).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = "连接电视 ${endpoint.displayName}"
            attachSoftPress()
            setOnClickListener { onConnect(endpoint) }
        }
        val glyphSize = dp(if (landscape) 12 else 14)
        val wellSize = dp(if (landscape) 26 else 30)
        val iconWell = context.linkWell(radius = PhoneStyle.RADIUS_PILL).apply {
            addView(
                PhoneGlyph(context, PhoneGlyph.Kind.TV).apply { tint = PhoneStyle.accent },
                LayoutParams(glyphSize, glyphSize, Gravity.CENTER),
            )
        }
        row.addView(
            iconWell,
            LinearLayout.LayoutParams(wellSize, wellSize).apply {
                rightMargin = dp(PhoneDimen.GAP_SM)
            },
        )
        val info = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                context.linkText(
                    endpoint.displayName.ifBlank { "电视" },
                    PhoneType.body(landscape),
                    PhoneStyle.text,
                    bold = true,
                ).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
            )
            addView(
                context.linkText(
                    "${endpoint.host}:${endpoint.port}",
                    PhoneType.micro(landscape),
                    PhoneStyle.textDim,
                ).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
            )
        }
        row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(
            context.linkText(
                "连接",
                PhoneType.caption(landscape),
                PhoneStyle.accent,
                bold = true,
                gravity = Gravity.CENTER,
            ).apply {
                setPadding(
                    dp(PhoneDimen.GAP_MD),
                    dp(PhoneDimen.GAP_XS),
                    dp(PhoneDimen.GAP_MD),
                    dp(PhoneDimen.GAP_XS),
                )
            },
        )
        return row
    }

    private fun renderConnected(state: PhoneCastRuntime.State, remote: CastRemoteState?) {
        val name = PhoneCastRuntime.connectedTvName(context, state)
        val tvConnected = state.active && (state.connectedClients > 0 || remote != null)
        val endpoint = if (state.address.isNotBlank() && state.port > 0) {
            "${state.address}:${state.port}"
        } else if (state.address.isNotBlank()) {
            state.address
        } else {
            "同一局域网"
        }

        deviceName.text = if (tvConnected) name else "等待电视连接"
        deviceGlyph.tint = if (tvConnected) DeviceLinkSuccess else PhoneStyle.textDim
        statusDot.restyleSoft(fill = if (tvConnected) DeviceLinkSuccess else PhoneStyle.accent)
        deviceSubline.text = if (tvConnected) "已连接 · $endpoint" else "连接中 · $endpoint"
        deviceSubline.setTextColor(if (tvConnected) DeviceLinkSuccess else PhoneStyle.textDim)

        decryptToggle.setChecked(state.decryptEnabled)
        h264Toggle.setChecked(PhoneCastRuntime.h264TranscodeEnabled(context))
        setPlaybackSettingsEnabled(tvConnected)

        val playingNow = remote?.active == true
        if (!playingNow) {
            screenDot.restyleSoft(fill = if (tvConnected) DeviceLinkSuccess else PhoneStyle.textDim)
            screenEyebrow.text = if (tvConnected) "电视已在线" else "等待连接"
            screenEyebrow.setTextColor(if (tvConnected) DeviceLinkSuccess else PhoneStyle.textDim)
            screenBadge.text = if (state.decryptEnabled) "手机解密已开" else "待开始播放"
            setTvTitle(if (tvConnected) "已连接 · $name" else "请选择电视")
            tvStatus.text = when {
                !tvConnected -> "同局域网选择电视后即可遥控"
                !state.decryptEnabled -> "可从手机推送剧集或在电视端直接点播"
                else -> "等待电视端开始播放"
            }
            positionText.text = "00:00"
            durationText.text = "00:00"
            progress.setProgress(0)
            playPauseGlyph.kind = PhoneGlyph.Kind.PLAY
            playPause.contentDescription = "播放"
            episodeKey.text = "等待剧集信息"
            episodeRow.removeAllViews()
            episodeRow.tag = "0:-1"
            episodeRow.addView(
                context.linkText(
                    "电视端开始播放后显示选集",
                    PhoneType.caption(landscape),
                    PhoneStyle.textDim,
                ),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    dp(PhoneDimen.chipHeight(landscape)),
                ).apply { gravity = Gravity.CENTER_VERTICAL },
            )
            episodeScroller.scrollTo(0, 0)
            return
        }

        val current = remote ?: return
        screenDot.restyleSoft(fill = if (current.playing) PhoneStyle.accent else PhoneStyle.textDim)
        screenEyebrow.text = if (current.playing) "正在播放" else "已暂停"
        screenEyebrow.setTextColor(if (current.playing) PhoneStyle.accent else PhoneStyle.textDim)
        val episode = current.episodeIndex.takeIf { it >= 0 }
            ?.let { "第${it + 1}集" }
            .orEmpty()
        screenBadge.text = episode.ifBlank { "电视端" }
        setTvTitle(current.seriesTitle.ifBlank { "电视节目" })
        tvStatus.text = buildString {
            if (episode.isNotBlank()) append(episode) else append("电视端正在播放")
            if (current.episodeCount > 0) append(" · 共 ${current.episodeCount} 集")
        }
        playPauseGlyph.kind = if (current.playing) PhoneGlyph.Kind.PAUSE else PhoneGlyph.Kind.PLAY
        playPause.contentDescription = if (current.playing) "暂停" else "播放"
        episodeKey.text = if (current.episodeCount > 0) {
            "${(current.episodeIndex + 1).coerceAtLeast(1)} / ${current.episodeCount}"
        } else {
            "等待剧集信息"
        }
        renderProgress(current)
        renderEpisodes(current)
        scrollToCurrentEpisodeIfReady()
    }

    private fun renderProgress(remote: CastRemoteState) {
        val duration = remote.durationMs.coerceAtLeast(0L)
        durationText.text = formatTime(duration)
        if (draggingProgress) return
        positionText.text = formatTime(remote.positionMs)
        progress.setProgress(
            if (duration > 0L) {
                (remote.positionMs * 1_000L / duration).coerceIn(0L, 1_000L).toInt()
            } else {
                0
            },
        )
    }

    private fun renderEpisodes(remote: CastRemoteState) {
        val count = remote.episodeCount.coerceAtLeast(0)
        val current = remote.episodeIndex
        if (episodeRow.tag == "$count:$current") return
        episodeRow.tag = "$count:$current"
        episodeRow.removeAllViews()
        val chipHeight = dp(if (landscape) 24 else 28)
        if (count == 0) {
            episodeRow.addView(
                context.linkText("电视端暂未提供选集", PhoneType.caption(landscape), PhoneStyle.textDim),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    chipHeight,
                ),
            )
            episodeScroller.scrollTo(0, 0)
            return
        }
        val chipWidth = dp(if (landscape) 32 else 36)
        repeat(count) { index ->
            val selected = index == current
            episodeRow.addView(context.linkText(
                (index + 1).toString().padStart(2, '0'),
                PhoneType.micro(landscape),
                if (selected) PhoneStyle.accent else PhoneStyle.textDim,
                selected,
                Gravity.CENTER,
            ).apply {
                applySoft(
                    if (selected) SoftStyle.INSET else SoftStyle.RAISED,
                    if (selected) PhoneStyle.well else PhoneStyle.surface,
                    PhoneStyle.RADIUS_CHIP,
                    PhoneStyle.SOFT_BAND_COMPACT,
                )
                attachSoftPress(
                    restFill = { if (selected) PhoneStyle.well else PhoneStyle.surface },
                    pressedFill = { PhoneStyle.well },
                    restStyle = { if (selected) SoftStyle.INSET else SoftStyle.RAISED },
                )
                setOnClickListener { send(CastRemoteActions.SELECT_EPISODE, index = index) }
            }, LinearLayout.LayoutParams(chipWidth, chipHeight).apply {
                rightMargin = dp(PhoneDimen.GAP_XS)
            })
        }
    }

    private fun scrollEpisodesTo(index: Int, count: Int) {
        episodeScroller.post {
            if (!pendingEpisodeScroll) return@post
            if (index < 0 || count <= 0) {
                episodeScroller.scrollTo(0, 0)
                pendingEpisodeScroll = false
                return@post
            }
            val chipWidth = dp(if (landscape) 32 else 36)
            val chipGap = dp(PhoneDimen.GAP_XS)
            val viewport = episodeScroller.width
            if (viewport <= 0) return@post
            val target = index * (chipWidth + chipGap) - (viewport - chipWidth) / 2
            episodeScroller.scrollTo(target.coerceAtLeast(0), 0)
            pendingEpisodeScroll = false
        }
    }

    private fun scrollToCurrentEpisodeIfReady() {
        if (!pageVisible || !pendingEpisodeScroll) return
        val current = remoteState ?: return
        if (!current.active || current.episodeIndex < 0 || current.episodeCount <= 0) return
        scrollEpisodesTo(
            current.episodeIndex.coerceAtMost(current.episodeCount - 1),
            current.episodeCount,
        )
    }

    private fun controlButton(
        kind: PhoneGlyph.Kind,
        description: String,
        click: () -> Unit,
    ): FrameLayout = FrameLayout(context).apply {
        isClickable = true
        isFocusable = true
        contentDescription = description
        applySoft(
            SoftStyle.RAISED,
            PhoneStyle.surface,
            PhoneStyle.RADIUS_PILL,
            PhoneStyle.SOFT_BAND_COMPACT,
        )
        attachSoftPress()
        val iconSize = dp(if (landscape) 10 else 12)
        addView(PhoneGlyph(context, kind).apply {
            tint = PhoneStyle.text
        }, LayoutParams(iconSize, iconSize, Gravity.CENTER))
        setOnClickListener { click() }
    }

    private fun controlParams(large: Boolean = false): LinearLayout.LayoutParams {
        val size = dp(
            if (large) {
                if (landscape) 30 else 36
            } else {
                if (landscape) 24 else 28
            },
        )
        val side = dp(PhoneDimen.GAP_XS)
        return LinearLayout.LayoutParams(size, size).apply {
            leftMargin = side
            rightMargin = side
        }
    }

    private fun setTvTitle(value: String) {
        if (tvTitle.text.toString() == value) return
        tvTitle.text = value
        tvTitle.isSelected = false
        tvTitle.post {
            if (tvTitle.text.toString() == value) tvTitle.isSelected = true
        }
    }

    private fun setPlaybackSettingsEnabled(enabled: Boolean) {
        playbackSettings.isEnabled = enabled
        playbackSettings.alpha = if (enabled) 1f else .45f
        playbackSettings.contentDescription = if (enabled) {
            "播放与弹幕设置"
        } else {
            "播放与弹幕设置，等待电视连接"
        }
    }

    private fun settingRow(
        label: String,
        hint: String,
        onClick: () -> Unit,
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        contentDescription = label
        setPadding(dp(PhoneDimen.GAP_LG), 0, dp(PhoneDimen.GAP_LG), 0)
        applySoft(SoftStyle.RAISED, PhoneStyle.surface, PhoneStyle.RADIUS_PILL, PhoneStyle.SOFT_BAND)
        attachSoftPress()
        addView(TextView(context).apply {
            text = label
            setTextColor(PhoneStyle.text)
            phoneSize(PhoneType.subtitle(landscape))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(TextView(context).apply {
            text = hint
            setTextColor(PhoneStyle.textDim)
            phoneSize(PhoneType.caption(landscape))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        addView(TextView(context).apply {
            text = "›"
            setTextColor(PhoneStyle.textFaint)
            phoneSize(PhoneType.body(landscape))
            setPadding(dp(PhoneDimen.GAP_SM), 0, 0, 0)
        })
        setOnClickListener { onClick() }
    }

    private fun send(action: String, value: Double? = null, index: Int? = null) {
        if (!connectedValue || !PhoneCastRuntime.sendRemoteCommand(action, value, index)) {
            Toast.makeText(context, "电视尚未连接", Toast.LENGTH_SHORT).show()
        }
    }

    private fun previewPosition(value: Int): Long =
        (remoteState?.durationMs ?: 0L) * value.coerceIn(0, 1_000) / 1_000L

    private fun formatTime(value: Long): String {
        val seconds = value.coerceAtLeast(0L) / 1_000L
        return "%02d:%02d".format(seconds / 60, seconds % 60)
    }
}
