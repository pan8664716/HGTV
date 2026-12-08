// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import android.os.Build
import com.hgtv.star.player.api.KernelErrorCode
import com.hgtv.star.player.api.PlayerApi

/**
 * 设备兼容性判定。
 *
 * 这里是“为什么这台机器不能装这个内核”的唯一出处：设置页、下载前检查、
 * 动态加载前检查都调它，避免三处各写一套 minSdk / ABI 判断。
 */
object KernelCompatibility {

    fun evaluate(manifest: KernelManifest): CompatibilityResult {
        if (manifest.apiVersion != PlayerApi.VERSION) {
            return CompatibilityResult(
                compatible = false,
                reasonCode = KernelErrorCode.KERNEL_API_MISMATCH,
                reason = "内核接口版本 ${manifest.apiVersion}，当前应用需要 ${PlayerApi.VERSION}",
            )
        }
        if (Build.VERSION.SDK_INT < manifest.minSdk) {
            return CompatibilityResult(
                compatible = false,
                reasonCode = KernelErrorCode.KERNEL_SDK_MISMATCH,
                reason = "需要 Android ${manifest.minSdk}+，当前 Android ${Build.VERSION.SDK_INT}",
            )
        }
        if (manifest.abis.isNotEmpty()) {
            val supported = supportedAbis()
            if (manifest.abis.none { it in supported }) {
                return CompatibilityResult(
                    compatible = false,
                    reasonCode = KernelErrorCode.KERNEL_ABI_MISMATCH,
                    reason = "内核支持 ${manifest.abis.joinToString("/")}，当前设备 ${supported.joinToString("/")}",
                )
            }
        }
        return CompatibilityResult(compatible = true)
    }

    fun supportedAbis(): List<String> {
        val values = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Build.SUPPORTED_ABIS.toList()
        } else {
            @Suppress("DEPRECATION")
            listOf(Build.CPU_ABI, Build.CPU_ABI2)
        }
        return values.filter { it.isNotBlank() }.distinct()
    }

    /** 当前设备的主 ABI，用于只解压一份 native 库。 */
    fun primaryAbi(): String = supportedAbis().firstOrNull().orEmpty()
}
