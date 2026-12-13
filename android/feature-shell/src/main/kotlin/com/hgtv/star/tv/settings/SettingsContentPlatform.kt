// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.shared.content.uiContent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.hgtv.star.shared.compat.attachedToWindow
import com.hgtv.star.core.PhoneSearchServer
import com.hgtv.star.tv.ButtonSize
import com.hgtv.star.tv.ButtonTone
import com.hgtv.star.tv.TvButton
import com.hgtv.star.tv.TvDialog
import com.hgtv.star.tv.TvSettingButton
import com.hgtv.star.tv.TvStyle
import com.hgtv.star.tv.list.showCatalog
import com.hgtv.star.shared.compat.DeviceForm
import com.hgtv.star.shared.compat.DeviceFormSelection
import com.hgtv.star.shared.compat.lowEndTv
import com.hgtv.star.shared.ProjectInfo
import com.hgtv.star.shell.R

internal fun TvMainActivity.showAboutDialog(anchor: View) {
    val dialog=TvDialog(this,UiText.get(com.hgtv.star.shared.R.string.ui_0034))
    dialog.message(UiText.get(com.hgtv.star.shared.R.string.ui_0170, AppVersion.name))
    dialog.message("GitHub：${ProjectInfo.GITHUB}")
    dialog.message(UiText.get(com.hgtv.star.shared.R.string.ui_0022, ProjectInfo.TELEGRAM))
    dialog.message(UiText.get(com.hgtv.star.shared.R.string.ui_0132))
    dialog.button(UiText.get(com.hgtv.star.shared.R.string.ui_0035)) {}
    dialog.show(anchor)
}

internal fun TvMainActivity.deviceFormSettingLabel(): String {
    return DeviceForm.ofStored(library.deviceForm)?.label ?: "未选择"
}

internal fun TvMainActivity.openDeviceFormSelector() {
    startActivityForResult(
        DeviceFormSelection.intent(
            this,
            firstRun=false,
            currentForm=DeviceForm.ofStored(library.deviceForm)?.let { DeviceForm.storedValue(it) },
            tvStyle=true,
        ),
        REQUEST_DEVICE_FORM,
    )
}

/**
 * 电视端的来源选择：只做切换，不在这里安装插件。
 *
 * 安装/卸载放在内容平台管理；电视只负责在已安装来源之间切换。
 */
fun TvMainActivity.showSourcesPicker(anchor: TvButton) {
    val sources = uiContent.sources()
    if (sources.isEmpty()) {
        showHint("还没有可用的内容来源")
        return
    }
    val active = uiContent.activeSourceId()
    val labels = sources.map {
        "${it.name}${if (it.id == active) "  ·  当前" else ""}"
    }
    val selected = sources.indexOfFirst { it.id == active }.coerceAtLeast(0)
    val dialog = TvDialog(this, "内容来源")
    dialog.message("切换后首页、搜索、详情与播放会使用所选内容来源。")
    dialog.choices(labels, selected) { index ->
        val source = sources[index]
        uiContent.selectSource(source.id)
        uiContent.setMode(
            com.hgtv.star.shared.content.SourceMode.SINGLE,
        )
        resetForSourceSwitch()
        anchor.text = "内容来源  ·  ${source.name}"
        showHint("已切换到 ${source.name}")
        showCatalog(load = true)
    }
    dialog.button(UiText.get(com.hgtv.star.shared.R.string.ui_0046))
    tvTools.show(dialog, anchor)
}

/**
 * 电视端内容平台选择。
 *
 * 与手机端同一份 [com.hgtv.star.shared.content.ContentPlatforms.options]：
 * 已安装的直接切换；仓库里有新版本时先下载、校验、安装再切换。
 */
fun TvMainActivity.showContentPlatformPicker(anchor: TvButton) {
    val platforms = com.hgtv.star.shared.content.ContentPlatforms
    // 只有“内容平台管理”入口允许请求源端；内容来源选择器始终只读本地。
    if (platforms.catalogUrl(this).isNotBlank()) {
        showHint("正在检查内容平台更新…")
        platforms.refreshCatalog(this) { result ->
            if (isDestroyed) return@refreshCatalog
            result.onFailure { problem ->
                showHint("获取内容平台失败：${problem.message ?: "请稍后重试"}")
            }
            if (result.isSuccess && anchor is TvSettingButton) {
                anchor.setBadge(platforms.hasUpdates(this))
            }
            showContentPlatformManagerNow(anchor)
        }
        return
    }
    showContentPlatformManagerNow(anchor)
}

/**
 * 电视端内容平台管理（与内核管理同一套交互）：
 * 平台行带状态与版本箭头，「可更新」条目挂行尾红点；点开行进入二级操作弹窗
 * （更新 / 安装 / 卸载 / 关闭）。卸载后条目回到线上状态，可随时重新安装；
 * 底部提供「添加源地址」供手机扫码填写 GitHub 项目地址。
 */
internal fun TvMainActivity.showContentPlatformManagerNow(anchor: TvButton) {
    val platforms = com.hgtv.star.shared.content.ContentPlatforms
    val options = platforms.manageOptions(this)
    val sourceLabel = platforms.sourceLabel(this)
    val isDebugDefault = platforms.isUsingDebugDefault(this)
    val sourceLine = when {
        sourceLabel.isNotBlank() && isDebugDefault -> "当前源：$sourceLabel（Debug 默认）"
        sourceLabel.isNotBlank() -> "当前源：$sourceLabel"
        else -> "当前源：未设置"
    }
    val guideLine = if (options.isEmpty()) {
        "尚未加载到可用插件，请点击「添加源地址」扫码填入 GitHub 项目地址。"
    } else {
        "平台更新会在后台下载，下次启动应用后生效；内容来源选择器只显示本机已安装且可用的平台。"
    }
    val dialog = TvDialog(this, "内容平台管理")
    dialog.message("$sourceLine\n$guideLine")
    if (options.isNotEmpty()) {
        val labels = options.map { option ->
            val version = when {
                option.updateAvailable || option.stagedUpdate ->
                    "${option.installedVersion} → ${option.latestVersion}"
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
        dialog.choices(labels, -1, badges = badges) { index ->
            showContentPlatformActions(options[index], anchor)
        }
    }
    dialog.button(
        "添加源地址",
        tone = if (options.isEmpty()) ButtonTone.PRIMARY else ButtonTone.SECONDARY,
        icon = R.drawable.ic_key_scan_qr,
    ) {
        showAddContentSourceQr(anchor)
    }
    dialog.button(UiText.get(com.hgtv.star.shared.R.string.ui_0046), icon = R.drawable.ic_menu_close)
    tvTools.show(dialog, anchor)
}

internal fun TvMainActivity.showAddContentSourceQr(anchor: TvButton) {
    val platforms = com.hgtv.star.shared.content.ContentPlatforms
    tvTools.phoneInput(
        anchor = anchor,
        title = "添加源地址",
        instructions = "用手机相机扫下面的码，打开电视发的一次性页面\n" +
            "填入 GitHub 项目地址（如 https://github.com/用户名/仓库名）\n" +
            "发送后电视会自动通过 gh 加速获取最新 Release 里的插件列表",
        form = PhoneSearchServer.Form.pluginSource,
        validate = { raw ->
            if (platforms.resolveGitHubSource(raw) == null) {
                "请输入有效的 GitHub 项目地址（如 https://github.com/用户名/仓库名 或 用户名/仓库名）"
            } else {
                null
            }
        },
    ) { raw ->
        showCenterLoading("正在从 gh 加速获取插件列表…")
        platforms.applySource(this, raw) { result ->
            if (isDestroyed) return@applySource
            hideCenterLoading()
            result.onSuccess { loaded ->
                anchor.let {
                    if (it is TvSettingButton) it.setBadge(platforms.hasUpdates(this))
                }
                showHint("已加载 ${loaded.size} 个内容平台")
                showContentPlatformManagerNow(anchor)
            }.onFailure { problem ->
                val errorDialog = TvDialog(this, "获取插件失败")
                errorDialog.message(
                    "无法从该 GitHub 项目的 gh 加速 Release 获取插件列表：\n" +
                        (problem.message ?: "请检查项目地址、Release 及 content-plugins.json"),
                )
                errorDialog.button(
                    "重新扫码",
                    tone = ButtonTone.PRIMARY,
                    icon = R.drawable.ic_key_scan_qr,
                ) {
                    showAddContentSourceQr(anchor)
                }
                errorDialog.button("返回", icon = R.drawable.ic_menu_close) {
                    showContentPlatformManagerNow(anchor)
                }
                tvTools.show(errorDialog, anchor)
            }
        }
    }
}

internal fun TvMainActivity.showContentPlatformActions(
    option: com.hgtv.star.shared.content.ContentPlatformOption,
    anchor: TvButton,
) {
    val dialog = TvDialog(this, option.name)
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
            if (option.stagedUpdate) {
                append("\n新版本 ${option.latestVersion} 已下载，下次启动应用后生效。")
            }
        },
    )
    if (option.updateAvailable) {
        dialog.button("更新平台", tone = ButtonTone.PRIMARY) {
            installContentPlatformFromManager(option, anchor)
        }
    } else if (option.canInstall && !option.installed) {
        dialog.button("安装平台", tone = ButtonTone.PRIMARY) {
            installContentPlatformFromManager(option, anchor)
        }
    }
    if (option.installed && option.loaded) {
        dialog.button("切换来源", tone = ButtonTone.PRIMARY) {
            val selected = uiContent.selectSource(option.id)
            if (selected) {
                resetForSourceSwitch()
                showHint("已切换到 ${option.name}")
                showCatalog(load = true)
            } else {
                showHint("切换失败：来源未加载")
            }
        }
    }
    if (option.canUninstall) {
        dialog.button("卸载平台", tone = ButtonTone.DANGER) {
            confirmContentPlatformUninstall(option, anchor)
        }
    }
    dialog.button(UiText.get(com.hgtv.star.shared.R.string.ui_0046))
    tvTools.show(dialog, anchor)
}

internal fun TvMainActivity.installContentPlatformFromManager(
    option: com.hgtv.star.shared.content.ContentPlatformOption,
    anchor: TvButton,
) {
    showHint("正在下载 ${option.name}…")
    com.hgtv.star.shared.content.ContentPlatforms.installFromUrl(this, option) { result ->
        if (isDestroyed) return@installFromUrl
        result.onSuccess { installed ->
            showHint("已安装 ${installed.name} ${installed.installedVersion}")
            anchor?.let { if (it is TvSettingButton) it.setBadge(com.hgtv.star.shared.content.ContentPlatforms.hasUpdates(this)) }
            showContentPlatformManagerNow(anchor)
        }.onFailure { problem ->
            showHint("内容平台下载失败：${problem.message ?: "请稍后重试"}")
        }
    }
}

internal fun TvMainActivity.confirmContentPlatformUninstall(
    option: com.hgtv.star.shared.content.ContentPlatformOption,
    anchor: TvButton,
) {
    val dialog = TvDialog(this, "卸载 ${option.name}")
    dialog.message(
        if (option.hasBuiltIn) {
            "卸载后重启应用会自动恢复随包版本，不会影响其它功能。"
        } else {
            "卸载后这个平台会从内容来源选择器里消失；线上版本可随时重新安装。"
        },
    )
    dialog.button("取消")
    dialog.button("卸载", tone = ButtonTone.DANGER) {
        val removed = com.hgtv.star.shared.content.ContentPlatforms.uninstallPlugin(this, option.id)
        if (removed) {
            showHint("已卸载 ${option.name}")
        } else {
            showHint("卸载失败：${option.name} 正在使用中")
        }
        anchor?.let { if (it is TvSettingButton) it.setBadge(com.hgtv.star.shared.content.ContentPlatforms.hasUpdates(this)) }
        showContentPlatformManagerNow(anchor)
    }
    dialog.show()
}

internal fun settingsPageIndexOf(view: View): Int? {
    var node: View?=view
    while(node!=null) {
        val tag=node.tag as? String
        if(tag!=null && tag.startsWith(SETTINGS_TAG_PAGE_PREFIX)) {
            return tag.removePrefix(SETTINGS_TAG_PAGE_PREFIX).toIntOrNull()
        }
        node=node.parent as? View
    }
    return null
}
fun TvMainActivity.switchSettingsTab(index: Int,focusContent: Boolean=false) {
    if(index !in SETTINGS_TABS.indices) return
    if(index!=settingsTab) {
        settingsTab=index
        settingsTabChips.forEachIndexed { i,chip ->
            (chip as? ToggleChip)?.setActive(i==index)
            chip.contentDescription=SETTINGS_TABS[i]+if(i==index) UiText.get(com.hgtv.star.shared.R.string.ui_0281) else ""
        }
        SETTINGS_TABS.indices.forEach { i ->
            findTagged(root,SETTINGS_TAG_PAGE_PREFIX+i)?.visibility=if(i==index) View.VISIBLE else View.GONE
        }
        settingsScroll?.scrollTo(0,0)
        refreshSettingsTabLanding()
    }
    if(focusContent) {
        val first=findTagged(root,SETTINGS_TAG_PAGE_PREFIX+index)?.let(::firstFocusableIn)
        if(first!=null) { focusHead(first); return }
    }
    settingsTabChips.getOrNull(index)?.takeIf { it.attachedToWindow }?.requestFocus()
}
fun TvMainActivity.refreshSettingsTabLanding() {
    val active=settingsTab.coerceIn(0,SETTINGS_TABS.lastIndex)
    SETTINGS_TABS.indices.forEach { index ->
        val chip=settingsTabChips.getOrNull(index) ?: return@forEach
        val first=findTagged(root,SETTINGS_TAG_PAGE_PREFIX+index)?.let(::firstFocusableIn) ?: return@forEach
        chip.nextFocusDownId=first.id
        val top=settingsTopRows(index)
        (top.ifEmpty { listOf(first) }).forEach { it.nextFocusUpId=chip.id }
    }
    val landing=findTagged(root,SETTINGS_TAG_PAGE_PREFIX+active)?.let(::firstFocusableIn) ?: return
    navIcons().forEach { it.nextFocusDownId=landing.id }
    findTagged(root,"nav:recommend")?.let { it.nextFocusDownId=landing.id }
}
internal fun firstFocusableIn(view: View): View? {
    if(view.visibility!=View.VISIBLE) return null
    if(view !is ViewGroup) return if(view.isFocusable) view else null
    for(index in 0 until view.childCount) firstFocusableIn(view.getChildAt(index))?.let { return it }
    return null
}
fun TvMainActivity.showHint(message: String) {
    if(message.isBlank()) return
    runCatching { tvTools.toast(message) }
}

