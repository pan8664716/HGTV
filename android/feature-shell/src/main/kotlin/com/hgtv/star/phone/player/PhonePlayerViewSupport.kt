// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.shell.R
import com.hgtv.star.shared.ui.UiText
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.core.AppConfig
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.shared.player.ui.AspectRatioFrameLayout
import com.hgtv.star.shared.player.ui.PlaybackView
import com.hgtv.star.core.VideoFrameMode
import com.hgtv.star.core.toFit
import com.hgtv.star.shared.data.ArtworkLoader
import com.hgtv.star.phone.ui.PhoneSheet
import com.hgtv.star.phone.ui.PhoneGlyph
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.phone.ui.resizeMode
import com.hgtv.star.phone.ui.roundedBackground
import kotlin.math.abs

/**
 * 正式播放换集时冻结旧画面的宽高比。
 *
 * PlaybackView 默认在 `onVideoSizeChanged` 就把内容框切到新比例，旧帧会在新首帧
 * 到达前被拉伸一下。这里先把新比例暂存，等 `onRenderedFirstFrame` 后一次性应用；
 * 应用时短暂合上快门，完成布局后再揭开，因此用户只会看到旧帧稳定停住，再切到新帧。
 */
/**
 * 手机端统一的视频层：`TextureView` 版本。
 *
 * **不要再用代码 `new SurfaceView` 的 `PlaybackView`**：`SurfaceView` 是独立图层，
 * 走 `composition type=DEVICE`（HWC 叠加层）合成，和 window 里的文字 / 按钮
 * 不在同一条更新路径上。放在 `ViewPager2` 这类滚动容器里翻页时，视频层会落后
 * 若干帧——用户读到的就是「文字滑过去了、视频没跟着走」，以及「翻页时露出一段
 * 既不是当前页也不是下一页的画面」。`TextureView` 与文字同 buffer 合成，不会错位。
 *
 * `surface_type` 必须来自 layout 属性（`app:surface_type="texture_view"`）：
 * `PlaybackView` 在构造期读它，用 theme / `applyStyle` 合并进去读不到。
 */
internal fun createPhoneVideoPlayer(context: Context): PlaybackView =
    (LayoutInflater.from(context)
        .inflate(R.layout.phone_video_player, null, false) as PlaybackView)
        .apply { setSurfaceType(PlaybackView.SURFACE_TYPE_TEXTURE) }

/**
 * 强制把播放器重新交给这一块输出面。
 *
 * `PlaybackView.setPlayer` 在实例相同时会直接返回；旋转后如果 View 上的 player 字段没变，
 * 但 PlaybackPlayer 的实际输出面已经被另一形态接管，单靠重新赋值不会恢复画面。
 *
 * 视频层现在是 `TextureView`（见 [createPhoneVideoPlayer]），走 `setVideoTextureView`；
 * 仍保留 `SurfaceView` 分支给低版本回退路径。
 */
internal fun PlaybackView.forceBindVideoSurface(exo: PlaybackPlayer) {
    if (player !== exo) player = exo
    val target = currentSurface?.takeIf { it.isValid } ?: return
    val bound = runCatching { exo.videoSurface }.getOrNull()
    if (bound !== target) {
        // 不先 clearVideoSurface(null)：IJK / MPV / MediaPlayer 对 running surface 置空重绑
        // 会重建甚至卡死 MediaCodec 输出面；直接换绑目标有效 Surface 即可。
        exo.setVideoSurface(target)
    }
    requestLayout()
    invalidate()
}

internal fun PhonePlayerActivity.holdFirstFrameAspectRatio() {
    if (hostPortraitVideoInitialized) hostPortraitVideo.holdFirstFrameAspectRatio()
    if (playerPageInitialized) playerPage.playerView.holdFirstFrameAspectRatio()
    if (playerLandscapeVideoInitialized) playerLandscapeVideo.holdFirstFrameAspectRatio()
    if (playerFeedUnderlay) PhoneSession.holdFeedFirstFrameAspectRatio()
}

internal fun PhonePlayerActivity.completeFirstFrameAspectRatio() {
    if (hostPortraitVideoInitialized) hostPortraitVideo.completeFirstFrameAspectRatio()
    if (playerPageInitialized) playerPage.playerView.completeFirstFrameAspectRatio()
    if (playerLandscapeVideoInitialized) playerLandscapeVideo.completeFirstFrameAspectRatio()
    if (playerFeedUnderlay) PhoneSession.completeFeedFirstFrameAspectRatio()
}


internal object PhonePlayerViewSupport {
    /**
     * 正式播放页只使用 SurfaceView。显式关闭上浮层级并设为 OPAQUE，
     * 避免 Surface 透明区域透出 Activity 或旧页面；弹幕那一层仍是透明 Surface，
     * 黑边由弹幕 Surface 自己绘制，不再额外挂普通 View 兜底层。
     */
    fun useOpaqueVideoSurface(view: PlaybackView) {
        runCatching {
            val surface = view.videoSurfaceView as? SurfaceView ?: return@runCatching
            surface.setZOrderOnTop(false)
            surface.setZOrderMediaOverlay(false)
            surface.holder.setFormat(PixelFormat.OPAQUE)
            surface.setBackgroundColor(Color.BLACK)
        }
    }

    /**
     * 横屏底栏入口。常态半透明白、按下更亮：点下去要有反馈。
     */
    fun chip(activity: Activity, text: String, onClick: () -> Unit): TextView = TextView(activity).apply {
        this.text = text
        setTextColor(Color.WHITE)
        phoneSize(AppConfig.Ui.Phone.TEXT_MICRO_DP)
        gravity = Gravity.CENTER
        setPadding(
            activity.dp(PhoneDimen.GAP_MD),
            activity.dp(PhoneDimen.GAP_XS),
            activity.dp(PhoneDimen.GAP_MD),
            activity.dp(PhoneDimen.GAP_XS),
        )
        setSingleLine(true)
        minWidth = activity.dp(AppConfig.Ui.Phone.Player.LANDSCAPE_CHIP_MIN_WIDTH_DP)
        background = PhoneSheet.pillBackground(
            0x33FFFFFF,
            0x73FFFFFF,
            activity.dp(AppConfig.Ui.Phone.Player.LANDSCAPE_CHIP_RADIUS_DP).toFloat(),
        )
        setOnClickListener { onClick() }
    }

    /**
     * 横屏底栏的功能按钮：整体收窄，把横向空间让给播放控制栏。
     *
     * 高度固定成 [LANDSCAPE_CHIP_HEIGHT_DP]：锁定按钮是方形图标，不固定高度就会
     * 比文字按钮矮一截，同一行里看着不齐。
     *
     * 宽度改为按文案自然展开：固定 40dp 在大字号 / 小屏上会把「弹幕」压成两行；
     * 40dp 只作为视觉下限，保证空文案或英文短档位仍保持同一排最小宽度。
     */
    fun chipLp(activity: Activity, left: Int): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, activity.dp(LANDSCAPE_CHIP_HEIGHT_DP)
    ).apply { leftMargin = activity.dp(left) }

    /** 横屏底栏一行里所有按钮的统一高度（dp）。 */
    const val LANDSCAPE_CHIP_HEIGHT_DP = AppConfig.Ui.Phone.Player.LANDSCAPE_CHIP_HEIGHT_DP

    fun lockButton(
        context: Context,
        sizeDp: Float,
        onClick: () -> Unit,
    ): Pair<FrameLayout, PhoneGlyph> {
        val glyph = PhoneGlyph(context, PhoneGlyph.Kind.LOCK)
        val box = FrameLayout(context).apply {
            tag = sizeDp
            addView(
                glyph,
                FrameLayout.LayoutParams(
                    context.dp(sizeDp * .58f),
                    context.dp(sizeDp * .58f),
                    Gravity.CENTER,
                ),
            )
            setOnClickListener { onClick() }
        }
        styleLockButton(box, glyph, locked = false)
        return box to glyph
    }

    fun styleLockButton(box: FrameLayout, glyph: PhoneGlyph, locked: Boolean) {
        val fill = if (locked) {
            (PhoneStyle.accent and 0x00FFFFFF) or (0x44 shl 24)
        } else {
            0x33FFFFFF
        }
        val sizeDp = box.tag as? Float ?: 28f
        box.background = roundedBackground(fill, box.context.dp(sizeDp / 2f).toFloat())
        glyph.kind = if (locked) PhoneGlyph.Kind.UNLOCK else PhoneGlyph.Kind.LOCK
        glyph.tint = if (locked) PhoneStyle.accent else Color.WHITE
        val label = if (locked) UiText.get(com.hgtv.star.shared.R.string.ui_0346) else UiText.get(com.hgtv.star.shared.R.string.ui_0350)
        box.contentDescription = label
        glyph.contentDescription = label
    }

    /** 进度条染色是 API 21 才有的，19/20 上保持系统默认（不影响功能）。 */
    fun tintSeekBar(bar: SeekBar) {
        if (Build.VERSION.SDK_INT < 21) return
        runCatching {
            bar.progressTintList = android.content.res.ColorStateList.valueOf(PhoneStyle.accent)
            bar.secondaryProgressTintList = android.content.res.ColorStateList.valueOf(
                0x66FFFFFF
            )
            bar.thumbTintList = android.content.res.ColorStateList.valueOf(PhoneStyle.accent)
            bar.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x4DFFFFFF)
        }
    }

    fun requestOrientation(activity: Activity, value: Int): Boolean = runCatching {
        activity.requestedOrientation = value
    }.onFailure {
        android.util.Log.w("HGTV-PHONE", "orientation $value rejected: ${it.message}")
    }.isSuccess

    fun autoRotateEnabled(activity: Activity): Boolean = runCatching {
        android.provider.Settings.System.getInt(
            activity.contentResolver,
            android.provider.Settings.System.ACCELEROMETER_ROTATION,
            0,
        ) == 1
    }.getOrDefault(false)

    fun applyFrameMode(
        page: PhoneVideoPage,
        landscapeVideo: PlaybackView,
        mode: VideoFrameMode,
        feedUnderlay: Boolean,
    ) {
        val target = mode.toFit().resizeMode()
        page.setResizeMode(target)
        landscapeVideo.resizeMode = target
        if (feedUnderlay) PhoneSession.setFeedVideoResize(target)
    }

    fun keepScreenOn(window: Window, on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

/** 返回播放器实际内容框在 [host] 坐标系里的位置；不是同一棵子树时返回 null。 */
internal fun PlaybackView.visibleVideoBoundsIn(host: View): RectF? {
    if (visibility != View.VISIBLE || parent !== host.parent) return null
    val frame = videoSurfaceView?.parent as? AspectRatioFrameLayout ?: return null
    if (frame.width <= 0 || frame.height <= 0) return null
    return RectF(
        (left + frame.left).toFloat(),
        (top + frame.top).toFloat(),
        (left + frame.right).toFloat(),
        (top + frame.bottom).toFloat(),
    )
}
