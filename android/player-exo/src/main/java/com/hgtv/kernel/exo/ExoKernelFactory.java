// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.kernel.exo;

import android.content.Context;

import com.hgtv.star.player.api.PlayerApi;
import com.hgtv.star.player.api.PlayerKernel;
import com.hgtv.star.player.api.PlayerKernelBehavior;
import com.hgtv.star.player.api.PlayerKernelCapabilities;
import com.hgtv.star.player.api.PlayerKernelConfig;
import com.hgtv.star.player.api.PlayerKernelDescriptor;
import com.hgtv.star.player.api.PlayerKernelFactory;
import com.hgtv.star.player.api.PlayerSeamlessMode;

/**
 * 编译期内置的 ExoPlayer 内核入口。
 *
 * 目录结构与动态内核保持一致，但由 `:player-exo` 直接编进 APK，不再生成 / 安装
 * `.hgtvk`，也不经过 DexClassLoader。
 */
public final class ExoKernelFactory implements PlayerKernelFactory {
    @Override
    public int apiVersion() {
        return PlayerApi.VERSION;
    }

    @Override
    public PlayerKernelDescriptor descriptor() {
        return PlayerKernelDescriptor.builder()
                .id("exo")
                .displayName("ExoPlayer")
                .versionName("2.19.1")
                .versionCode(2019001L)
                .apiVersion(PlayerApi.VERSION)
                .minSdk(19)
                .abis(new String[]{"armeabi-v7a", "arm64-v8a"})
                .entryClass("com.hgtv.kernel.exo.ExoKernelFactory")
                .vendor("Google")
                .capabilities(PlayerKernelCapabilities.of(
                        PlayerKernelCapabilities.MP4,
                        PlayerKernelCapabilities.HLS,
                        PlayerKernelCapabilities.DASH,
                        PlayerKernelCapabilities.HEVC,
                        PlayerKernelCapabilities.AV1,
                        PlayerKernelCapabilities.HDR,
                        PlayerKernelCapabilities.SUBTITLE,
                        PlayerKernelCapabilities.SPEED,
                        PlayerKernelCapabilities.LIVE,
                        PlayerKernelCapabilities.DRM,
                        PlayerKernelCapabilities.SURFACE,
                        PlayerKernelCapabilities.TEXTURE,
                        PlayerKernelCapabilities.AUDIO_FOCUS
                ))
                .behavior(PlayerKernelBehavior.builder()
                        .supportsDirectStreamProvider(true)
                        .instantNativeFrame(true)
                        .needsFrameHeartbeat(false)
                        .legacyHostDualSeamless(false)
                        .seamlessMode(PlayerSeamlessMode.NATIVE)
                        .build())
                .builtIn(true)
                .build();
    }

    @Override
    public PlayerKernel create(Context context, PlayerKernelConfig config) {
        return new ExoPlaybackKernel(context);
    }
}
