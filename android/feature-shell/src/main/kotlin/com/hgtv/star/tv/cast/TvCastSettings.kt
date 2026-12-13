// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import android.view.View
import android.widget.LinearLayout
import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.shell.R
import com.hgtv.star.tv.device.TvLinkRuntime
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * 电视端设备互联设置。
 *
 * 新方向下电视不再“去连手机”：服务默认开启，手机打开设备互联后选择本电视。
 * 这里只展示服务状态、当前手机、已配对手机和撤销入口。
 */
fun TvMainActivity.showDeviceConnectivitySettings(anchor: View? = null) {
    TvLinkRuntime.ensureStarted(this)
    val statusView = tvText("", 14f, TvStyle.muted)
    val detailView = tvText("", 13f, TvStyle.muted)
    val syncView = tvText("", 13f, TvStyle.muted)
    val pairedHost = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    val dialog = TvDialog(this, "设备互联")
        .message(
            "电视默认开启设备互联服务。手机打开设备互联后，选择本电视即可连接；" +
                "连接后可接受手机遥控、推送到电视观看并同步数据。",
        )
    dialog.content.addView(statusView, LinearLayout.LayoutParams(-1, -2))
    dialog.content.addView(
        detailView,
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(TvStyle.GAP_TIGHT) },
    )
    dialog.content.addView(
        syncView,
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(TvStyle.GAP_TIGHT) },
    )
    dialog.content.addView(
        pairedHost,
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(TvStyle.GAP_TIGHT) },
    )

    var lastPairedKey: String? = null
    var restartButton: DialogItem? = null
    var refresh: (() -> Unit)? = null
    refresh = {
        val state = TvLinkRuntime.state.value
        statusView.text = when {
            state.error.isNotBlank() -> "服务异常：${state.error}"
            state.activePhoneName.isNotBlank() -> "已连接手机：${state.activePhoneName}"
            state.running -> "服务已开启，等待手机连接"
            else -> "服务正在启动"
        }
        val address = if (state.port > 0) {
            "${state.address}:${state.port}"
        } else {
            "同一局域网"
        }
        val mediaLine = when {
            state.mediaError.isNotBlank() -> state.mediaError
            state.media?.decryptEnabled != true -> "手机解密：未连接"
            !state.mediaReady -> "正在连接手机解密服务…"
            else -> "手机解密：开 · " +
                "H264转码：${if (state.media?.h264TranscodeEnabled == true) "开" else "关"}"
        }
        detailView.text = "服务地址：$address\n$mediaLine"
        syncView.text = when {
            state.activePhoneId.isBlank() -> "数据同步：连接手机后可用"
            state.remoteState.syncMessage.isNotBlank() ->
                "数据同步：${state.remoteState.syncMessage}"
            else -> "数据同步：等待手机发起"
        }

        val pairedKey = buildString {
            append(state.activePhoneId)
            state.pairedPhones.forEach {
                append('|').append(it.clientId).append(':').append(it.clientName)
            }
        }
        if (pairedKey != lastPairedKey) {
            lastPairedKey = pairedKey
            pairedHost.removeAllViews()
            if (state.pairedPhones.isEmpty()) {
                pairedHost.addView(
                    tvText("还没有已配对手机", 13f, TvStyle.muted),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(TvStyle.GAP_TIGHT) },
                )
            } else {
                state.pairedPhones.forEachIndexed { index, phone ->
                    pairedHost.addView(
                        DialogItem(
                            this,
                            "${phone.clientName}  ·  撤销配对",
                            iconRes = R.drawable.ic_menu_trash,
                            danger = true,
                            alignStart = true,
                        ) {
                            TvLinkRuntime.revoke(phone.clientId)
                            refresh?.invoke()
                        },
                        LinearLayout.LayoutParams(-1, -2).apply {
                            if (index > 0) topMargin = dp(TvStyle.DIALOG_ITEM_GAP)
                        },
                    )
                }
            }
        }
        if (state.pairedPhones.isNotEmpty()) {
            wirePairedFocus(pairedHost, restartButton)
        }
    }

    restartButton = dialog.button("重新启动服务", tone = ButtonTone.PRIMARY, keepOpen = true) {
        TvLinkRuntime.restart(this)
    }
    if (TvLinkRuntime.state.value.pairedPhones.isNotEmpty()) {
        dialog.button(
            "清除全部配对",
            icon = R.drawable.ic_menu_trash,
            outlined = true,
            keepOpen = true,
        ) {
            TvLinkRuntime.revokeAll()
        }
    }
    dialog.button(UiText.get(com.hgtv.star.shared.R.string.ui_0046), icon = R.drawable.ic_menu_close)
    val job = appScope.launch {
        TvLinkRuntime.state.collect { refresh?.invoke() }
    }
    dialog.setOnDismissExtra { job.cancel() }
    dialog.show(anchor)
    refresh()
}

private fun wirePairedFocus(host: LinearLayout, next: DialogItem?) {
    val count = host.childCount
    if (count == 0) return
    for (index in 0 until count) {
        val item = host.getChildAt(index)
        item.nextFocusUpId = if (index == 0) item.id else host.getChildAt(index - 1).id
        item.nextFocusDownId = if (index == count - 1) {
            next?.id ?: item.id
        } else {
            host.getChildAt(index + 1).id
        }
    }
    next?.nextFocusUpId = host.getChildAt(count - 1).id
}
