// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.cast

import org.json.JSONArray
import org.json.JSONObject

object CastRemoteActions {
    const val PREVIOUS = "previous"
    const val REWIND = "rewind"
    const val PLAY_PAUSE = "play_pause"
    const val FORWARD = "forward"
    const val NEXT = "next"
    const val SEEK = "seek"
    const val SELECT_EPISODE = "select_episode"
    const val SET_QUALITY = "set_quality"
    const val SET_SPEED = "set_speed"
    const val SET_DECODER = "set_decoder"
    const val SET_DANMAKU_ENABLED = "set_danmaku_enabled"
    const val SET_DANMAKU_MODE = "set_danmaku_mode"
    const val SET_DANMAKU_SPEED = "set_danmaku_speed"
    const val SET_DANMAKU_SCALE = "set_danmaku_scale"
    const val SET_DANMAKU_ALPHA = "set_danmaku_alpha"
    const val SET_DANMAKU_AVOID_INFO = "set_danmaku_avoid_info"
    const val SYNC_PULL = "sync_pull"
    const val PLAY_SERIES = "play_series"
}

data class CastRemoteState(
    val active: Boolean = false,
    val seriesTitle: String = "",
    val episodeIndex: Int = -1,
    val episodeCount: Int = 0,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playing: Boolean = false,
    val decryptEnabled: Boolean = false,
    val decodeEnabled: Boolean = false,
    val quality: Int = 0,
    val speed: Float = 1f,
    val decoder: String = "",
    val danmakuEnabled: Boolean = true,
    val danmakuMode: String = "default",
    val danmakuSpeed: String = "normal",
    val danmakuScale: Float = 1f,
    val danmakuAlpha: Float = 1f,
    val danmakuAvoidInfo: Boolean = false,
    val syncStatus: String = "",
    val syncMessage: String = "",
    val syncAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("active", active)
        .put("seriesTitle", seriesTitle)
        .put("episodeIndex", episodeIndex)
        .put("episodeCount", episodeCount)
        .put("positionMs", positionMs)
        .put("durationMs", durationMs)
        .put("playing", playing)
        .put("decryptEnabled", decryptEnabled)
        .put("decodeEnabled", decodeEnabled)
        .put("quality", quality)
        .put("speed", speed.toDouble())
        .put("decoder", decoder)
        .put("danmakuEnabled", danmakuEnabled)
        .put("danmakuMode", danmakuMode)
        .put("danmakuSpeed", danmakuSpeed)
        .put("danmakuScale", danmakuScale.toDouble())
        .put("danmakuAlpha", danmakuAlpha.toDouble())
        .put("danmakuAvoidInfo", danmakuAvoidInfo)
        .put("syncStatus", syncStatus)
        .put("syncMessage", syncMessage)
        .put("syncAt", syncAt)
        .put("updatedAt", updatedAt)

    companion object {
        fun fromJson(json: JSONObject): CastRemoteState = CastRemoteState(
            active = json.optBoolean("active", false),
            seriesTitle = json.optString("seriesTitle"),
            episodeIndex = json.optInt("episodeIndex", -1),
            episodeCount = json.optInt("episodeCount", 0),
            positionMs = json.optLong("positionMs", 0L),
            durationMs = json.optLong("durationMs", 0L),
            playing = json.optBoolean("playing", false),
            decryptEnabled = json.optBoolean("decryptEnabled", false),
            decodeEnabled = json.optBoolean("decodeEnabled", false),
            quality = json.optInt("quality", 0),
            speed = json.optDouble("speed", 1.0).toFloat(),
            decoder = json.optString("decoder"),
            danmakuEnabled = json.optBoolean("danmakuEnabled", true),
            danmakuMode = json.optString("danmakuMode", "default"),
            danmakuSpeed = json.optString("danmakuSpeed", "normal"),
            danmakuScale = json.optDouble("danmakuScale", 1.0).toFloat(),
            danmakuAlpha = json.optDouble("danmakuAlpha", 1.0).toFloat(),
            danmakuAvoidInfo = json.optBoolean("danmakuAvoidInfo", false),
            syncStatus = json.optString("syncStatus"),
            syncMessage = json.optString("syncMessage"),
            syncAt = json.optLong("syncAt", 0L),
            updatedAt = json.optLong("updatedAt", 0L),
        )
    }
}

data class CastRemoteCommand(
    val seq: Long,
    val action: String,
    val value: Double? = null,
    val index: Int? = null,
    val seriesId: String? = null,
    val title: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("seq", seq)
        .put("action", action)
        .apply {
            value?.let { put("value", it) }
            index?.let { put("index", it) }
            seriesId?.let { put("seriesId", it) }
            title?.let { put("title", it) }
        }

    companion object {
        fun fromJson(json: JSONObject): CastRemoteCommand? {
            val action = json.optString("action")
            if (action.isBlank()) return null
            return CastRemoteCommand(
                seq = json.optLong("seq", 0L),
                action = action,
                value = if (json.has("value")) json.optDouble("value") else null,
                index = if (json.has("index")) json.optInt("index") else null,
                seriesId = json.optString("seriesId").takeIf { it.isNotBlank() },
                title = json.optString("title").takeIf { it.isNotBlank() },
            )
        }

        fun listFromJson(array: JSONArray?): List<CastRemoteCommand> {
            if (array == null) return emptyList()
            return buildList {
                for (index in 0 until array.length()) {
                    array.optJSONObject(index)?.let(::fromJson)?.let(::add)
                }
            }
        }
    }
}

data class CastRemoteSyncResult(
    val latestSeq: Long,
    val commands: List<CastRemoteCommand>,
)
