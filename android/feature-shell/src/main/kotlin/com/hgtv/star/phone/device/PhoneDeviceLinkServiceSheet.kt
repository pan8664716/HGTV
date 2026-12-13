// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.device

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.hgtv.star.phone.cast.PhoneCastRuntime
import com.hgtv.star.phone.ui.PhoneControls
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneGlyph
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.attachSoftPress
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneType
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.shared.ui.SoftStyle

internal enum class ServiceSheetMode {
    BACKGROUND,
    PAIRED_TVS,
}

/**
 * 设备互联服务抽屉：与播放设置、全站底部浮层共用同一套标题栏、字阶与圆角规范。
 */
internal class PhoneDeviceLinkServiceSheet(
    private val activity: Activity,
) : FrameLayout(activity) {

    private val landscape =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private var visibleMode: ServiceSheetMode? = null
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
    private val maxSheetHeight = (resources.displayMetrics.heightPixels * .62f)
        .toInt()
        .coerceAtMost(dp(com.hgtv.star.core.AppConfig.Ui.Phone.Sheet.LINK_MAX_HEIGHT_DP))
        .coerceAtLeast(dp(com.hgtv.star.core.AppConfig.Ui.Phone.Sheet.LINK_MIN_HEIGHT_DP))
    private val scroll = PhoneBottomSheetScrollView(activity, maxSheetHeight).apply {
        isVerticalScrollBarEnabled = false
        isClickable = true
        clipToPadding = true
        setOnClickListener { }
        addView(panel, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    init {
        visibility = GONE
        setBackgroundColor((PhoneStyle.shadowDark and 0x00FFFFFF) or (0x66 shl 24))
        setOnClickListener { hide() }
        val sheetWidth = if (landscape) {
            minOf(
                resources.displayMetrics.widthPixels - 2 * dp(PhoneDimen.pageInset(true)),
                dp(com.hgtv.star.core.AppConfig.Ui.Phone.Sheet.LINK_MAX_WIDTH_DP),
            )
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

    fun show(mode: ServiceSheetMode) {
        visibleMode = mode
        render(mode)
        showFromBottom(scroll)
    }

    fun refreshIfShowing() {
        visibleMode?.let(::render)
    }

    private fun render(mode: ServiceSheetMode) {
        panel.removeAllViews()
        when (mode) {
            ServiceSheetMode.BACKGROUND -> showBackground()
            ServiceSheetMode.PAIRED_TVS -> showPairedTvs()
        }
    }

    fun hide() {
        visibleMode = null
        hideToBottom(scroll)
    }

    private fun showBackground() {
        panel.addView(
            buildLinkSheetHeader(activity, "后台运行配置", landscape, ::hide),
            activity.matchLinkWidth(),
        )
        val state = PhoneCastRuntime.state.value
        val summaryCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(PhoneDimen.GAP_LG), dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_LG), dp(PhoneDimen.GAP_MD))
            applyDeviceLinkWell(
                fill = PhoneStyle.well,
                radiusDp = PhoneStyle.RADIUS_CARD,
                bandDp = PhoneStyle.SOFT_BAND_COMPACT,
            )
            addView(
                activity.linkText(
                    if (state.mediaActive) {
                        if (state.decryptEnabled) {
                            "解密服务运行中 · ${state.mediaAddress}:${state.mediaPort}"
                        } else {
                            "设备互联服务运行中 · ${state.mediaAddress}:${state.mediaPort}"
                        }
                    } else if (state.mediaError.isNotBlank()) {
                        state.mediaError
                    } else {
                        "解密服务未启动"
                    },
                    PhoneType.body(landscape),
                    if (state.mediaActive) DeviceLinkSuccess else PhoneStyle.textDim,
                    bold = true,
                ),
                activity.matchLinkWidth(),
            )
            addView(
                activity.linkText(
                    "${batteryLabel()} · ${backgroundLabel()}",
                    PhoneType.caption(landscape),
                    PhoneStyle.textDim,
                ),
                activity.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_XS) },
            )
        }
        panel.addView(summaryCard, activity.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_MD) })
        panel.addView(
            PhoneControls.pillButton(activity, "打开自启动设置", landscape) { openAutoStartSettings() },
            activity.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_MD) },
        )
        panel.addView(
            PhoneControls.pillButton(activity, "打开电池设置", landscape) { openBatterySettings() },
            activity.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_SM) },
        )
        panel.addView(
            PhoneControls.pillButton(activity, "打开应用详情", landscape) { openAppDetails() },
            activity.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_SM) },
        )
    }

    private fun showPairedTvs() {
        panel.addView(
            buildLinkSheetHeader(activity, "管理已配对电视", landscape, ::hide),
            activity.matchLinkWidth(),
        )
        val clients = PhoneDeviceLinkRuntime.pairedTvs(activity)
        val linkState = PhoneCastRuntime.state.value
        val selectedId = linkState.connectedClientId.ifBlank { linkState.selectedClientId }
        val connectedId = if (linkState.active) linkState.connectedClientId else ""
        if (clients.isEmpty()) {
            val emptyBox = activity.linkText(
                "还没有已配对的电视",
                PhoneType.body(landscape),
                PhoneStyle.textDim,
                gravity = Gravity.CENTER,
            ).apply {
                setPadding(dp(PhoneDimen.GAP_LG), dp(PhoneDimen.GAP_XL), dp(PhoneDimen.GAP_LG), dp(PhoneDimen.GAP_XL))
                applyDeviceLinkWell(
                    fill = PhoneStyle.well,
                    radiusDp = PhoneStyle.RADIUS_CARD,
                    bandDp = PhoneStyle.SOFT_BAND_COMPACT,
                )
            }
            panel.addView(emptyBox, activity.matchLinkWidth().apply { topMargin = dp(PhoneDimen.GAP_MD) })
            return
        }
        val glyphSize = dp(if (landscape) 12 else 14)
        val wellSize = dp(if (landscape) 26 else 30)
        clients.forEachIndexed { index, endpoint ->
            val selected = endpoint.id == selectedId
            val isConnected = endpoint.id == connectedId
            val row = activity.linkCard(
                radius = PhoneStyle.RADIUS_CARD,
                fill = PhoneStyle.surface,
                band = PhoneStyle.SOFT_BAND,
                padH = PhoneDimen.GAP_MD,
                padV = PhoneDimen.GAP_SM,
            ).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val iconWell = activity.linkWell(
                    radius = PhoneStyle.RADIUS_PILL,
                    band = PhoneStyle.SOFT_BAND_COMPACT,
                ).apply {
                    addView(PhoneGlyph(activity, PhoneGlyph.Kind.TV).apply {
                        tint = if (isConnected) DeviceLinkSuccess else PhoneStyle.textDim
                    }, LayoutParams(glyphSize, glyphSize, Gravity.CENTER))
                }
                addView(iconWell, LinearLayout.LayoutParams(wellSize, wellSize).apply {
                    rightMargin = dp(PhoneDimen.GAP_SM)
                })
                addView(
                    activity.linkText(
                        endpoint.displayName,
                        PhoneType.body(landscape),
                        PhoneStyle.text,
                        bold = isConnected || selected,
                    ).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                val statusPill = activity.linkText(
                    when {
                        isConnected -> "当前连接"
                        selected -> "已选择"
                        else -> "连接"
                    },
                    PhoneType.micro(landscape),
                    if (isConnected || selected) DeviceLinkSuccess else PhoneStyle.accent,
                    bold = true,
                    gravity = Gravity.CENTER,
                ).apply {
                    setPadding(dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_XS), dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_XS))
                    applySoft(
                        if (isConnected || selected) SoftStyle.INSET else SoftStyle.RAISED,
                        if (isConnected || selected) DeviceLinkSuccessSoft else PhoneStyle.surface,
                        PhoneStyle.RADIUS_PILL,
                        PhoneStyle.SOFT_BAND_COMPACT,
                    )
                    if (!isConnected) {
                        attachSoftPress(
                            restFill = { if (selected) DeviceLinkSuccessSoft else PhoneStyle.surface },
                            pressedFill = { PhoneStyle.well },
                            restStyle = { if (selected) SoftStyle.INSET else SoftStyle.RAISED },
                        )
                        setOnClickListener {
                            PhoneDeviceLinkRuntime.connect(activity, endpoint)
                        }
                    }
                }
                addView(statusPill, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { leftMargin = dp(PhoneDimen.GAP_XS) })

                val revokePill = activity.linkText(
                    "撤销",
                    PhoneType.micro(landscape),
                    PhoneStyle.danger,
                    bold = true,
                    gravity = Gravity.CENTER,
                ).apply {
                    setPadding(dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_XS), dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_XS))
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
                    setOnClickListener {
                        PhoneDeviceLinkRuntime.forgetTv(activity, endpoint.id)
                        show(ServiceSheetMode.PAIRED_TVS)
                    }
                }
                addView(revokePill, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { leftMargin = dp(PhoneDimen.GAP_XS) })
            }
            panel.addView(row, activity.matchLinkWidth().apply {
                topMargin = dp(if (index == 0) PhoneDimen.GAP_MD else PhoneDimen.GAP_SM)
            })
        }
    }

    private fun batteryLabel(): String =
        if (batteryUnrestricted()) "电池已设为无限制" else "电池仍可能受限"

    private fun backgroundLabel(): String =
        if (backgroundRestricted()) "系统限制了后台运行" else "系统后台限制未开启"

    private fun batteryUnrestricted(): Boolean {
        if (Build.VERSION.SDK_INT < 23) return true
        val power = activity.getSystemService(PowerManager::class.java) ?: return false
        return power.isIgnoringBatteryOptimizations(activity.packageName)
    }

    private fun backgroundRestricted(): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        val manager = activity.getSystemService(ActivityManager::class.java) ?: return false
        return manager.isBackgroundRestricted
    }

    private fun openAutoStartSettings() {
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
        val components = when {
            manufacturer.contains("xiaomi") || manufacturer.contains("redmi") -> listOf(
                ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity",
                ),
            )
            manufacturer.contains("huawei") || manufacturer.contains("honor") -> listOf(
                ComponentName(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                ),
            )
            manufacturer.contains("oppo") ||
                manufacturer.contains("oneplus") ||
                manufacturer.contains("realme") -> listOf(
                ComponentName(
                    "com.coloros.safecenter",
                    "com.coloros.safecenter.permission.startup.StartupAppListActivity",
                ),
                ComponentName(
                    "com.oplus.safecenter",
                    "com.oplus.safecenter.permission.startup.StartupAppListActivity",
                ),
            )
            manufacturer.contains("vivo") || manufacturer.contains("iqoo") -> listOf(
                ComponentName(
                    "com.vivo.permissionmanager",
                    "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                ),
            )
            else -> emptyList()
        }
        for (component in components) {
            val intent = Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { activity.startActivity(intent) }.isSuccess) return
        }
        openAppDetails()
    }

    private fun openBatterySettings() {
        val action = if (Build.VERSION.SDK_INT >= 23) {
            Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
        } else {
            Settings.ACTION_BATTERY_SAVER_SETTINGS
        }
        if (runCatching {
                activity.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isFailure
        ) {
            openAppDetails()
        }
    }

    private fun openAppDetails() {
        runCatching {
            activity.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${activity.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
