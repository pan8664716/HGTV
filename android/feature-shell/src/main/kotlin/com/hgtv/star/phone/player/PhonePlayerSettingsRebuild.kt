// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

/**
 * 播放设置（解码方式 / 播放内核）变更后的防抖重建。
 *
 * 真机时间线：350ms 内 6 次 `IjkMediaPlayer_release`——快速 连续切换软/硬解
 * 会叠出多路「候选创建 → 交付 → 回收旧实例」，IJK 的释放又是异步单线程：
 * 旧实例的 MediaCodec 还没还回去，新候选已经去开同一路硬解，实例上限被
 * 自己人占满，画面冻结（vout 大量 `render: false` 实证）。
 *
 * 这里把重建合并成单飞任务：500ms 窗口内最后一次切换生效，先清槽位再
 * 整集续播；窗口期内界面上只改偏好，不启动任何播放器构建。
 */
internal const val PHONE_SETTINGS_REBUILD_DELAY_MS = 500L

internal fun PhonePlayerActivity.scheduleSettingsRebuild() {
    playerSettingsRebuildRunnable?.let(root::removeCallbacks)
    val pending = Runnable {
        playerSettingsRebuildRunnable = null
        if (isFinishing || isDestroyed) return@Runnable
        val position = runCatching { player?.currentPosition ?: 0L }.getOrDefault(0L)
        releaseAllAdjacentSlotsForRebuild()
        play(index, position)
    }
    playerSettingsRebuildRunnable = pending
    root.postDelayed(pending, PHONE_SETTINGS_REBUILD_DELAY_MS)
}
