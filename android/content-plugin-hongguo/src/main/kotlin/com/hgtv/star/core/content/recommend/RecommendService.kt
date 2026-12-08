// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * 官方 `VideoContentType` 中的短剧类型。
 *
 * `tab_type=16` 会混入 PUGC（1001）和合集（1003）等普通视频卡片；
 * 推荐页只保留能按剧集消费的内容，同时覆盖真人短剧、AI 短剧和漫剧。
 */
private val SHORT_DRAMA_CONTENT_TYPES=setOf(
    1,    // ShortSeriesPlay
    2,    // ScenePlay
    7,    // ShortPlay
    1002, // UnrealShortPlay
    1004, // MotionComic
    1007, // UnrealMotionComic
)

/** 每个推荐 Tab 最多保留多少条卡片过滤信息；只回传最近一屏左右，避免查询串过长。 */
private const val RECOMMEND_FEEDBACK_LIMIT=20

/** `refresh_action_info.latest_impression_gids` / `recent_impr_gid` 最多带多少条。 */
private const val RECOMMEND_RECENT_GID_LIMIT=20

/** 推荐页只接受至少两集的短剧；单集内容不是连续剧，不能进入推荐流。 */
private fun Series.isRecommendableShortDrama(): Boolean =
    episodeCount>1 && contentType in SHORT_DRAMA_CONTENT_TYPES

/**
 * 官方推荐卡片的过滤上下文，按 Tab 保存在进程内。
 *
 * 只存服务端下发的 `rec_filter_info` 原文和 `rec_group_id`：
 * * 下次请求原样拼回 `rec_filter_info_list`；
 * * `rec_group_id` 同时作为 `recent_impr_gid` 与 `latest_impression_gids` 的来源。
 */
internal class RecommendFeedbackState {
    private val entries=ArrayList<Pair<Long,String>>()

    fun clear()=entries.clear()

    fun record(rows: List<JSONObject>) {
        for(row in rows) {
            val gid=row.optLong("rec_group_id",0L)
            if(gid<=0L) continue
            entries.removeAll { it.first==gid }
            entries+=(gid to row.toString())
            while(entries.size>RECOMMEND_FEEDBACK_LIMIT) entries.removeAt(0)
        }
    }

    fun json(): String {
        if(entries.isEmpty()) return ""
        val out=JSONArray()
        entries.forEach { out.put(JSONObject(it.second)) }
        return out.toString()
    }

    fun gids(): String = entries.takeLast(RECOMMEND_RECENT_GID_LIMIT)
        .joinToString(",") { it.first.toString() }
}

    /**
     * 官方曝光上报使用的查询参数。
     *
     * 上报接口和官方推荐流共用 `74332 / 7.4.3.32`；分类接口仍保留原来的
     * `73532 / 7.3.5.32`，避免把已稳定的分类链路一起改掉。
     */
    private fun ContentRepository.recommendReportValues(identity: ContentPrimaryIdentity): LinkedHashMap<String,String> =
        recommendationValues(identity).apply {
            for(key in listOf("version_code","manifest_version_code","update_version_code","pv_player")) {
                this[key]="74332"
            }
            this["version_name"]="7.4.3.32"
            this["channel"]="update_64"
        }

    internal fun HongguoSigning.SignedRequest.withRecommendationSession(identity: ContentPrimaryIdentity): HongguoSigning.SignedRequest {
        val extra=linkedMapOf<String,String>()
        if(identity.token.isNotBlank()) extra["x-tt-token"]=identity.token
        if(identity.cookie.isNotBlank()) extra["Cookie"]=identity.cookie
        if(identity.account) extra["X-HGTV-Identity"]="account"
        return if(extra.isEmpty()) this else copy(headers=headers+extra)
    }

    /** 记录当前 Tab 最新下发的卡片过滤信息；首屏请求重置，续页追加。 */
    internal fun ContentRepository.recordRecommendFeedback(
        tabType: Int,
        rows: List<JSONObject>,
        reset: Boolean,
    ) {
        if(rows.isEmpty() && !reset) return
        synchronized(recommendFeedbackLock) {
            val state=recommendFeedback.getOrPut(tabType) { RecommendFeedbackState() }
            if(reset) state.clear()
            state.record(rows)
        }
    }

    internal fun ContentRepository.recommendFilterInfoList(tabType: Int): String =
        synchronized(recommendFeedbackLock) {
            recommendFeedback[tabType]?.json().orEmpty()
        }

    internal fun ContentRepository.recommendRecentGids(tabType: Int): String =
        synchronized(recommendFeedbackLock) {
            recommendFeedback[tabType]?.gids().orEmpty()
        }

    internal fun ContentRepository.recommendFeedImpl(
        selection: CategorySelection,
        sessionId: String,
        offset: Int,
        limit: Int,
        genres: List<String>,
        filterIds: String,
        tab: RecommendTab,
        horizontalOnly: Boolean,
        cell: RecommendCellCursor,
    ): RecommendFeed {
        require(offset >= 0) { "offset 不能为负" }
        val tabType=tab.tabType
        if(tabType!=null) {
            return officialRecommendFeed(
                tabType=tabType,
                selection=selection,
                sessionId=sessionId,
                offset=offset,
                limit=limit,
                filterIds=filterIds,
                horizontalOnly=horizontalOnly,
                cell=cell,
            )
        }
        // 官方抓包与 7.4.3.32 枚举都没有独立的 AI 剧 Tab，只有该入口继续使用分类接口。
        return categoryRecommendFeed(
            selection=selection,
            sessionId=sessionId,
            offset=offset,
            limit=limit,
            genres=genres.ifEmpty { listOfNotNull(tab.genre) },
            filterIds=filterIds,
        )
    }

    /**
     * 首帧后刷新推荐曝光配置。
     *
     * 推荐流本身不依赖这份配置；把它从首条推荐请求里移出去，避免启动时多一条
     * `service/settings` 和推荐流抢网络。
     */
    fun ContentRepository.refreshRecommendStatConfigAfterFirstFrame() {
        refreshRecommendStatConfigAsync()
    }

    /** AI 剧兜底流：官方没有独立 Tab，继续使用分类接口 + `hot_score`。 */
    private fun ContentRepository.categoryRecommendFeed(
        selection: CategorySelection,
        sessionId: String,
        offset: Int,
        limit: Int,
        genres: List<String>,
        filterIds: String,
    ): RecommendFeed {
        val body=JSONObject()
            // 服务端字段是**字符串**（给数组会回 `expected string`，见 `categoryApi` 的说明）。
            .put("filter_ids",filterIds)
            .put("req_scene",categoryRequestScene(selection.genre ?: genres.singleOrNull()))
            .put("offset",offset)
            .put("need_selector_panel",false)
            .put("limit",limit)
            // 推荐页也固定按最高热度取候选：保留续流游标和内容过滤，
            // 曝光记录不再参与服务端去重，也不再使用容易混入冷门内容的默认推荐序。
            .put("select_items",ContentCatalogParser.categorySelectItems(
                selection,
                CategorySelection.DEFAULT_SORT,
                genres,
            ))
            .put("session_id",sessionId)
            .put("req_type","only_content")
            .put("client_req_type",3)
        // 只重试 3 次（≈1.4s 最坏）：推荐页的等待全压在这条请求上，见 [categoryApiRaw]。
        val data=JSONObject(categoryApiRaw(
            body,
            RECOMMEND_ATTEMPTS,
        ))
        if(data.optInt("code",-1)!=0) throw IOException("推荐接口暂不可用")
        val payload=data.optJSONObject("data") ?: throw IOException("推荐接口结构已变化")
        val rawItems=ContentCatalogParser.valid(
            (payload.optJSONArray("video_data") ?: JSONArray()).objects()
                .filterNot(ContentCatalogParser::isPreviewMaterial)
                .map(ContentCatalogParser::apiCard),
        )
        val items=rawItems.filter { it.isRecommendableShortDrama() }
        // `next_offset` 偶尔缺失 / 不往前走：用「本页实际条数」兜底，保证游标一定前进，
        // 否则下一次还是同一个位置，用户看到的就是「又一套一模一样的列表」。
        val reported=payload.optInt("next_offset",-1)
        val next=when {
            reported>offset -> reported
            rawItems.isNotEmpty() -> offset+rawItems.size
            else -> offset+limit
        }
        val more=payload.optBoolean("has_more",rawItems.isNotEmpty())
        return RecommendFeed(CatalogPage(items,more),payload.optString("session_id").ifBlank { sessionId },next)
    }

    /**
     * 官方书包 Tab 推荐流：`GET /reading/bookapi/bookmall/tab/v`。
     *
     * 响应不是分类接口那种平铺 `video_data`，而是：
     *
     * ```
     * data.tab_item[tab_type=请求值]
     *   .cell_data[]                 // 「猜你喜欢」外层
     *     .cell_data[]               // 真正的推荐卡片
     *       .video_data[0]           // 系列卡片
     *       .video_detail             // UGC / 合集卡片
     * ```
     *
     * 官方成功响应用 `bottom_unlimited=true` 表示无限流；首包常回
     * `next_offset=0`，因此客户端必须用本页实际卡片数推进游标。
     */
    private fun ContentRepository.officialRecommendFeed(
        tabType: Int,
        selection: CategorySelection,
        sessionId: String,
        offset: Int,
        limit: Int,
        filterIds: String,
        horizontalOnly: Boolean,
        cell: RecommendCellCursor,
    ): RecommendFeed {
        // 旧分类接口的 session_id 不是官方 bookmall 的 UUID。换接口后若继续带着旧
        // offset 请求，官方会按新 session 解释这个位置，首屏就可能反复拿同一批 3 条。
        val validSession=sessionId.takeIf {
            runCatching { java.util.UUID.fromString(it) }.isSuccess
        }
        val sessionUuid=validSession ?: java.util.UUID.randomUUID().toString()
        if(cell.usable) {
            return officialRecommendCellFeed(
                tabType=tabType,
                sessionUuid=sessionUuid,
                cell=cell,
                offset=offset,
                limit=limit,
                filterIds=filterIds,
                selection=selection,
                horizontalOnly=horizontalOnly,
            )
        }
        val requestOffset=if(validSession==null) 0 else offset
        val raw=officialRecommendRaw(
            tabType,
            sessionUuid,
            requestOffset,
            filterIds,
            selection,
            horizontalOnly,
            limit,
        )
        val root=JSONObject(raw)
        if(root.optInt("code",-1)!=0) throw IOException("推荐接口暂不可用")
        val payload=root.optJSONObject("data") ?: throw IOException("推荐接口结构已变化")
        val tabs=payload.optJSONArray("tab_item")?.objects().orEmpty()
        // 只认请求的 tab_type。响应里可能同时带多个 Tab 的空壳，误取其他 Tab
        // 会让漫剧 / 真人流串内容；本页为空时应交给上层的换流和补页逻辑处理。
        val selected=tabs.firstOrNull {
            it.optInt("tab_type",Int.MIN_VALUE)==tabType
        }
            ?: throw IOException("推荐接口没有返回 tab_type=$tabType")
        recordRecommendFeedback(
            tabType=tabType,
            rows=ContentCatalogParser.officialFeedFilterInfos(selected),
            reset=requestOffset==0,
        )
        runCatching { cacheRecommendDetails(selected) }
        val items=ContentCatalogParser.officialFeedCards(selected)
        // 官方首页把整条推荐流放在一个“猜你喜欢”cell 里。tab/v 只负责首包，
        // 后续扩量必须用这个 cell 的 id/session 调 cell/change/v，继续翻 tab/v
        // 只会反复拿到同一组静态卡。
        val recommendCell=selected.optJSONArray("cell_data")?.objects().orEmpty()
            .firstOrNull { item ->
                item.optLong("cell_id",0L)>0L &&
                    (item.optJSONArray("cell_data")?.length() ?: 0)>0
            }
        val cellId=recommendCell?.optString("cell_id_str").orEmpty()
            .ifBlank {
                recommendCell?.optLong("cell_id",0L)
                    ?.takeIf { it>0L }
                    ?.toString()
                    .orEmpty()
            }
        val cellSessionId=payload.optString("session_id")
            .ifBlank { selected.optString("session_id") }
        val cellTemplate=selected.optInt(
            "client_template",
            recommendCell?.optInt("client_template",0) ?: 0,
        )
        val nextCell=if(cellId.isNotBlank() && cellSessionId.isNotBlank()) {
            RecommendCellCursor(cellId,cellSessionId,cellTemplate)
        } else {
            RecommendCellCursor()
        }
        // 官方首包常回 next_offset=0，且偶尔夹带无法解析的空卡片。游标必须按
        // 原始卡片槽位推进，不能按解析成功的条数推进，否则会跳过或重复一页。
        val rawSlots=ContentCatalogParser.officialFeedRawCardCount(selected)
        val reported=selected.optInt("next_offset",-1)
        val next=if(nextCell.usable) 0 else when {
            reported>requestOffset -> reported
            rawSlots>0 -> requestOffset+rawSlots
            else -> requestOffset+3
        }
        val more=selected.optBoolean("bottom_unlimited",false) ||
            selected.optBoolean("has_more",items.isNotEmpty())
        return RecommendFeed(
            page=CatalogPage(
                ContentCatalogParser.valid(items).filter {
                    it.isRecommendableShortDrama()
                },
                more,
            ),
            sessionId=sessionUuid,
            nextOffset=next,
            cell=nextCell,
        )
    }

    /**
     * 官方首页“猜你喜欢”cell 的续页。
     *
     * `tab/v` 的首包只带 3 张卡；同一 cell 后续通过 `cell/change/v` 按
     * `cell_id + session_id + offset` 扩量，响应里的 `next_offset/has_more`
     * 才是真正可持续下滑的游标。
     */
    private fun ContentRepository.officialRecommendCellFeed(
        tabType: Int,
        sessionUuid: String,
        cell: RecommendCellCursor,
        offset: Int,
        limit: Int,
        filterIds: String,
        selection: CategorySelection,
        horizontalOnly: Boolean,
    ): RecommendFeed {
        val raw=officialRecommendCellRaw(
            tabType=tabType,
            sessionUuid=sessionUuid,
            cell=cell,
            offset=offset,
            limit=limit,
            filterIds=filterIds,
            selection=selection,
            horizontalOnly=horizontalOnly,
        )
        val root=JSONObject(raw)
        if(root.optInt("code",-1)!=0) throw IOException("推荐接口暂不可用")
        val payload=root.optJSONObject("data") ?: throw IOException("推荐接口结构已变化")
        val view=payload.optJSONObject("cell_view") ?: throw IOException("推荐 cell 结构已变化")
        recordRecommendFeedback(
            tabType=tabType,
            rows=ContentCatalogParser.officialFeedFilterInfos(view),
            reset=false,
        )
        runCatching { cacheRecommendDetails(view) }
        val items=ContentCatalogParser.valid(
            ContentCatalogParser.officialFeedCards(view),
        ).filter { it.isRecommendableShortDrama() }
        val rawSlots=ContentCatalogParser.officialFeedRawCardCount(view)
        val reported=payload.optInt("next_offset",-1)
        val next=when {
            reported>offset -> reported
            rawSlots>0 -> offset+rawSlots
            else -> offset+3
        }
        val nextSession=payload.optString("session_id").ifBlank { cell.sessionId }
        return RecommendFeed(
            page=CatalogPage(
                items,
                payload.optBoolean("has_more",items.isNotEmpty()),
            ),
            sessionId=sessionUuid,
            nextOffset=next,
            cell=cell.copy(sessionId=nextSession),
        )
    }

    /**
     * 官方书包 Tab 的 GET 请求。每次重试重新签名；成功后返回原始 JSON。
     */
    private fun ContentRepository.officialRecommendRaw(
        tabType: Int,
        sessionUuid: String,
        offset: Int,
        filterIds: String,
        selection: CategorySelection,
        horizontalOnly: Boolean,
        limit: Int,
    ): String {
        var problem: IOException=IOException("推荐接口暂无响应")
        repeat(RECOMMEND_ATTEMPTS) { attempt ->
            if(attempt>0) {
                val delay=CATEGORY_RETRY_DELAYS[(attempt-1).coerceAtMost(CATEGORY_RETRY_DELAYS.lastIndex)]
                NetLog.retry("recommend",attempt+1,RECOMMEND_ATTEMPTS,problem.message.orEmpty(),delay)
                try {
                    Thread.sleep(delay)
                } catch(cancelled: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("请求已取消",cancelled)
                }
            }
            try {
                val identity=primaryIdentity()
                val values=officialRecommendationValues(
                    identity=identity,
                    tabType=tabType,
                    sessionUuid=sessionUuid,
                    offset=offset,
                    filterIds=filterIds,
                    selection=selection,
                    horizontalOnly=horizontalOnly,
                    limit=limit,
                )
                NetLog.debug(
                    "recommend-tab tab=$tabType offset=$offset horizontal=$horizontalOnly limit=$limit",
                )
                val signed=signer.sign(
                    "https://${videoHost()}/reading/bookapi/bookmall/tab/v",
                    values,
                    method="GET",
                ).withRecommendationSession(identity)
                val raw=text(
                    signed.url,
                    signed,
                    storeRegionHeaders=true,
                    userAgentProfile=identity.profile,
                )
                return raw
            } catch(failure: IOException) {
                if(failure is V5SignatureFailedException) throw failure
                if(Thread.currentThread().isInterrupted) throw failure
                problem=failure
            }
        }
        throw problem
    }

    private fun ContentRepository.officialRecommendCellRaw(
        tabType: Int,
        sessionUuid: String,
        cell: RecommendCellCursor,
        offset: Int,
        limit: Int,
        filterIds: String,
        selection: CategorySelection,
        horizontalOnly: Boolean,
    ): String {
        var problem: IOException=IOException("推荐接口暂无响应")
        repeat(RECOMMEND_ATTEMPTS) { attempt ->
            if(attempt>0) {
                val delay=CATEGORY_RETRY_DELAYS[(attempt-1).coerceAtMost(CATEGORY_RETRY_DELAYS.lastIndex)]
                NetLog.retry("recommend-cell",attempt+1,RECOMMEND_ATTEMPTS,problem.message.orEmpty(),delay)
                try {
                    Thread.sleep(delay)
                } catch(cancelled: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("请求已取消",cancelled)
                }
            }
            try {
                val identity=primaryIdentity()
                val values=officialRecommendCellValues(
                    identity=identity,
                    tabType=tabType,
                    sessionUuid=sessionUuid,
                    cell=cell,
                    offset=offset,
                    limit=limit,
                    filterIds=filterIds,
                    selection=selection,
                    horizontalOnly=horizontalOnly,
                )
                NetLog.debug(
                    "recommend-cell cell=${cell.id.takeLast(8)} offset=$offset " +
                        "horizontal=$horizontalOnly limit=${limit.coerceIn(1,20)}",
                )
                val signed=signer.sign(
                    "https://${videoHost()}/reading/bookapi/bookmall/cell/change/v",
                    values,
                    method="GET",
                ).withRecommendationSession(identity)
                val raw=text(
                    signed.url,
                    signed,
                    storeRegionHeaders=true,
                    userAgentProfile=identity.profile,
                )
                return raw
            } catch(failure: IOException) {
                if(failure is V5SignatureFailedException) throw failure
                if(Thread.currentThread().isInterrupted) throw failure
                problem=failure
            }
        }
        throw problem
    }

    private fun ContentRepository.officialRecommendationValues(
        identity: ContentPrimaryIdentity,
        tabType: Int,
        sessionUuid: String,
        offset: Int,
        filterIds: String,
        selection: CategorySelection,
        horizontalOnly: Boolean,
        limit: Int,
    ): LinkedHashMap<String,String> {
        val values=recommendationValues(identity)
        for(key in listOf("version_code","manifest_version_code","update_version_code","pv_player")) {
            values[key]="74332"
        }
        values["version_name"]="7.4.3.32"
        values["session_uuid"]=sessionUuid
        values["normal_session_id"]=officialNormalSessionId
        values["cold_start_session_id"]=officialColdStartSessionId
        values["normal_session_cnt_in_day"]="1"
        values["cold_start_session_cnt_in_day"]="1"
        values["normal_session_cnt_in_life"]="1"
        values["cold_start_session_cnt_in_life"]="1"
        values["tab_type"]=tabType.toString()
        values["tab_index"]="0"
        values["offset"]=offset.toString()
        values["limit"]=limit.toString()
        values["last_tab_index"]="0"
        values["last_tab_type"]="0"
        values["last_session_video_tab_type"]=tabType.toString()
        values["landing_bottom_tab_type"]="0"
        values["bottom_tab_type"]="7"
        values["bottom_tab_type_list"]="7,0,1,5,2,4"
        values["client_req_type"]=if(tabType==16) "1028" else "4"
        values["is_horizontal_screen"]=horizontalOnly.toString()
        values["screen_width_px"]=identity.profile["resolution"]
            ?.substringBefore('*')
            ?.toIntOrNull()
            ?.toString()
            ?: "1080"
        values["device_level"]="4"
        values["stream_count"]=OFFICIAL_RECOMMEND_STREAM_COUNT
        values["recommend_extra"]=OFFICIAL_RECOMMEND_EXTRA
        val filterInfoList=recommendFilterInfoList(tabType)
        if(filterInfoList.isNotEmpty()) values["rec_filter_info_list"]=filterInfoList
        val recentGids=recommendRecentGids(tabType)
        if(recentGids.isNotEmpty()) values["recent_impr_gid"]=recentGids
        // 抓包中 tab_type=16 的首屏刷新用这个固定形状；36/39 不带该字段。
        if(tabType==16) {
            values["refresh_action_info"]="""{"has_active_refresh":false,"refresh_type":3}"""
        }
        values["is_video_feed_tab_first_request_cold_start"]=
            if(offset==0) "true" else "false"
        values["cold_start_session"]=if(offset==0) "1" else "0"
        values["video_tab_cold_start"]="0"
        values["first_use_category_select"]="false"
        values["page_entry_time"]="0"
        values["has_video_cache"]="false"
        values["disable_digg_stat"]="false"
        values["last_search_query_from_rec"]="false"
        values["ranklist_in_1col_show_times"]="0"
        values["ranklist_in_1col_no_consume_show_times"]="0"
        values["req_rank_category_id"]="0"
        values["req_rank_algo"]="0"
        values["unlimited_short_series_change_type"]="0"
        values["unlimited_short_series_next_offset"]="0"
        values["book_id"]="0"
        values["item_id"]="0"
        values["auth_aweme"]="false"
        values["auth_backward"]="true"
        values["after_genre_preference_popup"]="0"
        if(filterIds.isNotBlank() || tabType==16) values["filter_ids"]=filterIds
        if(tabType==16) {
            if(!values.containsKey("rec_filter_info_list")) values["rec_filter_info_list"]=""
            val gender=when(val selected=selection.gender) {
                null -> "2"
                "male" -> "1"
                "female" -> "0"
                else -> selected.takeIf { it.matches(Regex("[0-9]+")) }
            }
            gender?.let { values["gender"]=it }
        }
        return values
    }

    private fun ContentRepository.officialRecommendCellValues(
        identity: ContentPrimaryIdentity,
        tabType: Int,
        sessionUuid: String,
        cell: RecommendCellCursor,
        offset: Int,
        limit: Int,
        filterIds: String,
        selection: CategorySelection,
        horizontalOnly: Boolean,
    ): LinkedHashMap<String,String> {
        val values=recommendationValues(identity)
        for(key in listOf("version_code","manifest_version_code","update_version_code","pv_player")) {
            values[key]="74332"
        }
        values["version_name"]="7.4.3.32"
        values["cell_id"]=cell.id
        values["cell_sub_id"]="0"
        values["session_id"]=cell.sessionId
        values["session_uuid"]=sessionUuid
        values["offset"]=offset.toString()
        values["limit"]=limit.coerceIn(1,20).toString()
        values["client_req_type"]="2"
        values["change_type"]="0"
        values["tab_type"]=tabType.toString()
        values["source_tab_type"]="0"
        values["client_template"]=cell.template.toString()
        values["bottom_tab_type"]="7"
        values["is_horizontal_screen"]=horizontalOnly.toString()
        values["screen_width_px"]=identity.profile["resolution"]
            ?.substringBefore('*')
            ?.toIntOrNull()
            ?.toString()
            ?: "1080"
        values["device_level"]="4"
        values["filter_ids"]=filterIds
        values["unlimited_selector_change_type"]="0"
        val filterInfoList=recommendFilterInfoList(tabType)
        if(filterInfoList.isNotEmpty()) values["rec_filter_info_list"]=filterInfoList
        val recentGids=recommendRecentGids(tabType)
        if(recentGids.isNotEmpty()) values["recent_impr_gid"]=recentGids
        values["refresh_action_info"]=JSONObject()
            .put("first_screen_impression_gids",JSONArray())
            .put("has_active_refresh",true)
            .put("latest_impression_gids",recentGids)
            .toString()
        if(tabType==16) {
            val gender=when(val selected=selection.gender) {
                null -> "2"
                "male" -> "1"
                "female" -> "0"
                else -> selected.takeIf { it.matches(Regex("[0-9]+")) }
            }
            gender?.let { values["gender"]=it }
        }
        return values
    }

    /**
     * 上报推荐曝光（官方 `FilterImpression`）。
     *
     * 拉推荐流和上报必须使用同一套身份：登录时用账号 Cookie / token 与账号设备档案，
     * 未登录时才回落到主设备。批量、节流和失败重试由 [RecommendBehavior] 统一处理。
     */
    internal fun ContentRepository.reportRecommendStatsImpl(events: List<RecommendStatData>) {
        if(events.isEmpty()) return
        val identity=primaryIdentity()
        val rows=JSONArray()
        events.forEach { event ->
            val row=JSONObject()
                .put("recommend_info",event.recommendInfo)
                .put("group_id",event.groupId)
                .put("content_type",event.contentType)
                .put("stat_item_type",event.statItemType)
                .put("client_time",event.clientTime)
            rows.put(row)
        }
        val payload=JSONObject()
            .put("scene",1)
            .put("stat_data",rows)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val signed=signer.sign(
            recommendStatUrl(),
            recommendReportValues(identity),
            payload,
            method="POST",
        ).withRecommendationSession(identity)
        // 官方上报请求带设备区域头；身份、签名和 UA 档案必须与推荐取流保持一致。
        val raw=text(
            signed.url,
            signed,
            storeRegionHeaders=true,
            userAgentProfile=identity.profile,
        )
        val reply=JSONObject(raw)
        if(reply.optInt("code",-1)!=0) {
            throw IOException("推荐上报失败（code=${reply.optInt("code",-1)}）")
        }
    }

    private fun ContentRepository.recommendStatUrl(): String =
        "https://${videoHost()}/reading/distribution/recommend_stat/report/v1/"

    /**
     * 读取官方推荐曝光上报频率。
     *
     * 配置项：`short_video_recommend_stat_report_duration`。网络失败时保留 10 秒默认值，
     * 不影响推荐流；成功时缓存一小时，失败五分钟后重试。
     */
    private fun ContentRepository.refreshRecommendStatConfigAsync() {
        val now=System.currentTimeMillis()
        synchronized(recommendStatConfigLock) {
            if(recommendStatConfigLoading || now<recommendStatConfigNextAt) return
            recommendStatConfigLoading=true
        }
        WorkLanes.network.executor.execute {
            var ok=false
            try {
                val identity=primaryIdentity()
                val values=recommendationValues(identity).toMutableMap()
                values["app"]="1"
                values["settings_time"]="0"
                values["_rticket"]=System.currentTimeMillis().toString()
                val host=TncConfigStore.localHost("is.snssdk.com","is.snssdk.com")
                val url="https://$host/service/settings/v3/?"+HongguoSigning.encode(values)
                val headers=linkedMapOf<String,String>()
                if(identity.cookie.isNotBlank()) headers["Cookie"]=identity.cookie
                if(identity.token.isNotBlank()) headers["x-tt-token"]=identity.token
                val request=HongguoSigning.SignedRequest(url,headers,null,"GET")
                val raw=text(
                    url,
                    request,
                    storeRegionHeaders=true,
                    userAgentProfile=identity.profile,
                )
                if(RecommendStatConfigStore.applySettings(raw)) {
                    RecommendBehavior.onConfigChanged()
                    NetLog.log(
                        "recommend stat config enable=${RecommendStatConfigStore.isEnabled()} "+
                            "duration=${RecommendStatConfigStore.durationMs()}ms",
                    )
                }
                ok=true
            } catch(failure: Exception) {
                failure.throwIfV5()
                ok=false
            } finally {
                synchronized(recommendStatConfigLock) {
                    recommendStatConfigLoading=false
                    recommendStatConfigNextAt=System.currentTimeMillis()+
                        if(ok) 60*60*1000L else 5*60*1000L
                }
            }
        }
    }
