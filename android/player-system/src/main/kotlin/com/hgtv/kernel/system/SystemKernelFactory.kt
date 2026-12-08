// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.kernel.system

import android.content.Context
import android.os.Build
import com.hgtv.star.player.api.PlayerApi
import com.hgtv.star.player.api.PlayerKernelBehavior
import com.hgtv.star.player.api.PlayerKernel
import com.hgtv.star.player.api.PlayerKernelCapabilities
import com.hgtv.star.player.api.PlayerKernelConfig
import com.hgtv.star.player.api.PlayerKernelDescriptor
import com.hgtv.star.player.api.PlayerKernelFactory
import com.hgtv.star.player.api.PlayerSeamlessMode

/** 系统播放器内核入口；与 `:player-exo` 使用同一种模块 / 工厂结构。 */
class SystemKernelFactory : PlayerKernelFactory {
    override fun apiVersion(): Int = PlayerApi.VERSION

    override fun descriptor(): PlayerKernelDescriptor =
        PlayerKernelDescriptor.builder()
            .id(ID)
            .displayName("系统")
            .versionName("MediaPlayer")
            .versionCode(1L)
            .apiVersion(PlayerApi.VERSION)
            .minSdk(19)
            .abis(arrayOf("armeabi-v7a", "arm64-v8a"))
            .vendor("Android")
            .capabilities(
                PlayerKernelCapabilities.of(
                    PlayerKernelCapabilities.MP4,
                    PlayerKernelCapabilities.SURFACE,
                    PlayerKernelCapabilities.TEXTURE,
                    PlayerKernelCapabilities.SPEED,
                    PlayerKernelCapabilities.AUDIO_FOCUS,
                ),
            )
            .behavior(PlayerKernelBehavior.builder()
                .supportsDirectStreamProvider(Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
                .instantNativeFrame(true)
                .needsFrameHeartbeat(true)
                .legacyHostDualSeamless(true)
                .seamlessMode(PlayerSeamlessMode.HOST_DUAL)
                .build())
            .builtIn(true)
            .build()

    override fun create(context: Context, config: PlayerKernelConfig): PlayerKernel =
        SystemPlaybackKernel(context.applicationContext)

    companion object {
        const val ID = "system"
    }
}
