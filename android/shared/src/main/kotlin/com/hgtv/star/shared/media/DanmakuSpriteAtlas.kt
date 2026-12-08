// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * 弹幕文字图集。
 *
 * 普通弹幕不再一条一张 Bitmap，而是由后台线程把当前窗口的文字统一画进一张透明图集。
 * 前台每帧只按源矩形贴图，避免重复生成描边字形，也避免大量独立纹理来回绑定。
 * 新图集完整生成后才替换旧图集，构建期间仍可继续使用上一张，不会让正在滚动的文字消失。
 */
internal class DanmakuSpriteAtlas(
    private val width: Int,
    private val height: Int,
    private val commitLock: Any,
    private val onReady: () -> Unit,
) {
    internal class Sprite(
        val bitmap: Bitmap,
        val source: Rect,
        val left: Float,
        val top: Float,
    )

    private data class Style(val textSize: Float,val strokeWidth: Float)
    private class Snapshot(val bitmap: Bitmap, val sprites: Map<String,Sprite>)

    private val main=Handler(Looper.getMainLooper())
    private val bitmapLock=Any()
    private val spareBitmaps=ArrayDeque<Bitmap>(2)
    private val executor=ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue<Runnable>(),
    ) { runnable ->
        Thread(runnable,"hgtv-danmaku-atlas").apply {
            isDaemon=true
            priority=Thread.NORM_PRIORITY-1
        }
    }

    @Volatile private var style=Style(0f,0f)
    @Volatile private var staleStyle=Style(0f,0f)
    @Volatile private var current: Snapshot?=null
    @Volatile private var stale: Snapshot?=null
    private var currentTexts: Set<String> = emptySet()
    private var pendingTexts: Set<String> = emptySet()
    @Volatile private var generation=0
    @Volatile private var closed=false

    private fun acquireBitmap(): Bitmap {
        synchronized(bitmapLock) {
            while (spareBitmaps.isNotEmpty()) {
                val candidate = spareBitmaps.removeLast()
                if (!candidate.isRecycled && candidate.width == width && candidate.height == height) {
                    candidate.eraseColor(Color.TRANSPARENT)
                    return candidate
                }
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    }

    private fun releaseBitmap(bitmap: Bitmap?) {
        if (bitmap == null || bitmap.isRecycled) return
        if (closed) {
            bitmap.recycle()
            return
        }
        synchronized(bitmapLock) {
            if (!closed && spareBitmaps.size < 2 && bitmap.width == width && bitmap.height == height) {
                spareBitmaps.addLast(bitmap)
                return
            }
        }
        bitmap.recycle()
    }

    /** 字号或描边变化后旧图集与缓退快照立即失效，避免旧尺寸贴图错位。 */
    fun setStyle(textSize: Float,strokeWidth: Float) {
        if(closed) return
        val next=Style(textSize,strokeWidth)
        if(next==style) return
        style=next
        stale=null
        invalidate()
    }

    /**
     * 当前窗口的数据变了：保留同样式的旧快照兜底，直到新图集在后台画完替换，
     * 避免窗口切换瞬间所有在屏弹幕退化回 CPU 双遍 `drawText`。
     */
    fun invalidate() {
        if(closed) return
        generation++
        val oldStale = synchronized(commitLock) {
            val displaced = if(current!=null) {
                val prev = stale
                stale=current
                staleStyle=style
                prev
            } else {
                null
            }
            current=null
            displaced
        }
        if (oldStale != null && oldStale !== current) {
            releaseBitmap(oldStale.bitmap)
        }
        currentTexts=emptySet()
        pendingTexts=emptySet()
        executor.queue.clear()
    }

    /** 取一张已经生成好的弹幕；新窗口构建期间回退到同样式旧快照。 */
    fun get(text: String): Sprite? {
        current?.sprites?.get(text)?.let { return it }
        val fallback=stale ?: return null
        return if(staleStyle==style) fallback.sprites[text] else null
    }

    /** 当前快照已经包含全部文字时不再重建；避免密集弹幕下固定周期白白换图集。 */
    internal fun hasAll(texts: Collection<String>): Boolean {
        val snapshot=current ?: return false
        return texts.all { snapshot.sprites[it] != null }
    }

    fun draw(
        canvas: Canvas,
        sprite: Sprite,
        x: Float,
        baseline: Float,
        paint: Paint,
        dst: RectF,
        scale: Float=1f,
    ) {
        val safeScale=scale.coerceAtLeast(0.01f)
        dst.set(
            x+sprite.left*safeScale,
            baseline+sprite.top*safeScale,
            x+sprite.left*safeScale+sprite.source.width()*safeScale,
            baseline+sprite.top*safeScale+sprite.source.height()*safeScale,
        )
        canvas.drawBitmap(sprite.bitmap,sprite.source,dst,paint)
    }

    /**
     * 请求一组文字。集合相同则不重复构建；正在构建同一组时也只保留一份。
     * 调用方应传入按播放时间排好序的集合，让图集里的热点文字更集中。
     */
    fun request(texts: Collection<String>) {
        if(closed || style.textSize<=0f || texts.isEmpty()) return
        val wanted=LinkedHashSet<String>(texts.size)
        texts.forEach { text ->
            if(text.isNotEmpty() && text.none { Character.isSurrogate(it) }) wanted+=text
        }
        if(wanted.isEmpty()) return
        if(wanted==currentTexts && current!=null) {
            // 数据短暂回退到当前图集时，别让之前排队的另一窗口随后覆盖它。
            if(pendingTexts.isNotEmpty() && pendingTexts!=wanted) {
                pendingTexts=emptySet()
                generation++
                executor.queue.clear()
            }
            return
        }
        if(hasAll(wanted)) return
        if(wanted==pendingTexts) return
        pendingTexts=wanted
        val ticket=++generation
        val buildStyle=style
        executor.queue.clear()
        executor.execute { build(wanted,buildStyle,ticket) }
    }

    private fun build(texts: Set<String>,buildStyle: Style,ticket: Int) {
        val bitmap=runCatching { acquireBitmap() }.getOrNull()
        if(bitmap==null) {
            clearPending(ticket)
            return
        }
        val page=runCatching { Page(width,height,buildStyle,bitmap) }.getOrNull()
        if(page==null) {
            releaseBitmap(bitmap)
            clearPending(ticket)
            return
        }
        val sprites=LinkedHashMap<String,Sprite>(texts.size)
        for(text in texts) {
            if(closed || ticket!=generation) {
                releaseBitmap(bitmap)
                return
            }
            page.add(text)?.let { sprites[text]=it }
        }
        if(sprites.isEmpty()) {
            releaseBitmap(bitmap)
            clearPending(ticket)
            return
        }
        main.post {
            if(closed || ticket!=generation) {
                releaseBitmap(bitmap)
                return@post
            }
            val oldCurrent: Snapshot?
            val oldStale: Snapshot?
            synchronized(commitLock) {
                if (closed || ticket != generation) {
                    releaseBitmap(bitmap)
                    return@post
                }
                oldCurrent = current
                oldStale = stale
                current = Snapshot(bitmap, sprites)
                // 保留上一张可用快照兜底。密集弹幕下新图集可能因长文本放不下个别条；
                // 若立即丢掉旧快照，这些条会退化成 CPU 双遍 drawText，直到下一秒重建。
                stale = oldStale ?: oldCurrent
                staleStyle = style
            }
            if (oldCurrent != null && oldCurrent !== stale && oldCurrent.bitmap !== bitmap) {
                releaseBitmap(oldCurrent.bitmap)
            }
            if (oldStale != null && oldStale !== oldCurrent && oldStale !== stale && oldStale.bitmap !== bitmap) {
                releaseBitmap(oldStale.bitmap)
            }
            currentTexts=texts
            pendingTexts=emptySet()
            onReady()
        }
    }

    private fun clearPending(ticket: Int) {
        main.post {
            if(!closed && ticket==generation) pendingTexts=emptySet()
        }
    }

    fun close() {
        if(closed) return
        closed=true
        generation++
        val oldCurrent: Snapshot?
        val oldStale: Snapshot?
        synchronized(commitLock) {
            oldCurrent = current
            oldStale = stale
            current = null
            stale = null
        }
        currentTexts=emptySet()
        pendingTexts=emptySet()
        executor.queue.clear()
        executor.shutdownNow()
        oldCurrent?.bitmap?.let { if (!it.isRecycled) it.recycle() }
        if (oldStale != null && oldStale !== oldCurrent) {
            oldStale.bitmap.let { if (!it.isRecycled) it.recycle() }
        }
        synchronized(bitmapLock) {
            while (spareBitmaps.isNotEmpty()) {
                spareBitmaps.removeLast().let { if (!it.isRecycled) it.recycle() }
            }
        }
    }

    private class Page(
        private val width: Int,
        private val height: Int,
        spriteStyle: Style,
        private val bitmap: Bitmap,
    ) {
        private companion object {
            const val PADDING=2
        }

        private val canvas=Canvas(bitmap)
        private val bounds=Rect()
        private val metrics=Paint.FontMetrics()
        private val fill=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color=Color.WHITE
            typeface=Typeface.DEFAULT_BOLD
            textSize=spriteStyle.textSize
            isSubpixelText=true
        }
        private val edge=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color=0xB3000000.toInt()
            style=Paint.Style.STROKE
            typeface=Typeface.DEFAULT_BOLD
            textSize=spriteStyle.textSize
            strokeWidth=spriteStyle.strokeWidth
            strokeJoin=Paint.Join.ROUND
            isSubpixelText=true
        }
        private var shelfX=PADDING
        private var shelfY=PADDING
        private var shelfHeight=0

        fun add(text: String): Sprite? {
            fill.getTextBounds(text,0,text.length,bounds)
            fill.getFontMetrics(metrics)
            val pad=styleStrokePadding()
            val left=Math.floor(minOf(-pad,bounds.left-pad).toDouble()).toFloat()
            val right=Math.ceil(maxOf(fill.measureText(text)+pad,bounds.right+pad).toDouble()).toFloat()
            val top=Math.floor(minOf(metrics.ascent-pad,bounds.top-pad).toDouble()).toFloat()
            val bottom=Math.ceil(maxOf(metrics.descent+pad,bounds.bottom+pad).toDouble()).toFloat()
            val spriteWidth=(right-left).toInt()
            val spriteHeight=(bottom-top).toInt()
            if(spriteWidth<=0 || spriteHeight<=0 || spriteWidth>width-PADDING*2) return null
            if(shelfX+spriteWidth+PADDING>width) {
                shelfX=PADDING
                shelfY+=shelfHeight+PADDING
                shelfHeight=0
            }
            if(shelfY+spriteHeight+PADDING>height) return null
            val source=Rect(shelfX,shelfY,shelfX+spriteWidth,shelfY+spriteHeight)
            canvas.save()
            canvas.clipRect(source)
            val textX=shelfX-left
            val baseline=shelfY-top
            canvas.drawText(text,textX,baseline,edge)
            canvas.drawText(text,textX,baseline,fill)
            canvas.restore()
            shelfX+=spriteWidth+PADDING
            shelfHeight=maxOf(shelfHeight,spriteHeight)
            return Sprite(bitmap,source,left,top)
        }

        private fun styleStrokePadding(): Float=edge.strokeWidth/2f+1f
    }
}
