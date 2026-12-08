// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import com.hgtv.star.shell.R
import com.hgtv.star.shared.ui.UiText
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.PlaybackSpeed
import com.hgtv.star.shared.compat.setVectorIcon
import com.hgtv.star.shared.media.DanmakuLayer
import com.hgtv.star.shared.media.DanmakuSurfaceView
import com.hgtv.star.shared.media.DanmakuView
import com.hgtv.star.shared.media.PlayerLetterboxMask
import com.hgtv.star.shared.player.ui.FirstFramePlaybackView
import com.hgtv.star.shared.ui.LoadingDotsView

internal fun TvMainActivity.buildPlaybackSurface() {
    // 整页重建前先把旧 PlaybackView 从窗口树里彻底摘掉。只 root.removeAllViews() 时，
    // 某些电视的 SurfaceView 会留下一个仍然可见的旧 surface 图层，尺寸还是上一部的
    // buffer，表现就是旧帧被拉伸后盖在新画面上。
    detachPlaybackViewForRebuild()
    root.removeAllViews(); root.setBackgroundColor(Color.BLACK)
    touchLayer=null; touchBar=null; touchPlayLabel=null; touchSeekHint=null; touchBoostHint=null
    touchScrubHint=null
    scrubbing=false; recommendScrubbing=false
    overlayLayer=null
    playerLetterboxMask=null
    touchEntryTitle=null; touchEntryHint=null
    playbackBoost=false
    // 推荐页与正式播放页统一使用一块 PlaybackView。推荐换作时只替换媒体源，
    // 不再保留相邻作品的独立 Surface / PlaybackPlayer。
    val rotatedSurface=library.autoFullscreen && autoFullscreenAvailable()
    val view=(if(rotatedSurface) {
        (layoutInflater.inflate(R.layout.player_surface_texture,root,false) as com.hgtv.star.shared.player.ui.PlaybackView)
            .apply { setSurfaceType(com.hgtv.star.shared.player.ui.PlaybackView.SURFACE_TYPE_TEXTURE) }
    } else {
        FirstFramePlaybackView(this)
    }).apply {
        useController=false
        resizeMode=frameResizeMode()
        isFocusable=false
        setKeepContentOnPlayerReset(true)
        setShutterBackgroundColor(Color.BLACK)
        setShowBuffering(com.hgtv.star.shared.player.ui.PlaybackView.SHOW_BUFFERING_NEVER)
        setAspectRatioListener { _,_,_ -> syncPlaybackLetterbox() }
    }
    view.player=player
    playerView=view
    root.addView(view,FrameLayout.LayoutParams(-1,-1))
    bufferingDots=LoadingDotsView(this).apply { visibility=View.GONE }
    root.addView(bufferingDots,FrameLayout.LayoutParams(-2,-2,Gravity.CENTER))
    val layer=FrameLayout(this).apply { clipChildren=false; clipToPadding=false }
    overlayLayer=layer
    root.addView(layer,FrameLayout.LayoutParams(-1,-1))
    applyVideoGeometry()
    // 视频是 SurfaceView（默认路径）时，弹幕也用 SurfaceView：独立图层，合成面积只有
    // 自己这一块，HWC 若能给 plane 成本接近零。视频是 TextureView（自动全屏旋转那条路）
    // 时只能用 TextureView——独立图层在 window 之下，会被整块盖住。
    val overlay: DanmakuLayer =
        if(rotatedSurface) DanmakuView(this) else DanmakuSurfaceView(this)
    com.hgtv.star.shared.media.DanmakuMountSpec(
        unitScale=designSize(1f),
        topGapDp=16f,
    ).applyTo(overlay)
    com.hgtv.star.shared.media.DanmakuSettings.from(library).applyTo(overlay)
    overlay.setClock(0,false)
    danmakuView=overlay
    overlay.onRenderStateChangedListener={ syncPlaybackLetterbox() }
    layer.addView(overlay as View,FrameLayout.LayoutParams(-1,-1))
    val letterbox=PlayerLetterboxMask(this)
    playerLetterboxMask=letterbox
    layer.addView(letterbox,FrameLayout.LayoutParams(-1,-1))
    syncPlaybackLetterbox()
    val notice=text("", AppConfig.Ui.Tv.TEXT_SUBHEAD, TvStyle.playerText).apply {
        gravity=Gravity.CENTER_VERTICAL or Gravity.START
        maxLines=1
        maxWidth=dp(AppConfig.Ui.Tv.PLAYER_NOTICE_MAX_WIDTH)
        ellipsize=TextUtils.TruncateAt.END
        setPadding(dp(AppConfig.Ui.Tv.PAD_XL), dp(AppConfig.Ui.Tv.PAD_10), dp(AppConfig.Ui.Tv.PAD_XL), dp(AppConfig.Ui.Tv.PAD_10))
        background=TvStyle.gradient(0x99000000.toInt(),0xCC000000.toInt()).apply {
            cornerRadius=dp(AppConfig.Ui.Tv.RADIUS_SM).toFloat()
        }
        visibility=View.GONE
    }
    nextSeasonNotice=notice
    layer.addView(
        notice,
        FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.START).apply {
            leftMargin=dp(AppConfig.Ui.Tv.GAP_GROUP)
            bottomMargin=dp(AppConfig.Ui.Tv.GAP_GROUP)
        }
    )
    val info=row().apply {
        gravity=Gravity.CENTER_VERTICAL
        setPadding(dp(AppConfig.Ui.Tv.PAGE_SIDE_PAD), 0, dp(AppConfig.Ui.Tv.PAGE_SIDE_PAD), 0)
    }
    val left=row().apply { gravity=Gravity.CENTER_VERTICAL }
    playbackTitle=text("",24f,TvStyle.playerText).apply {
        maxLines=1; ellipsize=TextUtils.TruncateAt.END; setTypeface(null,Typeface.BOLD)
        setShadowLayer(5f,0f,2f,0x80000000.toInt())
        setPadding(0, 0, dp(AppConfig.Ui.Tv.PAD_XL), 0)
    }
    left.addView(playbackTitle,lp(-2,-2))
    val episode=text("", AppConfig.Ui.Tv.TEXT_TITLE, TvStyle.playerText).apply {
        maxLines=1
        setShadowLayer(5f,0f,2f,0x80000000.toInt())
    }
    playbackEpisode=episode
    left.addView(episode,lp(-2,-2))
    left.addOnLayoutChangeListener { view,_,_,viewRight,_,_,_,_,_ ->
        val available=(viewRight-view.left-view.paddingLeft-view.paddingRight).coerceAtLeast(0)
        val episodeWidth=if(episode.visibility==View.VISIBLE) episode.width else 0
        val limit=(available-episodeWidth).coerceAtLeast(0)
        if(playbackTitle.maxWidth!=limit) { playbackTitle.maxWidth=limit; playbackTitle.requestLayout() }
    }
    info.addView(left,lp(0,-2).apply { weight=1f })
    val right=row().apply { gravity=Gravity.CENTER_VERTICAL }
    val speed=text("", AppConfig.Ui.Tv.TEXT_TITLE, TvStyle.playerText).apply {
        maxLines=1
        setShadowLayer(5f,0f,2f,0x80000000.toInt())
        setPadding(0, 0, dp(AppConfig.Ui.Tv.PAD_XL), 0)
    }
    playbackSpeedText=speed
    right.addView(speed,lp(-2,-2))
    val clock=text("",24f,TvStyle.playerText).apply {
        maxLines=1
        setShadowLayer(5f,0f,2f,0x80000000.toInt())
    }
    playerClock=clock
    right.addView(clock,lp(-2,-2))
    info.addView(right,lp(-2,-2))
    // 72dp 时文字中心约在 36dp，比原来的 96dp 再上移约 12dp；行高仍容得下 24sp 标题。
    layer.addView(info,FrameLayout.LayoutParams(-1, dp(AppConfig.Ui.Tv.PLAYER_TOP_INFO_HEIGHT), Gravity.TOP))
    playbackInfo=info
    info.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ ->
        applyDanmakuTopProtection()
    }
    applyDanmakuTopProtection()

    hud=column().apply {
        setPadding(dp(AppConfig.Ui.Tv.PAGE_SIDE_PAD), dp(AppConfig.Ui.Tv.PLAYER_HUD_PAD_TOP), dp(AppConfig.Ui.Tv.PAGE_SIDE_PAD), 0)
        background=TvStyle.panel()
    }
    val transport=row()
    transportIcon=ImageView(this).apply {
        setVectorIcon(R.drawable.ic_player_play)
        scaleType=ImageView.ScaleType.CENTER_INSIDE
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnClickListener { togglePlayback() }
    }
    transport.addView(transportIcon, lp(dp(AppConfig.Ui.Tv.PLAYER_TRANSPORT_ICON), dp(AppConfig.Ui.Tv.PLAYER_TRANSPORT_ICON)))
    progressBar=SeekIndicator(this)
    transport.addView(
        progressBar,
        lp(0, dp(AppConfig.Ui.Tv.PLAYER_TRANSPORT_ICON)).apply {
            weight = 1f
            leftMargin = dp(AppConfig.Ui.Tv.PLAYER_SEEK_MARGIN_LEFT)
            rightMargin = dp(AppConfig.Ui.Tv.PLAYER_SEEK_MARGIN_RIGHT)
        },
    )
    playbackText=text("", AppConfig.Ui.Tv.TEXT_SUBHEAD, TvStyle.playerText).apply { setShadowLayer(4f,0f,1f,0x80000000.toInt()) }
    transport.addView(playbackText,lp(-2,-2))
    hud.addView(transport, lp(-1, dp(AppConfig.Ui.Tv.PLAYER_TRANSPORT_HEIGHT)))
    val options=row().apply { setPadding(0, dp(AppConfig.Ui.Tv.PLAYER_OPTIONS_PAD_TOP), 0, 0) }
    fun option(label: String,action: ()->Unit): TextView {
        val item=text(label, AppConfig.Ui.Tv.TEXT_HEADING, TvStyle.playerDim).apply {
            gravity=Gravity.CENTER; maxLines=1
            setOnClickListener { action() }
            setOnFocusChangeListener { view,focused -> (view as TextView).setTextColor(if(focused) TvStyle.playerText else TvStyle.playerDim) }
        }
        options.addView(item, lp(-2, -2).apply { rightMargin = dp(AppConfig.Ui.Tv.PLAYER_OPTION_GAP) })
        return item
    }
    qualityOption=option(UiText.get(com.hgtv.star.shared.R.string.ui_0331, playbackMaxQuality)) { showPlaybackMenu(MENU_ROW_QUALITY) }
    speedOption=option(UiText.get(com.hgtv.star.shared.R.string.ui_0297, PlaybackSpeed.label(library.playbackSpeed))) { showPlaybackMenu(MENU_ROW_SPEED) }
    frameOption=option(UiText.get(com.hgtv.star.shared.R.string.ui_0334, library.frameMode.label)) { showPlaybackMenu(MENU_ROW_FRAME) }
    danmakuOption=option(UiText.get(com.hgtv.star.shared.R.string.ui_0312, library.danmakuMode.optionLabel)) { showPlaybackMenu(MENU_ROW_DANMAKU) }
    sleepOption=option(UiText.get(com.hgtv.star.shared.R.string.ui_0308, sleepTimer.label())) { showPlaybackMenu(sleepRow(library.danmakuMode.showsStyle)) }
    fun statusText(): TextView = text("", AppConfig.Ui.Tv.TEXT_SUBHEAD, TvStyle.playerStatusOff).apply {
        maxLines=1
        setShadowLayer(4f,0f,1f,0x80000000.toInt())
    }
    phoneDecryptStatus=statusText()
    options.addView(phoneDecryptStatus, lp(-2, -2).apply { rightMargin = dp(AppConfig.Ui.Tv.PLAYER_STATUS_GAP) })
    phoneDecodeStatus=statusText()
    options.addView(phoneDecodeStatus,lp(-2,-2))
    hud.addView(options,lp(-1,-2))
    hudEpisodeArrow=ImageView(this).apply {
        setVectorIcon(R.drawable.ic_chevron_down)
        scaleType=ImageView.ScaleType.CENTER_INSIDE
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnClickListener { showEpisodePanelAfterInput(hud) }
    }
    hud.addView(
        hudEpisodeArrow,
        lp(dp(AppConfig.Ui.Tv.PLAYER_ARROW_WIDTH), dp(AppConfig.Ui.Tv.PLAYER_ARROW_HEIGHT)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(AppConfig.Ui.Tv.GAP_TIGHT)
        },
    )
    controls=row().apply { setPadding(0, dp(AppConfig.Ui.Tv.GAP_INLINE), 0, 0); visibility=View.GONE }; hud.addView(controls)
    layer.addView(ScrollView(this).apply { isVerticalScrollBarEnabled=false; clipChildren=false; clipToPadding=false; addView(hud) },FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
    // 播放器 surface 重建会清空 root；推荐页从“加载详情”切到播放器时，
    // 中心 loading 必须跟着补挂回来，否则会提前露出黑场。正式播放页不挂这个等待。
    if(screen=="recommend") reattachCenterLoading()
}

/**
 * 播放层整页重建时的 SurfaceView 清理。
 *
 * `PlaybackView.setPlayer(null)` 会先让 PlaybackView 清掉自己的输出面；再隐藏并移除
 * 视图，SurfaceView 的旧图层才不会在当前 Activity 的窗口里继续保留。推荐页内部
 * 换作不会调用这里——那条路径复用同一个 PlaybackView，只替换 MediaSource。
 */
internal fun TvMainActivity.detachPlaybackViewForRebuild() {
    val view=playerView ?: return
    runCatching { view.player=null }
    view.visibility=View.GONE
    (view.parent as? android.view.ViewGroup)?.removeView(view)
    playerView=null
}
