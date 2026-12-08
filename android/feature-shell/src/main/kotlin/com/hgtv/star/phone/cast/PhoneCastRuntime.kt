// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.cast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import com.hgtv.star.core.cast.CastClientConflict
import com.hgtv.star.core.PlaybackProfile
import com.hgtv.star.core.cast.CastAuthStore
import com.hgtv.star.core.cast.CastProtocol
import com.hgtv.star.core.cast.CastRemoteActions
import com.hgtv.star.core.cast.CastRemoteState
import com.hgtv.star.core.cast.CastResolvedStream
import com.hgtv.star.core.cast.CastSessionRequest
import com.hgtv.star.core.cast.CastStreamResolver
import com.hgtv.star.core.cast.PhoneCastServer
import com.hgtv.star.phone.PhoneBackgroundPlaybackRuntime
import com.hgtv.star.phone.PhoneNotificationPermission
import com.hgtv.star.phone.PhoneServices
import com.hgtv.star.shell.R
import com.hgtv.star.phone.device.PhoneDeviceLinkActivity
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.shared.data.AppRuntime
import com.hgtv.star.shared.data.DeviceRegistration
import com.hgtv.star.shared.data.PlaybackTransport
import com.hgtv.star.shared.lan.lanIpv4Address
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * 手机解密投屏的进程级状态。
 *
 * 服务在后台运行，设置页只通过这个状态渲染“运行中 / 地址 / 会话数 / 停止服务”，
 * 不在 Activity 里持有 socket 或官方播放对象。
 */
object PhoneCastRuntime {
    private val CONNECTED_DEVICE_ACTIONS = setOf(
        CastRemoteActions.PLAY_SERIES,
        CastRemoteActions.SYNC_PULL,
    )

    data class State(
        val active: Boolean = false,
        val starting: Boolean = false,
        val address: String = "",
        val port: Int = 0,
        val sessions: Int = 0,
        val connectedClients: Int = 0,
        val connectedClientName: String = "",
        val connectedClientId: String = "",
        val selectedClientId: String = "",
        val playingLabel: String = "",
        val error: String = "",
        val decryptEnabled: Boolean = false,
        val h264TranscodeEnabled: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val _remoteState = MutableStateFlow<CastRemoteState?>(null)
    val remoteState: StateFlow<CastRemoteState?> = _remoteState.asStateFlow()
    private val _clientConflict = MutableStateFlow<CastClientConflict?>(null)
    val clientConflict: StateFlow<CastClientConflict?> = _clientConflict.asStateFlow()
    private val _selectedClientId = MutableStateFlow("")
    val selectedClientId: StateFlow<String> = _selectedClientId.asStateFlow()
    @Volatile private var conflictHandled = false
    @Volatile private var activeServer: PhoneCastServer? = null
    @Volatile internal var userStopped = false
    data class PairedClient(val clientId: String, val clientName: String, val tokenHash: String)

    internal const val SELECTED_CLIENT_PREF_KEY = "selected-client-id"

    fun start(context: Context) {
        val app = context.applicationContext
        userStopped = false
        _state.value = State(starting = true)
        val intent = Intent(app, PhoneCastService::class.java).setAction(PhoneCastService.ACTION_START)
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(intent)
            else app.startService(intent)
        }.onFailure {
            _state.value = State(error = "无法启动设备互联服务")
        }
    }

    fun stop(context: Context) {
        val app = context.applicationContext
        userStopped = true
        runCatching { app.stopService(Intent(app, PhoneCastService::class.java)) }
        _clientConflict.value = null
        _state.value = State()
    }

    /**
     * 用当前偏好重建服务端 transcoder。
     *
     * 不能在原 `PhoneCastServer` 上原地切换：H.264 开关决定的是服务端是否持有
     * `HlsCastTranscoder`，已经建立的 HLS 会话和播放列表也必须一起作废。
     */
    fun reload(context: Context) {
        val app = context.applicationContext
        if (!_state.value.active && !_state.value.starting) return
        _state.value = _state.value.copy(starting = true, error = "")
        val intent = Intent(app, PhoneCastService::class.java).setAction(PhoneCastService.ACTION_RELOAD)
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(intent)
            else app.startService(intent)
        }.onFailure {
            _state.value = State(error = "无法重载设备互联服务")
        }
    }

    internal fun publish(
        address: String,
        server: PhoneCastServer?,
        error: String = "",
    ) {
        activeServer = server
        if (server == null) _remoteState.value = null
        val current = _state.value
        _state.value = current.copy(
            active = server != null,
            starting = false,
            address = address,
            port = server?.port ?: 0,
            sessions = server?.activeSessionCount ?: 0,
            connectedClients = server?.connectedClientCount ?: 0,
            connectedClientName = server?.connectedClientLabel.orEmpty()
                .ifBlank { server?.activeSessionClientName.orEmpty() },
            connectedClientId = server?.connectedClientId.orEmpty(),
            selectedClientId = server?.selectedClientId.orEmpty(),
            playingLabel = server?.activeSessionLabel.orEmpty(),
            error = error,
        )
    }

    internal fun publishRemote(state: CastRemoteState?) {
        _remoteState.value = state
    }

    fun sendRemoteCommand(
        action: String,
        value: Double? = null,
        index: Int? = null,
        seriesId: String? = null,
        title: String? = null,
    ): Boolean = runCatching {
        val remoteActive = _remoteState.value?.active == true
        val canSendWhileIdle = action in CONNECTED_DEVICE_ACTIONS &&
            _state.value.active &&
            _state.value.connectedClients > 0
        if (!remoteActive && !canSendWhileIdle) return@runCatching false
        activeServer?.enqueueRemoteCommand(action, value, index, seriesId, title) != null
    }.getOrDefault(false)

    fun pairedClients(context: Context): List<PairedClient> =
        PhoneCastAuthStore(context).clients()

    /**
     * 当前连接电视的显示名。
     *
     * 实时回传名优先；状态里暂缺名称时，依次用当前连接 ID、选中 ID 和已配对列表补齐。
     */
    fun connectedTvName(context: Context, state: State = _state.value): String {
        val liveName = state.connectedClientName.trim()
        if (liveName.isNotBlank() && liveName != "电视" && liveName != "TV") return liveName
        val paired = pairedClients(context)
        if (paired.isEmpty()) return "未知电视"
        val ids = listOf(
            state.connectedClientId,
            state.selectedClientId,
            selectedClientId(context),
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

    fun selectedClientId(context: Context): String = _selectedClientId.value

    fun selectClient(context: Context, clientId: String) {
        selectClientInternal(context, clientId, conflictHandled = false)
    }

    fun resolveConflict(context: Context, clientId: String) {
        selectClientInternal(context, clientId, conflictHandled = true)
    }

    private fun selectClientInternal(context: Context, clientId: String, conflictHandled: Boolean) {
        context.getSharedPreferences("hgtv-cast-phone", Context.MODE_PRIVATE)
            .edit()
            .putString(SELECTED_CLIENT_PREF_KEY, clientId)
            .apply()
        _selectedClientId.value = clientId
        _clientConflict.value = null
        this.conflictHandled = conflictHandled
        activeServer?.setSelectedClient(clientId)
    }

    fun clearSelectedClient(context: Context) {
        context.getSharedPreferences("hgtv-cast-phone", Context.MODE_PRIVATE)
            .edit()
            .remove(SELECTED_CLIENT_PREF_KEY)
            .apply()
        _selectedClientId.value = ""
        _clientConflict.value = null
        activeServer?.setSelectedClient(null)
    }

    fun revokeClient(context: Context, tokenHash: String) {
        val revoked = PhoneCastAuthStore(context).clients()
            .firstOrNull { it.tokenHash == tokenHash }
        PhoneCastAuthStore(context).revokeTokenHash(tokenHash)
        if (revoked?.clientId == selectedClientId(context)) {
            clearSelectedClient(context)
        }
    }

    fun publishConflict(conflict: CastClientConflict?) {
        if (conflict != null && conflictHandled) return
        _clientConflict.value = conflict
    }

    internal fun publishSelectedClientId(clientId: String) {
        _selectedClientId.value = clientId
    }

    fun phoneDecryptEnabled(context: Context): Boolean =
        _state.value.decryptEnabled

    fun setPhoneDecryptEnabled(context: Context, enabled: Boolean) {
        val current = _state.value
        val next = if (enabled) {
            current.copy(decryptEnabled = true)
        } else {
            current.copy(decryptEnabled = false, h264TranscodeEnabled = false)
        }
        if (next == current) return
        _state.value = next
        if (current.active || current.starting) reload(context)
    }

    fun h264TranscodeEnabled(context: Context): Boolean =
        _state.value.decryptEnabled && _state.value.h264TranscodeEnabled

    fun setH264TranscodeEnabled(context: Context, enabled: Boolean) {
        val current = _state.value
        val next = if (enabled) {
            current.copy(decryptEnabled = true, h264TranscodeEnabled = true)
        } else {
            current.copy(h264TranscodeEnabled = false)
        }
        if (next == current) return
        _state.value = next
        if (current.active || current.starting) reload(context)
    }
}


internal class PhoneCastAuthStore(context: Context) : CastAuthStore {
    private val prefs = context.getSharedPreferences("hgtv-cast-auth", Context.MODE_PRIVATE)

    @Synchronized
    override fun savePairedClient(clientId: String, clientName: String, tokenHash: String) {
        val list = JSONArray(prefs.getString(KEY_CLIENTS, "[]") ?: "[]")
        val next = JSONArray()
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index) ?: continue
            if (item.optString("clientId") != clientId &&
                item.optString("tokenHash") != tokenHash
            ) next.put(item)
        }
        next.put(
            JSONObject()
                .put("clientId", clientId)
                .put("clientName", clientName)
                .put("tokenHash", tokenHash)
                .put("pairedAt", System.currentTimeMillis()),
        )
        prefs.edit().putString(KEY_CLIENTS, next.toString()).apply()
    }

    @Synchronized
    override fun hasTokenHash(tokenHash: String): Boolean {
        val list = JSONArray(prefs.getString(KEY_CLIENTS, "[]") ?: "[]")
        for (index in 0 until list.length()) {
            if (list.optJSONObject(index)?.optString("tokenHash") == tokenHash) return true
        }
        return false
    }

    @Synchronized
    override fun clientForTokenHash(tokenHash: String): Pair<String, String>? {
        val list = JSONArray(prefs.getString(KEY_CLIENTS, "[]") ?: "[]")
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index) ?: continue
            if (item.optString("tokenHash") != tokenHash) continue
            val clientId = item.optString("clientId")
            if (clientId.isBlank()) return null
            return clientId to item.optString("clientName").ifBlank { "电视" }
        }
        return null
    }

    @Synchronized
    override fun revokeTokenHash(tokenHash: String) {
        val list = JSONArray(prefs.getString(KEY_CLIENTS, "[]") ?: "[]")
        val next = JSONArray()
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index) ?: continue
            if (item.optString("tokenHash") != tokenHash) next.put(item)
        }
        prefs.edit().putString(KEY_CLIENTS, next.toString()).apply()
    }

    fun clients(): List<PhoneCastRuntime.PairedClient> {
        val list = JSONArray(prefs.getString(KEY_CLIENTS, "[]") ?: "[]")
        val result = ArrayList<PhoneCastRuntime.PairedClient>()
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index) ?: continue
            val clientId = item.optString("clientId")
            val clientName = item.optString("clientName")
            val tokenHash = item.optString("tokenHash")
            if (clientId.isNotBlank() && tokenHash.isNotBlank()) {
                result += PhoneCastRuntime.PairedClient(
                    clientId,
                    clientName.ifBlank { "电视" },
                    tokenHash,
                )
            }
        }
        return result
    }

    companion object {
        private const val KEY_CLIENTS = "clients"
    }
}
