// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.kernel.mpv;

import android.content.Context;

import com.hgtv.star.player.api.PlayerApi;
import com.hgtv.star.player.api.PlayerKernel;
import com.hgtv.star.player.api.PlayerKernelBehavior;
import com.hgtv.star.player.api.PlayerKernelCapabilities;
import com.hgtv.star.player.api.PlayerKernelConfig;
import com.hgtv.star.player.api.PlayerKernelDescriptor;
import com.hgtv.star.player.api.PlayerKernelFactory;
import com.hgtv.star.player.api.PlayerSeamlessMode;

/** libmpv 动态内核入口（API 26+）。 */
public final class MpvKernelFactory implements PlayerKernelFactory {
    @Override
    public int apiVersion() {
        return PlayerApi.VERSION;
    }

    @Override
    public PlayerKernelDescriptor descriptor() {
        return PlayerKernelDescriptor.builder()
                .id("mpv")
                .displayName("MPV")
                .versionName("0.4.11")
                .versionCode(411L)
                .apiVersion(PlayerApi.VERSION)
                .minSdk(26)
                .abis(new String[]{"armeabi-v7a", "arm64-v8a"})
                .entryClass("com.hgtv.kernel.mpv.MpvKernelFactory")
                .vendor("mpv-android / jdtech")
                .capabilities(PlayerKernelCapabilities.of(
                        PlayerKernelCapabilities.MP4,
                        PlayerKernelCapabilities.HLS,
                        PlayerKernelCapabilities.HEVC,
                        PlayerKernelCapabilities.AV1,
                        PlayerKernelCapabilities.HDR,
                        PlayerKernelCapabilities.SUBTITLE,
                        PlayerKernelCapabilities.SPEED,
                        PlayerKernelCapabilities.LIVE,
                        PlayerKernelCapabilities.SURFACE,
                        PlayerKernelCapabilities.TEXTURE,
                        PlayerKernelCapabilities.AUDIO_FOCUS
                ))
                // libmpv 的 JNI 是进程级单实例；相邻集预热不能同时再建第二个。
                .behavior(PlayerKernelBehavior.builder()
                        .supportsConcurrentInstances(false)
                        .requiresSurfaceBeforePrepare(true)
                        .instantNativeFrame(false)
                        .needsFrameHeartbeat(true)
                        .legacyHostDualSeamless(false)
                        .seamlessMode(PlayerSeamlessMode.NATIVE)
                        .build())
                .builtIn(false)
                .build();
    }

    @Override
    public PlayerKernel create(Context context, PlayerKernelConfig config) {
        return new MpvPlaybackKernel(context);
    }
}
