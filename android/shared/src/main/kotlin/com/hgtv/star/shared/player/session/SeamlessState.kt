// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.view.Surface
import com.hgtv.star.player.api.Format
import com.hgtv.star.player.host.KernelHandle

/**
 * P1-01：无缝换集的全部瞬态状态，从 SessionPlaybackPlayer 的 15 个散落字段归拢。
 *
 * `promoteStandbyIfReady` / `finishPendingStandbyCommit` / `disposeStandby` 里的
 * 交换时序不变，只是字段访问从 `standbyHandle` 变为 `seamless.standbyHandle`。
 */
internal class SeamlessState {
    /** standby（下一集）内核句柄。 */
    var standbyHandle: KernelHandle? = null
    var standbyMediaId: String? = null
    var standbySurface: Surface? = null

    /** standby 内核镜像状态（READY 后从内核读到的真实值）。 */
    var standbyPrepared = false
    var standbyReady = false
    var standbyDurationMs = 0L
    var standbyBufferedMs = 0L
    var standbyVideoWidth = 0
    var standbyVideoHeight = 0
    var standbyVideoFormat: Format = Format("", "", "", 0, 0, 0f, 0, 0)
    var standbyFirstFrameSeen = false
    var standbyDecoderName: String? = null
    var standbyDecoderInitMs = 0L
    var standbyAudioSessionId = 0

    /** 双 TextureView 延迟提交。 */
    var pendingStandbySwap = false
    var standbySwapTimeout: Runnable? = null
    var pendingCommitSurface: Surface? = null
    /** 待提交的 standby 是否已经真实渲染过首帧。 */
    var pendingCommitHasFrame = false

    /** 旧内核延迟释放（native 线程可能还在读尾块）。 */
    var retiringHandle: KernelHandle? = null

    /**
     * standby 快照 + 待提交状态一键清空。
     *
     * 不释放 [standbyHandle] / [retiringHandle]：前者由调用方决定 release 时机，
     * 后者必须走 [SeamlessCoordinator.finishPendingCommit] 的 clear/stop/release 顺序。
     */
    fun clearStandby() {
        standbyHandle = null
        standbyMediaId = null
        standbySurface = null
        standbyPrepared = false
        standbyReady = false
        standbyDurationMs = 0L
        standbyBufferedMs = 0L
        standbyVideoWidth = 0
        standbyVideoHeight = 0
        standbyVideoFormat = Format("", "", "", 0, 0, 0f, 0, 0)
        standbyFirstFrameSeen = false
        standbyDecoderName = null
        standbyDecoderInitMs = 0L
        standbyAudioSessionId = 0
        pendingStandbySwap = false
        standbySwapTimeout = null
        pendingCommitSurface = null
        pendingCommitHasFrame = false
    }
}
