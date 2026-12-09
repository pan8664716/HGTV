// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.util.AttributeSet
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import com.hgtv.star.player.api.Player
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.player.api.VideoSize

/**
 * 统一播放画面容器。
 *
 * 只负责输出面、比例、快门和首帧比例冻结；不关心底下是 Exo / IJK / MPV / System。
 * 页面用这个类替代 ExoPlayer 的 PlayerView。
 */
open class PlaybackView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr),
    com.hgtv.star.shared.player.session.SessionPlaybackPlayer.StandbySurfaceHost {
    companion object {
        const val SURFACE_TYPE_SURFACE = 0
        const val SURFACE_TYPE_TEXTURE = 1
        const val SHOW_BUFFERING_NEVER = 0
        const val SHOW_BUFFERING_ALWAYS = 1
        const val SHOW_BUFFERING_WHEN_PLAYING = 2
    }

    private val contentFrame = AspectRatioFrameLayout(context)
    private val shutter = View(context)
    private var surfaceType = SURFACE_TYPE_SURFACE
    private var surfaceView: SurfaceView? = null
    private var textureView: TextureView? = null
    private var textureSurface: Surface? = null
    private var standbyTextureView: TextureView? = null
    private var standbySurface: Surface? = null
    private var standbySurfaceCallback: ((Surface) -> Unit)? = null
    private var surface: Surface? = null
    private var playerListener: Player.Listener? = null
    private var keepContentOnReset = true
    private var aspectRatioListener: ((Float, Int, Int) -> Unit)? = null

    private var holdAspectRatio = false
    private var firstFrameSeen = false
    private var firstFrameRatioReady = false
    private var pendingAspectRatio = 0f
    private var appliedAspectRatio = 0f
    var onFirstFrameAspectRatioApplied: (() -> Unit)? = null

    var player: PlaybackPlayer? = null
        set(value) {
            if (field === value) {
                // 同一实例也要补挂一次：Surface 可能在播放器离屏 / 尺寸变化时被系统重建，
                // 而调用方仍然持有同一个 PlaybackPlayer。
                if (value != null) {
                    attachSurface()
                    (value as? com.hgtv.star.shared.player.session.SessionPlaybackPlayer)
                        ?.setStandbySurfaceHost(if (surfaceType == SURFACE_TYPE_TEXTURE) this else null)
                    // detachPooledOutput(false) 会先合上快门；同一实例重新挂回来时
                    // 不会再有新的 onRenderedFirstFrame，必须按播放器自己的首帧事实开快门。
                    if (playerHasFirstFrame(value)) forceShutterHidden()
                }
                return
            }
            val old = field
            val oldListener = playerListener
            if (old != null && oldListener != null) old.removeListener(oldListener)
            playerListener = null
            (old as? com.hgtv.star.shared.player.session.SessionPlaybackPlayer)
                ?.setStandbySurfaceHost(null)
            // GSY 的顺序：输出面属于 View，不属于某个播放器实例。
            // 换实例时先让旧实例松手，再把同一块 Surface 交给新实例；不能因为
            // Surface 对象没变就跳过 setVideoSurface，否则新内核只有声音、画面不上屏。
            val retained = surface?.takeIf { it.isValid }
            // 同一台播放器可能被另一块 PlaybackView 共用（手机推荐页 / 正式播放页会
            // 互相接手）。只有它当前挂的确实是本 View 的输出面时才清，否则会把
            // 另一块 View 的画面一起摘掉。
            val oldSurface = old?.let { runCatching { it.videoSurface }.getOrNull() }
            if (old != null && (oldSurface == null || oldSurface === surface || oldSurface === retained)) {
                runCatching { old.clearVideoSurface() }
            }
            field = value
            if (value == null) {
                surface = null
                releaseStandbySurface()
                if (!keepContentOnReset) {
                    forceShutterVisible()
                }
                return
            }
            val listener = object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    onPlayerVideoSizeChanged(videoSize)
                }

                override fun onRenderedFirstFrame() {
                    firstFrameSeen = true
                    // 首帧到了就必须打开快门；比例冻结只是可选路径。
                    // 早先这里只调 completeFirstFrameAspectRatio()，而它在
                    // holdAspectRatio=false 时直接 return，导致推荐页/预渲染实例
                    // 一直是有声音、黑屏。
                    if (holdAspectRatio) completeFirstFrameAspectRatio() else forceShutterHidden()
                }
            }
            playerListener = listener
            if (retained != null) {
                surface = retained
                runCatching { value.setVideoSurface(retained) }
            } else {
                attachSurface()
            }
            value.addListener(listener)
            (value as? com.hgtv.star.shared.player.session.SessionPlaybackPlayer)
                ?.setStandbySurfaceHost(if (surfaceType == SURFACE_TYPE_TEXTURE) this else null)
            if (playerHasFirstFrame(value)) forceShutterHidden()
            value.videoSize?.let(::onPlayerVideoSizeChanged)
        }

    var resizeMode: Int
        get() = contentFrame.resizeMode
        set(value) {
            contentFrame.resizeMode = value
        }

    @Suppress("unused")
    var useController: Boolean = false

    val videoSurfaceView: View?
        get() = surfaceView ?: textureView

    val currentSurface: Surface?
        get() = surface

    /** 抓当前输出面的最后一帧（无缝换集时盖住重建黑场）。仅 TextureView 可用。 */
    fun snapshotFrame(): Bitmap? = (videoSurfaceView as? TextureView)?.bitmap

    init {
        clipChildren = true
        clipToPadding = true
        contentFrame.aspectRatio = 0f
        addView(contentFrame, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        shutter.setBackgroundColor(Color.BLACK)
        shutter.visibility = View.INVISIBLE
        addView(shutter, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        buildSurface()
    }

    fun setSurfaceType(type: Int) {
        if (surfaceType == type && videoSurfaceView != null) return
        surfaceType = type
        detachSurface()
        releaseStandbySurface()
        contentFrame.removeAllViews()
        // 旧输出层的字段必须一起清掉，否则 videoSurfaceView 会一直返回已经被
        // removeAllViews 摘掉的 SurfaceView，调试 / 抓帧 / OPAQUE 设置都会打错对象。
        surfaceView = null
        textureView = null
        textureSurface?.release()
        textureSurface = null
        buildSurface()
        attachSurface()
        (player as? com.hgtv.star.shared.player.session.SessionPlaybackPlayer)
            ?.setStandbySurfaceHost(if (surfaceType == SURFACE_TYPE_TEXTURE) this else null)
    }

    fun setKeepContentOnPlayerReset(keep: Boolean) {
        keepContentOnReset = keep
        if (!keep) forceShutterVisible()
    }

    fun setShutterBackgroundColor(color: Int) {
        shutter.setBackgroundColor(color)
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    fun setShowBuffering(mode: Int) {
        // 页面有自己的缓冲圆点，这里保持空实现。
    }

    fun setAspectRatioListener(listener: ((Float, Int, Int) -> Unit)?) {
        aspectRatioListener = listener
    }

    fun holdFirstFrameAspectRatio() {
        holdAspectRatio = true
        firstFrameSeen = false
        firstFrameRatioReady = false
        pendingAspectRatio = 0f
    }

    fun forceShutterVisible() {
        firstFrameRatioReady = false
        shutter.visibility = View.VISIBLE
    }

    fun forceShutterHidden() {
        shutter.visibility = View.INVISIBLE
    }

    fun expectFirstFrameAspectRatio(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        pendingAspectRatio = width.toFloat() / height
    }

    fun primeFirstFrameAspectRatio(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val ratio = width.toFloat() / height
        pendingAspectRatio = ratio
        if (!holdAspectRatio) return
        contentFrame.aspectRatio = ratio
        contentFrame.requestLayout()
    }

    fun completeFirstFrameAspectRatio() {
        if (!holdAspectRatio) {
            forceShutterHidden()
            return
        }
        val ratio = pendingAspectRatio
        if (ratio <= 0f) {
            // 首帧已经上屏，但内核没上报尺寸：不要为了等比例把画面一直盖住。
            holdAspectRatio = false
            forceShutterHidden()
            return
        }
        holdAspectRatio = false
        pendingAspectRatio = 0f
        appliedAspectRatio = ratio
        shutter.visibility = View.VISIBLE
        contentFrame.aspectRatio = ratio
        contentFrame.requestLayout()
        val observer = contentFrame.viewTreeObserver
        if (!observer.isAlive) {
            revealAfterFirstFrame()
            return
        }
        observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (observer.isAlive) observer.removeOnPreDrawListener(this)
                revealAfterFirstFrame()
                return true
            }
        })
    }

    fun isFirstFrameAspectRatioReady(): Boolean = firstFrameRatioReady

    fun setFirstFrameAspectRatioAppliedListener(listener: (() -> Unit)?) {
        onFirstFrameAspectRatioApplied = listener
    }

    fun forceBindVideoSurface() {
        detachSurface()
        attachSurface()
    }

    fun detachPooledOutput(keepContentAfter: Boolean = true) {
        detachSurface()
        if (!keepContentAfter) {
            forceShutterVisible()
        }
    }

    override fun acquireStandbySurface(onReady: (Surface) -> Unit) {
        if (surfaceType != SURFACE_TYPE_TEXTURE) return
        // standby TextureView 已存在但 Surface 已销毁/尚未生成时，不能一直等旧回调；
        // 重建一个新的 standby 输出面，避免无缝换集卡在 standby 等待上。
        if (standbyTextureView != null && standbySurface?.isValid != true) {
            releaseStandbySurface()
        }
        standbySurfaceCallback = onReady
        val existing = standbySurface?.takeIf { it.isValid }
        if (existing != null) {
            onReady(existing)
            return
        }
        if (standbyTextureView != null) return
        val standby = TextureView(context).apply {
            // 极小正透明度确保 ViewGroup.drawChild 正常触发 getHardwareLayer()，
            // 同时完全被前景的当前 TextureView 遮住，不会在新集首帧前露画。
            alpha = 0.01f
        }
        standby.surfaceTextureListener = createStandbyTextureListener(standby)
        standbyTextureView = standby
        contentFrame.addView(standby, 0, FrameLayout.LayoutParams(-1, -1))
    }

    override fun commitStandbySurface() {
        val nextView = standbyTextureView ?: return
        val nextSurface = standbySurface?.takeIf { it.isValid } ?: return
        val prevView = textureView
        val prevSurface = textureSurface
        nextView.alpha = 1f
        nextView.bringToFront()
        textureView = nextView
        textureSurface = nextSurface
        surface = nextSurface
        standbyTextureView = null
        standbySurface = null
        standbySurfaceCallback = null
        nextView.surfaceTextureListener = createPrimaryTextureListener(nextView)
        if (prevView != null) {
            prevView.surfaceTextureListener = null
            contentFrame.removeView(prevView)
        }
        prevSurface?.release()
        contentFrame.requestLayout()
        nextView.invalidate()
        forceShutterHidden()
    }

    override fun releaseStandbySurface() {
        standbySurfaceCallback = null
        val view = standbyTextureView
        standbyTextureView = null
        standbySurface?.release()
        standbySurface = null
        if (view != null) {
            view.surfaceTextureListener = null
            contentFrame.removeView(view)
        }
    }

    private fun createPrimaryTextureListener(view: TextureView) =
        object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(
                surfaceTexture: SurfaceTexture,
                width: Int,
                height: Int,
            ) {
                if (textureView !== view) return
                textureSurface?.release()
                textureSurface = Surface(surfaceTexture)
                attachSurface()
            }

            override fun onSurfaceTextureSizeChanged(
                surfaceTexture: SurfaceTexture,
                width: Int,
                height: Int,
            ) = Unit

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                if (textureView === view) {
                    detachSurface()
                    textureSurface?.release()
                    textureSurface = null
                }
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
        }

    private fun createStandbyTextureListener(view: TextureView) =
        object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(
                surfaceTexture: SurfaceTexture,
                width: Int,
                height: Int,
            ) {
                if (standbyTextureView !== view) return
                standbySurface?.release()
                val created = Surface(surfaceTexture)
                standbySurface = created
                standbySurfaceCallback?.invoke(created)
            }

            override fun onSurfaceTextureSizeChanged(
                surfaceTexture: SurfaceTexture,
                width: Int,
                height: Int,
            ) = Unit

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                if (standbyTextureView === view) {
                    standbySurface?.release()
                    standbySurface = null
                }
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
        }

    private fun buildSurface() {
        if (surfaceType == SURFACE_TYPE_TEXTURE) {
            val view = TextureView(context)
            view.surfaceTextureListener = createPrimaryTextureListener(view)
            textureView = view
            contentFrame.addView(view, FrameLayout.LayoutParams(-1, -1))
        } else {
            val view = SurfaceView(context)
            view.holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    attachSurface()
                }

                override fun surfaceChanged(
                    holder: SurfaceHolder,
                    format: Int,
                    width: Int,
                    height: Int,
                ) {
                    if (holder.surface?.isValid == true) attachSurface()
                }

                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    detachSurface()
                }
            })
            surfaceView = view
            contentFrame.addView(view, FrameLayout.LayoutParams(-1, -1))
        }
    }

    private fun attachSurface() {
        val target = when {
            surfaceType == SURFACE_TYPE_TEXTURE -> textureSurface
            else -> surfaceView?.holder?.surface?.takeIf { it.isValid }
        } ?: return
        surface = target
        runCatching { player?.setVideoSurface(target) }
    }

    private fun detachSurface() {
        val current = surface ?: return
        surface = null
        // 同一台播放器可能已经被另一块 View 接手；只有它当前挂的还是本 View 的
        // Surface 时才清，避免把另一块 View 的画面一起摘掉。
        val owner = player ?: return
        if (runCatching { owner.videoSurface }.getOrNull() === current) {
            runCatching { owner.clearVideoSurface() }
        }
    }

    private fun onPlayerVideoSizeChanged(videoSize: VideoSize) {
        val width = videoSize.width
        val height = videoSize.height
        if (width <= 0 || height <= 0) return
        val ratio = width.toFloat() / height
        aspectRatioListener?.invoke(ratio, width, height)
        if (holdAspectRatio) {
            pendingAspectRatio = ratio
            shutter.visibility = View.VISIBLE
            if (firstFrameSeen) completeFirstFrameAspectRatio()
            return
        }
        appliedAspectRatio = ratio
        contentFrame.aspectRatio = ratio
        contentFrame.requestLayout()
    }

    private fun playerHasFirstFrame(player: PlaybackPlayer): Boolean =
        (player as? com.hgtv.star.shared.player.session.SessionPlaybackPlayer)
            ?.hasRenderedFirstFrame
            ?: false

    private fun revealAfterFirstFrame() {
        firstFrameRatioReady = true
        shutter.visibility = View.INVISIBLE
        onFirstFrameAspectRatioApplied?.invoke()
    }

    override fun onDetachedFromWindow() {
        detachSurface()
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // 重新挂回窗口时 SurfaceView 可能已经换了 Surface；等一帧让 holder 就绪再交出去。
        post { attachSurface() }
    }
}
