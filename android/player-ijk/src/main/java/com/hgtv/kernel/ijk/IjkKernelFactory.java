// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.kernel.ijk;

import android.content.Context;

import com.hgtv.star.player.api.PlayerApi;
import com.hgtv.star.player.api.PlayerKernel;
import com.hgtv.star.player.api.PlayerKernelBehavior;
import com.hgtv.star.player.api.PlayerKernelCapabilities;
import com.hgtv.star.player.api.PlayerKernelConfig;
import com.hgtv.star.player.api.PlayerKernelDescriptor;
import com.hgtv.star.player.api.PlayerKernelFactory;
import com.hgtv.star.player.api.PlayerKernelWarmup;
import com.hgtv.star.player.api.PlayerSeamlessMode;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** IJKPlayer 动态内核入口。 */
public final class IjkKernelFactory implements PlayerKernelFactory, PlayerKernelWarmup {
    @Override
    public int apiVersion() {
        return PlayerApi.VERSION;
    }

    @Override
    public PlayerKernelDescriptor descriptor() {
        return PlayerKernelDescriptor.builder()
                .id("ijk")
                .displayName("IJKPlayer")
                .versionName("0.0.24")
                .versionCode(24L)
                .apiVersion(PlayerApi.VERSION)
                .minSdk(19)
                .abis(new String[]{"armeabi-v7a", "arm64-v8a"})
                .entryClass("com.hgtv.kernel.ijk.IjkKernelFactory")
                .vendor("blankyn / Bilibili ijkplayer")
                .capabilities(PlayerKernelCapabilities.of(
                        PlayerKernelCapabilities.MP4,
                        PlayerKernelCapabilities.HLS,
                        PlayerKernelCapabilities.HEVC,
                        PlayerKernelCapabilities.SPEED,
                        PlayerKernelCapabilities.SURFACE,
                        PlayerKernelCapabilities.TEXTURE,
                        PlayerKernelCapabilities.AUDIO_FOCUS
                ))
                .behavior(PlayerKernelBehavior.builder()
                        .supportsDirectStreamProvider(true)
                        .instantNativeFrame(true)
                        .needsFrameHeartbeat(true)
                        .legacyHostDualSeamless(true)
                        .seamlessMode(PlayerSeamlessMode.HOST_DUAL)
                        .build())
                .builtIn(false)
                .build();
    }

    @Override
    public PlayerKernel create(Context context, PlayerKernelConfig config) {
        return new IjkPlaybackKernel(context);
    }

    @Override
    public void warmup(Context context) {
        IjkMediaPlayer.loadLibrariesOnce(null);
    }
}
