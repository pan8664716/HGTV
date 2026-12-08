// SPDX-License-Identifier: GPL-3.0-only
@file:JvmName("MainActivityPlaybackKt")
@file:JvmMultifileClass
package com.hgtv.star.tv

import android.app.Activity
import android.view.*
import android.widget.*
import com.hgtv.star.core.*
import com.hgtv.star.core.throwIfV5
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.PlaybackException
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.player.api.Player
import com.hgtv.star.shared.architecture.network
import com.hgtv.star.shared.compat.attachedToWindow
import com.hgtv.star.shared.compat.hasInternet
import com.hgtv.star.shared.compat.isMeteredConnection
import com.hgtv.star.shared.compat.setVectorIcon
import com.hgtv.star.shared.data.AppRuntime
import com.hgtv.star.shared.data.PlaybackCapability
import com.hgtv.star.shared.data.WatchProgress
import com.hgtv.star.shared.debug.NetSpeed
import com.hgtv.star.shared.media.MediaSessionHost
import com.hgtv.star.shared.player.ui.PlaybackView
import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.shell.R
import com.hgtv.star.tv.TvDialog
import com.hgtv.star.tv.player.PlaybackMenu

fun TvMainActivity.syncNextSeasonForCurrentEpisode() {
    val data=detail ?: return
    val prepare=screen=="player" && library.autoNext && !sleepStopped &&
        episodeIndex>=data.episodes.lastIndex-1
    if(!prepare) { clearNextSeasonLookup(); return }
    ensureNextSeason(data.series)
}

/** 作废下一季查询与提示；[nextSeasonNotice] 的视图引用由播放层重建 / 退出时单独清空。 */
fun TvMainActivity.clearNextSeasonLookup() {
    nextSeasonToken.incrementAndGet()
    nextSeasonJob?.cancel(true); nextSeasonJob=null
    nextSeasonFor=""; nextSeason=null; nextSeasonLoading=false
    nextSeasonDetailToken.incrementAndGet()
    nextSeasonDetailJob?.cancel(true); nextSeasonDetailJob=null
    nextSeasonDetailFor=""; nextSeasonDetail=null; nextSeasonDetailLoading=false
    autoNextSeasonPending=false; nextSeasonOpening=false; nextSeasonFinishedFor=""
    hideNextSeasonNotice()
}

private fun TvMainActivity.ensureNextSeason(series: Series) {
    if(nextSeasonFor==series.id) {
        if(!nextSeasonLoading) showNextSeasonNotice()
        return
    }
    val token=nextSeasonToken.incrementAndGet()
    nextSeasonJob?.cancel(true)
    nextSeasonFor=series.id; nextSeason=null; nextSeasonLoading=true; nextSeasonOpening=false
    hideNextSeasonNotice()
    nextSeasonJob=io.submit {
        val result=runCatching {
            com.hgtv.star.shared.content.ContentService.related(
                series.platformId, series.id, series.title,
            ).seasons
        }
        main.post {
            if(isDestroyed || nextSeasonToken.get()!=token) return@post
            result.onSuccess { seasons ->
                completeNextSeasonLookup(series,seasons,token)
            }.onFailure {
                completeNextSeasonLookup(series,null,token)
            }
        }
    }
}

private fun TvMainActivity.completeNextSeasonLookup(
    series: Series,
    seasons: List<Series>?,
    token: Long,
) {
    if(token!=nextSeasonToken.get()) return
    nextSeasonJob=null
    nextSeasonLoading=false
    nextSeason=seasons?.let { SeriesSeasons.nextSeason(series,it) }
    val target=nextSeason
    if(target!=null) {
        showNextSeasonNotice()
        ensureNextSeasonDetail(target)
    } else hideNextSeasonNotice()
    if(autoNextSeasonPending) {
        when {
            target==null -> {
                autoNextSeasonPending=false
                finishSeriesPlayback(series)
            }
            nextSeasonDetail!=null -> {
                autoNextSeasonPending=false
                openNextSeason(target)
            }
            !nextSeasonDetailLoading -> {
                autoNextSeasonPending=false
                openNextSeason(target)
            }
            // 详情还在路上：继续等，落地后再直接进入下一季。
        }
    }
}

/**
 * 查到下一季后把它的分集表也提前取回来。
 *
 * 只查剧名列表不够：片源预热需要第 1 集的 vid 与这一季自己的播放模型。
 * 请求失败不弹错，片尾仍会走 [openNextSeason] 的兜底路径。
 */
private fun TvMainActivity.ensureNextSeasonDetail(target: Series) {
    if(nextSeasonDetailFor==target.id) return
    nextSeasonDetailJob?.cancel(true)
    val token=nextSeasonDetailToken.incrementAndGet()
    nextSeasonDetailFor=target.id
    nextSeasonDetail=null
    nextSeasonDetailLoading=true
    nextSeasonDetailJob=io.submit {
        val result=runCatching {
            com.hgtv.star.shared.content.ContentService.detail(
                target.platformId, target.id, includeAuthor = false,
            )
        }
        main.post {
            if(isDestroyed || nextSeasonDetailToken.get()!=token) return@post
            nextSeasonDetailLoading=false
            nextSeasonDetailJob=null
            val detail=result.getOrNull()?.takeIf { it.episodes.isNotEmpty() }
            if(detail!=null) {
                nextSeasonDetail=detail
                if(autoNextSeasonPending) {
                    autoNextSeasonPending=false
                    openNextSeason(detail.series)
                } else if(screen=="player" && episodeIndex==this.detail?.episodes?.lastIndex) {
                    maybeQueueNext()
                }
            } else if(autoNextSeasonPending) {
                // 提前取详情失败：片尾兜底再完整试一次，不能停在等待态。
                autoNextSeasonPending=false
                openNextSeason(target)
            }
        }
    }
}

private fun TvMainActivity.showNextSeasonNotice() {
    val data=detail ?: return
    val target=nextSeason ?: return
    val active=screen=="player" && library.autoNext && !sleepStopped &&
        episodeIndex==data.episodes.lastIndex && nextSeasonFor==data.series.id
    if(!active) { hideNextSeasonNotice(); return }
    nextSeasonNotice?.apply {
        text=UiText.get(com.hgtv.star.shared.R.string.ui_0068, SeriesSeasons.titleWithSeason(target))
        visibility=View.VISIBLE
    }
}

private fun TvMainActivity.hideNextSeasonNotice() {
    nextSeasonNotice?.visibility=View.GONE
}

/**
 * 最后一集播完：有下一季就播它第 1 集，否则停在「全剧已播完」并展示相关剧集。
 *
 * 查询可能还在路上；此时先挂起，结果落地后由 [completeNextSeasonLookup] 接着推进。
 */
fun TvMainActivity.advanceToNextSeasonOrFinish(series: Series) {
    if(nextSeasonFinishedFor==series.id) return
    if(!library.autoNext) { finishSeriesPlayback(series); return }
    if(nextSeasonFor==series.id) {
        if(nextSeasonLoading) {
            autoNextSeasonPending=true
            return
        }
        val target=nextSeason
        if(target!=null) openNextSeason(target) else finishSeriesPlayback(series)
        return
    }
    autoNextSeasonPending=true
    ensureNextSeason(series)
}

private fun TvMainActivity.openNextSeason(target: Series) {
    if(nextSeasonOpening) return
    nextSeasonDetail?.takeIf {
        nextSeasonDetailFor==target.id && it.episodes.isNotEmpty()
    }?.let {
        enterNextSeason(it)
        return
    }
    if(nextSeasonDetailLoading && nextSeasonDetailFor==target.id) {
        autoNextSeasonPending=true
        return
    }
    nextSeasonOpening=true
    autoNextSeasonPending=false
    hideNextSeasonNotice()
    val token=nextSeasonToken.incrementAndGet()
    nextSeasonJob?.cancel(true)
    nextSeasonJob=io.submit {
        val result=runCatching {
            com.hgtv.star.shared.content.ContentService.detail(
                target.platformId, target.id, includeAuthor = false,
            )
        }
        main.post {
            if(isDestroyed || nextSeasonToken.get()!=token) return@post
            val next=result.getOrNull()
            if(next==null || next.episodes.isEmpty()) {
                nextSeasonOpening=false
                finishSeriesPlayback(detail?.series ?: target)
                return@post
            }
            nextSeasonOpening=false
            nextSeasonJob=null
            enterNextSeason(next)
        }
    }
}

fun TvMainActivity.enterNextSeason(next: Detail) {
    nextSeasonDetailToken.incrementAndGet()
    nextSeasonDetailJob?.cancel(true); nextSeasonDetailJob=null
    nextSeasonOpening=false
    autoNextSeasonPending=false
    hideNextSeasonNotice()
    nextSeasonFor=""; nextSeason=null; nextSeasonLoading=false
    nextSeasonDetailFor=""; nextSeasonDetail=null; nextSeasonDetailLoading=false
    nextSeasonFinishedFor=""
    detail=next
    requestedAutoplay=true
    playEpisode(0,0,autoplay=true,direct=false)
}

private fun TvMainActivity.finishSeriesPlayback(series: Series) {
    nextSeasonFinishedFor=series.id
    nextSeasonOpening=false
    autoNextSeasonPending=false
    hideNextSeasonNotice()
    requestedAutoplay=false
    player?.pause()
    runCatching { playbackText.text=UiText.get(com.hgtv.star.shared.R.string.ui_0028) }
    showHud()
    if (detail?.series?.id == series.id) showPlayerRelated()
}
