// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.ui

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.Series
import com.hgtv.star.phone.PhoneServices
import com.hgtv.star.phone.phoneNav
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.attachSoftPress
import com.hgtv.star.shared.compat.roundCornersCompat
import com.hgtv.star.shared.content.PluginActionSpec
import com.hgtv.star.shared.content.PluginBlockSpec
import com.hgtv.star.shared.nav.Route
import com.hgtv.star.shared.ui.SoftStyle

/**
 * 手机 / 平板端共用的插件声明式区块渲染器。
 *
 * 直接复用 [PhoneCards]、[PhoneStyle]、[PhoneSoft] 视觉规范，保证与原生页面完全统一。
 */
object PhonePageBlockRenderer {

    fun renderBlocks(
        context: Context,
        container: LinearLayout,
        blocks: List<PluginBlockSpec>,
        currentSeriesId: String = "",
        horizontalMarginDp: Int = AppConfig.Ui.Phone.PAD_14_DP,
        onAction: (PluginActionSpec) -> Unit,
    ) {
        container.removeAllViews()
        if (blocks.isEmpty()) return
        val edge = context.dp(horizontalMarginDp)
        val availWidth = (context.resources.displayMetrics.widthPixels - edge * 2)
            .coerceAtLeast(context.dp(AppConfig.Ui.Phone.PluginPage.MIN_GRID_WIDTH_DP))
        blocks.forEach { block ->
            when (block) {
                is PluginBlockSpec.Banner ->
                    container.addView(buildBanner(context, block, onAction), blockLp(context))
                is PluginBlockSpec.Chips ->
                    container.addView(buildChips(context, block, onAction), blockLp(context))
                is PluginBlockSpec.Carousel ->
                    container.addView(buildCarousel(context, block, currentSeriesId, availWidth, onAction), blockLp(context))
                is PluginBlockSpec.Grid ->
                    container.addView(buildGrid(context, block, availWidth, onAction), blockLp(context))
                is PluginBlockSpec.TextCard ->
                    container.addView(buildTextCard(context, block, onAction), blockLp(context))
                is PluginBlockSpec.ActionRow ->
                    container.addView(buildActionRow(context, block, onAction), blockLp(context))
            }
        }
    }

    private fun blockLp(context: Context) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply {
        bottomMargin = context.dp(PhoneDimen.GAP_LG)
    }

    private fun sectionHeader(
        context: Context,
        title: String,
        subtitle: String = "",
        action: PluginActionSpec? = null,
        onAction: (PluginActionSpec) -> Unit,
    ): View? {
        if (title.isBlank() && action == null) return null
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(AppConfig.Ui.Phone.PAD_2_DP), 0, context.dp(PhoneDimen.GAP_SM))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply {
                    text = title
                    setTextColor(PhoneStyle.text)
                    phoneSize(AppConfig.Ui.Phone.TEXT_SUBTITLE_DP)
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                if (subtitle.isNotBlank()) {
                    addView(TextView(context).apply {
                        text = subtitle
                        setTextColor(PhoneStyle.textDim)
                        phoneSize(AppConfig.Ui.Phone.TEXT_CAPTION_DP)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, context.dp(AppConfig.Ui.Phone.PAD_1_DP), 0, 0)
                    })
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (action != null && action.title.isNotBlank()) {
                addView(TextView(context).apply {
                    text = action.title
                    setTextColor(PhoneStyle.accent)
                    phoneSize(AppConfig.Ui.Phone.TEXT_CAPTION_DP)
                    setPadding(context.dp(PhoneDimen.GAP_MD), context.dp(PhoneDimen.GAP_XS), 0, context.dp(PhoneDimen.GAP_XS))
                    setOnClickListener { onAction(action) }
                })
            }
        }
    }

    private fun buildBanner(
        context: Context,
        block: PluginBlockSpec.Banner,
        onAction: (PluginActionSpec) -> Unit,
    ): View {
        val action = block.action
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                context.dp(AppConfig.Ui.Phone.GAP_LG_DP),
                context.dp(AppConfig.Ui.Phone.PAD_10_DP),
                context.dp(AppConfig.Ui.Phone.GAP_LG_DP),
                context.dp(AppConfig.Ui.Phone.PAD_10_DP),
            )
            applySoft(SoftStyle.RAISED, PhoneStyle.surface, PhoneStyle.RADIUS_CARD, PhoneStyle.SOFT_BAND)
            if (action != null) {
                isClickable = true
                isFocusable = true
                attachSoftPress()
                setOnClickListener { onAction(action) }
            }
        }
        if (block.coverUrl.isNotBlank()) {
            val cover = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(PhoneStyle.well)
                roundCornersCompat(this, context.dp(AppConfig.Ui.Phone.RADIUS_SM_DP).toFloat())
            }
            val w = context.dp(AppConfig.Ui.Phone.PluginPage.BANNER_COVER_WIDTH_DP)
            val h = context.dp(AppConfig.Ui.Phone.PluginPage.BANNER_COVER_HEIGHT_DP)
            PhoneServices.artwork(context).load(cover, block.coverUrl, widthPx = w, heightPx = h)
            card.addView(cover, LinearLayout.LayoutParams(w, h).apply { rightMargin = context.dp(AppConfig.Ui.Phone.PAD_10_DP) })
        }
        card.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            if (block.badge.isNotBlank()) {
                addView(TextView(context).apply {
                    text = block.badge
                    setTextColor(PhoneStyle.accent)
                    phoneSize(AppConfig.Ui.Phone.TEXT_MICRO_DP)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, 0, 0, context.dp(AppConfig.Ui.Phone.PAD_2_DP))
                })
            }
            addView(TextView(context).apply {
                text = block.title
                setTextColor(PhoneStyle.text)
                phoneSize(AppConfig.Ui.Phone.TEXT_HEADING_SM_DP)
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            if (block.subtitle.isNotBlank()) {
                addView(TextView(context).apply {
                    text = block.subtitle
                    setTextColor(PhoneStyle.textDim)
                    phoneSize(AppConfig.Ui.Phone.TEXT_CAPTION_DP)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, context.dp(PhoneDimen.GAP_XS), 0, 0)
                })
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return card
    }

    private fun buildChips(
        context: Context,
        block: PluginBlockSpec.Chips,
        onAction: (PluginActionSpec) -> Unit,
    ): View {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        sectionHeader(context, block.title, "", null, onAction)?.let { box.addView(it) }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, context.dp(AppConfig.Ui.Phone.PAD_2_DP), 0, context.dp(AppConfig.Ui.Phone.PAD_2_DP))
        }
        block.chips.forEachIndexed { index, chip ->
            row.addView(TextView(context).apply {
                text = chip.label
                setTextColor(if (chip.selected) PhoneStyle.text else PhoneStyle.textDim)
                phoneSize(AppConfig.Ui.Phone.TEXT_BODY_SM_DP)
                setTypeface(typeface, if (chip.selected) Typeface.BOLD else Typeface.NORMAL)
                setPadding(
                    context.dp(PhoneDimen.GAP_LG),
                    context.dp(AppConfig.Ui.Phone.PAD_5_DP),
                    context.dp(PhoneDimen.GAP_LG),
                    context.dp(AppConfig.Ui.Phone.PAD_5_DP),
                )
                applySoft(
                    style = if (chip.selected) SoftStyle.INSET else SoftStyle.RAISED,
                    fill = if (chip.selected) PhoneStyle.well else PhoneStyle.surface,
                    radiusDp = PhoneStyle.RADIUS_PILL,
                    bandDp = AppConfig.Ui.Phone.SOFT_BAND_COMPACT_DP,
                )
                val chipAction = chip.action
                if (chipAction != null) {
                    attachSoftPress(
                        restFill = { if (chip.selected) PhoneStyle.well else PhoneStyle.surface },
                        pressedFill = { PhoneStyle.well },
                        restStyle = { if (chip.selected) SoftStyle.INSET else SoftStyle.RAISED },
                    )
                    setOnClickListener { onAction(chipAction) }
                }
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (index < block.chips.lastIndex) rightMargin = context.dp(PhoneDimen.GAP_SM)
            })
        }
        box.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipChildren = false
            clipToPadding = false
            addView(row)
        })
        return box
    }

    private fun buildCarousel(
        context: Context,
        block: PluginBlockSpec.Carousel,
        currentSeriesId: String,
        availableWidthPx: Int,
        onAction: (PluginActionSpec) -> Unit,
    ): View {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        sectionHeader(context, block.title, block.subtitle, block.action, onAction)?.let { box.addView(it) }
        val row = PhoneCards.row(
            context = context,
            artwork = PhoneServices.artwork(context),
            items = block.cards,
            currentId = currentSeriesId,
            availableWidthPx = availableWidthPx,
            onOpen = { series -> openSeries(context, series) },
        )
        box.addView(row)
        return box
    }

    private fun buildGrid(
        context: Context,
        block: PluginBlockSpec.Grid,
        availableWidthPx: Int,
        onAction: (PluginActionSpec) -> Unit,
    ): View {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        sectionHeader(context, block.title, "", block.action, onAction)?.let { box.addView(it) }
        val cols = (if (block.columns > 0) block.columns else {
            if (context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) 5 else 3
        }).coerceIn(2, 6)
        val gap = context.dp(PhoneDimen.GAP_MD)
        val cardWidth = ((availableWidthPx - gap * (cols - 1)).coerceAtLeast(context.dp(AppConfig.Ui.Phone.PluginPage.MIN_CARD_WIDTH_DP))) / cols
        val cardWidthDp = (cardWidth / context.resources.displayMetrics.density).toInt().coerceAtLeast(48)
        val artwork = PhoneServices.artwork(context)
        val chunks = block.cards.chunked(cols)
        chunks.forEachIndexed { rowIdx, rowItems ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            rowItems.forEachIndexed { colIdx, series ->
                val card = PhoneCards.card(context, artwork, series, widthDp = cardWidthDp) {
                    openSeries(context, it)
                }
                row.addView(card, LinearLayout.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (colIdx < cols - 1) rightMargin = gap
                })
            }
            box.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (rowIdx < chunks.lastIndex) bottomMargin = context.dp(AppConfig.Ui.Phone.PAD_10_DP)
            })
        }
        return box
    }

    private fun buildTextCard(
        context: Context,
        block: PluginBlockSpec.TextCard,
        onAction: (PluginActionSpec) -> Unit,
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(
            context.dp(AppConfig.Ui.Phone.GAP_LG_DP),
            context.dp(AppConfig.Ui.Phone.PAD_10_DP),
            context.dp(AppConfig.Ui.Phone.GAP_LG_DP),
            context.dp(AppConfig.Ui.Phone.PAD_10_DP),
        )
        applySoft(SoftStyle.RAISED, PhoneStyle.surface, PhoneStyle.RADIUS_CARD, PhoneStyle.SOFT_BAND_COMPACT)
        val action = block.action
        if (action != null) {
            isClickable = true
            isFocusable = true
            attachSoftPress()
            setOnClickListener { onAction(action) }
        }
        if (block.title.isNotBlank() || block.badge.isNotBlank()) {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(context).apply {
                    text = block.title
                    setTextColor(PhoneStyle.text)
                    phoneSize(AppConfig.Ui.Phone.TEXT_BODY_DP)
                    setTypeface(typeface, Typeface.BOLD)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (block.badge.isNotBlank()) {
                    addView(TextView(context).apply {
                        text = block.badge
                        setTextColor(PhoneStyle.accent)
                        phoneSize(AppConfig.Ui.Phone.TEXT_MICRO_DP)
                    })
                }
            })
        }
        if (block.body.isNotBlank()) {
            addView(TextView(context).apply {
                text = block.body
                setTextColor(PhoneStyle.textDim)
                phoneSize(AppConfig.Ui.Phone.TEXT_BODY_SM_DP)
                setLineSpacing(0f, 1.25f)
                if (block.title.isNotBlank()) setPadding(0, context.dp(PhoneDimen.GAP_XS), 0, 0)
            })
        }
    }

    private fun buildActionRow(
        context: Context,
        block: PluginBlockSpec.ActionRow,
        onAction: (PluginActionSpec) -> Unit,
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(
            context.dp(AppConfig.Ui.Phone.GAP_LG_DP),
            context.dp(AppConfig.Ui.Phone.PAD_11_DP),
            context.dp(AppConfig.Ui.Phone.GAP_LG_DP),
            context.dp(AppConfig.Ui.Phone.PAD_11_DP),
        )
        applySoft(SoftStyle.RAISED, PhoneStyle.surface, PhoneStyle.RADIUS_CARD, PhoneStyle.SOFT_BAND_COMPACT)
        val action = block.action
        if (action != null) {
            isClickable = true
            isFocusable = true
            attachSoftPress()
            setOnClickListener { onAction(action) }
        }
        addView(TextView(context).apply {
            text = block.title
            setTextColor(PhoneStyle.text)
            phoneSize(AppConfig.Ui.Phone.TEXT_BODY_DP)
            setTypeface(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (block.value.isNotBlank()) {
            addView(TextView(context).apply {
                text = block.value
                setTextColor(PhoneStyle.textDim)
                phoneSize(AppConfig.Ui.Phone.TEXT_BODY_SM_DP)
                setPadding(context.dp(PhoneDimen.GAP_MD), 0, 0, 0)
            })
        }
        if (block.badge.isNotBlank()) {
            addView(TextView(context).apply {
                text = block.badge
                setTextColor(PhoneStyle.accent)
                phoneSize(AppConfig.Ui.Phone.TEXT_MICRO_DP)
                setPadding(context.dp(PhoneDimen.GAP_SM), 0, 0, 0)
            })
        }
    }

    private fun openSeries(context: Context, series: Series) {
        context.phoneNav().open(Route.Detail(series.id, series.title, series.platformId))
    }
}
