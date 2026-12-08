// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.view.View
import com.hgtv.star.shared.content.uiContent
import com.hgtv.star.player.api.Player
import com.hgtv.star.core.DanmakuMode
import com.hgtv.star.phone.ui.dp

/** 取（或建）某一屏的弹幕加载器。 */
internal fun PhoneFeedView.danmakuLoaderOfImpl(
    index: Int,
): com.hgtv.star.shared.media.DanmakuLoader =
    feedDanmakuLoaders.getOrPut(index) {
        com.hgtv.star.shared.media.DanmakuLoader(
            scope = feedScope,
            source = com.hgtv.star.shared.media.ContentDanmakuSource(),
            mode = { feedLibrary?.danmakuMode ?: DanmakuMode.DEFAULT },
            target = { feedPageAt(index)?.danmakuView },
            post = { block -> feedList.post(block) },
            alive = { isAttachedToWindow },
        )
    }

/** 把本机偏好落到这一页的弹幕层。 */
internal fun PhoneFeedView.applyDanmakuSettingsImpl(page: PhoneVideoPage) {
    val lib = feedLibrary ?: return
    val view = page.danmakuView
    view.alignBelowPhonePortraitChrome(
        bottomPx=feedDanmakuTopInsetPx,
        infoGapPx=context.dp(8),
    )
    com.hgtv.star.shared.media.DanmakuMountSpec(sizeFollowsLongEdge = true).applyTo(view)
    com.hgtv.star.shared.media.DanmakuSettings.from(
        lib,
        textScale = PhoneDanmakuSize.renderScale(context),
    ).applyTo(view)
    // 0 行时保持 SurfaceView 存活，只由 mode=HIDDEN 停止绘制并清成透明。
    view.visibility = View.VISIBLE
}

/** 推荐页顶栏尺寸变化后，同时更新当前已铺出的相邻信息流页。 */
internal fun PhoneFeedView.applyDanmakuTopInsetImpl(insetPx: Int) {
    val inset = insetPx.coerceAtLeast(0)
    if (feedDanmakuTopInsetPx == inset) return
    feedDanmakuTopInsetPx = inset
    for (index in 0 until feedList.pageChildCount()) {
        val page = feedList.pageChildAt(index) as? PhoneVideoPage ?: continue
        page.danmakuView.alignBelowPhonePortraitChrome(
            bottomPx=inset,
            infoGapPx=context.dp(8),
        )
    }
}

/** 拉这一屏这一集的弹幕。 */
internal fun PhoneFeedView.loadDanmakuImpl(
    page: PhoneVideoPage,
    index: Int,
    episodeId: String,
    seriesId: String,
    platformId: String = uiContent.activeSourceId(),
    clearOnSwitch: Boolean = false,
) {
    // 主动换剧立刻停住旧弹幕：load 是异步的，等它落地时缓冲期旧弹幕还在走。
    if (clearOnSwitch && index >= 0) danmakuLoaderOfImpl(index).clear()
    // 不再等首帧再发请求：请求走 IO，等首帧才开始会把网络往返整个推到画面之后。
    // 是否上屏仍由弹幕层的首帧闸门决定。
    val lib = feedLibrary ?: return
    page.danmakuView.mode = lib.danmakuMode
    if (index < 0) return
    // 播放器已经在这一集上出过画面（预热命中 / 从播放页接手）时不会再有首帧回调，
    // 首帧闸门必须直接放行；否则要等用户拖一下进度条才显示弹幕。
    val exo = feedPlayer
    val pictureAlreadyUp = exo?.currentMediaItem?.mediaId == episodeId &&
        exo.playbackState == Player.STATE_READY
    danmakuLoaderOfImpl(index).load(
        episodeId,
        seriesId,
        platformId = platformId,
        clearOnSwitch = clearOnSwitch,
        pictureAlreadyUp = pictureAlreadyUp,
    )
}
