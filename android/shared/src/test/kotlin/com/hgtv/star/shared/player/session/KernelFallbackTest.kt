// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.player.api.KernelError
import com.hgtv.star.player.api.KernelErrorCode
import com.hgtv.star.player.api.PlaybackException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KernelFallbackTest {
    private fun exception(canonical: String): PlaybackException {
        val error = KernelError.builder(canonical)
            .message(canonical)
            .build()
        return PlaybackException(
            error.message(),
            null,
            PlaybackException.ERROR_CODE_UNSPECIFIED,
            canonical,
            null,
            emptyMap(),
        )
    }

    @Test
    fun `kernel internal error falls back once`() {
        assertTrue(
            KernelFallback.shouldFallBackToBuiltIn(
                kernelId = "mpv",
                error = exception(KernelErrorCode.KERNEL_INTERNAL),
                alreadyTried = false,
            )
        )
        assertFalse(
            KernelFallback.shouldFallBackToBuiltIn(
                kernelId = "mpv",
                error = exception(KernelErrorCode.KERNEL_INTERNAL),
                alreadyTried = true,
            )
        )
    }

    @Test
    fun `network errors do not switch kernel`() {
        assertFalse(
            KernelFallback.shouldFallBackToBuiltIn(
                kernelId = "ijk",
                error = exception(KernelErrorCode.NET_TIMEOUT),
                alreadyTried = false,
            )
        )
    }

    @Test
    fun `built in kernels are terminal`() {
        val error = exception(KernelErrorCode.KERNEL_INTERNAL)
        assertFalse(KernelFallback.shouldFallBackToBuiltIn(PlayerKernel.EXO_ID, error, false))
        assertFalse(KernelFallback.shouldFallBackToBuiltIn(PlayerKernel.SYSTEM_ID, error, false))
    }

    @Test
    fun `timeout and runtime errors switch kernel`() {
        assertTrue(KernelFallback.shouldFallBackToBuiltIn("mpv", exception("PLAYER_TIMEOUT"), false))
        assertTrue(KernelFallback.shouldFallBackToBuiltIn("mpv", exception("PLAYER_RUNTIME_CHECK"), false))
    }
}
