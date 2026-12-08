// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player

import android.content.Context
import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.player.host.KernelOption

/**
 * P2-02：UI 页对播放内核基础设施的最小门面。
 *
 * feature-shell 里 `PlayerKernels` 直接调用 13 种方法；这里抽成接口，
 * 默认实现仍委托 [PlayerKernels]，测试可换假实现。
 */
interface UiKernelGateway {
    fun localOptions(context: Context): List<KernelOption>
    fun manageOptions(context: Context): List<KernelOption>
    fun updateCount(context: Context): Int
    fun hasUpdates(context: Context): Boolean
    fun hasCatalog(context: Context): Boolean
    fun resolve(context: Context, kernel: PlayerKernel): PlayerKernel
    fun supports(context: Context, kernel: PlayerKernel, capability: String): Boolean
    fun label(context: Context, kernel: PlayerKernel): String
    fun isInstalled(context: Context, id: String): Boolean
    fun supportsConcurrentInstances(context: Context, kernel: PlayerKernel): Boolean
    fun installFromUrl(context: Context, option: KernelOption, callback: (Result<KernelOption>) -> Unit)
    fun refreshCatalog(context: Context, callback: (Result<List<KernelOption>>) -> Unit)
    fun uninstall(context: Context, id: String, callback: (Result<Unit>) -> Unit)
    fun bufferProfile(name: String): Int
}

object DefaultUiKernelGateway : UiKernelGateway {
    override fun localOptions(context: Context): List<KernelOption> = PlayerKernels.localOptions(context)
    override fun manageOptions(context: Context): List<KernelOption> = PlayerKernels.manageOptions(context)
    override fun updateCount(context: Context): Int = PlayerKernels.updateCount(context)
    override fun hasUpdates(context: Context): Boolean = PlayerKernels.hasUpdates(context)
    override fun hasCatalog(context: Context): Boolean = PlayerKernels.hasCatalog(context)
    override fun resolve(context: Context, kernel: PlayerKernel): PlayerKernel = PlayerKernels.resolve(context, kernel)
    override fun supports(context: Context, kernel: PlayerKernel, capability: String): Boolean =
        PlayerKernels.supports(context, kernel, capability)
    override fun label(context: Context, kernel: PlayerKernel): String = PlayerKernels.label(context, kernel)
    override fun isInstalled(context: Context, id: String): Boolean = PlayerKernels.isInstalled(context, id)
    override fun supportsConcurrentInstances(context: Context, kernel: PlayerKernel): Boolean =
        PlayerKernels.supportsConcurrentInstances(context, kernel)
    override fun installFromUrl(context: Context, option: KernelOption, callback: (Result<KernelOption>) -> Unit) =
        PlayerKernels.installFromUrl(context, option, callback)
    override fun refreshCatalog(context: Context, callback: (Result<List<KernelOption>>) -> Unit) =
        PlayerKernels.refreshCatalog(context, callback)
    override fun uninstall(context: Context, id: String, callback: (Result<Unit>) -> Unit) =
        PlayerKernels.uninstall(context, id, callback)
    override fun bufferProfile(name: String): Int = PlayerKernels.bufferProfile(name)
}

var uiKernel: UiKernelGateway = DefaultUiKernelGateway
