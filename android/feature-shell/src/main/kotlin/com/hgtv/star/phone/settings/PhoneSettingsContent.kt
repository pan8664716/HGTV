// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import com.hgtv.star.phone.ui.PhoneDialog
import com.hgtv.star.phone.ui.PhoneSoft.applyWell
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.shared.content.ContentPlatformOption
import com.hgtv.star.shared.content.ContentPlatforms

/**
 * 手机端内容来源切换：**只列本机已装并加载的平台**。
 *
 * 线上安装 / 更新 / 卸载统一在「内容平台管理」，这里只做切换。
 */
internal fun PhoneSettingsActivity.showLocalSourceSwitcher() {
    if (!ContentPlatforms.hasCatalog() && ContentPlatforms.catalogUrl(this).isNotBlank()) {
        toastImpl("正在获取在线内容平台…")
        ContentPlatforms.refreshCatalog(this) { result ->
            if (isDestroyed) return@refreshCatalog
            result.onSuccess { showLocalSourceSwitcherNow() }
                .onFailure { problem ->
                    toastImpl("获取内容平台失败：${problem.message ?: "请稍后重试"}")
                    showLocalSourceSwitcherNow()
                }
        }
        return
    }
    showLocalSourceSwitcherNow()
}

private fun PhoneSettingsActivity.showLocalSourceSwitcherNow() {
    // 只列本机已装且已加载的平台；线上安装 / 更新在「内容平台管理」。
    val options = ContentPlatforms.options(this).filter { it.installed && it.loaded }
    if (options.isEmpty()) {
        toastImpl("本机还没有可用的内容来源；请在内容平台管理里安装")
        return
    }
    val activeId = ContentPlatforms.activePlatformId()
    val labels = options.map { option ->
        "${option.name}${if (option.id == activeId) "  ·  当前" else ""}"
    }
    val selected = options.indexOfFirst { it.id == activeId }
    PhoneDialog(this, "内容来源")
        .message("切换后首页、搜索、详情与播放会使用所选内容来源。")
        .choices(labels, selected) { index ->
            selectContentPlatform(options[index])
        }
        .button("关闭")
        .show()
}

private fun PhoneSettingsActivity.selectContentPlatform(option: ContentPlatformOption) {
    // 这里必须走 ContentService，否则旧的“聚合模式”不会被退出；
    // 表现就是：选中 Huangguo，但首页仍然合并/显示 Hongguo。
    if (!com.hgtv.star.shared.content.ContentService.selectSource(option.id)) {
        toastImpl("切换失败：平台未注册")
        return
    }
    toastImpl("内容来源：${option.name}")
    renderSettings()
}

/**
 * 内容平台管理（与内核管理同一套交互）：
 * 「可更新」条目挂行尾红点；点开行进入二级操作弹窗（更新 / 安装 / 卸载 /
 * 关闭）。卸载后条目回到线上状态，可随时重新安装；底部支持添加 GitHub 插件源地址。
 */
internal fun PhoneSettingsActivity.showContentPlatformManager() {
    if (!ContentPlatforms.hasCatalog() && ContentPlatforms.catalogUrl(this).isNotBlank()) {
        toastImpl("正在获取在线内容平台…")
        ContentPlatforms.refreshCatalog(this) { result ->
            if (isDestroyed) return@refreshCatalog
            result.onFailure { problem ->
                toastImpl("获取内容平台失败：${problem.message ?: "请稍后重试"}")
            }
            showContentPlatformManagerNow()
        }
        return
    }
    showContentPlatformManagerNow()
}

private fun PhoneSettingsActivity.showContentPlatformManagerNow() {
    val options = ContentPlatforms.manageOptions(this)
    val sourceLabel = ContentPlatforms.sourceLabel(this)
    val isDebugDefault = ContentPlatforms.isUsingDebugDefault(this)
    val sourceLine = when {
        sourceLabel.isNotBlank() && isDebugDefault -> "当前源：$sourceLabel（Debug 默认）"
        sourceLabel.isNotBlank() -> "当前源：$sourceLabel"
        else -> "当前源：未设置"
    }
    val guideLine = if (options.isEmpty()) {
        "尚未加载到可用插件，请点击「添加源地址」填入 GitHub 项目地址。"
    } else {
        "平台只在更新后替换；内容来源选择器只显示本机已安装且可用的平台。"
    }
    val dialog = PhoneDialog(this, "内容平台管理")
        .message("$sourceLine\n$guideLine")
    if (options.isNotEmpty()) {
        val labels = options.map { option ->
            val version = when {
                option.updateAvailable -> "${option.installedVersion} → ${option.latestVersion}"
                option.installed -> option.installedVersion
                else -> option.latestVersion
            }.takeIf { it.isNotBlank() }
            buildString {
                append(option.name)
                append("  ·  ")
                append(option.managementState)
                if (version != null) {
                    append("  ")
                    append(version)
                }
            }
        }
        val badges = options.indices.filter { options[it].updateAvailable }.toSet()
        dialog.choices(labels, -1, badges) { index ->
            showContentPlatformActions(options[index])
        }
    }
    dialog
        .button("添加源地址", primary = options.isEmpty()) {
            showAddContentSourceDialog()
        }
        .button("关闭")
        .show()
}

private fun PhoneSettingsActivity.showAddContentSourceDialog(prefill: String = "") {
    val input = EditText(this).apply {
        hint = "https://github.com/用户名/仓库名 或 用户名/仓库名"
        setHintTextColor(PhoneStyle.textFaint)
        setTextColor(PhoneStyle.text)
        phoneSize(if (settingsLandscape) 12 else 15)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        filters = arrayOf(InputFilter.LengthFilter(512))
        setSingleLine()
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(if (settingsLandscape) 40 else 46)
        setPadding(dp(14), 0, dp(14), 0)
        applyWell(PhoneStyle.well, 18f, 4f)
        if (prefill.isNotBlank()) {
            setText(prefill)
            setSelection(prefill.length)
        }
    }
    val sourceLabel = ContentPlatforms.sourceLabel(this)
    val guide = buildString {
        append("填入 GitHub 项目地址，应用会自动通过 gh 加速获取最新 Release 里的插件列表。")
        if (sourceLabel.isNotBlank()) {
            append("\n当前源：$sourceLabel")
        }
    }
    val dialog = PhoneDialog(this, "添加源地址")
    dialog.message(guide)
        .content(input)
        .button("取消")
        .button("获取插件", primary = true, keepOpen = true) {
            val raw = input.text?.toString().orEmpty().trim()
            if (ContentPlatforms.resolveGitHubSource(raw) == null) {
                toastImpl("请输入有效的 GitHub 项目地址（如 https://github.com/用户名/仓库名）")
                input.requestFocus()
                return@button
            }
            dialog.dismiss()
            applyContentSource(raw)
        }
        .show()
}

private fun PhoneSettingsActivity.applyContentSource(raw: String) {
    toastImpl("正在从 gh 加速获取插件列表…")
    ContentPlatforms.applySource(this, raw) { result ->
        if (isDestroyed) return@applySource
        result.onSuccess { loaded ->
            toastImpl("已加载 ${loaded.size} 个插件")
            renderSettings()
            showContentPlatformManagerNow()
        }.onFailure { problem ->
            PhoneDialog(this, "获取插件失败")
                .message(
                    "无法从该 GitHub 项目的 gh 加速 Release 获取插件列表：\n" +
                        (problem.message ?: "请检查项目地址、Release 及 content-plugins.json"),
                )
                .button("重新填写", primary = true) {
                    showAddContentSourceDialog(raw)
                }
                .button("关闭")
                .show()
        }
    }
}

private fun PhoneSettingsActivity.showContentPlatformActions(option: ContentPlatformOption) {
    val dialog = PhoneDialog(this, option.name)
    dialog.message(
        buildString {
            append("当前版本：")
            append(option.installedVersion.ifBlank { "未安装" })
            if (option.updateAvailable) {
                append("\n可更新到：")
                append(option.latestVersion)
            }
            if (option.hasBuiltIn) {
                append("\n随包内置版本始终保留，卸载后重启应用会自动恢复。")
            }
        },
    )
    if (option.updateAvailable) {
        dialog.button("更新平台", primary = true) {
            installContentPlatformFromManager(option)
        }
    } else if (option.canInstall && !option.installed) {
        dialog.button("安装平台", primary = true) {
            installContentPlatformFromManager(option)
        }
    }
    if (option.installed && option.loaded) {
        dialog.button("切换来源", primary = true) {
            if (com.hgtv.star.shared.content.ContentService.selectSource(option.id)) {
                toastImpl("内容来源：${option.name}")
                renderSettings()
            } else {
                toastImpl("切换失败：来源未加载")
            }
        }
    }
    if (option.canUninstall) {
        dialog.button("卸载平台", danger = true) {
            confirmContentPlatformUninstall(option)
        }
    }
    dialog.button("关闭").show()
}

private fun PhoneSettingsActivity.installContentPlatformFromManager(option: ContentPlatformOption) {
    toastImpl("正在下载 ${option.name}…")
    ContentPlatforms.installFromUrl(this, option) { result ->
        if (isDestroyed) return@installFromUrl
        result.onSuccess { installed ->
            toastImpl("已安装 ${installed.name} ${installed.installedVersion}")
            renderSettings()
            showContentPlatformManager()
        }.onFailure { problem ->
            toastImpl("内容平台下载失败：${problem.message ?: "请稍后重试"}")
        }
    }
}

private fun PhoneSettingsActivity.confirmContentPlatformUninstall(option: ContentPlatformOption) {
    PhoneDialog(this, "卸载 ${option.name}")
        .message(
            if (option.hasBuiltIn) {
                "卸载后重启应用会自动恢复随包版本，不会影响其它功能。"
            } else {
                "卸载后这个平台会从内容来源选择器里消失；线上版本可随时重新安装。"
            },
        )
        .button("取消")
        .button("卸载", danger = true) {
            val removed = ContentPlatforms.uninstallPlugin(this, option.id)
            if (removed) {
                toastImpl("已卸载 ${option.name}")
            } else {
                toastImpl("卸载失败：${option.name} 正在使用中")
            }
            renderSettings()
            showContentPlatformManager()
        }
        .show()
}
