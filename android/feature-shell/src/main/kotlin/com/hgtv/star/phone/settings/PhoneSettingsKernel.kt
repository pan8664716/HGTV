// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.shared.player.uiKernel
import com.hgtv.star.phone.ui.PhoneDialog
import com.hgtv.star.player.host.KernelOption
import com.hgtv.star.shared.player.PlayerKernels

/**
 * 手机端内核选择。
 *
 * 与电视端共用 `uiKernel.localOptions()`：这里只列本机现在就能起播的内核。
 * 下载 / 更新 / 卸载统一在「内核管理」里完成，选择器不要求用户先更新。
 */
internal fun PhoneSettingsActivity.showPhoneKernelPicker() {
    showPhoneKernelPickerNow()
}

private fun PhoneSettingsActivity.showPhoneKernelPickerNow() {
    val options = uiKernel.localOptions(this)
    if (options.isEmpty()) {
        toastImpl("没有可用的播放内核")
        return
    }
    val labels = options.map { option ->
        val state = when {
            !option.compatible -> "不支持"
            option.installed -> if (option.id == settingsLibrary.playerKernel.id) "当前" else "已安装"
            else -> "未安装"
        }
        "${option.label}  ·  $state"
    }
    val selected = options.indexOfFirst { it.id == settingsLibrary.playerKernel.id }
    PhoneDialog(this, "播放内核")
        .message("内核在下次起播时生效；下载的内核保存在应用私有目录。")
        .choices(labels, selected) { index -> handleKernelChoice(options[index]) }
        .button("关闭")
        .show()
}

private fun PhoneSettingsActivity.handleKernelChoice(option: KernelOption) {
    when {
        !option.compatible -> toastImpl(option.incompatibility ?: "当前设备不支持这个内核")
        option.installed -> selectKernel(option)
        else -> toastImpl("这个内核还没有安装")
    }
}

private fun PhoneSettingsActivity.selectKernel(option: KernelOption) {
    settingsLibrary.playerKernel = PlayerKernel(option.id, option.label)
    toastImpl("播放内核已保存")
    // engineLock 会把会话开始时的内核钉到进程生命周期；失效动作必须在
    // 保存源头直接做——设置页保存时播放页可能根本没开，经 PhoneSession
    // 广播给播放页的路径会没人接（真机 17:34 三次杀进程实证）。
    PhoneServices.playbackRuntime.invalidateKernelPreference()
    // 播放页活着时再广播一次：立即按新内核重建当前集并续播。
    PhoneSession.notifyKernelPreferenceChanged()
    renderSettings()
}

/**
 * 内核管理：有更新的条目在右侧显示红点，点开后可以更新或卸载。
 *
 * 内置 exo / system 的“卸载”只会移除更高版本的动态插件，随后自动回到随包代码。
 */
internal fun PhoneSettingsActivity.showPhoneKernelManager() {
    if (!uiKernel.hasCatalog(this)) {
        toastImpl("正在获取在线内核…")
        uiKernel.refreshCatalog(this) { result ->
            if (isDestroyed) return@refreshCatalog
            result.onFailure { problem ->
                toastImpl("获取内核目录失败：${problem.message ?: "请稍后重试"}")
            }
            showPhoneKernelManagerNow()
        }
        return
    }
    showPhoneKernelManagerNow()
}

private fun PhoneSettingsActivity.showPhoneKernelManagerNow() {
    val options = uiKernel.manageOptions(this)
    if (options.isEmpty()) {
        toastImpl("没有可用的播放内核")
        return
    }
    val labels = options.map { option ->
        val version = when {
            option.updateAvailable -> "${option.installedVersionName} → ${option.latestVersionName}"
            option.installed -> option.installedVersionName
            else -> option.latestVersionName
        }.takeIf { it.isNotBlank() }
        buildString {
            append(option.label)
            append("  ·  ")
            append(option.managementState)
            if (version != null) {
                append("  ")
                append(version)
            }
        }
    }
    val badges = options.indices.filter { options[it].updateAvailable }.toSet()
    PhoneDialog(this, "内核管理")
        .message("内核只在更新后替换；播放选择器只显示本机已安装且可用的内核。")
        .choices(labels, -1, badges) { index ->
            showPhoneKernelActions(options[index])
        }
        .button("关闭")
        .show()
}

private fun PhoneSettingsActivity.showPhoneKernelActions(option: KernelOption) {
    val dialog = PhoneDialog(this, option.label)
    dialog.message(
        buildString {
            append("当前版本：")
            append(option.installedVersionName.ifBlank { "未安装" })
            if (option.updateAvailable) {
                append("\n可更新到：")
                append(option.latestVersionName)
            }
            if (option.hasBuiltIn) {
                append("\n随包内置版本始终保留，卸载动态插件后会回到内置版本。")
            }
            if (option.pluginFailed) {
                append("\n该插件加载失败，已暂时回退到内置版本；可以更新或卸载。")
            }
        },
    )
    if (option.updateAvailable) {
        dialog.button("更新内核", primary = true) {
            installPhoneKernelFromManager(option)
        }
    } else if (option.canInstall) {
        dialog.button("安装内核", primary = true) {
            installPhoneKernelFromManager(option)
        }
    }
    if (option.canUninstall) {
        dialog.button("卸载内核", danger = true) {
            uninstallPhoneKernelFromManager(option)
        }
    }
    dialog.button("关闭").show()
}

private fun PhoneSettingsActivity.installPhoneKernelFromManager(option: KernelOption) {
    toastImpl("正在下载 ${option.label}…")
    uiKernel.installFromUrl(this, option) { result ->
        if (isDestroyed) return@installFromUrl
        result.onSuccess { installed ->
            toastImpl("已安装 ${installed.label} ${installed.installedVersionName}")
            renderSettings()
        }.onFailure { problem ->
            toastImpl("内核安装失败：${problem.message ?: "请稍后重试"}")
        }
    }
}

private fun PhoneSettingsActivity.uninstallPhoneKernelFromManager(option: KernelOption) {
    uiKernel.uninstall(this, option.id) { result ->
        if (isDestroyed) return@uninstall
        result.onSuccess {
            if (!option.hasBuiltIn && settingsLibrary.playerKernel.id == option.id) {
                settingsLibrary.playerKernel = PlayerKernel.EXO
            }
            toastImpl("已卸载 ${option.label}")
            renderSettings()
        }.onFailure { problem ->
            toastImpl("卸载失败：${problem.message ?: "请稍后重试"}")
        }
    }
}
