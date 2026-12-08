// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.content.Context
import android.net.ConnectivityManager
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.core.VideoDecoderMode
import com.hgtv.star.player.api.BufferProfile
import com.hgtv.star.shared.compat.isMeteredConnection
import com.hgtv.star.shared.compat.lowEndTv
import com.hgtv.star.shared.player.PlayerKernels

/**
 * 跨端统一的缓冲档位决策结果。
 *
 * TV 与手机共用同一套首帧 EWMA 与设备/网络分档逻辑，内核侧通过 [apiBufferProfile]
 * 构造各自的 LoadControl / 缓冲水位。
 */
enum class BufferTier(
    val tierName: String,
    val apiBufferProfile: Int,
) {
    LOW_END("low-end", BufferProfile.LOW),
    SLOW_NETWORK("slow-network", BufferProfile.BALANCED),
    FAST("fast", BufferProfile.HIGH),
    BALANCED("balanced", BufferProfile.BALANCED),
}

/**
 * 跨端共享的首帧耗时 EWMA 统计。
 *
 * 首帧耗时同时反映网络状况与解码器初始化延迟，在下一次构建播放器时生效。
 */
object AdaptiveBufferStats {
    private const val PREFS = "hgtv-playback-buffer"
    private const val KEY_FIRST_FRAME_EWMA = "first-frame-ewma-ms"
    private const val EWMA_OLD_WEIGHT = AppConfig.Playback.TvBuffer.EWMA_OLD_WEIGHT
    private const val EWMA_NEW_WEIGHT = AppConfig.Playback.TvBuffer.EWMA_NEW_WEIGHT

    fun firstFrameEwmaMs(context: Context): Long = runCatching {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getFloat(KEY_FIRST_FRAME_EWMA, 0f)
            .toLong()
    }.getOrDefault(0L)

    @Synchronized
    fun recordFirstFrame(context: Context, elapsedMs: Long) {
        if (elapsedMs !in 1L..AppConfig.Playback.TvBuffer.EWMA_SAMPLE_MAX_MS) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = prefs.getFloat(KEY_FIRST_FRAME_EWMA, 0f)
        val next = if (old <= 0f) {
            elapsedMs.toFloat()
        } else {
            old * EWMA_OLD_WEIGHT + elapsedMs * EWMA_NEW_WEIGHT
        }
        prefs.edit().putFloat(KEY_FIRST_FRAME_EWMA, next).apply()
    }
}

/**
 * TV / 手机共用内核选择与缓冲分档策略。
 *
 * 所有纯决策逻辑不依赖 Android 视图或页面类型，保证三端播放行为一致且可单测。
 */
object KernelSelectionPolicy {
    fun selectEngineKernel(
        requested: PlayerKernel,
        decoderMode: VideoDecoderMode,
        forcedKernel: PlayerKernel? = null,
        forceExo: Boolean = false,
        isInstalled: (String) -> Boolean,
    ): PlayerKernel {
        val desired = when {
            forceExo -> PlayerKernel.EXO
            forcedKernel != null -> forcedKernel
            requested.isSystem && decoderMode == VideoDecoderMode.SOFTWARE -> PlayerKernel.EXO
            else -> requested
        }
        if (isInstalled(desired.id)) return desired
        if (desired.id != PlayerKernel.EXO_ID && isInstalled(PlayerKernel.EXO_ID)) {
            return PlayerKernel.EXO
        }
        return PlayerKernel.SYSTEM
    }

    fun resolveBufferTier(
        lowEndDevice: Boolean,
        meteredConnection: Boolean,
        firstFrameEwmaMs: Long,
    ): BufferTier = when {
        lowEndDevice -> BufferTier.LOW_END
        meteredConnection || firstFrameEwmaMs >= AppConfig.Playback.TvBuffer.SLOW_FIRST_FRAME_MS ->
            BufferTier.SLOW_NETWORK
        firstFrameEwmaMs in 1L..AppConfig.Playback.TvBuffer.FAST_FIRST_FRAME_MAX_MS ->
            BufferTier.FAST
        else -> BufferTier.BALANCED
    }

    fun resolveBufferTier(context: Context): BufferTier {
        val lowEnd = runCatching { context.applicationContext.lowEndTv() }.getOrDefault(false)
        val metered = runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.isMeteredConnection() ?: false
        }.getOrDefault(false)
        val firstFrameMs = AdaptiveBufferStats.firstFrameEwmaMs(context)
        return resolveBufferTier(lowEnd, metered, firstFrameMs)
    }

    fun resolveEngineKernel(
        context: Context,
        requested: PlayerKernel?,
        decoderMode: VideoDecoderMode,
        forcedKernel: PlayerKernel? = null,
        forceExo: Boolean = false,
    ): PlayerKernel {
        val resolved = PlayerKernels.resolve(context, requested ?: PlayerKernel.EXO)
        return selectEngineKernel(
            requested = resolved,
            decoderMode = decoderMode,
            forcedKernel = forcedKernel,
            forceExo = forceExo,
            isInstalled = { PlayerKernels.isInstalled(context, it) },
        )
    }
}
