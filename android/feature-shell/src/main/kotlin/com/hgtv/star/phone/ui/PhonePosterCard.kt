// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.ui

import com.hgtv.star.shared.ui.UiText
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.Series
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.restyleSoft
import com.hgtv.star.shared.data.ArtworkLoader
import com.hgtv.star.shared.ui.PosterCardMaterial
import com.hgtv.star.shared.ui.PosterCardView
import com.hgtv.star.shared.ui.SoftStyle
import com.hgtv.star.shell.ShellConfigStore

/**
 * 手机端统一海报卡：网格页与详情页 / 播放页的横排相关剧集共用。
 *
 * 结构、角标与文案规则来自 [PosterCardView]；这里只提供手机的字号、柔光、
 * 封面加载和点击回调。横排与网格因此不会再有「一个 7:10、一个 3:4」这种分叉。
 */
open class PhonePosterCard(
    context: Context,
    private val cardWidth: Int,
    private val artwork: ArtworkLoader,
    private val onOpen: ((Series) -> Unit)? = null,
    onLongPress: ((Series) -> Unit)? = null,
) : PosterCardView(context, phonePosterConfig(context, cardWidth)) {

    private val scale = phonePosterScale(context, cardWidth)
    private val coverHeight = phonePosterPosterHeight(context, cardWidth)
    private val cardSpec = ShellConfigStore.get(context).cardSpec()

    /** 供列表组装 [PosterCardContent] 时决定是否显示第二行标签。 */
    val showTags: Boolean get() = cardSpec.showTags
    private val selectionMark = TextView(context).apply {
        gravity = Gravity.CENTER
        phoneSize(PosterCardMaterial.BADGE_TEXT * scale * PHONE_BADGE_TEXT_SCALE)
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.WHITE)
        includeFontPadding = false
        visibility = GONE
    }

    /** 卡片复用后由列表在每次绑定时更新；为空时长按继续交给父容器处理。 */
    var onLongPress: ((Series) -> Unit)? = onLongPress

    /**
     * 长按处理器的**现取**入口。
     *
     * 只在绑定时抄一份不够：页面可能在列表已经铺好之后才挂 `feed.onLongPress`
     * （缓存先出、回调后设），那批卡片的字段会一直是 null，长按就成了「没反应」。
     * 有这个东西之后，长按触发的那一刻才去问宿主要处理器，时序问题不再存在。
     */
    var longPressResolver: (() -> ((Series) -> Unit)?)? = null

    init {
        isClickable = true
        isFocusable = true
        setPadding(0, 0, 0, 0)
        applySoft(
            style = SoftStyle.RAISED,
            fill = PhoneStyle.surface,
            radiusDp = cardSpec.cornerRadiusDp.toFloat(),
            bottomRadiusDp = cardSpec.cornerRadiusDp.toFloat(),
            bandDp = PHONE_SOFT_BAND.toFloat(),
            depth = PosterCardMaterial.CARD_DEPTH,
            heavy = true,
        )
        title.phoneSize(PosterCardMaterial.TITLE_TEXT * scale * PHONE_TITLE_TEXT_SCALE)
        title.setTextColor(PhoneStyle.text)
        title.setTypeface(title.typeface, Typeface.BOLD)
        title.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setBottomContentHorizontalPadding(context.dp(AppConfig.Ui.Phone.PAD_2_DP))

        status.phoneSize(PosterCardMaterial.META_TEXT * scale)
        status.setTextColor(PhoneStyle.textDim)
        tagLine.phoneSize(PosterCardMaterial.META_TEXT * scale)
        tagLine.setTextColor(PhoneStyle.textDim)

        val posterWidth = (cardWidth - context.dp(PHONE_SOFT_BAND) * 2).coerceAtLeast(1)
        val badgeMaxWidth = ((posterWidth - context.dp(AppConfig.Ui.Phone.PAD_1_DP)) / 2).coerceAtLeast(1)
        listOf(badge, season, corner, heat).forEach { view ->
            view.phoneSize(PosterCardMaterial.BADGE_TEXT * scale * PHONE_BADGE_TEXT_SCALE)
            view.setTextColor(PhoneStyle.playerText)
            view.maxWidth = badgeMaxWidth
            view.setSingleLine(true)
            view.ellipsize = TextUtils.TruncateAt.END
        }

        setOnClickListener {
            val handler = onOpen ?: return@setOnClickListener
            series?.let(handler)
        }
        setOnLongClickListener {
            // **始终返回 true**：长按一旦被识别就该被吃掉。
            // 之前 handler 为空时返回 false，View 会把这次长按当成「没消费」，
            // 抬手时再走一遍 click —— 用户看到的就是「长按松手跳去了详情页」。
            val item = series
            // 现取优先：宿主的回调可能比这次绑定晚设置。
            val handler = longPressResolver?.invoke() ?: onLongPress
            if (item == null || handler == null) {
                android.util.Log.i(
                    "HGTV-CARD",
                    "long press ignored: item=${item?.id} handler=${handler != null} " +
                        "resolver=${longPressResolver != null}",
                )
                return@setOnLongClickListener true
            }
            android.util.Log.i("HGTV-CARD", "long press ${item.id}")
            handler(item)
            true
        }
    }

    override fun loadCover(image: ImageView, url: String) {
        artwork.load(image, url, widthPx = cardWidth, heightPx = coverHeight)
    }

    /** 批量选择模式：显示勾选圆点，选中项填充主题色。 */
    fun setBatchSelection(visible: Boolean, selected: Boolean) {
        if (!visible) {
            if (selectionMark.parent === poster) poster.removeView(selectionMark)
            selectionMark.visibility = View.GONE
            return
        }
        if (selectionMark.parent == null) {
            val sizeDp = (12f * scale).coerceIn(11f, 16f)
            val size = context.dp(sizeDp)
            val inset = context.dp(AppConfig.Ui.Phone.PAD_3_DP)
            selectionMark.applySoft(
                style = SoftStyle.RAISED,
                fill = PhoneStyle.surfaceHigh,
                radiusDp = sizeDp / 2f,
                bandDp = 1.5f,
            )
            poster.addView(selectionMark, FrameLayout.LayoutParams(
                size, size, Gravity.TOP or Gravity.END
            ).apply {
                topMargin = inset
                rightMargin = inset
            })
        }
        selectionMark.visibility = View.VISIBLE
        selectionMark.text = if (selected) "✓" else ""
        selectionMark.setTextColor(if (selected) PhoneStyle.onAccent else Color.WHITE)
        selectionMark.restyleSoft(
            style = if (selected) SoftStyle.INSET else SoftStyle.RAISED,
            fill = if (selected) PhoneStyle.accent else PhoneStyle.overlayPressed,
        )
        selectionMark.contentDescription = if (selected) UiText.get(com.hgtv.star.shared.R.string.ui_0083) else UiText.get(com.hgtv.star.shared.R.string.ui_0137)
    }
}

private fun phonePosterScale(context: Context, cardWidth: Int): Float =
    (cardWidth.toFloat() / context.dp(AppConfig.Ui.Phone.POSTER_REF_WIDTH_DP)).coerceIn(.85f, 1.45f)

/**
 * 手机端海报卡的内缩（dp）。
 *
 * * [PHONE_POSTER_INSET] 海报井内衬：**0**，封面直接占满卡片；
 * * [PHONE_SOFT_BAND] 柔光带：**2**。两列贴合时它是唯一的分界——卡片之间共 12px
 *   （各 6px），再小就分不出边界了。
 */
private const val PHONE_POSTER_INSET = com.hgtv.star.core.AppConfig.Ui.Phone.POSTER_INSET_DP
private const val PHONE_SOFT_BAND = com.hgtv.star.core.AppConfig.Ui.Phone.POSTER_SOFT_BAND_DP
private const val PHONE_BADGE_TEXT_SCALE =
    com.hgtv.star.core.AppConfig.Ui.Phone.POSTER_BADGE_TEXT_SCALE
private const val PHONE_TITLE_TEXT_SCALE =
    com.hgtv.star.core.AppConfig.Ui.Phone.POSTER_TITLE_TEXT_SCALE
private const val PHONE_CARD_BOTTOM_RADIUS =
    com.hgtv.star.core.AppConfig.Ui.Phone.RADIUS_CARD_DP

private fun phonePosterPosterHeight(context: Context, cardWidth: Int): Int {
    // 与电视端同一条：卡宽先扣掉两侧柔光带与海报井内衬，再按配置的比例求高。
    val band = context.dp(PHONE_SOFT_BAND)
    val inset = context.dp(PHONE_POSTER_INSET)
    val posterWidth = (cardWidth - band * 2 - inset * 2).coerceAtLeast(1)
    val aspect = ShellConfigStore.get(context).cardSpec().posterAspect
    return (posterWidth / aspect).toInt()
}

private fun phonePosterConfig(context: Context, cardWidth: Int): PosterCardView.Config {
    val scale = phonePosterScale(context, cardWidth)
    val spec = ShellConfigStore.get(context).cardSpec()
    val config = PosterCardMaterial.config(
        px = { value -> context.dp(value) },
        posterHeight = phonePosterPosterHeight(context, cardWidth),
        textScale = scale,
        rankTopColor = PhoneStyle.tips,
        progressTrackColor = PhoneStyle.wellDeep,
        progressFillColor = PhoneStyle.accent,
        badgePaddingScale = PHONE_BADGE_TEXT_SCALE,
        badgeMarginDp = 3,
        cardRadiusDp = spec.cornerRadiusDp,
        posterRadiusDp = (spec.cornerRadiusDp - 3).coerceAtLeast(4),
        titleLines = spec.titleLines,
        posterInsetDp = PHONE_POSTER_INSET,
    )
    // 手机卡没有额外上边距；标题/元信息只保留 2dp 呼吸位，让同一列多显示内容。
    return config.copy(
        posterTopMargin = 0,
        titlePadding = config.titlePadding.copy(top = context.dp(PhoneDimen.GAP_XS)),
        metaPadding = config.metaPadding.copy(
            top = context.dp(AppConfig.Ui.Phone.PAD_2_DP),
            bottom = context.dp(AppConfig.Ui.Phone.PAD_2_DP),
        ),
    )
}
