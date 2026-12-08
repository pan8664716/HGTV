// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * 信息流「滑回来接着看」的独立进度缓存。
 *
 * 它**不是** `Library` 观看历史：信息流仍然不写历史、不污染「我的」。
 * 这里只保存最近看过的几十部剧的集号与位置，供播放器池淘汰、切 tab、
 * 进程重建后原地续播；过期或读坏都按「没有缓存」处理。
 *
 * 读写都在一个小文件里，最多 [AppConfig.Recommend.FEED_PROGRESS_MAX_ENTRIES] 条；
 * 写盘在单线程上原子替换，避免主线程做 IO。
 */
object FeedProgressCache {
    data class Entry(
        val platformId: String,
        val seriesId: String,
        val episodeId: String,
        val episodeIndex: Int,
        val positionMs: Long,
        val durationMs: Long,
        val updatedAt: Long,
    )

    private const val VERSION = 1
    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    private var file: File? = null
    private var loaded = false
    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hgtv-feed-progress").apply { isDaemon = true }
    }

    fun init(target: File) {
        synchronized(lock) {
            file = target
            entries.clear()
            loaded = false
            loadLocked()
        }
    }

    fun load(platformId: String, seriesId: String): Entry? {
        if (seriesId.isEmpty()) return null
        synchronized(lock) {
            ensureLoadedLocked()
            val key = keyOf(platformId, seriesId)
            val entry = entries[key] ?: return null
            if (expired(entry)) {
                entries.remove(key)
                return null
            }
            return entry
        }
    }

    fun save(entry: Entry) {
        if (entry.seriesId.isEmpty() || entry.episodeId.isEmpty()) return
        synchronized(lock) {
            ensureLoadedLocked()
            entries[keyOf(entry.platformId, entry.seriesId)] = entry
            pruneLocked()
            scheduleWriteLocked()
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            file?.delete()
        }
    }

    private fun ensureLoadedLocked() {
        if (!loaded) loadLocked()
    }

    private fun loadLocked() {
        loaded = true
        val target = file ?: return
        if (!target.isFile) return
        val root = runCatching { JSONObject(target.readText()) }.getOrNull() ?: return
        val array = root.optJSONArray("entries") ?: return
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val entry = runCatching {
                Entry(
                    platformId = item.optString("platformId"),
                    seriesId = item.optString("seriesId"),
                    episodeId = item.optString("episodeId"),
                    episodeIndex = item.optInt("episodeIndex", -1),
                    positionMs = item.optLong("positionMs", 0L),
                    durationMs = item.optLong("durationMs", 0L),
                    updatedAt = item.optLong("updatedAt", 0L),
                )
            }.getOrNull() ?: continue
            if (entry.seriesId.isEmpty() || entry.episodeId.isEmpty()) continue
            if (!expired(entry)) entries[keyOf(entry.platformId, entry.seriesId)] = entry
        }
        pruneLocked()
    }

    private fun pruneLocked() {
        val now = System.currentTimeMillis()
        entries.entries.removeAll { expired(it.value, now) }
        val max = AppConfig.Recommend.FEED_PROGRESS_MAX_ENTRIES.coerceAtLeast(1)
        if (entries.size <= max) return
        entries.entries
            .sortedBy { it.value.updatedAt }
            .take(entries.size - max)
            .map { it.key }
            .forEach(entries::remove)
    }

    private fun expired(entry: Entry, now: Long = System.currentTimeMillis()): Boolean =
        entry.updatedAt <= 0L ||
            now - entry.updatedAt > AppConfig.Recommend.FEED_PROGRESS_TTL_MS

    private fun scheduleWriteLocked() {
        val target = file ?: return
        val snapshot = entries.values.toList()
        writer.execute { write(target, snapshot) }
    }

    private fun write(target: File, snapshot: List<Entry>) {
        runCatching {
            val parent = target.parentFile ?: return
            if (!parent.isDirectory && !parent.mkdirs()) return
            val root = JSONObject().put("version", VERSION)
            val array = JSONArray()
            snapshot.forEach { entry ->
                array.put(
                    JSONObject()
                        .put("platformId", entry.platformId)
                        .put("seriesId", entry.seriesId)
                        .put("episodeId", entry.episodeId)
                        .put("episodeIndex", entry.episodeIndex)
                        .put("positionMs", entry.positionMs)
                        .put("durationMs", entry.durationMs)
                        .put("updatedAt", entry.updatedAt),
                )
            }
            root.put("entries", array)
            val tmp = File(target.path + ".tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun keyOf(platformId: String, seriesId: String): String =
        "${platformId.ifBlank { Series.PLATFORM_HONGGUO }}:$seriesId"
}
