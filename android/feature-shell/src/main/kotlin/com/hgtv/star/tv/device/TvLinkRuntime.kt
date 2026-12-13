// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.device

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.hgtv.star.core.cast.CastRemoteCommand
import com.hgtv.star.core.cast.CastRemoteState
import com.hgtv.star.core.cast.TvLinkAuthStore
import com.hgtv.star.core.cast.TvLinkMediaInfo
import com.hgtv.star.core.cast.TvLinkPairedClient
import com.hgtv.star.core.cast.TvLinkServer
import com.hgtv.star.tv.TvCastService
import com.hgtv.star.tv.TvMainActivity
import com.hgtv.star.tv.applyRemoteCommand
import com.hgtv.star.tv.reloadForPhoneModeChange
import com.hgtv.star.tv.remoteStateSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.lang.ref.WeakReference

/**
 * 电视端设备互联的进程级状态。
 *
 * 电视默认运行 [TvCastService]；手机连接后，这里保存当前手机、已配对手机、
 * 手机媒体服务地址和电视播放状态。设置页只读这里，不直接持有 socket。
 */
object TvLinkRuntime {
    data class State(
        val running: Boolean = false,
        val starting: Boolean = false,
        val address: String = "",
        val port: Int = 0,
        val activePhoneId: String = "",
        val activePhoneName: String = "",
        val pairedPhones: List<TvLinkPairedClient> = emptyList(),
        val media: TvLinkMediaInfo? = null,
        val mediaReady: Boolean = false,
        val mediaError: String = "",
        val error: String = "",
        val remoteState: CastRemoteState = CastRemoteState(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val main = Handler(Looper.getMainLooper())
    private var hostRef: WeakReference<TvMainActivity>? = null
    @Volatile private var server: TvLinkServer? = null
    @Volatile private var authStore: TvLinkAuthStore? = null

    @Volatile private var serviceRequested = false
    @Volatile private var lastServiceStartAt = 0L
    @Volatile private var remoteState = CastRemoteState()
    @Volatile private var commandTarget: TvMainActivity? = null

    fun ensureStarted(context: Context) {
        if (serviceRequested) return
        val now = SystemClock.elapsedRealtime()
        // 服务启动失败（例如电视暂时没有局域网）时，避免每秒重复 startForegroundService。
        if (now - lastServiceStartAt < 10_000L) return
        lastServiceStartAt = now
        serviceRequested = true
        TvCastService.start(context.applicationContext)
    }

    fun restart(context: Context) {
        lastServiceStartAt = SystemClock.elapsedRealtime()
        serviceRequested = true
        TvCastService.restart(context.applicationContext)
    }

    fun install(activity: TvMainActivity) {
        hostRef = WeakReference(activity)
        commandTarget = activity
    }

    fun uninstall(activity: TvMainActivity) {
        if (hostRef?.get() === activity) {
            hostRef = null
            commandTarget = null
        }
    }

    /** 电视退到后台：手机端看到“电视未在前台”，但服务继续等待连接。 */
    fun markInactive() {
        remoteState = remoteState.copy(active = false, updatedAt = System.currentTimeMillis())
        _state.update { it.copy(remoteState = remoteState) }
    }

    fun updateRemoteState(activity: TvMainActivity) {
        if (hostRef?.get() !== activity || activity.isDestroyed) return
        remoteState = activity.remoteStateSnapshot()
        _state.update { it.copy(remoteState = remoteState) }
    }

    fun currentRemoteState(): CastRemoteState = remoteState

    internal fun onServerStarting(address: String) {
        _state.update {
            it.copy(
                starting = true,
                address = address,
                port = 0,
                activePhoneId = "",
                activePhoneName = "",
                media = null,
                mediaReady = false,
                mediaError = "",
                error = "",
            )
        }
    }

    internal fun onServerStarted(
        address: String,
        port: Int,
        server: TvLinkServer,
        authStore: TvLinkAuthStore,
    ) {
        serviceRequested = true
        this.server = server
        this.authStore = authStore
        _state.update {
            it.copy(
                running = true,
                starting = false,
                address = address,
                port = port,
                activePhoneId = server.activePhoneId,
                activePhoneName = server.activePhoneName,
                pairedPhones = authStore.clients(),
                media = server.mediaInfo,
                mediaReady = false,
                mediaError = "",
                error = "",
            )
        }
    }

    internal fun onServerStopped(error: String = "") {
        serviceRequested = false
        server = null
        authStore = null
        _state.update {
            it.copy(
                running = false,
                starting = false,
                port = 0,
                activePhoneId = "",
                activePhoneName = "",
                pairedPhones = emptyList(),
                media = null,
                mediaReady = false,
                mediaError = "",
                error = error,
            )
        }
    }

    internal fun onPaired(
        clientId: String,
        clientName: String,
        media: TvLinkMediaInfo?,
    ) {
        _state.update {
            it.copy(
                activePhoneId = clientId,
                activePhoneName = clientName,
                pairedPhones = authStore?.clients().orEmpty(),
                media = media,
                mediaReady = false,
                mediaError = "",
                error = "",
            )
        }
    }

    internal fun onDisconnected(clientId: String) {
        _state.update {
            if (clientId.isNotBlank() && it.activePhoneId != clientId) {
                it
            } else {
                it.copy(
                    activePhoneId = "",
                    activePhoneName = "",
                    media = null,
                    mediaReady = false,
                    mediaError = "",
                )
            }
        }
    }

    internal fun onMediaChanged(media: TvLinkMediaInfo?) {
        _state.update {
            val unchanged = it.media == media
            it.copy(
                media = media,
                mediaReady = if (unchanged) it.mediaReady else false,
                mediaError = if (unchanged) it.mediaError else "",
                error = "",
            )
        }
    }

    internal fun onMediaReady(ready: Boolean, error: String = "") {
        _state.update {
            it.copy(
                mediaReady = ready,
                mediaError = if (ready) "" else error.ifBlank { it.mediaError },
            )
        }
    }

    internal fun dispatch(command: CastRemoteCommand): Boolean {
        val target = commandTarget ?: return false
        if (target.isDestroyed || target.isFinishing || !target.foreground) return false
        main.post {
            if (!target.isDestroyed && !target.isFinishing &&
                target.foreground && commandTarget === target
            ) {
                runCatching { target.applyRemoteCommand(command) }
            }
        }
        return true
    }

    /** 手机切换“手机解密 / H264 转码”后，让电视按新方式重开当前集。 */
    internal fun notifyPhoneModeChanged() {
        val target = commandTarget ?: return
        if (target.isDestroyed || target.isFinishing || !target.foreground) return
        main.post {
            if (!target.isDestroyed && !target.isFinishing &&
                target.foreground && commandTarget === target
            ) {
                runCatching { target.reloadForPhoneModeChange() }
            }
        }
    }

    fun revoke(clientId: String) {
        val store = authStore
        if (store is TvLinkAuthStoreImpl) store.revokeClient(clientId)
        server?.revoke(clientId)
        _state.update { it.copy(pairedPhones = authStore?.clients().orEmpty()) }
    }

    fun revokeAll() {
        val store = authStore
        if (store is TvLinkAuthStoreImpl) store.clear()
        server?.revokeAll()
        _state.update {
            it.copy(
                pairedPhones = emptyList(),
                activePhoneId = "",
                activePhoneName = "",
                media = null,
                mediaReady = false,
                mediaError = "",
            )
        }
    }
}
