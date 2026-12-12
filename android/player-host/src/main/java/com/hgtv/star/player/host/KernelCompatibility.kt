// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import android.os.Build
import com.hgtv.star.player.api.KernelErrorCode
import com.hgtv.star.player.api.PlayerApi
import com.hgtv.star.player.api.PlayerKernelBehavior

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
        val behaviorProblem = behaviorProblem(manifest.behavior)
        if (behaviorProblem != null) {
            return CompatibilityResult(
                compatible = false,
                reasonCode = KernelErrorCode.KERNEL_INCOMPATIBLE,
                reason = behaviorProblem,
            )
        }
        return CompatibilityResult(compatible = true)
    }

    /**
     * 宿主暂不支持的 behavior 声明。
     *
     * 这些字段如果静默忽略，插件会按声明写代码、宿主却按另一套行为执行。
     * 宁可加载前明确拒绝，也不要把不确定性留到播放现场。
     */
    fun behaviorProblem(behavior: PlayerKernelBehavior): String? = when {
        behavior.usesFactEvents() ->
            "usesFactEvents=true 暂不支持"
        !behavior.reportsBuffering() ->
            "reportsBuffering=false 暂不支持"
        !behavior.selfManagedAudioFocus() ->
            "selfManagedAudioFocus=false 暂不支持"
        !behavior.selfManagedWakeLock() ->
            "selfManagedWakeLock=false 暂不支持"
        else -> null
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
