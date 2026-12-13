// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.content.platform

import com.hgtv.star.content.api.DanmakuItem
import com.hgtv.star.content.api.Episode
import com.hgtv.star.content.api.FilterOption
import com.hgtv.star.content.api.FilterRow
import com.hgtv.star.content.api.MediaCard
import com.hgtv.star.content.api.MediaDetail
import com.hgtv.star.content.api.MediaPage
import com.hgtv.star.content.api.PlaybackSource
import com.hgtv.star.content.api.SearchHint
import com.hgtv.star.core.CatalogPage
import com.hgtv.star.core.CategoryFilterOption
import com.hgtv.star.core.CategoryFilterRow
import com.hgtv.star.core.CategoryPanel
import com.hgtv.star.core.ComicRanking
import com.hgtv.star.core.Danmaku
import com.hgtv.star.core.Detail
import com.hgtv.star.core.PlaybackProfile
import com.hgtv.star.core.RankPosition
import com.hgtv.star.core.SearchSuggestion
import com.hgtv.star.core.Series
import com.hgtv.star.core.StreamInfo
import org.json.JSONObject

/**
 * SPI DTO 与现有 UI 模型之间的唯一转换层。
 *
 * UI 继续使用 `Series / Detail / CatalogPage / StreamInfo`，插件只产出 `MediaCard` 等
 * 通用 DTO；平台私有字段走 extras，红果专属字段也在 extras 里往返，避免污染通用契约。
 */
private const val EXTRA_TAGS = "hgtv.tags"
private const val EXTRA_LABEL_BG = "hgtv.labelBg"
private const val EXTRA_RECOMMEND_INFO = "hgtv.recommendInfo"
private const val EXTRA_RECOMMEND_GROUP = "hgtv.recommendGroupId"
private const val EXTRA_CONTENT_TYPE = "hgtv.contentType"
private const val EXTRA_RANKING = "hgtv.ranking"
private const val EXTRA_PLAYBACK_CONTENT_TYPE = "hgtv.playback.contentType"
private const val EXTRA_PLAYBACK_VIDEO_PLATFORM = "hgtv.playback.videoPlatform"
private const val EXTRA_PUBLISHER_UID = "hgtv.publisherUid"

fun Series.toMediaCard(): MediaCard = MediaCard.builder()
        .id(id)
        .title(title)
        .cover(cover)
        .description(description)
        .author(author)
        .badge(badge)
        .label(label)
        .labelColors(labelBg)
        .notice(notice)
        .ranking(recommendRanking)
        .rankingColors(recommendRankingBg)
        .platformId(platformId.ifBlank { Series.PLATFORM_HONGGUO })
        .tags(tags.split(" · ").map { it.trim() }.filter { it.isNotEmpty() })
        .episodeCount(episodeCount)
        .seasonIndex(seasonIndex)
        .playCount(playCount)
        .heat(heat)
        .vertical(vertical)
        .upcoming(upcoming)
        .extra(EXTRA_TAGS, tags)
        .extra(EXTRA_LABEL_BG, labelBg)
        .extra(EXTRA_RECOMMEND_INFO, recommendInfo)
        .extra(EXTRA_RECOMMEND_GROUP, recommendGroupId)
        .extra(EXTRA_CONTENT_TYPE, contentType.takeIf { it > 0 }?.toString().orEmpty())
        .build()

fun MediaCard.toSeries(fallbackPlatformId: String = Series.PLATFORM_HONGGUO): Series = Series(
        id = id,
        title = title,
        cover = cover,
        description = description,
        badge = badge,
        tags = extra(EXTRA_TAGS).ifBlank { tags.joinToString(" · ") },
        author = author,
        episodeCount = episodeCount,
        seasonIndex = seasonIndex,
        upcoming = isUpcoming(),
        notice = notice,
        vertical = isVertical(),
        heat = heat,
        playCount = playCount,
        label = label,
        labelBg = extra(EXTRA_LABEL_BG).ifBlank { labelColors },
        recommendInfo = extra(EXTRA_RECOMMEND_INFO),
        recommendGroupId = extra(EXTRA_RECOMMEND_GROUP),
        contentType = extra(EXTRA_CONTENT_TYPE).toIntOrNull() ?: 0,
        recommendRanking = ranking,
        recommendRankingBg = rankingColors,
        platformId = platformId.ifBlank { fallbackPlatformId },
    )

fun Detail.toMediaDetail(): MediaDetail {
        val rows = episodes.mapIndexed { index, id ->
            Episode(id, index + 1, "", episodeCover(id), 0L, false, null)
        }
        return MediaDetail(
            series.toMediaCard(),
            rows,
            upcoming,
            reserved,
            mapOf(
                EXTRA_PLAYBACK_CONTENT_TYPE to playback.contentType.toString(),
                EXTRA_PLAYBACK_VIDEO_PLATFORM to playback.videoPlatform.toString(),
                EXTRA_PUBLISHER_UID to publisherUid,
            ),
            episodeCovers,
        )
    }

fun MediaDetail.toDetail(fallbackPlatformId: String = Series.PLATFORM_HONGGUO): Detail {
        val ids = episodes.map { it.id }
        val covers = episodes.filter { it.cover.isNotBlank() }.associate { it.id to it.cover }
        val playback = PlaybackProfile(
            contentType = context(EXTRA_PLAYBACK_CONTENT_TYPE).toIntOrNull() ?: 1004,
            videoPlatform = context(EXTRA_PLAYBACK_VIDEO_PLATFORM).toIntOrNull() ?: 3,
        )
        val series = card.toSeries(fallbackPlatformId).copy(
            episodeCount = card.episodeCount.takeIf { it > 0 } ?: ids.size,
        )
        return Detail(
            series = series,
            episodes = ids,
            upcoming = isUpcoming() || ids.isEmpty(),
            reserved = isReserved(),
            playback = playback,
            publisherUid = context(EXTRA_PUBLISHER_UID),
            episodeCovers = covers,
        )
    }

fun CatalogPage.toMediaPage(): MediaPage = MediaPage(
        items.map { it.toMediaCard() },
        hasMore,
        "",
        ranking?.let { mapOf(EXTRA_RANKING to it.toJson().toString()) }.orEmpty(),
    )

fun MediaPage.toCatalogPage(fallbackPlatformId: String = Series.PLATFORM_HONGGUO): CatalogPage = CatalogPage(
        items.map { it.toSeries(fallbackPlatformId) },
        hasMore(),
        extra(EXTRA_RANKING).takeIf { it.isNotBlank() }?.let(::parseRanking),
    )

fun CategoryPanel.toFilterRows(): List<FilterRow> = rows.map { row ->
        FilterRow(
            row.type,
            row.title,
            row.options.map { FilterOption(it.id, it.label) },
        )
    }

fun List<FilterRow>.toCategoryPanel(): CategoryPanel = CategoryPanel(map { row ->
        CategoryFilterRow(
            row.type,
            row.title,
            row.options.map { CategoryFilterOption(it.id, it.label) },
        )
    })

fun StreamInfo.toPlaybackSource(): PlaybackSource = PlaybackSource.builder()
        .url(url)
        .backupUrls(backupUrls)
        .headers(requestHeaders)
        .qualityLabel(quality)
        .requestedQuality(requestedQuality)
        .actualQuality(actualQuality)
        .availableQualities(available)
        .width(videoWidth)
        .height(videoHeight)
        .durationMs(durationMs)
        .contentLength(contentLength)
        .hls(hls)
        .raw(raw)
        .plainText(plainText)
        .cacheKey(cacheKey)
        .drmKey(key)
        .build()

fun PlaybackSource.toStreamInfo(): StreamInfo = StreamInfo(
        url = url,
        key = drmKey,
        quality = qualityLabel,
        requestedQuality = requestedQuality,
        actualQuality = actualQuality,
        available = availableQualities,
        backupUrls = backupUrls,
        videoWidth = width,
        videoHeight = height,
        requestHeaders = headers,
        cacheKey = cacheKey,
        plainText = isPlainText(),
        contentLength = contentLength,
        hls = isHls(),
        raw = isRaw(),
        durationMs = durationMs,
    )

fun SearchSuggestion.toSearchHint(): SearchHint = SearchHint(
        name,
        series?.toMediaCard(),
        wordType,
    )

fun SearchHint.toSearchSuggestion(fallbackPlatformId: String = Series.PLATFORM_HONGGUO): SearchSuggestion = SearchSuggestion(
        name,
        card?.toSeries(fallbackPlatformId),
        wordType,
    )

fun Danmaku.toItem(): DanmakuItem = DanmakuItem(
        offsetMs,
        text,
        0,
        "",
        mapOf("diggCount" to diggCount.toString()),
    )

fun DanmakuItem.toDanmaku(): Danmaku = Danmaku(
        offsetMs,
        text,
        extras["diggCount"]?.toIntOrNull() ?: 0,
    )

private fun ComicRanking.toJson(): JSONObject = JSONObject()
        .put("totalPages", totalPages)
        .put("updatedText", updatedText)
        .put("nextOffset", nextOffset)
        .put("rankVersion", rankVersion)
        .put("sessionId", sessionId)
        .put("filterIds", filterIds)
        .put("positions", JSONObject().apply {
            positions.forEach { (id, position) ->
                put(id, JSONObject().put("heat", position.heat).apply {
                    position.rank?.let { put("rank", it) }
                })
            }
        })

fun parseRanking(raw: String): ComicRanking? = runCatching {
        val o = JSONObject(raw)
        val positions = o.optJSONObject("positions")?.let { rows ->
            rows.keys().asSequence().mapNotNull { id ->
                rows.optJSONObject(id)?.let { row ->
                    id to RankPosition(
                        row.optInt("rank", 0).takeIf { it > 0 },
                        row.optString("heat", ""),
                    )
                }
            }.toMap()
        }.orEmpty()
        ComicRanking(
            positions = positions,
            totalPages = o.optInt("totalPages", 0),
            updatedText = o.optString("updatedText", ""),
            nextOffset = o.optInt("nextOffset", 0),
            rankVersion = o.optString("rankVersion", ""),
            sessionId = o.optString("sessionId", ""),
            filterIds = o.optString("filterIds", ""),
        )
}.getOrNull()

/** 把榜单游标编码成 SPI extras，供插件翻页原样回传。 */
fun rankingToJson(ranking: ComicRanking): String = ranking.toJson().toString()
