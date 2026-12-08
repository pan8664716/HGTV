// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.device

import com.hgtv.star.shared.cast.CastClient
import com.hgtv.star.shared.architecture.AppRelaunch
import com.hgtv.star.shared.feature.lan.LanSyncController
import com.hgtv.star.shared.lan.DeviceSyncMode
import com.hgtv.star.shared.lan.DeviceSyncSelection
import com.hgtv.star.tv.TvMainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * TV 在设备互联会话期间的数据同步桥。
 *
 * 默认作为同步源等待手机拉取；手机请求推送到 TV 时，临时切为接收方，
 * 通过 `_hgtv._tcp.` 找到手机同步源、下载并按用户选择应用数据，结束后恢复为源。
 */
object TvDeviceSyncBridge {
    data class Snapshot(
        val status: String = "",
        val message: String = "",
        val at: Long = 0L,
    )

    private var hostRef: WeakReference<TvMainActivity>? = null
    private var stateJob: Job? = null
    private var pulling = false
    private var applying = false
    private var selection = DeviceSyncSelection()
    private var mode = DeviceSyncMode.MERGE

    @Volatile private var snapshot = Snapshot()

    fun start(activity: TvMainActivity) {
        val current = hostRef?.get()
        if (current === activity && stateJob?.isActive == true) return
        stop(current)
        hostRef = WeakReference(activity)
        snapshot = Snapshot(status = "ready", message = "等待手机同步", at = System.currentTimeMillis())
        stateJob = activity.appScope.launch {
            activity.lanSyncController.state.collect { state -> onState(activity, state) }
        }
        activity.lanSyncController.startSource()
    }

    fun stop(activity: TvMainActivity? = null) {
        val current = hostRef?.get()
        if (activity != null && current != null && current !== activity) return
        stateJob?.cancel()
        stateJob = null
        hostRef = null
        pulling = false
        applying = false
        runCatching { current?.lanSyncController?.reset() }
        snapshot = Snapshot()
    }

    fun pullFromPhone(
        activity: TvMainActivity,
        selection: DeviceSyncSelection,
        mode: DeviceSyncMode,
    ) {
        if (!selection.hasAny) return
        if (hostRef?.get() !== activity) start(activity)
        if (pulling) return
        pulling = true
        applying = false
        this.selection = selection
        this.mode = mode
        snapshot = Snapshot(
            status = "discovering",
            message = "正在连接手机同步服务",
            at = System.currentTimeMillis(),
        )
        activity.lanSyncController.startReceiver()
    }

    fun snapshot(): Snapshot = snapshot

    private fun onState(activity: TvMainActivity, state: LanSyncController.State) {
        if (!pulling) {
            if (state.step == LanSyncController.Step.ERROR && state.error.isNotBlank()) {
                snapshot = Snapshot("error", state.error, System.currentTimeMillis())
            }
            return
        }
        when (state.step) {
            LanSyncController.Step.DISCOVERING -> {
                snapshot = Snapshot(
                    "discovering",
                    state.message.ifBlank { "正在查找手机同步服务" },
                    System.currentTimeMillis(),
                )
            }
            LanSyncController.Step.PEERS -> {
                val phoneName = runCatching { CastClient(activity).endpoint()?.displayName }
                    .getOrNull()
                    .orEmpty()
                val peer = state.peers.firstOrNull {
                    phoneName.isNotBlank() && it.displayName.equals(phoneName, ignoreCase = true)
                } ?: state.peers.firstOrNull()
                if (peer == null) {
                    finishWithError(activity, "没有找到手机同步服务")
                } else {
                    snapshot = Snapshot(
                        "loading",
                        "正在读取手机数据",
                        System.currentTimeMillis(),
                    )
                    activity.lanSyncController.loadPeer(peer)
                }
            }
            LanSyncController.Step.READY_TO_APPLY -> {
                if (applying) return
                applying = true
                snapshot = Snapshot(
                    "applying",
                    if (mode == DeviceSyncMode.OVERWRITE) "正在覆盖所选数据" else "正在合并所选数据",
                    System.currentTimeMillis(),
                )
                activity.lanSyncController.apply(selection, mode)
            }
            LanSyncController.Step.APPLYING -> {
                snapshot = Snapshot(
                    "applying",
                    state.message.ifBlank { "正在应用同步数据" },
                    System.currentTimeMillis(),
                )
            }
            LanSyncController.Step.DONE -> {
                pulling = false
                applying = false
                snapshot = Snapshot("done", "同步完成", System.currentTimeMillis())
                if (selection.login || selection.device) {
                    activity.main.postDelayed({
                        if (hostRef?.get() === activity && !activity.isDestroyed) {
                            AppRelaunch.relaunchAndExit(activity)
                        }
                    }, 2_000L)
                }
                restoreSourceLater(activity)
            }
            LanSyncController.Step.ERROR -> {
                finishWithError(activity, state.error.ifBlank { "同步失败" })
            }
            else -> Unit
        }
    }

    private fun finishWithError(activity: TvMainActivity, message: String) {
        pulling = false
        applying = false
        snapshot = Snapshot("error", message, System.currentTimeMillis())
        restoreSourceLater(activity)
    }

    private fun restoreSourceLater(activity: TvMainActivity) {
        activity.main.postDelayed({
            if (hostRef?.get() !== activity || pulling) return@postDelayed
            snapshot = Snapshot("ready", "等待手机同步", System.currentTimeMillis())
            activity.lanSyncController.startSource()
        }, 1_500L)
    }
}
