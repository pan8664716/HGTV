// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.core.VideoDecoderMode

/**
 * 一次播放会话锁定的实际引擎。
 *
 * 相邻预热、播放器池和无感换集都必须复用这把锁；设置页改内核只保存偏好，
 * 不得让运行中的预加载切换到另一个内核。解码方式是本会话允许的受控重建维度。
 */
data class PlaybackEngineLock(
    val kernelId: String,
    val decoderMode: VideoDecoderMode,
    /** 用户会话开始时选中的内核；解码重建仍从这里解析，避免中途设置偷偷生效。 */
    val requestedKernelId: String = kernelId,
)
