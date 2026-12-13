// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.feature.settings

import com.hgtv.star.shared.ui.UiText
import android.content.Context
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.BackupData
import com.hgtv.star.core.DanmakuMode
import com.hgtv.star.core.DanmakuSpeed
import com.hgtv.star.core.DanmakuStyle
import com.hgtv.star.core.LibraryBackup
import com.hgtv.star.core.MainSwipeMode
import com.hgtv.star.core.PlaybackQuality
import com.hgtv.star.core.PlaybackSpeed
import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.core.SearchSource
import com.hgtv.star.core.SearchKeyboard
import com.hgtv.star.core.VideoDecoderMode
import com.hgtv.star.core.VideoFrameMode
import com.hgtv.star.shared.data.Library
import com.hgtv.star.shared.ui.TvTheme
import com.hgtv.star.shared.ui.TvThemeStore

/**
 * 设置页的共享读写入口。
 *
 * 页面仍决定“显示哪些行”，但读取当前值、写回落盘值、恢复默认和备份恢复都从这里走。
 */
class SettingsController(
    private val context: Context,
    private val library: Library,
) {
    fun playbackRows(): List<SettingRowSpec> {
        val frames = VideoFrameMode.entries
        val decoders = VideoDecoderMode.entries
        val modes = DanmakuMode.entries
        val danmakuSpeeds = DanmakuSpeed.entries
        return buildList {
            add(SettingRowSpec.Section("播放"))
            add(
                SettingRowSpec.Choice(
                    id = ID_QUALITY,
                    title = UiText.get(com.hgtv.star.shared.R.string.ui_0275),
                    value = "${library.maxQuality}P",
                    options = PlaybackQuality.options.map { "${it}P" },
                )
            )
            add(
                SettingRowSpec.Slider(
                    id = ID_SPEED,
                    title = UiText.get(com.hgtv.star.shared.R.string.ui_0274),
                    value = library.playbackSpeed,
                    min = PlaybackSpeed.MIN,
                    max = PlaybackSpeed.MAX,
                    step = PlaybackSpeed.STEP,
                    valueLabel = PlaybackSpeed.label(library.playbackSpeed),
                )
            )
            add(
                SettingRowSpec.Choice(
                    id = ID_FRAME,
                    title = UiText.get(com.hgtv.star.shared.R.string.ui_0176),
                    value = library.frameMode.label,
                    options = frames.map { it.label },
                )
            )
            add(
                SettingRowSpec.Choice(
                    id = ID_DECODER,
                    title = UiText.get(com.hgtv.star.shared.R.string.ui_0213),
                    value = library.decoderMode.label,
                    options = decoders.map { it.label },
                )
            )
            add(
                SettingRowSpec.Slider(
                    id = ID_VIDEO_SCALE,
                    title = UiText.get(com.hgtv.star.shared.R.string.ui_0179),
                    value = library.videoScale,
                    min = 1f,
                    max = 100f,
                    step = 1f,
                    valueLabel = "${library.videoScale.toInt()}%",
                )
            )
            add(SettingRowSpec.Section("弹幕"))
            add(
                SettingRowSpec.Slider(
                    id = ID_DANMAKU_MODE,
                    title = UiText.get(com.hgtv.star.shared.R.string.ui_0127),
                    value = library.danmakuMode.sliderValue,
                    min = 0f,
                    max = modes.lastIndex.toFloat(),
                    step = 1f,
                    valueLabel = library.danmakuMode.optionLabel,
                )
            )
            add(
                SettingRowSpec.Choice(
                    id = ID_DANMAKU_SPEED,
                    title = UiText.get(com.hgtv.star.shared.R.string.ui_0096),
                    value = library.danmakuSpeed.label,
                    options = danmakuSpeeds.map { it.label },
                )
            )
            add(SettingRowSpec.Switch(ID_DANMAKU_MERGE, "相同弹幕聚合", library.danmakuMerge))
            add(SettingRowSpec.Switch(ID_DANMAKU_EFFECTS, "开启弹幕特效", library.danmakuEffects))
            add(
                SettingRowSpec.Slider(
                    id = ID_DANMAKU_MERGE_MIN,
                    title = UiText.get(com.hgtv.star.shared.R.string.ui_0208),
                    value = library.danmakuMergeMin.toFloat(),
                    min = com.hgtv.star.core.DANMAKU_MERGE_MIN_RANGE.first.toFloat(),
                    max = com.hgtv.star.core.DANMAKU_MERGE_MIN_RANGE.last.toFloat(),
                    step = 1f,
                    valueLabel = "${library.danmakuMergeMin} 条",
                )
            )
            add(
                SettingRowSpec.Slider(
                    id = ID_DANMAKU_SCALE,
                    title = UiText.get(com.hgtv.star.shared.R.string.ui_0093),
                    value = library.danmakuScale,
                    min = DanmakuStyle.SCALE_MIN,
                    max = DanmakuStyle.SCALE_MAX,
                    step = DanmakuStyle.SCALE_STEP,
                    valueLabel = "${(library.danmakuScale * 100).toInt()}%",
                )
            )
            add(
                SettingRowSpec.Slider(
                    id = ID_DANMAKU_ALPHA,
                    title = UiText.get(com.hgtv.star.shared.R.string.ui_0095),
                    value = library.danmakuAlpha,
                    min = DanmakuStyle.ALPHA_MIN,
                    max = DanmakuStyle.ALPHA_MAX,
                    step = DanmakuStyle.ALPHA_STEP,
                    valueLabel = DanmakuStyle.percent(library.danmakuAlpha),
                )
            )
        }.applyConfigOrder(AppConfig.Settings.PLAYBACK_ORDER)
    }

    fun appearanceRows(phone: Boolean): List<SettingRowSpec> = buildList {
        add(SettingRowSpec.Section("外观与布局"))
        add(SettingRowSpec.ThemeGrid(selected = TvThemeStore.load(context).storedValue))
        add(
            SettingRowSpec.Slider(
                id = ID_GRID_COLUMNS,
                title = UiText.get(com.hgtv.star.shared.R.string.ui_0162),
                value = library.homeColumns.toFloat(),
                min = 4f,
                max = 8f,
                step = 1f,
                valueLabel = "${library.homeColumns} 张",
            )
        )
        if (phone) {
            add(
                SettingRowSpec.Choice(
                    id = ID_LAUNCH_TAB,
                    title = "打开应用进入",
                    value = launchTabLabel(library.phoneLaunchTab),
                    options = AppConfig.Navigation.PHONE_TAB_KEYS.map(::launchTabLabel),
                )
            )
            add(
                SettingRowSpec.Choice(
                    id = ID_RECOMMEND_SWIPE,
                    title = UiText.get(com.hgtv.star.shared.R.string.ui_0264),
                    value = library.mainSwipeMode.label,
                    options = MainSwipeMode.entries.map { it.label },
                )
            )
        }
    }.applyConfigOrder(AppConfig.Settings.APPEARANCE_ORDER)

    fun recommendRows(): List<SettingRowSpec> = buildList {
        add(SettingRowSpec.Section("内容推荐"))
        add(
            SettingRowSpec.Choice(
                id = ID_RECOMMEND_GENDER,
                title = UiText.get(com.hgtv.star.shared.R.string.ui_0110),
                value = when (library.recommendGender) {
                    "male" -> "男频"
                    "female" -> "女频"
                    else -> "不限"
                },
                options = listOf(UiText.get(com.hgtv.star.shared.R.string.ui_0296), UiText.get(com.hgtv.star.shared.R.string.ui_0333), UiText.get(com.hgtv.star.shared.R.string.ui_0306)),
            )
        )
    }.applyConfigOrder(AppConfig.Settings.RECOMMEND_ORDER)

    fun systemRows(phone: Boolean): List<SettingRowSpec> = buildList {
        add(SettingRowSpec.Section("系统高级"))
        add(SettingRowSpec.Action(ID_DEVICE_FORM, "使用设备", library.deviceForm))
        add(SettingRowSpec.Action(ID_LAN_SYNC, "同步其他设备数据", "局域网 NSD 查找设备"))
        add(SettingRowSpec.Action(ID_EXPORT_BACKUP, "导出本机记录", "生成备份文件"))
        add(SettingRowSpec.Action(ID_IMPORT_BACKUP, "导入本机记录", "合并恢复"))
        add(SettingRowSpec.Action(ID_RESTORE_DEFAULTS, "恢复默认设置", ""))
        add(SettingRowSpec.Action(ID_RESET_APP, "清空应用缓存", "重启后生效"))
        add(SettingRowSpec.Switch(ID_DEBUG_MODE, "调试模式", library.debugMode))
        if (!phone) add(SettingRowSpec.Switch(ID_REDUCE_ANIM, "减少动画优化性能", library.reduceAnim))
    }.applyConfigOrder(AppConfig.Settings.SYSTEM_ORDER)

    fun setQuality(value: Int) { library.maxQuality = PlaybackQuality.normalize(value) }
    fun setSpeed(value: Float) { library.playbackSpeed = value }
    fun setFrame(value: VideoFrameMode) { library.frameMode = value }
    fun setDecoder(value: VideoDecoderMode) { library.decoderMode = value }
    fun setBackgroundAudio(value: Boolean) { library.backgroundAudio = value }
    fun setBackgroundPip(value: Boolean) { library.backgroundPip = value }
    fun setVideoScale(value: Float) { library.videoScale = value.coerceIn(1f, 100f) }
    fun setDanmakuMode(value: DanmakuMode) { library.danmakuMode = value }
    fun setDanmakuSpeed(value: DanmakuSpeed) { library.danmakuSpeed = value }
    fun setDanmakuMerge(value: Boolean) { library.danmakuMerge = value }
    fun setDanmakuEffects(value: Boolean) { library.danmakuEffects = value }
    fun setDanmakuMergeMin(value: Int) { library.danmakuMergeMin = value }
    fun setDanmakuScale(value: Float) { library.danmakuScale = value }
    fun setDanmakuAlpha(value: Float) { library.danmakuAlpha = value }
    fun setGridColumns(value: Int) { library.homeColumns = value.coerceIn(4, 8) }
    fun setPhoneLaunchTab(value: String) { library.phoneLaunchTab = value }
    fun setRecommendSwipe(value: Boolean) { library.recommendSwipe = value }
    fun setMainSwipeMode(value: MainSwipeMode) { library.mainSwipeMode = value }
    fun setRecommendGender(value: String) { library.recommendGender = value }
    fun setSearchSource(value: SearchSource) { library.searchSource = value }
    fun setDebugMode(value: Boolean) { library.debugMode = value }
    fun setReduceAnim(value: Boolean) { library.reduceAnim = value }
    fun setDeviceForm(value: String) { library.deviceForm = value }
    fun setTheme(value: TvTheme) { TvThemeStore.save(context, value) }

    fun exportBackup(): String = LibraryBackup.encode(library.snapshot())
    fun importBackup(text: String): BackupData {
        val backup = LibraryBackup.decode(text)
        library.restore(backup, true)
        return backup
    }

    fun restoreDefaults() {
        library.maxQuality = 1080
        library.playbackSpeed = 1f
        library.backgroundAudio = false
        library.backgroundPip = false
        library.frameMode = VideoFrameMode.FIT
        library.decoderMode = VideoDecoderMode.HARDWARE
        library.playerKernel = PlayerKernel.EXO
        library.videoScale = 100f
        library.danmakuMode = DanmakuMode.DEFAULT
        library.danmakuSpeed = DanmakuSpeed.NORMAL
        library.danmakuMerge = true
        library.danmakuMergeMin = 2
        library.danmakuScale = 1f
        library.danmakuAlpha = 1f
        library.danmakuAvoidPlaybackInfo = false
        library.homeColumns = 6
        library.phoneLaunchTab = AppConfig.Navigation.PHONE_LAUNCH_TAB_DEFAULT
        library.recommendSwipe = true
        library.mainSwipeMode = MainSwipeMode.ALL
        library.recommendGender = ""
        library.recommendHorizontalOnly = false
        library.searchSource = SearchSource.APP
        library.searchKeyboard = SearchKeyboard.BUILTIN
        library.debugMode = false
        library.reduceAnim = false
        TvThemeStore.save(context, TvTheme.DEEP_SEA_BLUE)
    }

    companion object {
        const val ID_QUALITY = "playback.quality"
        const val ID_SPEED = "playback.speed"
        const val ID_FRAME = "playback.frame"
        const val ID_DECODER = "playback.decoder"
        const val ID_KERNEL = "playback.kernel"
        const val ID_BACKGROUND_AUDIO = "playback.backgroundAudio"
        const val ID_BACKGROUND_PIP = "playback.backgroundPip"
        const val ID_VIDEO_SCALE = "playback.scale"
        const val ID_DANMAKU_MODE = "danmaku.mode"
        const val ID_DANMAKU_SPEED = "danmaku.speed"
        const val ID_DANMAKU_MERGE = "danmaku.merge"
        const val ID_DANMAKU_EFFECTS = "danmaku.effects"
        const val ID_DANMAKU_MERGE_MIN = "danmaku.merge.min"
        const val ID_DANMAKU_SCALE = "danmaku.scale"
        const val ID_DANMAKU_ALPHA = "danmaku.alpha"
        const val ID_GRID_COLUMNS = "layout.columns"
        const val ID_LAUNCH_TAB = "appearance.launchTab"
        const val ID_RECOMMEND_SWIPE = "recommend.swipe"
        const val ID_RECOMMEND_GENDER = "recommend.gender"
        const val ID_SEARCH_SOURCE = "search.source"
        const val ID_DEVICE_FORM = "system.deviceForm"
        const val ID_LAN_SYNC = "system.lanSync"
        const val ID_EXPORT_BACKUP = "system.export"
        const val ID_IMPORT_BACKUP = "system.import"
        const val ID_RESTORE_DEFAULTS = "system.restoreDefaults"
        const val ID_RESET_APP = "system.reset"
        const val ID_DEBUG_MODE = "system.debug"
        const val ID_REDUCE_ANIM = "system.reduceAnim"
    }
}

private fun launchTabLabel(key: String): String = when (key) {
    "category" -> "分类"
    "rank" -> "榜单"
    "mine" -> "我的"
    else -> "首页"
}

/**
 * 按 [AppConfig.Settings] 中的顺序过滤并重排设置项。
 *
 * 未出现在顺序表里的项视为隐藏，因此增删配置项即可控制页面包含哪些子项。
 */
private fun List<SettingRowSpec>.applyConfigOrder(order: List<String>): List<SettingRowSpec> {
    val byId = associateBy { it.id }
    return order.mapNotNull(byId::get)
}
