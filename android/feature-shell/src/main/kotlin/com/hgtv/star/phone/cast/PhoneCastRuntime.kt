// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.cast

import android.content.Context
import android.content.Intent
import android.os.Build
import com.hgtv.star.core.cast.CastRemoteState
import com.hgtv.star.core.cast.PhoneCastServer
import com.hgtv.star.phone.device.PhoneDeviceLinkRuntime
import com.hgtv.star.shared.cast.CastEndpoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 手机解密投屏的进程级状态。
 *
 * 服务在后台运行，设置页只通过这个状态渲染“运行中 / 地址 / 会话数 / 停止服务”，
 * 不在 Activity 里持有 socket 或官方播放对象。
 *
 * 设备互联方向：手机是客户端，电视是服务端。这里同时保存手机与电视链路的状态
 * （[State.active] / [State.tvs] / [State.address]）和手机解密媒体服务的状态
 * （[State.mediaActive] / [State.mediaAddress]）。遥控指令由
 * [PhoneDeviceLinkRuntime] 直接 POST 给电视，媒体地址通过 `/v1/media` 上报。
 */
object PhoneCastRuntime {
    data class State(
        /** 已连接到电视（设备互联链路）。 */
        val active: Boolean = false,
        /** 正在连接电视。 */
        val starting: Boolean = false,
        /** 正在查找电视。 */
        val discovering: Boolean = false,
        /** 正在建立与选中电视的连接。 */
        val connecting: Boolean = false,
        /** 当前发现到的电视。 */
        val tvs: List<CastEndpoint> = emptyList(),
        /** 已连接电视的地址。 */
        val address: String = "",
        val port: Int = 0,
        val connectedClients: Int = 0,
        val connectedClientName: String = "",
        val connectedClientId: String = "",
        val selectedClientId: String = "",
        val error: String = "",
        val decryptEnabled: Boolean = false,
        val h264TranscodeEnabled: Boolean = false,
        /** 手机解密媒体服务是否在运行。 */
        val mediaActive: Boolean = false,
        val mediaStarting: Boolean = false,
        val mediaAddress: String = "",
        val mediaPort: Int = 0,
        val mediaError: String = "",
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val _remoteState = MutableStateFlow<CastRemoteState?>(null)
    val remoteState: StateFlow<CastRemoteState?> = _remoteState.asStateFlow()
    @Volatile private var activeServer: PhoneCastServer? = null
    @Volatile internal var remoteListener: ((CastRemoteState?) -> Unit)? = null
    @Volatile internal var userStopped = false
    data class PairedClient(val clientId: String, val clientName: String, val tokenHash: String)

    fun start(context: Context) {
        val app = context.applicationContext
        PhoneDeviceLinkRuntime.attach(app)
        userStopped = false
        _state.update { it.copy(mediaStarting = true, mediaError = "") }
        val intent = Intent(app, PhoneCastService::class.java).setAction(PhoneCastService.ACTION_START)
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(intent)
            else app.startService(intent)
        }.onFailure {
            _state.update {
                it.copy(
                    mediaStarting = false,
                    mediaError = "无法启动手机解密服务",
                )
            }
        }
    }

    fun stop(context: Context) {
        val app = context.applicationContext
        userStopped = true
        runCatching { app.stopService(Intent(app, PhoneCastService::class.java)) }
        _state.update {
            it.copy(
                mediaActive = false,
                mediaStarting = false,
                mediaAddress = "",
                mediaPort = 0,
                mediaError = "",
            )
        }
    }

    /**
     * 用当前偏好重建服务端 transcoder。
     *
     * 不能在原 `PhoneCastServer` 上原地切换：H.264 开关决定的是服务端是否持有
     * `HlsCastTranscoder`，已经建立的 HLS 会话和播放列表也必须一起作废。
     */
    fun reload(context: Context) {
        val app = context.applicationContext
        if (!_state.value.mediaActive && !_state.value.mediaStarting) return
        // 先让电视看到媒体服务下线，重载完成后再重新上报地址与能力。
        // 否则 H264 开关切换时端口/转码器变了，电视可能拿着旧会话不重连。
        _state.update {
            it.copy(
                mediaActive = false,
                mediaStarting = true,
                mediaError = "",
            )
        }
        val intent = Intent(app, PhoneCastService::class.java).setAction(PhoneCastService.ACTION_RELOAD)
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(intent)
            else app.startService(intent)
        }.onFailure {
            _state.update {
                it.copy(
                    mediaStarting = false,
                    mediaError = "无法重载手机解密服务",
                )
            }
        }
    }

    internal fun publish(
        address: String,
        server: PhoneCastServer?,
        error: String = "",
    ) {
        activeServer = server
        if (server == null) _remoteState.value = null
        _state.update {
            it.copy(
                mediaActive = server != null,
                mediaStarting = false,
                mediaAddress = address,
                mediaPort = server?.port ?: 0,
                mediaError = error,
            )
        }
    }

    /** 手机端设备互联链路状态（发现 / 选择 / 连接电视）。 */
    internal fun updateLink(block: (State) -> State) {
        _state.update(block)
    }

    internal fun publishRemote(state: CastRemoteState?) {
        _remoteState.value = state
        remoteListener?.invoke(state)
    }

    fun sendRemoteCommand(
        action: String,
        value: Double? = null,
        index: Int? = null,
        seriesId: String? = null,
        title: String? = null,
    ): Boolean = PhoneDeviceLinkRuntime.sendCommand(
        action = action,
        value = value,
        index = index,
        seriesId = seriesId,
        title = title,
    )

    fun pairedClients(context: Context): List<PairedClient> =
        PhoneCastAuthStore(context).clients()

    /**
     * 当前连接电视的显示名。
     *
     * 实时回传名优先；状态里暂缺名称时，依次用当前连接 ID、选中 ID 和已配对列表补齐。
     */
    fun connectedTvName(context: Context, state: State = _state.value): String {
        val liveName = state.connectedClientName.trim()
        if (liveName.isNotBlank()) return liveName
        val paired = pairedClients(context)
        if (paired.isEmpty()) return "未知电视"
        val ids = listOf(
            state.connectedClientId,
            state.selectedClientId,
        )
        ids.asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .mapNotNull { id ->
                paired.firstOrNull { it.clientId == id }
                    ?.clientName
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
            }
            .firstOrNull()
            ?.let { return it }
        return paired.singleOrNull()
            ?.clientName
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: liveName.takeIf { it.isNotBlank() }
            ?: "未知电视"
    }

    fun revokeClient(context: Context, tokenHash: String) {
        PhoneCastAuthStore(context).revokeTokenHash(tokenHash)
    }

    fun phoneDecryptEnabled(context: Context): Boolean =
        _state.value.decryptEnabled

    fun setPhoneDecryptEnabled(context: Context, enabled: Boolean) {
        var shouldReload = false
        _state.update { current ->
            val next = if (enabled) {
                current.copy(decryptEnabled = true)
            } else {
                current.copy(decryptEnabled = false, h264TranscodeEnabled = false)
            }
            if (next == current) return@update current
            shouldReload = current.mediaActive || current.mediaStarting
            next
        }
        if (shouldReload) reload(context)
    }

    fun h264TranscodeEnabled(context: Context): Boolean =
        _state.value.decryptEnabled && _state.value.h264TranscodeEnabled

    fun setH264TranscodeEnabled(context: Context, enabled: Boolean) {
        var shouldReload = false
        _state.update { current ->
            val next = if (enabled) {
                current.copy(decryptEnabled = true, h264TranscodeEnabled = true)
            } else {
                current.copy(h264TranscodeEnabled = false)
            }
            if (next == current) return@update current
            shouldReload = current.mediaActive || current.mediaStarting
            next
        }
        if (shouldReload) reload(context)
    }
}
