// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.hgtv.star.shared.cast.CastClient
import com.hgtv.star.shared.cast.CastDiscoverySession
import com.hgtv.star.shared.cast.CastEndpoint
import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.shell.R
import com.hgtv.star.tv.device.TvDeviceSyncBridge

fun TvMainActivity.showDeviceConnectivitySettings(anchor: View? = null) {
    val client = CastClient(this)
    val endpoint = client.endpoint()
    val lastError = client.lastConnectionError()
    val autoConnect = !client.isEnabled() && lastError.isBlank()
    if (autoConnect) client.setEnabled(true)
    var discovery: CastDiscoverySession? = null
    val status = tvDeviceLinkStatus(client, endpoint, lastError)
    val phoneLinkLabel = when {
        lastError.isNotBlank() -> "重试设备互联"
        client.isEnabled() && endpoint != null && client.paired() ->
            "已连接：${endpoint.displayName.ifBlank { endpoint.host }}"
        client.isEnabled() && endpoint != null -> "设备互联 · 等待配对"
        client.isEnabled() -> "设备互联 · 正在连接"
        else -> "开启设备互联"
    }
    val sync = TvDeviceSyncBridge.snapshot()
    val statusView = tvText(status, 14f, TvStyle.muted)
    val peerHost = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    val syncView = tvText(
        when {
            sync.message.isNotBlank() -> "数据同步：${sync.message}"
            endpoint != null -> "数据同步：等待手机发起"
            else -> "数据同步：连接手机后可用"
        },
        13f,
        TvStyle.muted,
    )
    val dialog = TvDialog(this, "设备互联")
        .message(
            "电视通过 mDNS 发现同一 Wi-Fi 内的手机。连接后可接受手机遥控、推送到电视观看并同步数据；" +
                "播放方式由手机端“手机解密”和“H264转码”开关控制。",
        )
    dialog.content.addView(statusView, LinearLayout.LayoutParams(-1, -2))
    dialog.content.addView(syncView, LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = dp(TvStyle.GAP_TIGHT)
    })
    dialog.content.addView(peerHost, LinearLayout.LayoutParams(-1, -2))

    var connectButton: DialogItem? = null
    connectButton = dialog.button(
        phoneLinkLabel,
        tone = if (client.isEnabled()) ButtonTone.DANGER else ButtonTone.PRIMARY,
        keepOpen = true,
    ) {
        val currentError = client.lastConnectionError()
        if (client.isEnabled() && currentError.isNotBlank()) {
            client.clearLastConnectionError()
            connectButton?.text = "设备互联 · 正在连接"
            clearCastPeerOptions(peerHost, connectButton)
            val retryEndpoint = client.endpoint()
            if (retryEndpoint != null) {
                connectCastEndpoint(retryEndpoint, statusView, connectButton, peerHost)
            } else {
                discovery = discoverCastPhones(
                    statusView = statusView,
                    peerHost = peerHost,
                    connectButton = connectButton,
                    onPeer = { target ->
                        connectCastEndpoint(target, statusView, connectButton, peerHost)
                    },
                    onOptionsReady = { dialog.focusFirstContent() },
                )
            }
        } else if (client.isEnabled()) {
            TvCastRuntime.close(this)
            TvDeviceSyncBridge.stop(this)
            io.execute { CastClient(this).disconnect() }
            client.setEnabled(false)
            client.clearLastConnectionError()
            statusView.text = "设备互联已关闭，电视使用官方直连播放"
            connectButton?.text = "开启设备互联"
        } else {
            client.setEnabled(true)
            client.clearLastConnectionError()
            connectButton?.text = "设备互联 · 正在连接"
            val last = client.endpoint()
            clearCastPeerOptions(peerHost, connectButton)
            if (last != null) {
                connectCastEndpoint(last, statusView, connectButton, peerHost)
            } else {
                discovery = discoverCastPhones(
                    statusView = statusView,
                    peerHost = peerHost,
                    connectButton = connectButton,
                    onPeer = { target ->
                        connectCastEndpoint(target, statusView, connectButton, peerHost)
                    },
                    onOptionsReady = { dialog.focusFirstContent() },
                )
            }
        }
    }

    if (endpoint != null) {
        dialog.button(
            "删除设备连接",
            icon = R.drawable.ic_menu_trash,
            outlined = true,
            keepOpen = true,
        ) {
            TvCastRuntime.close(this)
            TvRemoteSync.stop(this)
            TvDeviceSyncBridge.stop(this)
            io.execute {
                val deleted = CastClient(this)
                deleted.disconnect()
                deleted.clearConnection()
                main.post {
                    if (isDestroyed) return@post
                    TvCastRuntime.markOffline()
                    dialog.dismiss()
                    tvTools.toast("设备连接已删除")
                }
            }
        }
    }
    dialog.button(UiText.get(com.hgtv.star.shared.R.string.ui_0046), icon = R.drawable.ic_menu_close)
    dialog.setOnDismissExtra {
        discovery?.close()
        if (!client.paired()) client.setEnabled(false)
    }
    dialog.show(anchor)

    if (autoConnect) {
        if (endpoint != null) {
            connectCastEndpoint(endpoint, statusView, connectButton, peerHost)
        } else {
            discovery = discoverCastPhones(
                statusView = statusView,
                peerHost = peerHost,
                connectButton = connectButton,
                onPeer = { target ->
                    connectCastEndpoint(target, statusView, connectButton, peerHost)
                },
                onOptionsReady = { dialog.focusFirstContent() },
            )
        }
        return
    }

    if (client.isEnabled() && endpoint != null && client.paired() && lastError.isBlank()) {
        io.execute {
            val probeResult = runCatching { CastClient(this).probe(endpoint) }.getOrNull()
            if (probeResult != null) {
                TvCastRuntime.markOnline(endpoint)
                CastClient(this).clearLastConnectionError()
            } else {
                TvCastRuntime.markOffline()
                CastClient(this).setLastConnectionError("手机服务不可达")
            }
            main.post {
                if (isDestroyed) return@post
                if (probeResult != null) TvCastRuntime.applyPhoneMode(this, probeResult)
                connectButton?.text = if (probeResult != null) {
                    "已连接：${endpoint.displayName.ifBlank { endpoint.host }}"
                } else {
                    "重试设备互联"
                }
                statusView.text = if (probeResult != null) {
                    "已连接：${endpoint.displayName}\n${endpoint.host}:${endpoint.port}\n" +
                        "手机解密：${if (probeResult.decryptEnabled) "开" else "关"} · " +
                        "H264转码：${if (probeResult.h264TranscodeEnabled) "开" else "关"}"
                } else {
                    "连接失败：手机服务不可达\n${endpoint.displayName}\n${endpoint.host}:${endpoint.port}"
                }
            }
        }
    }
}

private fun TvMainActivity.tvDeviceLinkStatus(
    client: CastClient,
    endpoint: CastEndpoint?,
    lastError: String,
): String {
    if (lastError.isNotBlank()) {
        val target = endpoint?.let { "\n目标：${it.displayName}" }.orEmpty()
        return "连接失败：$lastError$target"
    }
    return when {
        !client.isEnabled() -> "当前关闭，电视使用官方直连播放"
        endpoint == null -> "尚未连接手机"
        !client.paired() -> "已选择 ${endpoint.displayName}，还没有完成配对"
        else -> TvCastRuntime.status(this)
    }
}

private fun TvMainActivity.discoverCastPhones(
    statusView: TextView,
    peerHost: LinearLayout,
    connectButton: DialogItem?,
    onPeer: (CastEndpoint) -> Unit,
    onOptionsReady: () -> Unit,
): CastDiscoverySession {
    statusView.text = "正在通过 mDNS 查找同一 Wi-Fi 内的手机…"
    clearCastPeerOptions(peerHost, connectButton)
    var peersShown = false
    var discovery: CastDiscoverySession? = null
    discovery = CastClient(this).discover(
        windowMs = 6_000L,
        onPeers = { peers ->
            if (peersShown || peers.isEmpty() || isDestroyed) return@discover
            peersShown = true
            discovery?.close()
            statusView.text = "发现以下手机，请选择要连接的设备"
            renderCastPeerOptions(peerHost, peers, connectButton) { target ->
                onPeer(target)
            }
            onOptionsReady()
        },
        onError = { message ->
            if (!isDestroyed) {
                statusView.text = "连接失败：$message"
                CastClient(this).setEnabled(false)
                CastClient(this).setLastConnectionError(message)
                connectButton?.text = "重试设备互联"
            }
        },
    )
    main.postDelayed({
        if (!peersShown && !isDestroyed) {
            val message = "没有发现手机。请检查手机服务、Wi-Fi 和路由器隔离设置。"
            statusView.text = "连接失败：$message"
            discovery?.close()
            CastClient(this).setLastConnectionError(message)
            CastClient(this).setEnabled(false)
            connectButton?.text = "重试设备互联"
        }
    }, 6_200L)
    return discovery
}

private fun castPeerKey(endpoint: CastEndpoint): String =
    endpoint.id.ifBlank { "${endpoint.host}:${endpoint.port}" }

private fun focusCastPeerOption(
    host: LinearLayout,
    endpoint: CastEndpoint,
) {
    val target = (0 until host.childCount)
        .mapNotNull { host.getChildAt(it) }
        .firstOrNull { it.tag == castPeerKey(endpoint) }
    target?.post { target.requestFocus() }
}

private fun clearCastPeerOptions(
    host: LinearLayout,
    connectButton: DialogItem?,
) {
    host.removeAllViews()
    connectButton?.let { it.nextFocusUpId = it.id }
}

private fun wireCastPeerFocus(
    host: LinearLayout,
    connectButton: DialogItem?,
) {
    val count = host.childCount
    if (count == 0) {
        clearCastPeerOptions(host, connectButton)
        return
    }
    for (index in 0 until count) {
        val item = host.getChildAt(index)
        item.nextFocusUpId = if (index == 0) item.id else host.getChildAt(index - 1).id
        item.nextFocusDownId = if (index == count - 1) {
            connectButton?.id ?: item.id
        } else {
            host.getChildAt(index + 1).id
        }
        if (index == count - 1 && connectButton != null) {
            item.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN &&
                    keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                ) {
                    connectButton.requestFocus()
                    true
                } else {
                    false
                }
            }
        }
    }
    connectButton?.nextFocusUpId = host.getChildAt(count - 1).id
}

private fun TvMainActivity.renderCastPeerOptions(
    host: LinearLayout,
    peers: List<CastEndpoint>,
    connectButton: DialogItem?,
    onPeer: (CastEndpoint) -> Unit,
) {
    clearCastPeerOptions(host, connectButton)
    peers.forEachIndexed { index, endpoint ->
        host.addView(
            DialogItem(
                this,
                "${endpoint.displayName}  ·  ${endpoint.host}:${endpoint.port}",
                alignStart = false,
                action = { onPeer(endpoint) },
            ).apply {
                tag = castPeerKey(endpoint)
                contentDescription =
                    "${endpoint.displayName}，${endpoint.host}，端口 ${endpoint.port}"
            },
            LinearLayout.LayoutParams(-1, -2).apply {
                if (index > 0) topMargin = dp(TvStyle.DIALOG_ITEM_GAP)
            },
        )
    }
    wireCastPeerFocus(host, connectButton)
}

private fun TvMainActivity.connectCastEndpoint(
    endpoint: CastEndpoint,
    statusView: TextView,
    connectButton: DialogItem?,
    peerHost: LinearLayout,
) {
    statusView.text = "正在连接 ${endpoint.displayName}…"
    connectButton?.text = "设备互联 · 正在连接"
    io.execute {
        val result = runCatching {
            val client = CastClient(this)
            val mode = client.probe(endpoint)
            client.pair(endpoint)
            client.setEnabled(true)
            mode
        }
        result.onSuccess { mode ->
            main.post {
                if (isDestroyed) return@post
                CastClient(this).clearLastConnectionError()
                TvCastRuntime.markOnline(endpoint)
                TvCastRuntime.applyPhoneMode(this, mode)
                statusView.text = "已连接：${endpoint.displayName}\n${endpoint.host}:${endpoint.port}\n" +
                    "手机解密：${if (mode.decryptEnabled) "开" else "关"} · " +
                    "H264转码：${if (mode.h264TranscodeEnabled) "开" else "关"}"
                clearCastPeerOptions(peerHost, connectButton)
                connectButton?.text = "已连接：${endpoint.displayName.ifBlank { endpoint.host }}"
                connectButton?.requestFocus()
            }
        }
        result.onFailure { problem ->
            main.post {
                if (isDestroyed) return@post
                val message = problem.message.orEmpty().ifBlank { "请确认手机设备互联服务正在运行" }
                TvRemoteSync.stop(this)
                CastClient(this).setEnabled(false)
                CastClient(this).setLastConnectionError(message)
                TvCastRuntime.markOffline()
                statusView.text = "连接失败：$message\n目标：${endpoint.displayName}"
                connectButton?.text = "重试设备互联"
                focusCastPeerOption(peerHost, endpoint)
            }
        }
    }
}
