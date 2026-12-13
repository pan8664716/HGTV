// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.shared.player.uiKernel
import com.hgtv.star.shared.player.PlayerKernels
import com.hgtv.star.core.DANMAKU_MERGE_MIN_RANGE
import com.hgtv.star.core.DanmakuMode
import com.hgtv.star.core.DanmakuSpeed
import com.hgtv.star.core.DanmakuStyle
import com.hgtv.star.core.EpisodePageSize
import com.hgtv.star.core.MainSwipeMode
import com.hgtv.star.core.PLAYER_PANEL_TIMEOUT_RANGE
import com.hgtv.star.core.PlaybackQuality
import com.hgtv.star.core.PlaybackSpeed
import com.hgtv.star.core.VideoDecoderMode
import com.hgtv.star.core.VideoFrameMode
import android.widget.EditText
import com.hgtv.star.content.api.PlatformSettingGroup
import com.hgtv.star.phone.ui.PhoneDialog
import com.hgtv.star.phone.ui.PhoneSoft.applyWell
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneUiScale
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.shared.compat.DeviceForm
import com.hgtv.star.shared.content.PlatformSettingsCoordinator
import com.hgtv.star.shared.content.SettingIntent
import com.hgtv.star.shared.content.SettingUiEffect
import com.hgtv.star.shared.feature.settings.SettingRowSpec
import com.hgtv.star.shared.feature.settings.SettingsController
import kotlin.math.roundToInt

internal fun PhoneSettingsActivity.renderSpecs(specs: List<SettingRowSpec>) {
    specs.forEach { spec ->
        val mounted = PlatformSettingsCoordinator.isMountedKey(spec.id)
        when (spec) {
            is SettingRowSpec.Section -> sectionImpl(spec.title)
            is SettingRowSpec.ThemeGrid -> themeGrid()
            is SettingRowSpec.Choice -> rowImpl(spec.title, spec.value, enabled = spec.enabled) {
                val selected = spec.optionIds.indexOf(spec.selectedId)
                    .takeIf { it >= 0 }
                    ?: spec.options.indexOf(spec.value).coerceAtLeast(0)
                pickImpl(spec.title, spec.options, selected) { index ->
                    val optionId = spec.optionIds.getOrElse(index) { "" }
                    val label = spec.options.getOrElse(index) { "" }
                    confirmPhoneMountedIfNeeded(spec.confirmTitle, spec.confirmMessage, spec.title) {
                        if (mounted) {
                            dispatchMountedSetting(
                                spec.id,
                                SettingIntent.Choice(index, optionId, label),
                            )
                        } else {
                            applyChoiceImpl(spec.id, index)
                            renderSettings()
                        }
                    }
                }
            }
            is SettingRowSpec.Switch -> switchImpl(spec.title, spec.checked, enabled = spec.enabled) { checked ->
                if (spec.confirmMessage.isNotBlank()) {
                    renderSettings()
                    confirmPhoneMountedIfNeeded(spec.confirmTitle, spec.confirmMessage, spec.title) {
                        if (mounted) {
                            dispatchMountedSetting(spec.id, SettingIntent.Switch(checked))
                        } else {
                            applySwitchImpl(spec.id, checked)
                            renderSettings()
                        }
                    }
                } else if (mounted) {
                    dispatchMountedSetting(spec.id, SettingIntent.Switch(checked))
                } else {
                    applySwitchImpl(spec.id, checked)
                    renderSettings()
                }
            }
            is SettingRowSpec.Slider -> sliderImpl(
                spec.title,
                spec.min,
                spec.max,
                spec.step,
                spec.value,
                { value ->
                    if (mounted) spec.formatValue(value) else valueLabelForImpl(spec.id, value)
                },
                enabled = spec.enabled,
            ) { value ->
                if (mounted) {
                    dispatchMountedSetting(spec.id, SettingIntent.Slider(value), rerender = false)
                } else {
                    applySliderImpl(spec.id, value)
                }
            }
            is SettingRowSpec.Action -> actionImpl(
                spec.title,
                spec.subtitle,
                spec.badge,
                enabled = spec.enabled,
            ) {
                confirmPhoneMountedIfNeeded(spec.confirmTitle, spec.confirmMessage, spec.title) {
                    if (mounted) {
                        dispatchMountedSetting(spec.id, SettingIntent.Action)
                    } else {
                        applyActionImpl(spec.id)
                    }
                }
            }
            is SettingRowSpec.Hint -> hintImpl(spec.text)
        }
    }
}

private fun PhoneSettingsActivity.confirmPhoneMountedIfNeeded(
    confirmTitle: String,
    confirmMessage: String,
    fallbackTitle: String,
    onOk: () -> Unit,
) {
    if (confirmMessage.isBlank()) {
        onOk()
        return
    }
    confirmImpl(confirmTitle.ifBlank { fallbackTitle }, confirmMessage, false, onOk)
}

internal fun PhoneSettingsActivity.platformSettingSpecs(page: String): List<SettingRowSpec> =
    platformSettingsCoordinator.flatSpecsFor(page)

private fun PhoneSettingsActivity.dispatchMountedSetting(
    specId: String,
    intent: SettingIntent,
    rerender: Boolean = true,
) {
    val pageKey = when (settingsPage) {
        PhoneSettingsPage.SYSTEM -> PlatformSettingGroup.PAGE_SYSTEM
        else -> PlatformSettingGroup.PAGE_CONTENT
    }
    val outcome = platformSettingsCoordinator.dispatch(specId, intent, pageKey)
    if (rerender || !outcome.applied) {
        renderSettings()
    }
    outcome.effects.forEach { effect ->
        when (effect) {
            is SettingUiEffect.Toast -> toastImpl(effect.message)
            is SettingUiEffect.Invalidate -> Unit
            is SettingUiEffect.OpenDeviceIdSettings -> showDeviceIdSettings()
            is SettingUiEffect.RequestTextInput -> showMountedTextInputDialog(effect)
        }
    }
}

private fun PhoneSettingsActivity.showMountedTextInputDialog(effect: SettingUiEffect.RequestTextInput) {
    val input = EditText(this).apply {
        hint = effect.hint.ifBlank { "请输入内容" }
        setHintTextColor(PhoneStyle.textFaint)
        setTextColor(PhoneStyle.text)
        phoneSize(if (settingsLandscape) 12 else 15)
        setSingleLine()
        gravity = android.view.Gravity.CENTER_VERTICAL
        minHeight = dp(if (settingsLandscape) 40 else 46)
        setPadding(dp(14), 0, dp(14), 0)
        applyWell(PhoneStyle.well, 18f, 4f)
    }
    PhoneDialog(this, effect.title).apply {
        if (effect.message.isNotBlank()) message(effect.message)
        content(input)
        button("取消")
        button("保存", primary = true) {
            dispatchMountedSetting(
                effect.specId,
                SettingIntent.SubmitInput(input.text?.toString().orEmpty()),
            )
        }
    }.show()
}

internal fun PhoneSettingsActivity.renderUnifiedPlayback() {
    renderSpecs(
        listOfNotNull(
            SettingRowSpec.Section("播放偏好"),
            SettingRowSpec.Choice(
                SettingsController.ID_QUALITY,
                "默认清晰度",
                "${settingsLibrary.maxQuality}P",
                PlaybackQuality.options.map { "${it}P" },
            ),
            SettingRowSpec.Slider(
                SettingsController.ID_SPEED,
                "默认倍速",
                settingsLibrary.playbackSpeed,
                PlaybackSpeed.MIN,
                PlaybackSpeed.MAX,
                PlaybackSpeed.STEP,
                PlaybackSpeed.label(settingsLibrary.playbackSpeed),
            ),
            SettingRowSpec.Choice(
                SettingsController.ID_FRAME,
                "画面模式",
                settingsLibrary.frameMode.label,
                VideoFrameMode.entries.map { it.label },
            ),
            SettingRowSpec.Choice(
                SettingsController.ID_DECODER,
                "视频解码",
                settingsLibrary.decoderMode.label,
                VideoDecoderMode.entries.map { it.label },
            ),
            SettingRowSpec.Hint(
                "decoder.hint",
                "硬件省电、4K 更稳；软件兼容性更好，花屏、绿屏、有声无画时换它。改完下一次起播生效。",
            ),
            if (PlayerKernels.DYNAMIC_KERNELS_ENABLED) {
                SettingRowSpec.Action(
                    SettingsController.ID_KERNEL,
                    "播放内核",
                    uiKernel.label(this, settingsLibrary.playerKernel),
                )
            } else {
                null
            },
            if (PlayerKernels.DYNAMIC_KERNELS_ENABLED) {
                SettingRowSpec.Action(
                    "kernel.manager",
                    "内核管理",
                    if (uiKernel.hasUpdates(this)) {
                        "有内核可更新"
                    } else {
                        "安装、更新或卸载内核"
                    },
                    badge = uiKernel.hasUpdates(this),
                )
            } else {
                null
            },
            SettingRowSpec.Slider(
                SettingsController.ID_VIDEO_SCALE,
                "画面缩放",
                settingsLibrary.videoScale,
                1f,
                100f,
                1f,
                "${settingsLibrary.videoScale.roundToInt()}%",
            ),
            SettingRowSpec.Switch("playback.autoNext", "自动连播", settingsLibrary.autoNext),
            SettingRowSpec.Switch(
                SettingsController.ID_BACKGROUND_PIP,
                "后台小窗播放",
                settingsLibrary.backgroundPip,
            ),
            SettingRowSpec.Hint(
                "background.pip.hint",
                "Android 8.0 及以上可用。播放中退到后台会用系统画中画继续显示视频，小窗方向跟随离开前的横竖屏。",
            ),
            SettingRowSpec.Switch(
                SettingsController.ID_BACKGROUND_AUDIO,
                "后台听剧",
                settingsLibrary.backgroundAudio,
            ),
            SettingRowSpec.Hint(
                "background.audio.hint",
                "开启后，播放中退到后台会继续播放声音，并保留锁屏与通知栏控制；需要允许通知权限。与后台小窗同时开启时优先使用小窗。",
            ),
            SettingRowSpec.Slider(
                "playback.seekStep",
                "快进快退",
                settingsLibrary.seekStep.toFloat(),
                2f,
                20f,
                1f,
                "${settingsLibrary.seekStep} 秒",
            ),
            SettingRowSpec.Section("播放显示"),
            SettingRowSpec.Switch("play.title", "剧名", settingsLibrary.playerTitle),
            SettingRowSpec.Switch("play.episode", "剧集", settingsLibrary.playerEpisode),
            SettingRowSpec.Switch("play.speed", "网速", settingsLibrary.playerSpeed),
            SettingRowSpec.Switch("play.clock", "时间", settingsLibrary.playerClock),
            SettingRowSpec.Slider(
                "play.panelTimeout",
                "自动收起时间",
                settingsLibrary.playerPanelTimeout.toFloat(),
                PLAYER_PANEL_TIMEOUT_RANGE.first.toFloat(),
                PLAYER_PANEL_TIMEOUT_RANGE.last.toFloat(),
                1f,
                "${settingsLibrary.playerPanelTimeout} 秒",
            ),
            SettingRowSpec.Section("弹幕设置"),
            SettingRowSpec.Choice(
                SettingsController.ID_DANMAKU_MODE,
                "显示方式",
                settingsLibrary.danmakuMode.optionLabel,
                DanmakuMode.entries.map { it.optionLabel },
            ),
            SettingRowSpec.Choice(
                SettingsController.ID_DANMAKU_SPEED,
                "弹幕速度",
                settingsLibrary.danmakuSpeed.label,
                DanmakuSpeed.entries.map { it.label },
            ),
            SettingRowSpec.Switch(
                SettingsController.ID_DANMAKU_MERGE,
                "相同弹幕聚合",
                settingsLibrary.danmakuMerge,
            ),
            SettingRowSpec.Switch(
                SettingsController.ID_DANMAKU_EFFECTS,
                "开启弹幕特效",
                settingsLibrary.danmakuEffects,
            ),
            SettingRowSpec.Slider(
                SettingsController.ID_DANMAKU_MERGE_MIN,
                "聚合条数",
                settingsLibrary.danmakuMergeMin.toFloat(),
                DANMAKU_MERGE_MIN_RANGE.first.toFloat(),
                DANMAKU_MERGE_MIN_RANGE.last.toFloat(),
                1f,
                "${settingsLibrary.danmakuMergeMin} 条",
            ),
            SettingRowSpec.Slider(
                "danmaku.phoneScale",
                "弹幕大小",
                PhoneDanmakuSize.percent(this).toFloat(),
                PhoneDanmakuSize.MIN_PERCENT.toFloat(),
                PhoneDanmakuSize.MAX_PERCENT.toFloat(),
                PhoneDanmakuSize.STEP_PERCENT.toFloat(),
                PhoneDanmakuSize.label(PhoneDanmakuSize.percent(this).toFloat()),
            ),
            SettingRowSpec.Slider(
                SettingsController.ID_DANMAKU_ALPHA,
                "弹幕透明度",
                settingsLibrary.danmakuAlpha,
                DanmakuStyle.ALPHA_MIN,
                DanmakuStyle.ALPHA_MAX,
                DanmakuStyle.ALPHA_STEP,
                DanmakuStyle.percent(settingsLibrary.danmakuAlpha),
            ),
        )
    )
}

internal fun PhoneSettingsActivity.renderUnifiedAppearance() {
    val scale = PhoneUiScale.sizeOf(PhoneUiScale.value)
    renderSpecs(
        listOf(
            SettingRowSpec.Section("外观与布局"),
            SettingRowSpec.Choice(
                SettingsController.ID_LAUNCH_TAB,
                "打开应用进入",
                launchTabTitle(settingsLibrary.phoneLaunchTab),
                com.hgtv.star.core.AppConfig.Navigation.PHONE_TAB_KEYS.map { launchTabTitle(it) },
            ),
            SettingRowSpec.Choice(
                "appearance.uiScale",
                "UI大小",
                scale.label,
                PhoneUiScale.sizes.map { it.label },
            ),
            SettingRowSpec.Choice(
                "appearance.columns",
                "列表每行",
                "${settingsLibrary.gridColumns + 3} 张",
                listOf(UiText.get(com.hgtv.star.shared.R.string.ui_0337), UiText.get(com.hgtv.star.shared.R.string.ui_0338), UiText.get(com.hgtv.star.shared.R.string.ui_0339)),
            ),
            SettingRowSpec.Choice(
                SettingsController.ID_RECOMMEND_SWIPE,
                "页面左右滑动",
                settingsLibrary.mainSwipeMode.label,
                MainSwipeMode.entries.map { it.label },
            ),
            SettingRowSpec.Hint(
                "appearance.swipe.hint",
                "全部滑动=页面内翻页和切换底部导航都生效；仅页面滑动=只在当前导航内翻页；仅导航栏滑动=只切换底部导航。",
            ),
            SettingRowSpec.Section("主题外观"),
            SettingRowSpec.ThemeGrid(selected = PhoneStyle.theme.storedValue),
        )
    )
}

internal fun PhoneSettingsActivity.renderUnifiedRecommend() {
    renderSpecs(
        listOf(
            SettingRowSpec.Section("内容管理与来源"),
            SettingRowSpec.Action(
                "content.platform",
                "内容平台管理",
                com.hgtv.star.shared.content.ContentPlatforms.platforms()
                    .firstOrNull {
                        it.id == com.hgtv.star.shared.content.ContentPlatforms.activePlatformId()
                    }
                    ?.name ?: "未安装",
            ),
            SettingRowSpec.Action(
                "content.sources",
                "内容来源",
                "切换本机已安装的内容来源",
            ),
            SettingRowSpec.Action(
                "recommend.unhide",
                "恢复隐藏的剧集",
                "${settingsLibrary.hidden().size} 部",
            ),
            SettingRowSpec.Choice(
                "recommend.episodePage",
                "选集每页",
                "${settingsLibrary.episodePageSize} 集",
                EpisodePageSize.phoneOptions.map { "$it 集" },
            ),
        ) + platformSettingSpecs(PlatformSettingGroup.PAGE_CONTENT)
    )
}

internal fun PhoneSettingsActivity.renderUnifiedSystem() {
    val deviceLabel = DeviceForm.ofStored(settingsLibrary.deviceForm)?.label ?: "未选择"
    renderSpecs(
        listOf(
            SettingRowSpec.Section("数据维护"),
            SettingRowSpec.Action(SettingsController.ID_EXPORT_BACKUP, "导出备份", "存成 JSON 文件"),
            SettingRowSpec.Action(SettingsController.ID_IMPORT_BACKUP, "从备份恢复", "合并收藏、记录与设置"),
            SettingRowSpec.Action(SettingsController.ID_RESET_APP, "清空应用缓存", "恢复成刚安装的样子"),
            SettingRowSpec.Action(SettingsController.ID_RESTORE_DEFAULTS, "恢复默认设置", "只重置偏好"),
            SettingRowSpec.Section("设备与性能"),
            SettingRowSpec.Action(
                "system.update",
                "检查更新",
                if (settingsUpdateState.hasUpdate) "发现新版本" else "手动检查",
                badge = settingsUpdateState.hasUpdate,
            ),
            SettingRowSpec.Switch(
                SettingsController.ID_REDUCE_ANIM,
                "减少动画优化性能",
                settingsLibrary.reduceAnim,
            ),
            SettingRowSpec.Switch(SettingsController.ID_DEBUG_MODE, "调试模式", settingsLibrary.debugMode),
            SettingRowSpec.Action("system.about", "关于", "版本 ${appVersionName()}"),
            SettingRowSpec.Action(SettingsController.ID_DEVICE_FORM, "设备类型", deviceLabel),
        ) + platformSettingSpecs(PlatformSettingGroup.PAGE_SYSTEM)
    )
}

internal fun PhoneSettingsActivity.applyActionImpl(id: String) {
    when (id) {
        SettingsController.ID_EXPORT_BACKUP -> exportBackup()
        SettingsController.ID_IMPORT_BACKUP -> importBackup()
        SettingsController.ID_RESET_APP -> confirmImpl(
            "清空应用缓存",
            "本机的收藏、观看记录、搜索历史与设置也会一并清空，且无法找回。清空完成后应用会自动重启。",
            true,
        ) { performReset() }
        SettingsController.ID_RESTORE_DEFAULTS -> confirmImpl(
            "恢复默认设置",
            "把播放、弹幕、推荐、外观相关的偏好恢复成出厂值，收藏与历史不受影响。",
            false,
        ) {
            settingsControllerInstance.restoreDefaults()
            renderSettings(resetScroll = true)
        }
        "system.about" -> showAboutDialog()
        "system.update" -> showUpdateDialog()
        "system.deviceId" -> showDeviceIdSettings()
        SettingsController.ID_DEVICE_FORM -> openDeviceFormSelector()
        "platform.deviceId" -> showDeviceIdSettings()
        SettingsController.ID_KERNEL -> showPhoneKernelPicker()
        "kernel.manager" -> showPhoneKernelManager()
        "content.platform" -> showContentPlatformManager()
        "content.sources" -> showLocalSourceSwitcher()
        "recommend.unhide" -> {
            val count = settingsLibrary.hidden().size
            if (count == 0) {
                toastImpl("没有被隐藏的剧集")
            } else {
                confirmImpl(
                    "恢复隐藏的剧集",
                    "把首页隐藏过的 $count 部剧全部放回列表？",
                    false,
                ) {
                    settingsLibrary.unhideAll()
                    toastImpl("已恢复 $count 部")
                    renderSettings()
                }
            }
        }
    }
}

internal fun PhoneSettingsActivity.valueLabelForImpl(id: String, value: Float): String = when (id) {
    SettingsController.ID_SPEED -> PlaybackSpeed.label(value)
    SettingsController.ID_VIDEO_SCALE -> "${value.roundToInt()}%"
    SettingsController.ID_DANMAKU_MODE -> DanmakuMode.fromSlider(value).optionLabel
    SettingsController.ID_DANMAKU_MERGE_MIN -> "${value.roundToInt()} 条"
    SettingsController.ID_DANMAKU_ALPHA -> DanmakuStyle.percent(value)
    "playback.seekStep" -> "${value.roundToInt()} 秒"
    "play.panelTimeout" -> "${value.roundToInt()} 秒"
    "danmaku.phoneScale" -> PhoneDanmakuSize.label(value)
    else -> value.roundToInt().toString()
}
