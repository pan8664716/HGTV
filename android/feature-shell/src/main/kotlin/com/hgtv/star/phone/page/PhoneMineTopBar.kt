// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.page

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.hgtv.star.core.AppConfig
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneGlyph
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.attachSoftPress
import com.hgtv.star.shared.ui.SoftStyle
import com.hgtv.star.shared.compat.clipToCircleCompat
import com.hgtv.star.phone.device.DeviceLinkSuccess
import com.hgtv.star.phone.ui.PhoneType

/**
 * P2-03：从 [PhoneMinePage] 拆出的顶部账号栏。
 *
 * 头像 + 昵称 + 设备互联入口三件套；宿主通过 [update] / [setDeviceLink]
 * 推送状态，内部自己判断头像是否需要重新加载。
 */
internal class PhoneMineTopBar(context: Context) : LinearLayout(context) {
    private val compact = context.resources.configuration.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    private val avatarSizePx = context.dp(if (compact) 22 else 26)
    private val avatarImage = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        clipToCircleCompat(this)
    }
    private val avatar = FrameLayout(context).apply {
        applySoft(
            SoftStyle.RAISED,
            PhoneStyle.surfaceHigh,
            (if (compact) 22f else 26f) / 2f,
            PhoneStyle.SOFT_BAND_COMPACT,
        )
        addView(avatarImage, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        contentDescription = UiText.get(com.hgtv.star.shared.R.string.ui_0232)
    }
    private val name = TextView(context).apply {
        text = UiText.get(com.hgtv.star.shared.R.string.ui_0135)
        setTextColor(PhoneStyle.text)
        phoneSize(PhoneType.subtitle(compact))
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val linkGlyph = PhoneGlyph(context, PhoneGlyph.Kind.DEVICE_LINK).apply {
        tint = PhoneStyle.text
        contentDescription = "设备互联"
    }
    private val deviceLink = LinearLayout(context).apply {
        val sizeDp = if (compact) 22f else 26f
        gravity = Gravity.CENTER
        contentDescription = "设备互联"
        applySoft(
            style = SoftStyle.RAISED,
            fill = PhoneStyle.surface,
            radiusDp = sizeDp / 2f,
            bandDp = PhoneStyle.SOFT_BAND_COMPACT,
        )
        attachSoftPress()
        addView(linkGlyph, LinearLayout.LayoutParams(
            context.dp(if (compact) AppConfig.Ui.Phone.Account.LINK_ICON_COMPACT_DP else AppConfig.Ui.Phone.Account.LINK_ICON_DP),
            context.dp(if (compact) AppConfig.Ui.Phone.Account.LINK_ICON_COMPACT_DP else AppConfig.Ui.Phone.Account.LINK_ICON_DP),
        ))
        setOnClickListener { com.hgtv.star.phone.device.PhoneDeviceLinkActivity.open(context) }
    }

    init {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        addView(avatar, LinearLayout.LayoutParams(avatarSizePx, avatarSizePx))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(PhoneDimen.GAP_MD), 0, 0, 0)
            addView(name, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val linkSize = context.dp(if (compact) AppConfig.Ui.Phone.Account.LINK_BOX_COMPACT_DP else AppConfig.Ui.Phone.Account.LINK_BOX_DP)
        addView(deviceLink, LinearLayout.LayoutParams(linkSize, linkSize).apply {
            leftMargin = context.dp(PhoneDimen.GAP_SM)
        })
        contentDescription = UiText.get(com.hgtv.star.shared.R.string.ui_0233)
    }

    /** 头像尺寸（像素），给 ArtworkLoader 传宽高。 */
    val avatarSize: Int get() = avatarSizePx

    var onOpenAccount: (() -> Unit)? = null

    /** 整个账号栏点击入口；来源不支持账号时宿主可传 null 走 Toast。 */
    fun setAccountClick(handler: (() -> Unit)?) {
        setOnClickListener { handler?.invoke() }
    }

    /** 推送昵称与登录态描述；头像由 [setAvatarUrl] 单独管理（避免重复下载）。 */
    fun update(signedIn: Boolean, nickname: String?, sourceSupported: Boolean) {
        name.text = when {
            !signedIn -> "未登录"
            !nickname.isNullOrBlank() -> nickname.orEmpty()
            else -> "已登录"
        }
        contentDescription = when {
            signedIn -> "账号${nickname.orEmpty()}"
            !sourceSupported -> "当前内容源不支持账号"
            else -> "未登录，点击登录"
        }
    }

    /** 推送头像 URL；空串清空，非空时去重后由回调方触发加载。 */
    fun setAvatarUrl(url: String, load: (ImageView, String, Int, Int) -> Unit) {
        if (url == lastAvatarUrl) return
        lastAvatarUrl = url
        if (url.isBlank()) {
            avatarImage.setImageDrawable(null)
        } else {
            load(avatarImage, url, avatarSizePx, avatarSizePx)
        }
    }

    /** 推送设备互联连接态。 */
    fun setDeviceLink(connected: Boolean, tvName: String?) {
        deviceLink.visibility = View.VISIBLE
        linkGlyph.tint = if (connected) DeviceLinkSuccess else PhoneStyle.text
        deviceLink.contentDescription = if (connected) {
            "设备互联，已连接：${tvName.orEmpty()}"
        } else {
            "设备互联，未连接"
        }
    }

    private var lastAvatarUrl: String = ""
}
