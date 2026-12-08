// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.lan

import android.content.Context
import com.hgtv.star.core.BackupData
import com.hgtv.star.core.BackupSettings
import com.hgtv.star.core.LibraryBackup
import com.hgtv.star.shared.compat.DeviceForm
import com.hgtv.star.shared.data.Library
import com.hgtv.star.shared.data.LibrarySyncSessionKeys
import com.hgtv.star.shared.data.exportSyncSession
import com.hgtv.star.shared.data.importSyncSession
import com.hgtv.star.shared.ui.TvTheme
import com.hgtv.star.shared.ui.TvThemeStore
import org.json.JSONObject
import kotlin.math.roundToInt

data class DeviceSyncSelection(
    val login: Boolean = false,
    /** 设备身份与会话凭据；设备类型由本机保留，永不参与同步。 */
    val device: Boolean = false,
    val history: Boolean = false,
    val favorites: Boolean = false,
    val later: Boolean = false,
    val watched: Boolean = false,
    val searches: Boolean = false,
    val hidden: Boolean = false,
    val playbackSettings: Boolean = false,
    val danmakuSettings: Boolean = false,
    val appearanceSettings: Boolean = false,
    val recommendSettings: Boolean = false,
) {
    val hasAny: Boolean get() = mask != 0L
    val content: Boolean get() = history || favorites || later || watched || searches || hidden
    val settings: Boolean
        get() = playbackSettings || danmakuSettings || appearanceSettings || recommendSettings
    val mask: Long
        get() {
            var value = 0L
            if (login) value = value or (1L shl 0)
            if (device) value = value or (1L shl 1)
            if (history) value = value or (1L shl 2)
            if (favorites) value = value or (1L shl 3)
            if (later) value = value or (1L shl 4)
            if (watched) value = value or (1L shl 5)
            if (searches) value = value or (1L shl 6)
            if (hidden) value = value or (1L shl 7)
            if (playbackSettings) value = value or (1L shl 8)
            if (danmakuSettings) value = value or (1L shl 9)
            if (appearanceSettings) value = value or (1L shl 10)
            if (recommendSettings) value = value or (1L shl 11)
            return value
        }

    companion object {
        fun fromMask(mask: Long): DeviceSyncSelection = DeviceSyncSelection(
            login = mask and (1L shl 0) != 0L,
            device = mask and (1L shl 1) != 0L,
            history = mask and (1L shl 2) != 0L,
            favorites = mask and (1L shl 3) != 0L,
            later = mask and (1L shl 4) != 0L,
            watched = mask and (1L shl 5) != 0L,
            searches = mask and (1L shl 6) != 0L,
            hidden = mask and (1L shl 7) != 0L,
            playbackSettings = mask and (1L shl 8) != 0L,
            danmakuSettings = mask and (1L shl 9) != 0L,
            appearanceSettings = mask and (1L shl 10) != 0L,
            recommendSettings = mask and (1L shl 11) != 0L,
        )
    }
}

enum class DeviceSyncMode { MERGE, OVERWRITE }

data class DeviceSyncPreferences(
    val theme: String,
    val phoneUiScale: Float,
    val phoneDanmakuPercent: Int,
)

data class DeviceSyncPayload(
    val library: BackupData,
    val session: Map<String, String>,
    val preferences: DeviceSyncPreferences,
    val createdAt: Long,
)

/**
 * NSD 局域网同步的完整传输包。
 *
 * 内容数据仍复用 [LibraryBackup] 的校验与合并规则；登录、设备身份和显示偏好
 * 走单独白名单，不把源码、发布文件或本机删除墓碑带过去。设备类型不进入同步包。
 */
object DeviceSyncPackage {
    const val MAX_BYTES = 4 * 1024 * 1024
    private const val FORMAT = "hgtv.lan-sync"
    private const val VERSION = 1
    private const val PHONE_DISPLAY_PREFS = "phone-display-v1"
    private const val PHONE_UI_SCALE_KEY = "uiScale"
    private const val PHONE_UI_SCALE_MIGRATED = "hugeDefaultMigrated"
    private const val PHONE_DANMAKU_PREFS = "phone-danmaku-v1"
    private const val PHONE_DANMAKU_KEY = "sizePercent"

    fun capture(context: Context, library: Library): DeviceSyncPayload {
        val app = context.applicationContext
        val display = app.getSharedPreferences(PHONE_DISPLAY_PREFS, Context.MODE_PRIVATE)
        val danmaku = app.getSharedPreferences(PHONE_DANMAKU_PREFS, Context.MODE_PRIVATE)
        return DeviceSyncPayload(
            library = library.snapshot(),
            session = library.exportSyncSession(),
            preferences = DeviceSyncPreferences(
                theme = TvThemeStore.load(app).storedValue,
                phoneUiScale = display.getFloat(PHONE_UI_SCALE_KEY, 1.6f).coerceIn(1.3f, 1.9f),
                phoneDanmakuPercent = snapDanmakuPercent(danmaku.getInt(PHONE_DANMAKU_KEY, 100)),
            ),
            createdAt = System.currentTimeMillis(),
        )
    }

    fun encode(payload: DeviceSyncPayload): String {
        LibrarySyncSessionKeys.validate(payload.session)
        val library = JSONObject(LibraryBackup.encode(payload.library))
        val session = JSONObject().apply {
            payload.session.toSortedMap().forEach { (key, value) -> put(key, value) }
        }
        val preferences = JSONObject()
            .put("theme", payload.preferences.theme)
            .put("phoneUiScale", payload.preferences.phoneUiScale.toDouble())
            .put("phoneDanmakuPercent", payload.preferences.phoneDanmakuPercent)
        val encoded = JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("createdAt", payload.createdAt)
            .put("library", library)
            .put("session", session)
            .put("preferences", preferences)
            .toString()
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "同步数据超过 4 MB" }
        return encoded
    }

    fun decode(raw: String): DeviceSyncPayload {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "同步数据超过 4 MB" }
        val root = JSONObject(raw)
        require(root.getString("format") == FORMAT && root.optInt("version", 0) == VERSION) {
            "不支持的同步数据格式或版本"
        }
        val library = LibraryBackup.decode(root.getJSONObject("library").toString())
        val sessionJson = root.getJSONObject("session")
        val session = buildMap {
            val keys = sessionJson.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                put(key, sessionJson.getString(key))
            }
        }
        LibrarySyncSessionKeys.validate(session)
        val preferencesJson = root.getJSONObject("preferences")
        val scale = preferencesJson.get("phoneUiScale").let {
            require(it is Number && it.toDouble().isFinite()) { "手机字号无效" }
            it.toFloat().coerceIn(1.3f, 1.9f)
        }
        val danmaku = preferencesJson.get("phoneDanmakuPercent").let {
            require(it is Number) { "手机弹幕字号无效" }
            snapDanmakuPercent(it.toInt())
        }
        return DeviceSyncPayload(
            library = library,
            session = session,
            preferences = DeviceSyncPreferences(
                theme = TvTheme.of(preferencesJson.getString("theme")).storedValue,
                phoneUiScale = scale,
                phoneDanmakuPercent = danmaku,
            ),
            createdAt = root.optLong("createdAt", 0L),
        )
    }

    /**
     * 按用户选择应用同步包。返回前等待内容、设置与会话镜像全部落盘，
     * 调用方随后重启进程即可让登录态、主题和设置一次性生效。设备类型始终保留本机。
     */
    fun restore(
        context: Context,
        library: Library,
        payload: DeviceSyncPayload,
        selection: DeviceSyncSelection,
        targetForm: DeviceForm,
        mode: DeviceSyncMode = DeviceSyncMode.MERGE,
    ): Boolean {
        require(selection.hasAny) { "至少选择一类同步内容" }
        val selectedSessionKeys=buildSet {
            if(selection.login) addAll(LibrarySyncSessionKeys.LOGIN)
            if(selection.device) addAll(LibrarySyncSessionKeys.DEVICE)
        }
        if(selectedSessionKeys.isNotEmpty()) {
            library.importSyncSession(
                values=payload.session.filterKeys { it in selectedSessionKeys },
                selectedKeys=selectedSessionKeys,
            )
        }
        if (selection.content && mode == DeviceSyncMode.OVERWRITE) {
            if (selection.history) library.replaceHistory(emptyList())
            if (selection.favorites) library.replaceFavorites(emptyList())
            if (selection.later) library.replaceLater(emptyList())
            if (selection.watched) library.replaceWatched(emptySet())
            if (selection.searches) library.replaceSearches(emptyList())
            if (selection.hidden) library.replaceHidden(emptySet())
        }
        if (selection.content || selection.settings) {
            val content = if (selection.content) {
                payload.library.copy(
                    history = if (selection.history) payload.library.history else emptyList(),
                    favorites = if (selection.favorites) payload.library.favorites else emptyList(),
                    later = if (selection.later) payload.library.later else emptyList(),
                    watched = if (selection.watched) payload.library.watched else emptySet(),
                    searches = if (selection.searches) payload.library.searches else emptyList(),
                    hidden = if (selection.hidden) payload.library.hidden else emptySet(),
                    historyDeleted = emptySet(),
                )
            } else {
                payload.library.copy(
                    favorites = emptyList(),
                    history = emptyList(),
                    watched = emptySet(),
                    searches = emptyList(),
                    later = emptyList(),
                    hidden = emptySet(),
                    historyDeleted = emptySet(),
                )
            }
            val merged = content.copy(
                settings = settingsFor(
                    local = library.snapshot().settings,
                    incoming = payload.library.settings,
                    selection = selection,
                    targetForm = targetForm,
                ),
            )
            library.restore(merged, restoreSettings = selection.settings)
        }
        val app = context.applicationContext
        val themeSaved = !selection.appearanceSettings ||
            TvThemeStore.saveNow(app, TvTheme.of(payload.preferences.theme))
        val displaySaved = !selection.appearanceSettings || app.getSharedPreferences(PHONE_DISPLAY_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putFloat(PHONE_UI_SCALE_KEY, payload.preferences.phoneUiScale.coerceIn(1.3f, 1.9f))
            .putBoolean(PHONE_UI_SCALE_MIGRATED, true)
            .commit()
        val danmakuSaved = !selection.danmakuSettings || app.getSharedPreferences(PHONE_DANMAKU_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(PHONE_DANMAKU_KEY, snapDanmakuPercent(payload.preferences.phoneDanmakuPercent))
            .commit()
        return themeSaved && displaySaved && danmakuSaved && library.flushBlocking()
    }

    private fun settingsFor(
        local: BackupSettings,
        incoming: BackupSettings,
        selection: DeviceSyncSelection,
        targetForm: DeviceForm,
    ): BackupSettings {
        var result = local
        if (selection.playbackSettings) {
            result = result.copy(
                quality = incoming.quality,
                speed = incoming.speed,
                autoNext = incoming.autoNext,
                type = incoming.type,
                frame = incoming.frame,
                decoder = incoming.decoder,
                playerTitle = incoming.playerTitle,
                playerEpisode = incoming.playerEpisode,
                playerClock = incoming.playerClock,
                playerSpeed = incoming.playerSpeed,
                videoScale = incoming.videoScale,
                episodePageSize = incoming.episodePageSize,
                episodeEdgeTurn = incoming.episodeEdgeTurn,
                playerPanelTimeout = incoming.playerPanelTimeout,
                seekStep = incoming.seekStep,
            )
            // Shared playback fields were copied above; only migrate keys this UI exposes.
            when (targetForm) {
                DeviceForm.TV -> result = result.copy(keys = incoming.keys)
                DeviceForm.PHONE, DeviceForm.TABLET -> result = result.copy(
                    autoFullscreen = incoming.autoFullscreen,
                    backgroundAudio = incoming.backgroundAudio,
                    backgroundPip = incoming.backgroundPip,
                )
                DeviceForm.UNKNOWN -> Unit
            }
        }
        if (selection.danmakuSettings) {
            result = result.copy(
                danmaku = incoming.danmaku,
                danmakuScale = incoming.danmakuScale,
                danmakuAlpha = incoming.danmakuAlpha,
                danmakuSpeed = incoming.danmakuSpeed,
                danmakuMerge = incoming.danmakuMerge,
                danmakuMergeMin = incoming.danmakuMergeMin,
                danmakuEffects = incoming.danmakuEffects,
                danmakuAvoidPlaybackInfo = incoming.danmakuAvoidPlaybackInfo,
            )
        }
        if (selection.appearanceSettings) {
            result = result.copy(
                reduceAnim = incoming.reduceAnim,
                searchSource = incoming.searchSource,
            )
            when (targetForm) {
                DeviceForm.TV -> result = result.copy(
                    homeColumns = incoming.homeColumns,
                    hiddenNav = incoming.hiddenNav,
                    searchKeyboard = incoming.searchKeyboard,
                    backToTop = incoming.backToTop,
                    historyPreferDetail = incoming.historyPreferDetail,
                )
                DeviceForm.PHONE, DeviceForm.TABLET -> result = result.copy(
                    gridColumns = incoming.gridColumns,
                    phoneLaunchTab = incoming.phoneLaunchTab,
                    mainSwipeMode = incoming.mainSwipeMode,
                )
                DeviceForm.UNKNOWN -> Unit
            }
        }
        if (selection.recommendSettings) {
            when (targetForm) {
                DeviceForm.TV -> result = result.copy(
                    launchRecommend = incoming.launchRecommend,
                    hiddenHome = incoming.hiddenHome,
                )
                DeviceForm.PHONE, DeviceForm.TABLET -> result = result.copy(
                    recommendSwipe = incoming.recommendSwipe,
                    mainSwipeMode = incoming.mainSwipeMode,
                )
                DeviceForm.UNKNOWN -> Unit
            }
        }
        return result
    }

    private fun snapDanmakuPercent(value: Int): Int {
        val step = ((value - 50f) / 5f).roundToInt() * 5 + 50
        return step.coerceIn(50, 150)
    }
}
