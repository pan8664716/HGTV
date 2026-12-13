// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.player.host.KernelOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 当前阶段只启用内置 Exo：任何旧偏好 / 旧备份里的内核 id 都必须被收口到 exo，
 * 目录、更新与安装入口也不得再把用户带回动态内核。
 */
@RunWith(RobolectricTestRunner::class)
class PlayerKernelsTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PlayerKernels.install(context)
    }

    @Test
    fun dynamicKernelsAreDisabled() {
        assertFalse(PlayerKernels.DYNAMIC_KERNELS_ENABLED)
    }

    @Test
    fun everyRequestedKernelResolvesToBuiltInExo() {
        val requested = PlayerKernel("mpv", "MPV")

        assertEquals(PlayerKernel.EXO_ID, PlayerKernels.resolve(context, requested).id)
        assertEquals(PlayerKernel.EXO_ID, PlayerKernels.effectiveKernelId(context, requested.id))
        assertEquals(PlayerKernel.EXO.label, PlayerKernels.label(context, requested))
        assertTrue(PlayerKernels.isInstalled(context, PlayerKernel.EXO_ID))
        assertFalse(PlayerKernels.isInstalled(context, requested.id))
    }

    @Test
    fun onlyExoIsOfferedAndCatalogIsOff() {
        assertEquals(
            listOf(PlayerKernel.EXO_ID),
            PlayerKernels.localOptions(context).map { it.id },
        )
        assertEquals(
            listOf(PlayerKernel.EXO_ID),
            PlayerKernels.manageOptions(context).map { it.id },
        )
        assertEquals(0, PlayerKernels.updateCount(context))
        assertFalse(PlayerKernels.hasCatalog(context))
        assertTrue(PlayerKernels.catalogUrl(context).isBlank())
    }

    @Test
    fun dynamicCatalogRefreshIsRejected() {
        var result: Result<List<KernelOption>>? = null

        PlayerKernels.refreshCatalog(context) { result = it }

        assertTrue(result?.isFailure == true)
    }
}
