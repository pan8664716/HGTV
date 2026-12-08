// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.player.api.PlaybackException

/**
 * 播放期换内核的判据。
 *
 * `KernelHost.create` 的加载失败已经有回退（页面会重建 system / exo）；这里补的是
 * **内核加载成功、但播放到一半报错**的那一类：解码器全灭、插件内部异常、插件把
 * 片源打开超时。同一个内核连续失败时继续在原实例上降档重试只会重复同一张错误页，
 * 因此第一次命中就切回内置 Exo，并只切一次（避免在 Exo 与插件之间来回跳）。
 *
 * 网络 / 地址 / 容器类错误不在这里处理：那些与内核无关，换内核救不回来。
 */
object KernelFallback {
    fun shouldFallBackToBuiltIn(
        kernelId: String?,
        error: PlaybackException?,
        alreadyTried: Boolean,
    ): Boolean {
        if (alreadyTried) return false
        val id = kernelId?.trim().orEmpty()
        if (id.isEmpty()) return false
        // 内置内核已经是最后一档，再切没有意义。
        if (id == PlayerKernel.EXO_ID || id == PlayerKernel.SYSTEM_ID) return false
        if (error == null) return true
        val canonical = error.canonicalCode().orEmpty()
        if (canonical.startsWith("KERNEL_")) return true
        return when (canonical) {
            "PLAYER_TIMEOUT", "PLAYER_RUNTIME_CHECK" -> true
            else -> error.errorCode() in 4001..4005
        }
    }
}
