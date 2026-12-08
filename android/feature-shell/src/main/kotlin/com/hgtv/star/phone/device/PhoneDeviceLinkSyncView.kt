// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.device

import android.app.Activity
import android.content.res.Configuration
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.hgtv.star.core.cast.CastRemoteActions
import com.hgtv.star.core.cast.CastRemoteState
import com.hgtv.star.phone.cast.PhoneCastRuntime
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneGlyph
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.restyleSoft
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneType
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.shared.architecture.AppRelaunch
import com.hgtv.star.shared.compat.DeviceForm
import com.hgtv.star.shared.feature.lan.LanSyncController
import com.hgtv.star.shared.lan.DeviceSyncMode
import com.hgtv.star.shared.lan.DeviceSyncSelection
import com.hgtv.star.shared.ui.SoftStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class PhoneDeviceLinkSyncView(
    private val activity: Activity,
    private val scope: CoroutineScope,
    library: com.hgtv.star.shared.data.Library,
    private val landscape: Boolean =
        activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
) : ScrollView(activity) {

    private enum class Direction { NONE, PULL, PUSH }

    private val controller = LanSyncController(
        activity,
        library,
        scope,
        targetForm = DeviceForm.ofStored(library.deviceForm) ?: DeviceForm.PHONE,
    )
    private var bottomInsetPx = 0

    private val content = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val deviceCard = activity.linkCard(
        radius = PhoneStyle.RADIUS_CARD,
        fill = PhoneStyle.surface,
        band = PhoneStyle.SOFT_BAND,
        padH = PhoneDimen.GAP_LG,
        padV = if (landscape) PhoneDimen.GAP_SM else 10f,
    )
    private val deviceGlyph = PhoneGlyph(activity, PhoneGlyph.Kind.TV).apply {
        tint = PhoneStyle.textDim
    }
    private val deviceGlyphWell = activity.linkWell(
        radius = PhoneStyle.RADIUS_PILL,
        band = PhoneStyle.SOFT_BAND_COMPACT,
    ).apply {
        val iconSize = dp(if (landscape) 12 else 14)
        addView(deviceGlyph, LayoutParams(iconSize, iconSize, Gravity.CENTER))
    }
    private val deviceName = activity.linkText(
        "未连接设备",
        PhoneType.body(landscape),
        PhoneStyle.text,
        bold = true,
    ).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val deviceDetail = activity.linkText(
        "连接电视后可同步数据",
        PhoneType.micro(landscape),
        PhoneStyle.textDim,
    ).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val deviceBadge = activity.linkText(
        "未连接",
        PhoneType.micro(landscape),
        PhoneStyle.textDim,
        bold = true,
        gravity = Gravity.CENTER,
    ).apply {
        setPadding(
            dp(PhoneDimen.GAP_MD),
            dp(com.hgtv.star.core.AppConfig.Ui.Phone.PAD_3_DP),
            dp(PhoneDimen.GAP_MD),
            dp(com.hgtv.star.core.AppConfig.Ui.Phone.PAD_3_DP),
        )
        applySoft(
            SoftStyle.INSET,
            PhoneStyle.wellDeep,
            PhoneStyle.RADIUS_PILL,
            PhoneStyle.SOFT_BAND_COMPACT,
        )
    }
    private val modeSwitch = PhoneSegmentedSwitch(
        activity,
        listOf(DeviceSyncMode.MERGE, DeviceSyncMode.OVERWRITE),
        DeviceSyncMode.MERGE,
        landscape,
        labelOf = { if (it == DeviceSyncMode.MERGE) "合并模式" else "覆盖模式" },
    ) { chosen ->
        mode = chosen
        renderMode()
    }
    private val rule = activity.linkText(
        "",
        PhoneType.caption(landscape),
        PhoneStyle.textDim,
    ).apply {
        setPadding(dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_SM), dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_SM))
        setLineSpacing(dp(com.hgtv.star.core.AppConfig.Ui.Phone.PAD_2_DP).toFloat(), 1f)
        applyDeviceLinkWell(
            fill = PhoneStyle.well,
            radiusDp = PhoneStyle.RADIUS_CHIP,
            bandDp = PhoneStyle.SOFT_BAND_COMPACT,
        )
    }
    private val statusBanner = activity.linkText(
        "",
        PhoneType.caption(landscape),
        PhoneStyle.textDim,
        gravity = Gravity.CENTER,
    ).apply {
        visibility = View.GONE
        setPadding(dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_SM), dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_SM))
        applyDeviceLinkWell(
            fill = PhoneStyle.well,
            radiusDp = PhoneStyle.RADIUS_CHIP,
            bandDp = PhoneStyle.SOFT_BAND_COMPACT,
        )
    }
    private val selectionCount = activity.linkText(
        "",
        PhoneType.caption(landscape),
        PhoneStyle.accent,
        bold = true,
        gravity = Gravity.END,
    )
    private val pullButton = activity.compactLinkButton(
        "立即同步到手机",
        landscape,
        primary = false,
    ) { startPull() }
    private val pushButton = activity.compactLinkButton(
        "合并到TV端",
        landscape,
        primary = true,
    ) { startPush() }
    private val rows = linkedMapOf<String, PhoneCheckRow>()
    private val stateJob: Job
    private var mode = DeviceSyncMode.MERGE
    private var direction = Direction.NONE
    private var busy = false
    private var peerLoaded = false
    private var applyStarted = false
    private var pushRequested = false
    private var connected = false
    private var remote: CastRemoteState? = null

    init {
        isVerticalScrollBarEnabled = false
        clipChildren = true
        clipToPadding = true
        addView(content, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        if (landscape) buildLandscapeContent() else buildPortraitContent()
        applyPaddingForInsets()
        renderMode()
        refreshEnabled()
        stateJob = scope.launch {
            controller.state.collect(::renderController)
        }
    }

    fun applyBottomInset(bottomPx: Int) {
        if (bottomInsetPx == bottomPx) return
        bottomInsetPx = bottomPx
        applyPaddingForInsets()
    }

    private fun applyPaddingForInsets() {
        val insetH = dp(PhoneDimen.pageInset(landscape))
        val navClearance = if (landscape) dp(PhoneDimen.GAP_LG) else dp(com.hgtv.star.core.AppConfig.Ui.Phone.BOTTOM_CLEARANCE_DP) + bottomInsetPx
        content.setPadding(
            insetH,
            dp(PhoneDimen.GAP_SM),
            insetH,
            navClearance,
        )
    }

    fun update(state: PhoneCastRuntime.State, remote: CastRemoteState?) {
        connected = state.active && (state.connectedClients > 0 || remote != null)
        this.remote = remote
        deviceName.text = if (connected) {
            PhoneCastRuntime.connectedTvName(activity, state)
        } else {
            "未连接设备"
        }
        deviceDetail.text = when {
            !state.active -> "先开启设备互联服务"
            !connected -> "等待电视连接"
            state.address.isNotBlank() && state.port > 0 -> "已连接 · ${state.address}:${state.port}"
            state.address.isNotBlank() -> "IP：${state.address}"
            else -> "同一局域网在线"
        }
        deviceBadge.text = if (connected) "已连接" else "未连接"
        deviceBadge.setTextColor(if (connected) DeviceLinkSuccess else PhoneStyle.textDim)
        deviceBadge.restyleSoft(
            fill = if (connected) DeviceLinkSuccessSoft else PhoneStyle.wellDeep,
        )
        deviceGlyph.tint = if (connected) DeviceLinkSuccess else PhoneStyle.textDim
        refreshEnabled()
        if (direction == Direction.PUSH) renderPushRemote(remote)
    }

    fun dispose() {
        stateJob.cancel()
        controller.reset()
    }

    private fun buildPortraitContent() {
        buildDeviceCard(content)
        buildSelectionCard(content, dp(PhoneDimen.GAP_MD))
        buildActions(content, dp(PhoneDimen.GAP_MD))
    }

    private fun buildLandscapeContent() {
        val columns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            clipChildren = false
            clipToPadding = false
        }
        val primary = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val secondary = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        buildDeviceCard(primary)
        buildSelectionCard(primary, dp(PhoneDimen.GAP_MD))
        buildActions(secondary, 0)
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
        content.addView(columns, activity.matchLinkWidth())
    }

    private fun buildDeviceCard(target: LinearLayout) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val iconSize = dp(if (landscape) com.hgtv.star.core.AppConfig.Ui.Phone.Account.LINK_CHIP_ROW_DP else 30)
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(deviceName, activity.matchLinkWidth())
            addView(deviceDetail, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(com.hgtv.star.core.AppConfig.Ui.Phone.PAD_2_DP) })
        }
        row.addView(
            deviceGlyphWell,
            LinearLayout.LayoutParams(iconSize, iconSize).apply { rightMargin = dp(PhoneDimen.GAP_SM) },
        )
        row.addView(
            column,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        row.addView(
            deviceBadge,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { leftMargin = dp(PhoneDimen.GAP_SM) },
        )
        deviceCard.addView(row, activity.matchLinkWidth())

        val modeTitle = activity.linkText(
            "同步方式",
            PhoneType.micro(landscape),
            PhoneStyle.textDim,
            bold = true,
        )
        deviceCard.addView(modeTitle, activity.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_MD) })
        deviceCard.addView(modeSwitch, activity.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_XS) })
        deviceCard.addView(rule, activity.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_SM) })
        target.addView(deviceCard, activity.matchLinkWidth())
    }

    private fun buildSelectionCard(target: LinearLayout, topSpacing: Int) {
        val card = activity.linkCard(
            radius = PhoneStyle.RADIUS_CARD,
            fill = PhoneStyle.surface,
            band = PhoneStyle.SOFT_BAND,
            padH = PhoneDimen.GAP_LG,
            padV = if (landscape) PhoneDimen.GAP_SM else 10f,
        )
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                activity.linkText("同步内容", PhoneType.body(landscape), PhoneStyle.text, true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(selectionCount)
        }
        card.addView(header, activity.matchLinkWidth())

        val defaults = setOf(
            "history", "favorites", "later",
            "playback", "danmaku", "appearance", "recommend",
        )
        val options = listOf(
            "login" to "登录信息",
            "device" to "设备身份",
            "history" to "历史与进度",
            "favorites" to "收藏 / 追剧",
            "later" to "稍后观看",
            "watched" to "已看完标记",
            "searches" to "搜索历史",
            "hidden" to "隐藏内容",
            "playback" to "播放设置",
            "danmaku" to "弹幕设置",
            "appearance" to "外观导航",
            "recommend" to "推荐偏好",
        )
        val columns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(PhoneDimen.GAP_SM), 0, 0)
        }
        val left = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val right = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val tileHeight = dp(if (landscape) 24 else 28)
        options.forEachIndexed { index, (key, label) ->
            val row = PhoneCheckRow(activity, label, key in defaults, landscape) {
                refreshSelectionCount()
                refreshEnabled()
            }
            rows[key] = row
            val column = if (index % 2 == 0) left else right
            column.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    tileHeight,
                ).apply {
                    if (column.childCount > 0) topMargin = dp(PhoneDimen.GAP_XS)
                },
            )
        }
        columns.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        columns.addView(
            right,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(PhoneDimen.GAP_SM)
            },
        )
        card.addView(columns, activity.matchLinkWidth())
        refreshSelectionCount()
        target.addView(card, activity.matchLinkWidth().apply { topMargin = topSpacing })
    }

    private fun buildActions(target: LinearLayout, firstTopMargin: Int) {
        target.addView(
            actionCard(
                PhoneGlyph.Kind.ARROW_DOWN,
                "拉取 TV 端数据",
                "把电视端记录与设置同步到手机",
                pullButton,
            ),
            activity.matchLinkWidth().apply { topMargin = firstTopMargin },
        )
        target.addView(
            actionCard(
                PhoneGlyph.Kind.ARROW_UP,
                "推送数据到 TV 端",
                "把手机端记录与设置同步到电视",
                pushButton,
            ),
            activity.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_SM) },
        )
        target.addView(statusBanner, activity.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_SM) })
    }

    private fun actionCard(
        iconKind: PhoneGlyph.Kind,
        title: String,
        subtitle: String,
        button: TextView,
    ): LinearLayout {
        val card = activity.linkCard(
            radius = PhoneStyle.RADIUS_CARD,
            fill = PhoneStyle.surface,
            band = PhoneStyle.SOFT_BAND,
            padH = PhoneDimen.GAP_LG,
            padV = if (landscape) PhoneDimen.GAP_SM else 10f,
        )
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val iconSize = dp(if (landscape) 24 else 28)
        val glyphSize = dp(if (landscape) 12 else 14)
        val icon = activity.linkWell(
            radius = PhoneStyle.RADIUS_CHIP,
            band = PhoneStyle.SOFT_BAND_COMPACT,
        ).apply {
            addView(
                PhoneGlyph(activity, iconKind).apply { tint = PhoneStyle.accent },
                LayoutParams(glyphSize, glyphSize, Gravity.CENTER),
            )
        }
        val text = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(activity.linkText(title, PhoneType.body(landscape), PhoneStyle.text, true))
            addView(activity.linkText(subtitle, PhoneType.micro(landscape), PhoneStyle.textDim).apply {
                setPadding(0, dp(com.hgtv.star.core.AppConfig.Ui.Phone.PAD_2_DP), 0, 0)
            })
        }
        header.addView(
            icon,
            LinearLayout.LayoutParams(iconSize, iconSize).apply { rightMargin = dp(PhoneDimen.GAP_SM) },
        )
        header.addView(
            text,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        card.addView(header, activity.matchLinkWidth())
        card.addView(button, activity.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_SM) })
        return card
    }

    private fun renderMode() {
        modeSwitch.setSelected(mode)
        rule.text = if (mode == DeviceSyncMode.MERGE) {
            "合并：保留进度更高的记录，收藏与历史列表取并集；设备类型始终保留本机"
        } else {
            "覆盖：用来源端完整替换当前勾选的数据；设备类型始终保留本机"
        }
        pushButton.text = if (mode == DeviceSyncMode.MERGE) "合并到TV端" else "覆盖TV端数据"
    }

    private fun setStatus(text: String, tone: Int = PhoneStyle.textDim) {
        if (text.isBlank()) {
            statusBanner.text = ""
            statusBanner.visibility = View.GONE
            return
        }
        statusBanner.text = text
        statusBanner.setTextColor(tone)
        statusBanner.visibility = View.VISIBLE
    }

    private fun selection(): DeviceSyncSelection = DeviceSyncSelection(
        login = rows["login"]?.checked == true,
        device = rows["device"]?.checked == true,
        history = rows["history"]?.checked == true,
        favorites = rows["favorites"]?.checked == true,
        later = rows["later"]?.checked == true,
        watched = rows["watched"]?.checked == true,
        searches = rows["searches"]?.checked == true,
        hidden = rows["hidden"]?.checked == true,
        playbackSettings = rows["playback"]?.checked == true,
        danmakuSettings = rows["danmaku"]?.checked == true,
        appearanceSettings = rows["appearance"]?.checked == true,
        recommendSettings = rows["recommend"]?.checked == true,
    )

    private fun startPull() {
        if (!connected || busy) return
        val selected = selection()
        if (!selected.hasAny) {
            setStatus("请至少选择一项同步内容", PhoneStyle.danger)
            return
        }
        resetOperation()
        direction = Direction.PULL
        busy = true
        setStatus("正在查找电视同步服务")
        refreshEnabled()
        controller.startReceiver()
    }

    private fun startPush() {
        if (!connected || busy) return
        val selected = selection()
        if (!selected.hasAny) {
            setStatus("请至少选择一项同步内容", PhoneStyle.danger)
            return
        }
        resetOperation()
        direction = Direction.PUSH
        busy = true
        pushRequested = false
        setStatus("正在准备手机数据")
        refreshEnabled()
        controller.startSource()
    }

    private fun renderController(state: LanSyncController.State) {
        when (direction) {
            Direction.PULL -> renderPull(state)
            Direction.PUSH -> renderPushSource(state)
            Direction.NONE -> Unit
        }
    }

    private fun renderPull(state: LanSyncController.State) {
        when (state.step) {
            LanSyncController.Step.DISCOVERING -> {
                setStatus(state.message.ifBlank { "正在查找电视同步服务" })
            }
            LanSyncController.Step.PEERS -> {
                if (peerLoaded) return
                peerLoaded = true
                val tvName = PhoneCastRuntime.connectedTvName(activity)
                val peer = state.peers.firstOrNull {
                    tvName.isNotBlank() && it.displayName.equals(tvName, ignoreCase = true)
                } ?: state.peers.firstOrNull()
                if (peer == null) {
                    fail("没有找到电视同步服务")
                } else {
                    setStatus("正在读取电视数据")
                    controller.loadPeer(peer)
                }
            }
            LanSyncController.Step.READY_TO_APPLY -> {
                if (applyStarted) return
                applyStarted = true
                setStatus(if (mode == DeviceSyncMode.MERGE) "正在合并电视数据" else "正在覆盖所选数据")
                controller.apply(selection(), mode) { saved ->
                    if (!saved) setStatus("部分数据未能写入，请重试", PhoneStyle.danger)
                }
            }
            LanSyncController.Step.APPLYING -> {
                setStatus(state.message.ifBlank { "正在写入同步数据" })
            }
            LanSyncController.Step.DONE -> {
                busy = false
                direction = Direction.NONE
                setStatus("同步完成", DeviceLinkSuccess)
                refreshEnabled()
                val selected = selection()
                if (selected.login || selected.device) {
                    activity.window.decorView.postDelayed({
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            AppRelaunch.relaunchAndExit(activity)
                        }
                    }, 800L)
                } else {
                    controller.reset()
                }
            }
            LanSyncController.Step.ERROR -> fail(state.error.ifBlank { "同步失败" })
            else -> Unit
        }
    }

    private fun renderPushSource(state: LanSyncController.State) {
        when (state.step) {
            LanSyncController.Step.SERVING -> {
                if (pushRequested) return
                pushRequested = true
                val selected = selection()
                val sent = PhoneCastRuntime.sendRemoteCommand(
                    CastRemoteActions.SYNC_PULL,
                    selected.mask.toDouble(),
                    mode.ordinal,
                )
                if (sent) setStatus("已通知电视开始同步")
                else fail("电视连接已中断")
            }
            LanSyncController.Step.ERROR -> fail(state.error.ifBlank { "无法准备手机同步数据" })
            else -> Unit
        }
    }

    private fun renderPushRemote(remote: CastRemoteState?) {
        if (direction != Direction.PUSH || remote == null) return
        when (remote.syncStatus) {
            "discovering" -> setStatus(remote.syncMessage.ifBlank { "电视正在连接手机" })
            "loading" -> setStatus(remote.syncMessage.ifBlank { "电视正在读取手机数据" })
            "applying" -> setStatus(remote.syncMessage.ifBlank { "电视正在应用同步数据" })
            "done" -> {
                busy = false
                direction = Direction.NONE
                setStatus(remote.syncMessage.ifBlank { "同步完成" }, DeviceLinkSuccess)
                controller.reset()
                refreshEnabled()
            }
            "error" -> fail(remote.syncMessage.ifBlank { "同步失败" })
        }
    }

    private fun fail(message: String) {
        busy = false
        direction = Direction.NONE
        setStatus(message, PhoneStyle.danger)
        controller.reset()
        refreshEnabled()
    }

    private fun resetOperation() {
        controller.reset()
        peerLoaded = false
        applyStarted = false
        pushRequested = false
        setStatus("")
    }

    private fun refreshEnabled() {
        val canRun = connected && !busy
        pullButton.isEnabled = canRun
        pushButton.isEnabled = canRun
        pullButton.alpha = if (canRun) 1f else .48f
        pushButton.alpha = if (canRun) 1f else .48f
    }

    private fun refreshSelectionCount() {
        selectionCount.text = "已选 ${rows.values.count { it.checked }} / ${rows.size} 项"
    }
}
