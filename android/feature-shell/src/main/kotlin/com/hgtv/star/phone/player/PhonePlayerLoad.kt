// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.shared.content.uiContent
import com.hgtv.star.core.Series
import com.hgtv.star.shared.content.ContentService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun PhonePlayerActivity.load(seriesId: String) {
    val activity = this
    val sourceId = playerSourceId
    val generic = sourceId != Series.PLATFORM_HONGGUO
    scope.launch {
        val lib = PhoneServices.awaitLibrary(activity)
        library = lib
        if (playerChromeVisible) scheduleChromeHideForMode()
        // 倍速是**落盘设置**：用户刚在推荐页调到 2 倍速（那一侧写进了书库），进来接着用。
        chipUserSpeed = lib.playbackSpeed

        // **接手**：推荐页刚把这一集挂上进程级播放器（PhoneSession），
        // 这里就不重新取详情、不重新取地址、不重新 prepare ——
        // 那三步加起来是 1~2 秒的黑屏，正是用户说的「每次进播放页都重新加载」。
        if (adoptFromSession(seriesId)) return@launch

        // 会话里已经有**同一部剧**的详情（片尾自动进正片就是这条路：要放的是下一集，
        // 集号对不上 adoptFromSession 的条件，但详情与下一集的预热结果都在手上）。
        // 不再请求一次详情：那是这条链路上最贵的一步（一次 App 接口往返）。
        val cached = PhoneSession.detail?.takeIf {
            it.series.id == seriesId &&
                it.series.platformId == sourceId &&
                PhoneSession.remote != null &&
                it.episodes.isNotEmpty()
        }
        // 详情：内存会话 → 落盘缓存 → 接口（DetailCache 已按 platformId 隔离）。
        val fromDisk = if (cached == null) withContext(Dispatchers.IO) {
            runCatching { com.hgtv.star.core.DetailCache.load(seriesId, sourceId) }.getOrNull()
        } else null
        val d = cached ?: fromDisk ?: withContext(Dispatchers.IO) {
            runCatching {
                uiContent.detail(sourceId, seriesId, includeAuthor = false)
            }.getOrNull()
        }
        if (d == null) {
            playerLandInfoLeft.text = UiText.get(com.hgtv.star.shared.R.string.ui_0222)
            return@launch
        }
        if (cached == null && fromDisk == null) {
            runCatching { com.hgtv.star.core.DetailCache.save(d) }
        }
        detail = d
        if (d.episodes.isEmpty()) {
            playerLandInfoLeft.text = if (d.upcoming) UiText.get(com.hgtv.star.shared.R.string.ui_0069) else UiText.get(com.hgtv.star.shared.R.string.ui_0129)
            return@launch
        }

        val merged = withContext(Dispatchers.IO) {
            com.hgtv.star.shared.account.AccountMerge.historyForSeries(
                lib.history(),
                com.hgtv.star.shared.data.AppRuntime.accountController(activity)
                    .data?.history.orEmpty(),
                seriesId,
                sourceId,
            )
        }
        val resumeIndex = merged?.let { row ->
            d.episodes.indexOf(row.episodeId).takeIf { it >= 0 } ?: row.episodeIndex
        }?.coerceIn(0, d.episodes.lastIndex) ?: 0
        val resumeAt = merged?.position ?: 0L
        val requestedIndex = intent.getIntExtra(PhonePlayerActivity.EXTRA_EPISODE, -1)
            .takeIf { it in d.episodes.indices }
        val requestedPosition = intent.getLongExtra(PhonePlayerActivity.EXTRA_POSITION_MS, -1L)
        val start = requestedIndex ?: resumeIndex
        val startAt = when {
            requestedIndex != null && requestedPosition >= 0 -> requestedPosition
            start == resumeIndex -> resumeAt
            else -> 0L
        }
        PhoneServices.artwork(activity).prefetchWindow(
            ((start - 2)..(start + 10)).mapNotNull { at ->
                d.episodes.getOrNull(at)?.let(d::episodeCover)
            }.filter { it.isNotBlank() },
            1080,
            1920,
        )
        preparePlayerPager(d, start) {
            playForLoad(start, startAt)
        }
    }
}
