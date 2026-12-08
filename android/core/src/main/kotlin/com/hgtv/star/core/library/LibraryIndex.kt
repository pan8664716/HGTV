// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import org.json.JSONArray
import org.json.JSONObject

/** Main-thread-owned library. JSON is parsed once, and getters never parse or sort. */
class LibraryIndex(
    data: BackupData,
    updates: Map<String, FavoriteUpdate> = emptyMap(),
    launchRecommendStored: Boolean = true,
) {
    /**
     * 磁盘上是否已经保存过「打开应用进入推荐」。
     *
     * 共享层的旧值兼容默认仍是开启；TV 用它判断是否需要在首次读取后落成自己的默认关闭。
     */
    var launchRecommendStored: Boolean = launchRecommendStored
    private var favoriteRows = data.favorites.distinctBy { it.libraryKey() }.take(AppConfig.Library.FAVORITES_LIMIT)
    private var favoriteIds = favoriteRows.map { it.libraryKey() }.toSet()
    private var laterRows = data.later.distinctBy { it.libraryKey() }.take(AppConfig.Library.LATER_LIMIT)
    private var laterIds = laterRows.map { it.libraryKey() }.toSet()
    private var historyRows = data.history
        .sortedByDescending { it.updatedAt }
        .distinctBy { it.series.libraryKey() }
        .take(AppConfig.Library.HISTORY_LIMIT)
    private val progressById = historyRows.associateBy { it.series.libraryKey() }.toMutableMap()
    private var watchedIds = data.watched.map(::normalizeLibraryKey).toSet()
    private var hiddenIds = data.hidden.map(::normalizeLibraryKey).take(AppConfig.Library.HIDDEN_LIMIT).toSet()
    private var searchRows = data.searches.take(AppConfig.Library.SEARCH_HISTORY_LIMIT)
    /**
     * 用户在本机删掉过的观看记录（剧集 ID）。
     *
     * 登录后账号是唯一真源：每次远端历史整表覆盖本机时都会清空这份墓碑。
     * 它只负责用户删除后、下一次成功同步前的短时本地过滤。
     */
    private var deletedHistoryIds: Set<String> =
        data.historyDeleted.map(::normalizeLibraryKey).take(AppConfig.Library.HISTORY_DELETED_LIMIT).toSet()
    private var updateRows = updates.mapKeys { normalizeLibraryKey(it.key) }.filterKeys { it in favoriteIds }
    private var updateCount = updateRows.values.count { it.added > 0 }
    /**
     * 本机记下的预约状态（剧集 ID → 是否已预约）。
     *
     * 平台只在详情接口给 `online_subscribed`，而那个请求要联网；用户点了「预约」之后
     * 按钮必须立刻翻成「已预约」、下次进来也还是这个状态。这里存的就是那一份「最后已知」。
     *
     * **一旦有记录就以本地为准**：接口值只在本地还没有记录时落一份。反过来用接口覆盖本地，
     * 会把刚预约过的剧显示回「预约」——平台在写入后的一小段时间里 `online_subscribed` 仍回 0。
     */
    private var reserveRows: MutableMap<String,Boolean> = mutableMapOf()
    var settings = data.settings

    fun favorites() = favoriteRows
    fun favorite(id: String) = normalizeLibraryKey(id) in favoriteIds
    fun favorite(series: Series) = series.libraryKey() in favoriteIds
    /**
     * 账号同步结果整表覆盖本机收藏。
     *
     * 登录后账号是唯一真源：远端没有的收藏必须从本机删掉，不能保留成本地独有条目。
     */
    fun replaceFavorites(rows: List<Series>): Boolean {
        // 账号侧只拥有红果收藏；插件源是本机数据，不能被一次账号刷新抹掉。
        val accountRows = rows.filter {
            it.platformId.ifBlank { Series.PLATFORM_HONGGUO } == Series.PLATFORM_HONGGUO
        }
        val localOther = favoriteRows.filter {
            it.platformId.ifBlank { Series.PLATFORM_HONGGUO } != Series.PLATFORM_HONGGUO
        }
        val next = (accountRows + localOther)
            .distinctBy { it.libraryKey() }
            .take(AppConfig.Library.FAVORITES_LIMIT)
        val nextIds = next.map { it.libraryKey() }.toSet()
        val nextUpdates = updateRows.filterKeys { it in nextIds }
        val nextUpdateCount = nextUpdates.values.count { it.added > 0 }
        if (
            next == favoriteRows &&
            nextIds == favoriteIds &&
            nextUpdates == updateRows &&
            nextUpdateCount == updateCount
        ) return false
        favoriteRows = next
        favoriteIds = nextIds
        updateRows = nextUpdates
        updateCount = nextUpdateCount
        return true
    }
    fun later() = laterRows
    fun queued(id: String) = normalizeLibraryKey(id) in laterIds
    fun queued(series: Series) = series.libraryKey() in laterIds
    fun replaceLater(rows: List<Series>): Boolean {
        val next = rows.distinctBy { it.libraryKey() }.take(AppConfig.Library.LATER_LIMIT)
        if (next == laterRows) return false
        laterRows = next
        laterIds = next.mapTo(HashSet()) { it.libraryKey() }
        return true
    }
    fun history() = historyRows
    fun historyDeleted(): Set<String> = deletedHistoryIds
    fun historyDeleted(id: String) = normalizeLibraryKey(id) in deletedHistoryIds
    fun historyDeleted(series: Series) = series.libraryKey() in deletedHistoryIds
    fun setHistoryDeleted(ids: Set<String>) {
        deletedHistoryIds = ids.map(::normalizeLibraryKey).take(AppConfig.Library.HISTORY_DELETED_LIMIT).toSet()
    }
    fun progress(id: String) = progressById[normalizeLibraryKey(id)]
    fun progress(series: Series) = progressById[series.libraryKey()]
    fun watched(id: String) = normalizeLibraryKey(id) in watchedIds
    fun watched(series: Series) = series.libraryKey() in watchedIds
    fun watched() = watchedIds
    fun replaceWatched(ids: Set<String>): Boolean {
        val account = ids.map(::normalizeLibraryKey)
            .filter { it.startsWith("${Series.PLATFORM_HONGGUO}:") }
        val other = watchedIds.filter { !it.startsWith("${Series.PLATFORM_HONGGUO}:") }
        val next = (account + other).take(AppConfig.Library.WATCHED_LIMIT).toSet()
        if (next == watchedIds) return false
        watchedIds = next
        return true
    }
    fun hidden() = hiddenIds
    fun hidden(series: Series) = series.libraryKey() in hiddenIds
    fun searches() = searchRows
    fun replaceHidden(ids: Set<String>): Boolean {
        val next = ids.map(::normalizeLibraryKey).take(AppConfig.Library.HIDDEN_LIMIT).toSet()
        if (next == hiddenIds) return false
        hiddenIds = next
        return true
    }
    fun replaceSearches(rows: List<RecentSearch>): Boolean {
        val next = rows.take(AppConfig.Library.SEARCH_HISTORY_LIMIT)
        if (next == searchRows) return false
        searchRows = next
        return true
    }
    fun updates() = updateRows
    fun favoriteUpdate(id: String) = updateRows[normalizeLibraryKey(id)]
    fun favoriteUpdate(series: Series) = updateRows[series.libraryKey()]
    fun reserves(): Map<String,Boolean> = reserveRows
    fun reserved(id: String) = reserveRows[normalizeLibraryKey(id)] == true
    fun reserved(series: Series) = reserveRows[series.libraryKey()] == true
    fun reservedKnown(id: String) = reserveRows.containsKey(normalizeLibraryKey(id))
    fun reservedKnown(series: Series) = reserveRows.containsKey(series.libraryKey())
    fun setReserved(id: String, value: Boolean) { reserveRows[normalizeLibraryKey(id)] = value }
    fun setReserved(series: Series, value: Boolean) { reserveRows[series.libraryKey()] = value }
    fun updatedFavorites() = updateCount

    fun toggle(series: Series): Boolean {
        val key = series.libraryKey()
        val added = key !in favoriteIds
        favoriteRows = (
            if (added) listOf(series) + favoriteRows
            else favoriteRows.filterNot { it.libraryKey() == key }
            ).take(AppConfig.Library.FAVORITES_LIMIT)
        favoriteIds = favoriteRows.map { it.libraryKey() }.toSet()
        updateRows = updateRows.filterKeys { it in favoriteIds }
        updateCount = updateRows.values.count { it.added > 0 }
        return added
    }
    fun toggleLater(series: Series): Boolean {
        val key = series.libraryKey()
        val added = key !in laterIds
        laterRows = (
            if (added) listOf(series) + laterRows
            else laterRows.filterNot { it.libraryKey() == key }
            ).take(AppConfig.Library.LATER_LIMIT)
        laterIds = laterRows.map { it.libraryKey() }.toSet()
        return added
    }
    /** A paused player's identical checkpoint does not refresh its timestamp or trigger a write. */
    fun save(progress: BackupProgress): Boolean {
        val key = progress.series.libraryKey()
        val previous = progressById[key]
        if (previous != null && previous.copy(updatedAt = progress.updatedAt) == progress) return false
        historyRows = (
            listOf(progress) + historyRows.filterNot { it.series.libraryKey() == key }
            ).take(AppConfig.Library.HISTORY_LIMIT).sortedByDescending { it.updatedAt }
        progressById.clear()
        historyRows.forEach { progressById[it.series.libraryKey()] = it }
        // 用户重新看了这部剧：墓碑摘掉，账号侧那一条也该重新出现。
        deletedHistoryIds = deletedHistoryIds - key
        return true
    }
    /**
     * 账号历史同步结果整表覆盖本机进度。
     *
     * 远端不存在的历史不再留作本机记录；`watched` 与墓碑也只保留远端仍存在的条目。
     */
    fun replaceHistory(rows: List<BackupProgress>): Boolean {
        val accountRows = rows.filter {
            it.series.platformId.ifBlank { Series.PLATFORM_HONGGUO } == Series.PLATFORM_HONGGUO
        }
        val localOther = historyRows.filter {
            it.series.platformId.ifBlank { Series.PLATFORM_HONGGUO } != Series.PLATFORM_HONGGUO
        }
        val next = (accountRows + localOther)
            .sortedByDescending { it.updatedAt }
            .distinctBy { it.series.libraryKey() }
            .take(AppConfig.Library.HISTORY_LIMIT)
        val nextIds = next.mapTo(HashSet()) { it.series.libraryKey() }
        val nextWatched = watchedIds.filterTo(HashSet()) {
            it in nextIds || !it.startsWith("${Series.PLATFORM_HONGGUO}:")
        }
        val nextDeleted = deletedHistoryIds.filterTo(HashSet()) {
            !it.startsWith("${Series.PLATFORM_HONGGUO}:")
        }
        if (
            next == historyRows &&
            nextWatched == watchedIds &&
            nextDeleted == deletedHistoryIds
        ) return false
        historyRows = next
        progressById.clear()
        next.forEach { progressById[it.series.libraryKey()] = it }
        watchedIds = nextWatched
        deletedHistoryIds = nextDeleted
        return true
    }
    fun setWatched(id: String, value: Boolean): Boolean {
        val key = normalizeLibraryKey(id)
        if ((key in watchedIds) == value) return false
        watchedIds = if (value) watchedIds + key else watchedIds - key
        return true
    }
    fun setWatched(series: Series, value: Boolean): Boolean =
        setWatched(series.libraryKey(), value)
    fun hide(id: String) {
        val key = normalizeLibraryKey(id)
        hiddenIds = (hiddenIds + key).toList().takeLast(AppConfig.Library.HIDDEN_LIMIT).toSet()
    }
    fun hide(series: Series) = hide(series.libraryKey())
    fun unhideAll() { hiddenIds = emptySet() }
    fun rememberSearch(query: String) { searchRows = SearchHistory.remember(searchRows, query) }
    fun clearSearches() { searchRows = emptyList() }
    /**
     * 清空全部观看记录，返回被清掉的剧集 ID（调用方拿它去同步删除云端）。
     *
     * 与逐条 [removeHistory] 的区别只是「一次删完」：同样留下墓碑，
     * 账号侧那半份下次刷新回来照样被过滤（见 [deletedHistoryIds]）。
     * 收藏、稍后观看、已隐藏的剧集都不动。
     */
    fun clearHistory(): List<String> {
        val removed=historyRows.map { it.series.libraryKey() }
        if(removed.isEmpty()) return removed
        historyRows=emptyList()
        progressById.clear()
        watchedIds=watchedIds - removed.toSet()
        deletedHistoryIds=(deletedHistoryIds + removed).toList().takeLast(500).toSet()
        return removed
    }
    /**
     * 把一批剧集记为「本机已删除的观看记录」（只留墓碑，不动其它数据）。
     *
     * 清空历史时用：账号侧那半份里的条目本机没有进度，[clearHistory] 收不到它们的 id，
     * 得由调用方把「云端也删了的那一批」补记进来，否则下次刷新它们又会出现在列表里。
     */
    fun markHistoryDeleted(ids: Collection<String>) {
        if(ids.isEmpty()) return
        deletedHistoryIds=(deletedHistoryIds + ids.map(::normalizeLibraryKey)).toList().takeLast(500).toSet()
    }
    fun removeHistory(ids: Collection<String>) {
        val wanted = ids.map(::normalizeLibraryKey).toSet()
        if (wanted.isEmpty()) return
        historyRows = historyRows.filterNot { it.series.libraryKey() in wanted }
        wanted.forEach(progressById::remove)
        watchedIds = watchedIds - wanted
        // 同时留一块墓碑：账号侧那半份下次刷新回来时照样过滤掉（见 [deletedHistoryIds]）。
        deletedHistoryIds = (deletedHistoryIds + wanted).toList().takeLast(500).toSet()
    }
    fun removeHistory(id: String) = removeHistory(listOf(id))
    fun observeFavorite(id: String, count: Int, now: Long, acknowledge: Boolean): Boolean {
        val key = normalizeLibraryKey(id)
        if (key !in favoriteIds || count <= 0) return false
        val previous = updateRows[key]
        val next = previous?.observe(count, now, acknowledge) ?: FavoriteUpdate.first(count, now)
        if (previous == next) return false
        updateRows = updateRows + (key to next)
        updateCount += (if (next.added > 0) 1 else 0) - (if ((previous?.added ?: 0) > 0) 1 else 0)
        return true
    }
    fun observeFavorite(series: Series, count: Int, now: Long, acknowledge: Boolean): Boolean =
        observeFavorite(series.libraryKey(), count, now, acknowledge)
    fun snapshot() = BackupData(favoriteRows, historyRows, watchedIds, searchRows, settings, laterRows, hiddenIds, deletedHistoryIds)

    private fun normalizeLibraryKey(key: String): String =
        if (key.contains(':')) key else "${Series.PLATFORM_HONGGUO}:$key"
}

/** Keeps the native-library-v1 disk keys and rich local metadata compatible with older APKs. */
object LibraryDisk {
    fun decode(values: Map<String, *>): LibraryIndex {
        fun rows(key: String) = runCatching { JSONArray(values[key] as? String ?: "[]") }.getOrDefault(JSONArray())
        fun series(key: String): List<Series> {
            val data = rows(key)
            return (0 until data.length()).mapNotNull { runCatching { Series.fromJson(data.getJSONObject(it)) }.getOrNull() }
        }
        fun ids(key: String) = (values[key] as? Set<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
        val history = rows("progress").let { rows ->
            (0 until rows.length()).mapNotNull { i -> runCatching {
                val o = rows.getJSONObject(i)
                BackupProgress(Series.fromJson(o.getJSONObject("series")), o.getString("episodeId"), o.getInt("episodeIndex"),
                    o.getLong("position"), o.getLong("duration"), o.optBoolean("completed"), o.getLong("updatedAt"))
            }.getOrNull() }
        }
        val rawUpdates = runCatching { JSONObject(values["favoriteUpdates"] as? String ?: "{}") }.getOrDefault(JSONObject())
        val updates = rawUpdates.keys().asSequence().mapNotNull { id -> FavoriteUpdate.decode(rawUpdates.optJSONObject(id))?.let { id to it } }.toMap()
        val settings = BackupSettings(PlaybackQuality.normalize((values["quality"] as? Number)?.toInt() ?: 1080),
            PlaybackSpeed.normalize((values["playbackSpeed"] as? Number)?.toFloat() ?: 1f), values["autoNext"] as? Boolean ?: true,
            ContentType.fromStored(values["contentType"] as? String), VideoFrameMode.fromStored(values["frameMode"] as? String),
            DanmakuMode.fromStored(values["danmakuMode"] as? String),
            DanmakuStyle.scale((values["danmakuScale"] as? Number)?.toFloat() ?: 1f),
            DanmakuStyle.alpha((values["danmakuAlpha"] as? Number)?.toFloat() ?: 1f),
            DanmakuSpeed.fromStored(values["danmakuSpeed"] as? String),
            // 按键绑定：磁盘上就是 [KeyMap.encode] 的产物（空串 = 全默认），坏值由 decode 逐条丢弃。
            KeyMap.decode(values["keymap"] as? String).encode(),
            VideoDecoderMode.fromStored(values["decoderMode"] as? String),
            // 相同弹幕聚合：旧版本磁盘没有这个键，按开启处理（与之前的行为一致）。
            values["danmakuMerge"] as? Boolean ?: true,
            // 搜索源：旧版本磁盘没有这个键，按 App 处理（与之前的行为一致）。
            SearchSource.fromStored(values["searchSource"] as? String),
            // 首页每行卡片数：旧版本磁盘没有这个键，按 5 处理。
            (values["homeColumns"] as? Number)?.toInt()?.coerceIn(4,8) ?: 5,
            // 导航栏圆形入口：逐个开关（值是隐藏的那些 key）；旧版本磁盘没有这个键 = 全部显示。
            (values["hiddenNav"] as? Set<*>)?.filterIsInstance<String>()?.joinToString(",") ?: "",
            // 调试模式：旧版本磁盘没有这个键，按关闭处理。
            values["debugMode"] as? Boolean ?: false,
            // 启动进入推荐：旧版本磁盘没有这个键，按开启处理（与需求 1 一致）。
            values["launchRecommend"] as? Boolean ?: true,
            // 首页栏目显隐：磁盘没有这个键时使用首页模型的默认隐藏集合；显式保存的空集合仍表示全部显示。
            ((values["hiddenHome"] as? Set<*>)
                ?.filterIsInstance<String>()
                ?.filter { it in HOME_KEYS }
                ?: HomeLayout.defaultHiddenKeys).joinToString(","),
            // 「减少动画」：旧版本磁盘没有这个键，按关闭处理（与之前的行为一致）。
            values["reduceAnim"] as? Boolean ?: false,
            // 播放显示四项：旧版本磁盘没有这些键，按默认值处理（**四项全关**：
            // 常驻画面只在唤出菜单 / 轻点时才显示，见 `syncPlaybackInfo`）。
            values["playerTitle"] as? Boolean ?: false,
            values["playerEpisode"] as? Boolean ?: false,
            values["playerClock"] as? Boolean ?: false,
            values["playerSpeed"] as? Boolean ?: false,
            // 画面缩放：旧版本磁盘没有这个键，按 100%（铺满）处理。
            ((values["videoScale"] as? Number)?.toFloat() ?: 100f).coerceIn(1f,100f),
            // 竖屏短剧全屏：旧版本磁盘没有这个键，按关闭处理（与之前的行为一致）。
            values["autoFullscreen"] as? Boolean ?: false,
            // 选集一页集数：旧版本磁盘没有这个键，按 20 处理（与之前的行为一致）；
            // 认 TV 与手机两边的并集（10/20/30/40/50/80/100），坏值一律回到 20。
            (values["episodePageSize"] as? Number)?.toInt()?.let { EpisodePageSize.normalize(it) } ?: 20,
            // 选集页面边缘翻页：旧版本磁盘没有这个键，按开启处理（与之前的行为一致）。
            values["episodeEdgeTurn"] as? Boolean ?: true,
            // 「返回顶部」浮层显隐：旧版本磁盘没有这个键、或值不在四档里，按「始终显示」处理。
            (values["backToTop"] as? String)?.takeIf { it in BACK_TO_TOP_MODES } ?: BACK_TO_TOP_DEFAULT,
            // 聚合条数阈值：旧版本磁盘没有这个键，按 2 处理（与之前的行为一致）；坏值夹进 2..10。
            (values["danmakuMergeMin"] as? Number)?.toInt()?.coerceIn(DANMAKU_MERGE_MIN_RANGE) ?: 2,
            // 播放设置 / 选集面板自动消失秒数：旧版本磁盘没有这个键，按 6 秒处理；坏值夹进 2..15。
            (values["playerPanelTimeout"] as? Number)?.toInt()?.coerceIn(PLAYER_PANEL_TIMEOUT_RANGE)
                ?: PLAYER_PANEL_TIMEOUT_DEFAULT,
            // 快进 / 快退单次跳秒：旧版本磁盘没有这个键，按 10 秒处理；坏值夹进 2..20。
            (values["seekStep"] as? Number)?.toInt()?.coerceIn(2,20) ?: 10,
            // 手机列表每行基准列数：旧版本磁盘没有这个键，按 2 列处理；坏值夹进 1..3。
            (values["gridColumns"] as? Number)?.toInt()?.coerceIn(1,3) ?: 2,
            // 页面左右滑动切换：旧版本磁盘没有这个键，按开启处理（与之前的行为一致）。
            values["recommendSwipe"] as? Boolean ?: true,
            // 手机外观页滑动模式：旧版本磁盘没有这个键时按旧布尔迁移。
            MainSwipeMode.fromStored(
                (values["mainSwipeMode"] as? String)
                    ?: if (values["recommendSwipe"] as? Boolean ?: true) MainSwipeMode.ALL.storedValue
                    else MainSwipeMode.NONE.storedValue,
            ),
            // 弹幕特效：旧版本磁盘没有这个键，按开启处理，保持现有观感。
            values["danmakuEffects"] as? Boolean ?: true,
            SearchKeyboard.fromStored(values["searchKeyboard"] as? String),
            values["danmakuAvoidPlaybackInfo"] as? Boolean ?: false,
            // 历史卡片优先进入简介：旧版本磁盘没有这个键，按关闭处理（保持直接续播）；
            // 同时兼容上一版刚写入的「直接续播」布尔值。
            values["historyPreferDetail"] as? Boolean
                ?: (values["historyCardDirectPlay"] as? Boolean)?.let { !it }
                ?: false,
            // 手机打开应用进入的页面：旧版本没有这个键时，沿用旧的「进入推荐」开关。
            (values["phoneLaunchTab"] as? String)
                ?.takeIf { it in AppConfig.Navigation.PHONE_TAB_KEYS }
                ?: if (values["launchRecommend"] as? Boolean ?: true) {
                    AppConfig.Navigation.PHONE_LAUNCH_TAB_DEFAULT
                } else {
                    "category"
                },
            // 后台听剧：旧版本磁盘没有这个键，按关闭处理，保持原来的退后台即暂停。
            backgroundAudio = values["backgroundAudio"] as? Boolean ?: false,
            // 后台小窗：旧版本磁盘没有这个键，按关闭处理。
            backgroundPip = values["backgroundPip"] as? Boolean ?: false,
            // 播放内核：旧版本磁盘没有这个键，按 ExoPlayer 处理。
            playerKernel = PlayerKernel.fromStored(values["playerKernel"] as? String))
        val reserves = runCatching { JSONObject(values["reserves"] as? String ?: "{}") }.getOrDefault(JSONObject())
        val index = LibraryIndex(BackupData(series("favorites"), history, ids("watched"),
            SearchHistory.decode(values["searches"] as? String ?: "[]"), settings, series("later"), ids("hidden"),
            ids("historyDeleted")), updates, values.containsKey("launchRecommend"))
        reserves.keys().asSequence().forEach { id -> index.setReserved(id, reserves.optBoolean(id, false)) }
        return index
    }
    fun series(rows: List<Series>) = JSONArray(rows.map { it.toJson() }).toString()
    fun reserves(rows: Map<String,Boolean>) = JSONObject().also { out -> rows.forEach { (id,v) -> out.put(id,v) } }.toString()
    fun history(rows: List<BackupProgress>) = JSONArray(rows.map { p ->
        JSONObject().put("series", p.series.toJson()).put("episodeId", p.episodeId).put("episodeIndex", p.episodeIndex)
            .put("position", p.position).put("duration", p.duration).put("completed", p.completed).put("updatedAt", p.updatedAt)
    }).toString()
    fun updates(rows: Map<String, FavoriteUpdate>) = JSONObject().also { result -> rows.forEach { (id, update) -> result.put(id, update.json()) } }.toString()
}
