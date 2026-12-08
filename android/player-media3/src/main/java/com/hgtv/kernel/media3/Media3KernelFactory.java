// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.kernel.media3;

import android.content.Context;

import com.hgtv.star.player.api.PlayerApi;
import com.hgtv.star.player.api.PlayerKernel;
import com.hgtv.star.player.api.PlayerKernelBehavior;
import com.hgtv.star.player.api.PlayerKernelCapabilities;
import com.hgtv.star.player.api.PlayerKernelConfig;
import com.hgtv.star.player.api.PlayerKernelDescriptor;
import com.hgtv.star.player.api.PlayerKernelFactory;
import com.hgtv.star.player.api.PlayerSeamlessMode;

/** AndroidX Media3 动态内核入口。 */
public final class Media3KernelFactory implements PlayerKernelFactory {
    @Override
    public int apiVersion() {
        return PlayerApi.VERSION;
    }

    @Override
    public PlayerKernelDescriptor descriptor() {
        return PlayerKernelDescriptor.builder()
                .id("media3")
                .displayName("Media3")
                .versionName("1.4.1.4")
                .versionCode(104014L)
                .apiVersion(PlayerApi.VERSION)
                .minSdk(21)
                .abis(new String[]{"armeabi-v7a", "arm64-v8a"})
                .entryClass("com.hgtv.kernel.media3.Media3KernelFactory")
                .vendor("AndroidX Media3")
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
                .builtIn(false)
                .build();
    }

    @Override
    public PlayerKernel create(Context context, PlayerKernelConfig config) {
        return new Media3PlaybackKernel(context);
    }
}
