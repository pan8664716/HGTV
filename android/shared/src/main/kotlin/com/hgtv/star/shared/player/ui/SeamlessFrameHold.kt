// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.shared.player.session.SessionPlaybackPlayer

/**
 * 跨端共用的「末帧定格防黑闪」持有器。
 *
 * 当底层内核（系统 / IJK / MPV 等）无法无缝衔接下一集而需要 `stop + setSource` 重启时，
 * 在切源前抓当前画面盖住视频层，待新首帧渲染回调后再撤下。
 * 支持 TextureView 同步截帧与 API 24+ SurfaceView 异步 PixelCopy。
 */
class SeamlessFrameHold(
    private val alive: () -> Boolean,
    private val overlayContainer: () -> ViewGroup?,
    private val playerViewProvider: () -> PlaybackView?,
    private val onBeforeAdvance: () -> Unit = {},
) {
    private var token = 0
    private var frameView: ImageView? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val safetyClear = Runnable { clear() }

    fun bind(player: PlaybackPlayer): SessionPlaybackPlayer.SeamlessFrameListener? {
        val bridge = player as? SessionPlaybackPlayer ?: return null
        val listener = object : SessionPlaybackPlayer.SeamlessFrameListener {
            override fun onBeforeSeamlessAdvance(proceed: () -> Unit) {
                onBeforeAdvance()
                capture(proceed)
            }

            override fun onSeamlessFirstFrame() {
                clear()
            }
        }
        bridge.seamlessFrameListener = listener
        return listener
    }

    fun capture(proceed: () -> Unit = {}) {
        captureFromView(playerViewProvider(), proceed)
    }

    fun captureFromView(view: PlaybackView?, proceed: () -> Unit = {}) {
        if (!alive() || frameView != null) {
            proceed()
            return
        }
        val surface = view?.videoSurfaceView ?: run {
            proceed()
            return
        }
        when {
            surface is TextureView -> {
                if (surface.rotation != 0f) {
                    proceed()
                    return
                }
                val (bmpW, bmpH) = scaledDimensions(surface.width, surface.height)
                if (bmpW <= 0 || bmpH <= 0) {
                    proceed()
                    return
                }
                val bitmap = runCatching { surface.getBitmap(bmpW, bmpH) }.getOrNull() ?: run {
                    proceed()
                    return
                }
                show(bitmap, surface)
                proceed()
            }
            surface is SurfaceView && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N -> {
                val (bmpW, bmpH) = scaledDimensions(surface.width, surface.height)
                if (bmpW <= 0 || bmpH <= 0 || !surface.isAttachedToWindow) {
                    proceed()
                    return
                }
                val captureToken = ++token
                val bitmap = runCatching {
                    Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.RGB_565)
                }.getOrNull() ?: run {
                    proceed()
                    return
                }
                runCatching {
                    PixelCopy.request(
                        surface,
                        bitmap,
                        { result ->
                            if (result == PixelCopy.SUCCESS &&
                                alive() &&
                                captureToken == token &&
                                frameView == null
                            ) {
                                show(bitmap, surface)
                            } else {
                                bitmap.recycle()
                            }
                            proceed()
                        },
                        mainHandler,
                    )
                }.onFailure {
                    bitmap.recycle()
                    proceed()
                }
            }
            else -> proceed()
        }
    }

    private fun scaledDimensions(width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 0 to 0
        val maxEdge = maxOf(width, height)
        if (maxEdge <= MAX_CAPTURE_EDGE_PX) return width to height
        val scale = MAX_CAPTURE_EDGE_PX.toFloat() / maxEdge
        return (width * scale).toInt().coerceAtLeast(1) to
            (height * scale).toInt().coerceAtLeast(1)
    }

    private fun show(bitmap: Bitmap, surface: View) {
        val layer = overlayContainer() ?: run {
            bitmap.recycle()
            return
        }
        val surfaceLoc = IntArray(2)
        surface.getLocationInWindow(surfaceLoc)
        val layerLoc = IntArray(2)
        layer.getLocationInWindow(layerLoc)
        val width = surface.width
        val height = surface.height
        if (width <= 0 || height <= 0) {
            bitmap.recycle()
            return
        }
        clear()
        val image = ImageView(layer.context).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_XY
            isClickable = false
            isFocusable = false
        }
        val pv = playerViewProvider()
        val pvIndex = if (pv != null) layer.indexOfChild(pv) else -1
        // 没有锚点时加到最上面：手机端的锚点是页面自己的过渡层，
        // 抓到的目标首帧必须盖住黑快门/旧帧，而不是被它们盖住。
        val insertIndex = if (pvIndex >= 0) {
            (pvIndex + 1).coerceAtMost(layer.childCount)
        } else {
            layer.childCount
        }
        layer.visibility = View.VISIBLE
        layer.addView(
            image,
            insertIndex,
            FrameLayout.LayoutParams(width, height).apply {
                leftMargin = surfaceLoc[0] - layerLoc[0]
                topMargin = surfaceLoc[1] - layerLoc[1]
            },
        )
        frameView = image
        mainHandler.removeCallbacks(safetyClear)
        mainHandler.postDelayed(safetyClear, SAFETY_CLEAR_MS)
    }

    fun clear() {
        token++
        mainHandler.removeCallbacks(safetyClear)
        val image = frameView ?: return
        frameView = null
        (image.parent as? ViewGroup)?.removeView(image)
        val drawable = image.drawable
        image.setImageDrawable(null)
        (drawable as? BitmapDrawable)?.bitmap?.takeIf { !it.isRecycled }?.recycle()
    }

    companion object {
        private const val MAX_CAPTURE_EDGE_PX = 960
        private const val SAFETY_CLEAR_MS = 3_000L

        fun unbind(player: PlaybackPlayer?) {
            (player as? SessionPlaybackPlayer)?.seamlessFrameListener = null
        }

        fun cancelPendingAdvance(player: PlaybackPlayer?) {
            (player as? SessionPlaybackPlayer)?.cancelPendingAdvance()
        }
    }
}
