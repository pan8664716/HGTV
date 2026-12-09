// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.player

import android.view.View
import com.hgtv.star.core.Detail
import com.hgtv.star.tv.*

/**
 * 会话号落地后准备播放页：重建或复用 Surface、挂触控 / 浮层 / 弹幕，
 * 并把标题、集数、进度和 MediaSession 重置到新一轮起播。
 */
internal fun TvMainActivity.preparePlaybackUi(
    plan: TvPlaybackStartPlan,
    data: Detail,
    clearDanmakuOnSwitch: Boolean,
) {
    val reuse = plan.reuse
    val recommendEntry = plan.recommendEntry
    if (!reuse) {
        buildPlaybackSurface()
        // 首次进入播放页会重建根层，前面挂上的封面会被 removeAllViews 摘掉。
        // **正式播放页不再补挂封面**（用户要求：正片里不用任何封面）；
        // 只有推荐流这一层仍然需要它来遮住换台旧帧。
        if (recommendEntry) showRecommendCover()
    }
    // 触屏设备：`reuse` 那一路不重建视图，因此这三步不能只放在 `!reuse` 里面——
    // 从推荐页进正片、换清晰度之后的回到播放页都走 `reuse`，漏了就整页点不动。
    // 三处调用都自带「已经有了就直接返回」，重复进播放页是空操作。
    if (touchArmed) {
        attachTouchLayer()
        attachTouchBar()
        wireSeekTouch()
    }
    // 调试面板：整棵树在上面刚被重建过，打开调试模式时在这里重新挂到最上层。
    // 没打开时是空操作（见 `DebugOverlay.kt`）。
    reattachDebugOverlay()
    // 推荐页：底部那块剧名 / 集数 / 操作说明的浮层跟着这一层一起重挂。
    // 换剧、换清晰度、换解码方式都会走到这里，浮层因此始终压在最上层（HUD 在推荐页是收着的）。
    if (recommendEntry) {
        attachRecommendOverlay(data.series)
        // 过渡黑场要压在**新画面之上**（它插在浮层下面），否则重建之后黑场会消失，
        // 露出正在按新比例拉伸的旧画面。
        reattachRecommendCover()
    }
    playbackTitle.text = data.series.title
    // 集数与无感切集共用同一处写法（见 [syncPlaybackEpisodeLabel]）：
    // 两条路各写一份格式，迟早会有一处忘了跟着改。
    syncPlaybackEpisodeLabel(data)
    syncPlaybackInfo()
    // 复用播放器的那条路不会重建播放层：这一集如果换过缩放比例，在这里重新落一次。
    applyVideoScale()
    // 画面模式同理：从设置页回来之后「竖屏短剧全屏」可能刚被改过。
    applyResizeMode()
    loadDanmaku(data.episodes[episodeIndex], data.series.id, clearOnSwitch = clearDanmakuOnSwitch)
    clearPassivePlaybackHint()
    playbackText.text = ""
    progressBar.progress = 0f
    progressBar.bufferedProgress = 0f
    progressBar.visibility = View.VISIBLE
    hidePlaybackOverlay()
    syncBufferingDots()
    controls.removeAllViews()
    controls.visibility = View.GONE
    syncMediaSession()
    syncNextSeasonForCurrentEpisode()
}
