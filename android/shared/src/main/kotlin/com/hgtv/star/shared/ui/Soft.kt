// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.ui
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import com.hgtv.star.shared.compat.memoryBytes

/**
 * 新拟态的底板形态。
 *
 * 新拟态的全部层次都由「同一块底色的凸起 / 凹陷」表达，因此形状只有四种：
 * 凸起（[RAISED]）、凹陷（[INSET]）、只有一圈描边（[RING]）、压在图片上的内暗角（[SHADE]）。
 * 任何控件的外观都必须从这里挑一种，不再自己拼 GradientDrawable 的描边。
 */
enum class SoftStyle { RAISED, INSET, RING, SHADE }

/**
 * 柔光（新拟态）绘制核心。
 *
 * ## 为什么需要柔光带
 *
 * 新拟态的「凸起」= 右下一条深投影 + 左上一条浅高光；「凹陷」= 底板压暗 + 内阴影。
 * Android 的 `GradientDrawable` 没有模糊，`setShadowLayer` 又只在软件画布上生效
 * （直接用在硬件加速的 View 背景上不画阴影），`RenderEffect` 要 API 31 且每次绘制都要重新模糊。
 * 因此这里把柔光**预渲染成一张位图**，控件每帧只是画一张已经模糊好的图：
 *
 * - 位图按控件尺寸做 LRU 缓存，同一屏里尺寸相同的卡片（一架子海报、一排按钮）共用一张；
 * - 位图按 [SCALE] 半分辨率渲染再放大：投影本来就是模糊的，放大看不出来，显存和生成时间各省 4 倍；
 * - 低内存设备把 [quality] 调小：投影更紧、更淡，生成也更快，层次不丢。
 *
 * ## 为什么柔光画在控件**内部**的留白里
 *
 * 投影如果画到控件边界之外，就要求父级不裁剪；而滚动容器的裁剪规则（见 `tvScrollHost`）
 * 恰恰必须打开。两者会互相打架：要么描边被切掉，要么卡片盖住页头。
 * 因此每个控件四周留出 [TvStyle.SOFT_BAND] 的透明带（就是它自己的 padding），
 * 底板画在这条带里面。投影、高光、焦点环全部落在控件自己的边界内，
 * 滚动容器的裁剪与焦点余量都只负责「放大 1.05 倍溢出的 2.5%」这一件事。
 */
object Soft {
    /** 低内存设备在 onCreate 里调小；只影响柔光的紧致度，不影响层次数量。 */
    var quality = 1f

    /**
     * 凸起面是否绘制**预渲染柔光位图**（`SoftStyle.RAISED` 的那张半分辨率模糊图）。
     *
     * 关掉它是弱 GPU 上收益最大的一刀：
     *
     * - 位图是**半分辨率**的（[SCALE]），每帧按控件尺寸**双线性放大**铺满整张卡。
     *   1080p 上一张卡约 267×424 px，一屏 18 张卡 = **2.0 M 像素/帧**的纹理采样 + alpha 混合；
     * - 而它真正可见的只有四周 [TvStyle.SOFT_BAND] 的柔光带：中间整块立刻被不透明底板
     *   `fill()` 盖住，HWUI 没有 early-Z，被盖住的像素照样付带宽；
     * - 低配因此只在**焦点卡**上画（带外发光的那一档，`glow` 不为透明），
     *   非焦点卡退回纯色圆角矩形。卡片有彩色封面兜底，投影在深色底上本来就几乎看不出来，
     *   视觉损失接近零，而填充量从 18 张降到 1 张。
     *
     * **只作用于「大面积、一屏十几份」的底板**（见 [SoftDrawable.heavy]）：按钮与弹窗面板
     * 一屏只有三五个，画的代价可以忽略，而它们**没有封面兜底**——去掉柔光之后，
     * 只剩 3–5% 的明度差贴在底色上，电视上三米外看就是「按钮没了」。
     * 因此这一类底板必须原样保留。
     *
     * 由 `TvMainActivity.onCreate` 按 `lowEndTv()` 设定；**必须与 `TvStyle.animate` 同源**，
     * 否则会出现「动画关了、位图还全画」这种半套降级。
     */
    var shadowBitmaps = true

    /**
     * 海报井是否绘制**径向暗角**（`SoftStyle.SHADE`）。
     *
     * 它与柔光位图是同一量级：一屏 18 张 × 267×424 px = 又是 2.0 M 像素/帧，
     * 而且 `RadialGradient` 是逐像素求 sqrt 的着色器——弱 GPU 上单这一项就可能吃掉 16ms 预算。
     * 低配直接不画：暗角是纯装饰，三枚角标各自带压暗层，文字对比度不受影响。
     */
    var vignette = true

    /** 柔光位图相对控件尺寸的缩放。 */
    const val SCALE = .5f

    /** 缓存条数上限（次要约束，真正的上限是下面的字节预算）。 */
    private const val MAX_ENTRIES = 48

    /**
     * 缓存总字节预算。柔光是**可重建的纯缓存**，宁可多重建几次也不能把低端电视的内存吃掉：
     * 一张 4K 画布上的弹窗柔光位图约 2 MiB，8 MiB 够放三四个尺寸同时可见的面板。
     */
    private const val MAX_BYTES = 8 * 1024 * 1024

    /** 单张柔光位图的上限：超了就不画投影（宁可少一层，也不要为一个大面板分配巨图）。 */
    private const val MAX_BITMAP_BYTES = 3 * 1024 * 1024

    /** 一张控件的柔光图层：凸起是位图，凹陷 / 暗角是渐变。 */
    class Layers(val shadow: Bitmap?, val dark: Shader?, val light: Shader?) {
        val bytes: Int = (shadow?.memoryBytes ?: 0) + if (dark != null || light != null) 512 else 0
    }

    private val cache = LinkedHashMap<String, Layers>(32, .75f, true)
    private var bytes = 0
    private var bitmapFailed = false

    fun layers(key: String, build: () -> Layers): Layers {
        cache[key]?.let { return it }
        val made = build()
        cache[key] = made
        bytes += made.bytes
        // 按访问顺序淘汰最旧的一条，直到回到预算内；至少留一条，免得同一帧里反复重建。
        val oldest = cache.entries.iterator()
        while (bytes > MAX_BYTES && cache.size > 1 && oldest.hasNext()) {
            val entry = oldest.next()
            bytes -= entry.value.bytes
            oldest.remove()
        }
        if (cache.size > MAX_ENTRIES) {
            val extra = cache.entries.iterator()
            while (cache.size > MAX_ENTRIES && extra.hasNext()) {
                val entry = extra.next()
                bytes -= entry.value.bytes
                extra.remove()
            }
        }
        return made
    }

    fun maxBitmapBytes() = MAX_BITMAP_BYTES

    internal fun shadowBitmapAvailable() = !bitmapFailed

    /**
     * 预渲染柔光只是装饰层。只要有一张分配失败，本进程后续都退回纯色底板，
     * 避免每次焦点移动都在同一处继续撞 OOM。
     */
    internal fun disableShadowBitmaps() {
        bitmapFailed = true
        trim()
    }

    /**
     * 低内存时**按比例**收缩柔光缓存，而不是整份清空。
     *
     * 整份清空的代价不是「少几张位图」，而是**下一帧把屏幕上每一张可见卡重新生成一遍**：
     * 低端盒子上这就是一次几百毫秒的主线程尖峰，正好落在 `nSyncAndDrawFrame` 上（线上那几条
     * 渲染 ANR）。缓存是访问序的，刚画过的条目在尾部，因此只从头部淘汰到预算的一半，
     * 可见的那一屏原样保留，真正省下的是滑出视口的那几屏。
     */
    fun trimMemory(keepRatio: Float = .5f) {
        val target = (MAX_BYTES * keepRatio.coerceIn(0f, 1f)).toInt()
        val oldest = cache.entries.iterator()
        while (bytes > target && cache.size > 1 && oldest.hasNext()) {
            val entry = oldest.next()
            bytes -= entry.value.bytes
            oldest.remove()
        }
    }

    /** 主题切换：整份清空（位图里烤着上一套材质的投影色，留着就是错的）。 */
    fun trim() {
        cache.clear()
        bytes = 0
    }
}

/**
 * 一块新拟态底板。用法：`view.background = TvStyle.soft(context, ...)`。
 *
 * 底板几何：`bounds` 四边各内缩 [bandPx]，剩下的圆角矩形就是「面板」。
 * 因此控件的 padding 必须与 [bandPx] 一致（见 `paintButton` / 各组件），
 * 否则面板会盖住内容或内容压到投影带里。
 *
 * 三种绘制路径：
 * - [SoftStyle.RAISED]：先画预渲染的柔光位图（右下深投影 + 左上高光 + 可选外发光），再画面板；
 * - [SoftStyle.INSET]：先画面板，再裁剪到面板内画两条方向相反的内阴影渐变，得到「压进去」的槽；
 * - [SoftStyle.RING]：只画面板（通常透明）与一圈描边，用作焦点环；
 * - [SoftStyle.SHADE]：面板 + 径向暗角，压在图片上做「嵌进底板的井」。
 */
class SoftDrawable(
    private var fill: Int,
    private val radiusPx: Float,
    private val bandPx: Float,
    private var style: SoftStyle,
    private var ringColor: Int = Color.TRANSPARENT,
    private var ringWidthPx: Float = 0f,
    private var glowColor: Int = Color.TRANSPARENT,
    private var depth: Float = 1f,
    /**
     * 「大面积、一屏十几份」的底板（海报卡、剧架底板）。
     *
     * 只有这一类会在低配上关掉预渲染柔光位图（见 [Soft.shadowBitmaps]）：
     * 它们是唯一「面积大 × 数量多」的组合（一屏 18 张 × 整卡面积 = 2.0 M 像素/帧）。
     * 按钮 / 弹窗面板一屏只有三五个，画的代价可以忽略，而它们没有彩色封面兜底，
     * 去掉柔光之后按钮会在深色底上「消失」——因此不受这个开关影响。
     */
    private val heavy: Boolean = false,
    private val bottomRadiusPx: Float = radiusPx,
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bevelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val plate = RectF()
    private val bevelRect = RectF()
    private val bevelPath = Path()
    private val platePath = Path()
    private val dst = RectF()
    private var key: String? = null
    private var cached: Soft.Layers? = null
    private var bevelShader: Shader? = null
    private var bevelThemeId: Int = -1

    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    /**
     * 就地换一套配色（焦点态 / 选中态），**不新建 Drawable**。
     *
     * 只有 [fill] 与描边是每次绘制现画的（纯色圆角矩形 / 描边），改它们只需 `invalidateSelf()`；
     * 只有外发光进了预渲染位图，改它才需要重新查一次缓存（同尺寸的控件共用同一张）。
     * 因此海报卡这类「焦点只换底色 + 描边」的控件，焦点移动不再产生任何位图分配。
     */
    fun restyle(
        fill: Int = this.fill,
        ring: Int = ringColor,
        ringWidth: Float = ringWidthPx,
        glow: Int = glowColor,
        depth: Float = this.depth,
        style: SoftStyle = this.style,
    ) {
        if (fill == this.fill && ring == ringColor && ringWidth == ringWidthPx &&
            glow == glowColor && depth == this.depth && style == this.style) return
        // 发光、投影深度或凹凸样式变了才需要重建柔光位图/斜面着色器；仅换填色与描边只重绘。
        if (style != this.style) {
            bevelShader = null
            key = null
            cached = null
        } else if (glow != glowColor || depth != this.depth) {
            key = null
            cached = null
        }
        this.style = style
        this.fill = fill
        ringColor = ring
        ringWidthPx = ringWidth
        glowColor = glow
        this.depth = depth
        invalidateSelf()
    }

    override fun setAlpha(alpha: Int) {
        // 透明度由 fill / ring 颜色自带 alpha 决定；这里同步 paint 的 alpha 供外部整体淡出用。
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        bitmapPaint.colorFilter = colorFilter
    }

    override fun onBoundsChange(bounds: Rect) {
        plate.set(
            bounds.left + bandPx,
            bounds.top + bandPx,
            bounds.right - bandPx,
            bounds.bottom - bandPx
        )
        bevelRect.set(plate)
        bevelRect.inset(.75f, .75f)
        platePath.reset()
        bevelPath.reset()
        if (radiusPx != bottomRadiusPx) {
            val maxRadius = minOf(plate.width(), plate.height()) * .5f
            val top = radiusPx.coerceAtMost(maxRadius)
            val bottom = bottomRadiusPx.coerceAtMost(maxRadius)
            platePath.addRoundRect(
                plate,
                floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom),
                Path.Direction.CW,
            )
            val bMax = minOf(bevelRect.width(), bevelRect.height()) * .5f
            val bTop = (top - .75f).coerceIn(0f, bMax)
            val bBot = (bottom - .75f).coerceIn(0f, bMax)
            bevelPath.addRoundRect(
                bevelRect,
                floatArrayOf(bTop, bTop, bTop, bTop, bBot, bBot, bBot, bBot),
                Path.Direction.CW,
            )
        }
        dst.set(bounds)
        key = null
        cached = null
        bevelShader = null
    }

    override fun draw(canvas: Canvas) {
        val width = plate.width()
        val height = plate.height()
        if (width <= 0f || height <= 0f) return
        val radius = radiusPx.coerceAtMost(minOf(width, height) * .5f)
        when (style) {
            SoftStyle.RAISED -> {
                layers().shadow?.let { canvas.drawBitmap(it, null, dst, bitmapPaint) }
                fill(canvas, radius)
                if (Color.alpha(fill) > 0) drawConvexBevel(canvas, radius)
            }
            SoftStyle.INSET -> {
                fill(canvas, radius)
                inner(canvas, radius)
            }
            SoftStyle.SHADE -> {
                fill(canvas, radius)
                shade(canvas, radius)
            }
            SoftStyle.RING -> fill(canvas, radius)
        }
        if (ringWidthPx > 0f && Color.alpha(ringColor) > 0) {
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = ringWidthPx
            paint.color = ringColor
            drawPlate(canvas, radius)
            paint.style = Paint.Style.FILL
        }
    }

    private fun drawPlate(canvas: Canvas, radius: Float) {
        if (radiusPx == bottomRadiusPx) {
            canvas.drawRoundRect(plate, radius, radius, paint)
        } else {
            canvas.drawPath(platePath, paint)
        }
    }

    /** 只在面板最外沿画一条纤细干净的左上棱镜高光边（不糊底色、不压暗右下）。 */
    private fun drawConvexBevel(canvas: Canvas, radius: Float) {
        if (bevelRect.width() <= 2f || bevelRect.height() <= 2f) return
        val theme = SoftPalette.themeId
        if (bevelShader == null || bevelThemeId != theme) {
            bevelThemeId = theme
            bevelShader = LinearGradient(
                bevelRect.left,
                bevelRect.top,
                bevelRect.left + bevelRect.width() * .55f,
                bevelRect.top + bevelRect.height() * .55f,
                intArrayOf(SoftPalette.bevelLight, Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        bevelPaint.shader = bevelShader
        bevelPaint.style = Paint.Style.STROKE
        bevelPaint.strokeWidth = 1.25f
        if (radiusPx == bottomRadiusPx) {
            val r = (radius - .75f).coerceAtLeast(0f)
            canvas.drawRoundRect(bevelRect, r, r, bevelPaint)
        } else {
            canvas.drawPath(bevelPath, bevelPaint)
        }
    }

    private fun fill(canvas: Canvas, radius: Float) {
        if (Color.alpha(fill) == 0) return
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = fill
        drawPlate(canvas, radius)
    }

    /** 凹陷：绘制预渲染的四边内阴影柔光位图。 */
    private fun inner(canvas: Canvas, radius: Float) {
        val layer = layers()
        layer.shadow?.let {
            canvas.drawBitmap(it, null, dst, bitmapPaint)
            return
        }
        val dark = layer.dark ?: return
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.shader = dark
        drawPlate(canvas, radius)
        layer.light?.let {
            paint.shader = it
            drawPlate(canvas, radius)
        }
        paint.shader = null
    }

    /** 暗角：压在图片上的井，四条边往里暗一圈。 */
    private fun shade(canvas: Canvas, radius: Float) {
        val layer = layers()
        val vignette = layer.light ?: return
        // 同 [inner]：径向渐变按 plate 的绝对坐标构造，`drawRoundRect` 与「裁圆角后填满」等价，
        // 但不需要 clipPath（见 [inner] 的说明）。
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.shader = vignette
        drawPlate(canvas, radius)
        paint.shader = null
    }

    private fun bitmapScale(): Float {
        val area = bounds.width().toLong() * bounds.height()
        return if (area in 1L..360_000L) 1f else Soft.SCALE
    }

    private fun layers(): Soft.Layers {
        cached?.let { return it }
        val renderScale = bitmapScale()
        val id = key ?: buildString {
            // **凸起 / 凹陷 / 描边不带 bounds.left/top**：它们都使用相对坐标的预渲染位图，
            // 与控件在屏幕上的位置无关，同尺寸控件共用一张位图。
            // 只有暗角（SHADE）仍用绝对坐标的 RadialGradient，需要保留位置键。
            if (style == SoftStyle.SHADE)
                append(bounds.left).append('+').append(bounds.top).append(':')
            append(bounds.width()).append('x').append(bounds.height())
            append("r").append(radiusPx.toInt())
            append("R").append(bottomRadiusPx.toInt())
            append("b").append(bandPx.toInt())
            append("s").append(style.ordinal)
            append("g").append(glowColor)
            append("d").append((depth * 10).toInt())
            append("q").append((Soft.quality * 10).toInt())
            append("x").append(if (renderScale >= .99f) 1 else 0)
            // 低配开关也必须进 key：同一个尺寸在「画位图 / 不画位图」两种模式下
            // 生成的 Layers 内容不同，混用会画出一张不该存在的投影。
            append("m").append(if (Soft.shadowBitmaps) 1 else 0)
            append("v").append(if (Soft.vignette) 1 else 0)
            if (heavy) append("h")
            // 主题：柔光位图里烤着当时的投影 / 高光色，换主题必须换 key，
            // 否则会拿浅色材质的位图画在深色底上（TvStyle.applyTheme 还会整体 trim 一次）。
            append("t").append(SoftPalette.themeId)
        }.also { key = it }
        val made = Soft.layers(id) { build() }
        cached = made
        return made
    }

    private fun build(): Soft.Layers = when (style) {
        SoftStyle.INSET -> {
            val bmp = if (Soft.shadowBitmapAvailable()) insetBitmap() else null
            if (bmp != null) Soft.Layers(bmp, null, null)
            else Soft.Layers(null, innerGradient(false), innerGradient(true))
        }
        SoftStyle.SHADE ->
            // 暗角是整卡面积的径向渐变（逐像素 sqrt）：低配直接不画，见 [Soft.vignette]。
            if (Soft.vignette) Soft.Layers(null, null, vignette()) else Soft.Layers(null, null, null)
        else -> when {
            !Soft.shadowBitmapAvailable() -> Soft.Layers(null, null, null)
            // 完全透明、又没有外发光的底板（文字按钮的常态）不画任何东西：
            // 免得为一块看不见的板子白生成一张柔光位图。
            Color.alpha(fill) == 0 && Color.alpha(glowColor) == 0 -> Soft.Layers(null, null, null)
            // 低配：只有带外发光的那一档（焦点卡）才付这张位图。
            // 非焦点卡一屏十几张，每帧各画一张整卡大小的半分辨率位图并双线性放大，
            // 弱 GPU 上光这一步就超过 16ms；投影本身在深色底上几乎看不出来。
            // **只对 heavy（一屏十几份的卡片）生效**，按钮 / 弹窗面板不受影响（见 [heavy]）。
            !Soft.shadowBitmaps && heavy && Color.alpha(glowColor) == 0 -> Soft.Layers(null, null, null)
            else -> Soft.Layers(shadowBitmap(), null, null)
        }
    }

    /** [light] = true 时返回右下那条浅色内阴影，否则是左上那条深色内阴影（仅作 OOM 兜底）。 */
    private fun innerGradient(light: Boolean): LinearGradient {
        val reach = maxOf(bandPx, 4f) * 2.6f * depth
        return if (light) LinearGradient(
            plate.right, plate.bottom, plate.right - reach, plate.bottom - reach,
            SoftPalette.innerLight, Color.TRANSPARENT, Shader.TileMode.CLAMP
        ) else LinearGradient(
            plate.left, plate.top, plate.left + reach, plate.top + reach,
            SoftPalette.innerDark, Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
    }

    /** 预渲染的凹陷内阴影位图：沿内缘轻柔压深、中心保持干净平滑，避免小胶囊内挤成黑褶。 */
    private fun insetBitmap(): Bitmap? {
        val scale = bitmapScale()
        val width = (bounds.width() * scale).toInt().coerceAtLeast(1)
        val height = (bounds.height() * scale).toInt().coerceAtLeast(1)
        if (width.toLong() * height * 4 > Soft.maxBitmapBytes()) return null
        val band = bandPx * scale
        val rect = RectF(band, band, width - band, height - band)
        if (rect.width() <= 0f || rect.height() <= 0f) return null
        val quality = Soft.quality
        val out = try {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            Soft.disableShadowBitmaps()
            return null
        }
        try {
            val canvas = Canvas(out)
            val maxR = minOf(rect.width(), rect.height()) * .5f
            val rTop = (radiusPx * scale).coerceAtMost(maxR)
            val rBottom = (bottomRadiusPx * scale).coerceAtMost(maxR)
            val radii = floatArrayOf(rTop, rTop, rTop, rTop, rBottom, rBottom, rBottom, rBottom)
            val clip = Path().apply { addRoundRect(rect, radii, Path.Direction.CW) }
            val minSide = minOf(rect.width(), rect.height())
            val spread = minOf(
                if (band > .5f) band * .72f else minSide * .14f,
                minSide * .15f,
            ).coerceIn(2f, 9f)
            val pad = spread * 4f + 4f
            val frame = Path().apply {
                fillType = Path.FillType.EVEN_ODD
                addRect(rect.left - pad, rect.top - pad, rect.right + pad, rect.bottom + pad, Path.Direction.CW)
                addRoundRect(rect, radii, Path.Direction.CW)
            }
            canvas.save()
            canvas.clipPath(clip)
            val brush = Paint(Paint.ANTI_ALIAS_FLAG)
            brush.color = SoftPalette.innerDark
            brush.setShadowLayer(
                (spread * .48f * quality).coerceAtLeast(1f),
                spread * .28f * depth * quality,
                spread * .30f * depth * quality,
                SoftPalette.innerDark,
            )
            canvas.drawPath(frame, brush)
            brush.color = SoftPalette.innerLight
            brush.setShadowLayer(
                (spread * .42f * quality).coerceAtLeast(1f),
                -spread * .24f * depth * quality,
                -spread * .26f * depth * quality,
                SoftPalette.innerLight,
            )
            canvas.drawPath(frame, brush)
            canvas.restore()
            return out
        } catch (_: OutOfMemoryError) {
            out.recycle()
            Soft.disableShadowBitmaps()
            return null
        }
    }

    private fun vignette(): RadialGradient {
        val cx = plate.centerX()
        val cy = plate.centerY()
        val radius = maxOf(plate.width(), plate.height()) * .62f
        return RadialGradient(
            cx, cy, radius,
            intArrayOf(Color.TRANSPARENT, SoftPalette.innerDark),
            floatArrayOf(.62f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    /** 预渲染的柔光位图：外发光（可选）+ 利落右下深投影 + 左上浅高光。 */
    private fun shadowBitmap(): Bitmap? {
        val scale = bitmapScale()
        val width = (bounds.width() * scale).toInt().coerceAtLeast(1)
        val height = (bounds.height() * scale).toInt().coerceAtLeast(1)
        if (width.toLong() * height * 4 > Soft.maxBitmapBytes()) return null
        val quality = Soft.quality
        val out = try {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            Soft.disableShadowBitmaps()
            return null
        }
        try {
            val canvas = Canvas(out)
            val brush = Paint(Paint.ANTI_ALIAS_FLAG)
            val band = bandPx * scale
            val rect = RectF(band, band, width - band, height - band)
            if (rect.width() <= 0f || rect.height() <= 0f) {
                out.recycle()
                return null
            }
            val maxR = minOf(rect.width(), rect.height()) * .5f
            val radius = (radiusPx * scale).coerceAtMost(maxR)
            val bottomRadius = (bottomRadiusPx * scale).coerceAtMost(maxR)
            val path = if (radius != bottomRadius) {
                Path().apply {
                    addRoundRect(
                        rect,
                        floatArrayOf(
                            radius, radius, radius, radius,
                            bottomRadius, bottomRadius, bottomRadius, bottomRadius,
                        ),
                        Path.Direction.CW,
                    )
                }
            } else {
                null
            }
            fun drawShape(target: RectF = rect, targetPath: Path? = path) {
                if (targetPath == null) canvas.drawRoundRect(target, radius, radius, brush)
                else canvas.drawPath(targetPath, brush)
            }
            if (Color.alpha(glowColor) > 0) {
                brush.color = glowColor
                brush.setShadowLayer((band * .64f * quality).coerceAtLeast(1f), 0f, 0f, glowColor)
                drawShape()
            }
            // Skia 高斯模糊外延约 1.35 * radius，将 blur + offset 严格收在 0.78 * band 内，避免硬边裁切发黑。
            val d = depth.coerceIn(.3f, 1.30f)
            brush.setShadowLayer(
                (band * .42f * quality).coerceAtLeast(1f),
                band * .22f * d * quality,
                band * .24f * d * quality,
                SoftPalette.shadowDark
            )
            brush.color = SoftPalette.shadowDark
            drawShape()
            brush.setShadowLayer(
                (band * .38f * quality).coerceAtLeast(1f),
                -band * .18f * d * quality,
                -band * .20f * d * quality,
                SoftPalette.shadowLight
            )
            brush.color = SoftPalette.shadowLight
            drawShape()
            // 柔光位图只负责四周的投影/高光，正中永远挖空；中间由 draw() 里的
            // fill 自己画。这样位图内容与 fill 的透明度无关，同尺寸的凸起控件
            // 才能安全共用 Soft.layers 缓存——否则先画到的不透明按钮会把
            // 共享位图的中心烤成实色，后画的半透明按钮复用后看起来就不透明了。
            val clearRect = RectF(rect).apply { inset(1f, 1f) }
            if (clearRect.width() > 0f && clearRect.height() > 0f) {
                val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                }
                if (path == null) {
                    canvas.drawRoundRect(clearRect, (radius - 1f).coerceAtLeast(0f), (radius - 1f).coerceAtLeast(0f), clearPaint)
                } else {
                    val cr = (radius - 1f).coerceAtLeast(0f)
                    val cbr = (bottomRadius - 1f).coerceAtLeast(0f)
                    val clearPath = Path().apply {
                        addRoundRect(
                            clearRect,
                            floatArrayOf(cr, cr, cr, cr, cbr, cbr, cbr, cbr),
                            Path.Direction.CW,
                        )
                    }
                    canvas.drawPath(clearPath, clearPaint)
                }
            }
            return out
        } catch (_: OutOfMemoryError) {
            out.recycle()
            Soft.disableShadowBitmaps()
            return null
        }
    }

    private fun scaleAlpha(color: Int, factor: Float): Int {
        val a = (Color.alpha(color) * factor).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }
}
