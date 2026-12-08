// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.core.VideoDecoderMode
import org.junit.Assert.assertEquals
import org.junit.Test

class KernelSelectionPolicyTest {
    private val mpvKernel = PlayerKernel(id = "mpv", label = "MPV")

    @Test
    fun forceExoOverridesRequestedAndForcedKernel() {
        val selected = KernelSelectionPolicy.selectEngineKernel(
            requested = mpvKernel,
            decoderMode = VideoDecoderMode.HARDWARE,
            forcedKernel = PlayerKernel.SYSTEM,
            forceExo = true,
            isInstalled = { true },
        )
        assertEquals(PlayerKernel.EXO_ID, selected.id)
    }

    @Test
    fun systemPlusSoftwareMapsToExoWhenInstalled() {
        val selected = KernelSelectionPolicy.selectEngineKernel(
            requested = PlayerKernel.SYSTEM,
            decoderMode = VideoDecoderMode.SOFTWARE,
            isInstalled = { it == PlayerKernel.EXO_ID || it == PlayerKernel.SYSTEM_ID },
        )
        assertEquals(PlayerKernel.EXO_ID, selected.id)
    }

    @Test
    fun unavailableDesiredFallsBackToExoThenSystem() {
        val exoFallback = KernelSelectionPolicy.selectEngineKernel(
            requested = mpvKernel,
            decoderMode = VideoDecoderMode.HARDWARE,
            isInstalled = { it == PlayerKernel.EXO_ID || it == PlayerKernel.SYSTEM_ID },
        )
        assertEquals(PlayerKernel.EXO_ID, exoFallback.id)

        val systemFallback = KernelSelectionPolicy.selectEngineKernel(
            requested = mpvKernel,
            decoderMode = VideoDecoderMode.HARDWARE,
            isInstalled = { it == PlayerKernel.SYSTEM_ID },
        )
        assertEquals(PlayerKernel.SYSTEM_ID, systemFallback.id)
    }

    @Test
    fun resolveBufferTierMatchesDeviceNetworkAndEwma() {
        assertEquals(
            BufferTier.LOW_END,
            KernelSelectionPolicy.resolveBufferTier(lowEndDevice = true, meteredConnection = false, firstFrameEwmaMs = 200L),
        )
        assertEquals(
            BufferTier.SLOW_NETWORK,
            KernelSelectionPolicy.resolveBufferTier(lowEndDevice = false, meteredConnection = true, firstFrameEwmaMs = 200L),
        )
        assertEquals(
            BufferTier.SLOW_NETWORK,
            KernelSelectionPolicy.resolveBufferTier(
                lowEndDevice = false,
                meteredConnection = false,
                firstFrameEwmaMs = AppConfig.Playback.TvBuffer.SLOW_FIRST_FRAME_MS,
            ),
        )
        assertEquals(
            BufferTier.FAST,
            KernelSelectionPolicy.resolveBufferTier(
                lowEndDevice = false,
                meteredConnection = false,
                firstFrameEwmaMs = AppConfig.Playback.TvBuffer.FAST_FIRST_FRAME_MAX_MS,
            ),
        )
        assertEquals(
            BufferTier.BALANCED,
            KernelSelectionPolicy.resolveBufferTier(lowEndDevice = false, meteredConnection = false, firstFrameEwmaMs = 0L),
        )
    }
}
