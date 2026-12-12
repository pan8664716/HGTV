// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.ui

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * PlaybackView 的 standby 输出面。
 *
 * 无缝换集需要第二块 TextureView 先解码出首帧，再与主输出面做一次原子交换。
 * 这里只负责 standby 的创建、销毁、Surface 回调和交接；交接后主面仍归
 * [PlaybackView] 管理。
 */
internal class StandbySurfaceController(
    private val parent: ViewGroup,
    private val onCommitted: (TextureView, Surface) -> Unit,
    private val forceShutterHidden: () -> Unit,
) {
    private var view: TextureView? = null
    private var surface: Surface? = null
    private var callback: ((Surface) -> Unit)? = null

    fun acquire(onReady: (Surface) -> Unit) {
        // standby TextureView 已存在但 Surface 已销毁/尚未生成时，不能一直等旧回调；
        // 重建一个新的 standby 输出面，避免无缝换集卡在 standby 等待上。
        if (view != null && surface?.isValid != true) {
            release()
        }
        callback = onReady
        val existing = surface?.takeIf { it.isValid }
        if (existing != null) {
            onReady(existing)
            return
        }
        if (view != null) return

        val standby = TextureView(parent.context).apply {
            // 极小正透明度确保 ViewGroup.drawChild 正常触发 getHardwareLayer()，
            // 同时完全被前景的当前 TextureView 遮住，不会在新集首帧前露画。
            alpha = 0.01f
        }
        standby.surfaceTextureListener = createListener(standby)
        view = standby
        parent.addView(standby, 0, FrameLayout.LayoutParams(-1, -1))
    }

    fun commit(hasFrame: Boolean): Boolean {
        val nextView = view ?: return false
        val nextSurface = surface?.takeIf { it.isValid } ?: return false
        nextView.alpha = 1f
        nextView.bringToFront()
        view = null
        surface = null
        callback = null
        onCommitted(nextView, nextSurface)
        parent.requestLayout()
        nextView.invalidate()
        if (hasFrame) forceShutterHidden()
        return true
    }

    fun release() {
        callback = null
        val view = view
        this.view = null
        surface?.release()
        surface = null
        if (view != null) {
            view.surfaceTextureListener = null
            parent.removeView(view)
        }
    }

    private fun createListener(target: TextureView) =
        object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(
                surfaceTexture: SurfaceTexture,
                width: Int,
                height: Int,
            ) {
                if (view !== target) return
                surface?.release()
                val created = Surface(surfaceTexture)
                surface = created
                callback?.invoke(created)
            }

            override fun onSurfaceTextureSizeChanged(
                surfaceTexture: SurfaceTexture,
                width: Int,
                height: Int,
            ) = Unit

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                if (view === target) {
                    val surfaceToRelease = surface
                    surface = null
                    target.post {
                        surfaceToRelease?.release()
                    }
                }
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
        }
}
