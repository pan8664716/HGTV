// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.shared.ui.UiText
import android.content.Intent
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.hgtv.star.core.AccountCredentials
import com.hgtv.star.core.AppConfig
import com.hgtv.star.phone.ui.PhoneControls
import com.hgtv.star.phone.ui.PhoneDialog
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.applyWell
import com.hgtv.star.phone.ui.PhoneSoft.attachSoftPress
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneTopBar
import com.hgtv.star.phone.ui.PhoneType
import com.hgtv.star.phone.ui.applyPhoneNavigationBar
import com.hgtv.star.phone.ui.bindPhoneInsets
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneBottomInsetPx
import com.hgtv.star.phone.ui.phoneEdgeToEdge
import com.hgtv.star.phone.ui.phoneNavigationBarUsesLightIcons
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.phone.page.PhoneMinePage
import com.hgtv.star.shared.account.AccountLogin
import com.hgtv.star.shared.compat.setSystemBarColorsCompat
import com.hgtv.star.shared.data.account
import com.hgtv.star.shared.data.accountCache
import com.hgtv.star.shared.data.clearAccount
import com.hgtv.star.shared.data.registrationCookies
import com.hgtv.star.shared.data.saveAccount
import com.hgtv.star.shared.ui.SoftStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PhoneAccountActivity : PhoneActivity() {

    internal companion object {
        const val LOGIN_QR = 0
        const val LOGIN_PHONE = 1
        const val LOGIN_IMPORT = 2
        const val STATE_LOGIN_MODE = "phone_account_login_mode"
        const val STATE_TYPED_PHONE = "phone_account_typed_phone"
        const val STATE_TYPED_CODE = "phone_account_typed_code"
        const val STATE_TYPED_IMPORT = "phone_account_typed_import"
        const val STATE_REGION = "phone_account_region"
        val LOGIN_LABELS = listOf("扫码登录", "手机登录", "导入参数")
    }

    internal lateinit var root: LinearLayout
    internal lateinit var body: LinearLayout
    private lateinit var outer: LinearLayout
    private lateinit var topBar: PhoneTopBar
    private var topBarSignedIn: Boolean? = null
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal var landscape = false
    internal var loginMode = LOGIN_QR

    internal var loginSession: com.hgtv.star.content.api.LoginSession? = null
    internal var loginMethod: com.hgtv.star.content.api.LoginMethod? = null
    internal var qrTimer: Runnable? = null
    internal var qrClosed = false
    internal var qrRefresh: (() -> Unit)? = null
    internal var qrPollNow: (() -> Unit)? = null

    internal var pendingPhone = ""
    internal var pendingCode = ""
    /** 表单里正在输入、还没提交的内容；转屏后原样带回。 */
    internal var typedPhone = ""
    internal var typedCode = ""
    internal var typedImport = ""
    internal var regionIndex = com.hgtv.star.core.PhoneRegion.DEFAULT
    internal var regionDialog: PhoneDialog? = null
    internal var cooldownUntil = 0L
    internal var cooldownTick: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PhoneStyle.ensure(this)
        phoneEdgeToEdge()
        applyPhoneNavigationBar(phoneNavigationBarUsesLightIcons())
        landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        loginMode = savedInstanceState?.getInt(STATE_LOGIN_MODE, LOGIN_QR)
            ?.takeIf { it in LOGIN_LABELS.indices } ?: LOGIN_QR
        typedPhone = savedInstanceState?.getString(STATE_TYPED_PHONE).orEmpty()
        typedCode = savedInstanceState?.getString(STATE_TYPED_CODE).orEmpty()
        typedImport = savedInstanceState?.getString(STATE_TYPED_IMPORT).orEmpty()
        regionIndex = com.hgtv.star.core.PhoneRegion.clamp(
            savedInstanceState?.getInt(STATE_REGION, com.hgtv.star.core.PhoneRegion.DEFAULT)
                ?: com.hgtv.star.core.PhoneRegion.DEFAULT
        )
        buildUi()
        scope.launch {
            PhoneServices.awaitLibrary(this@PhoneAccountActivity)
            render()
        }
    }


    private fun buildUi() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setBackgroundColor(PhoneStyle.background)
        }

        topBar = PhoneTopBar(this).apply {
            hideAction()
        }
        root.addView(topBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val insetH = dp(PhoneDimen.pageInset(landscape))
        outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            if (landscape) {
                gravity = Gravity.CENTER
                setPadding(insetH, dp(PhoneDimen.GAP_XS), insetH, dp(PhoneDimen.GAP_MD) + phoneBottomInsetPx())
            } else {
                setPadding(insetH, dp(PhoneDimen.GAP_SM), insetH, phoneBottomInsetPx() + dp(PhoneDimen.GAP_XL))
            }
        }
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            if (landscape) {
                setPadding(dp(PhoneDimen.GAP_LG), dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_LG), dp(PhoneDimen.GAP_MD))
                applySoft(SoftStyle.RAISED, PhoneStyle.surfaceHigh, PhoneStyle.RADIUS_CARD, PhoneStyle.SOFT_BAND)
            }
        }
        if (landscape) {
            outer.addView(body, LinearLayout.LayoutParams(
                landscapeCardWidth(), ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        } else {
            outer.addView(body, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        val contentHost = ScrollView(this).apply {
            isFillViewport = landscape
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(outer, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        root.addView(contentHost, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        setContentView(root)
        root.bindPhoneInsets { bottom -> applyBottomInset(bottom) }
        if (landscape) applyLandscapeImmersive()
    }

    private fun applyBottomInset(bottomInsetPx: Int) {
        val insetH = dp(PhoneDimen.pageInset(landscape))
        if (landscape) {
            outer.setPadding(insetH, dp(PhoneDimen.GAP_XS), insetH, dp(PhoneDimen.GAP_MD) + bottomInsetPx)
        } else {
            outer.setPadding(insetH, dp(PhoneDimen.GAP_SM), insetH, dp(PhoneDimen.GAP_XL) + bottomInsetPx)
        }
    }

    internal fun render() {
        stopQr()
        body.removeAllViews()
        val lib = PhoneServices.library(this)
        val account = runCatching { lib.account() }.getOrNull()
        val signedIn = account?.configured == true || com.hgtv.star.shared.session.SessionGateway.isSignedIn()
        updateTopBar(signedIn)
        if (signedIn) {
            renderSignedIn()
        } else {
            renderSignedOutTab()
        }
    }

    private fun updateTopBar(signedIn: Boolean) {
        if (topBarSignedIn != signedIn) {
            topBarSignedIn = signedIn
            if (signedIn) {
                topBar.setTitle(UiText.get(com.hgtv.star.shared.R.string.ui_0230))
            } else {
                topBar.setTabs(
                    labels = LOGIN_LABELS,
                    selected = loginMode,
                    descriptions = LOGIN_LABELS,
                    activeSuffix = UiText.get(com.hgtv.star.shared.R.string.ui_0283),
                ) { index ->
                    selectLoginMode(index)
                }
            }
        } else if (!signedIn) {
            topBar.applyTabSelection(loginMode)
        }
    }

    internal fun selectLoginMode(mode: Int) {
        val target = mode.coerceIn(LOGIN_LABELS.indices)
        if (target == loginMode) return
        loginMode = target
        topBar.applyTabSelection(loginMode)
        renderSignedOutTab()
    }

    private fun renderSignedOutTab() {
        when (loginMode) {
            LOGIN_PHONE -> renderPhoneLogin()
            LOGIN_IMPORT -> renderImport()
            else -> renderQr()
        }
    }


    private fun renderSignedIn() {
        val lib = PhoneServices.library(this)
        val cached = PhoneAccountSync.data ?: runCatching { lib.accountCache() }.getOrNull()?.data
        val profile = cached?.profile
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(PhoneDimen.GAP_XL), dp(PhoneDimen.GAP_XL), dp(PhoneDimen.GAP_XL), dp(PhoneDimen.GAP_XL))
            applySoft(SoftStyle.RAISED, PhoneStyle.surface, PhoneStyle.RADIUS_CARD, PhoneStyle.SOFT_BAND)
        }
        val avatarSize = dp(AppConfig.Ui.Phone.Account.PROFILE_AVATAR_SIZE_DP)
        val avatar = FrameLayout(this).apply {
            applySoft(SoftStyle.RAISED, PhoneStyle.surfaceHigh, AppConfig.Ui.Phone.Account.PROFILE_AVATAR_RADIUS_DP, 4f)
        }
        val avatarImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            com.hgtv.star.shared.compat.clipToCircleCompat(this)
        }
        avatar.addView(avatarImage, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        val avatarUrl = profile?.avatar.orEmpty()
        if (avatarUrl.isNotBlank()) {
            PhoneServices.artwork(this).load(
                avatarImage,
                avatarUrl,
                widthPx = avatarSize,
                heightPx = avatarSize,
            )
        }
        card.addView(avatar, LinearLayout.LayoutParams(avatarSize, avatarSize))

        val names = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(AppConfig.Ui.Phone.PAD_14_DP), 0, 0, 0)
        }
        names.addView(TextView(this).apply {
            text = profile?.nickname?.takeIf { it.isNotBlank() } ?: UiText.get(com.hgtv.star.shared.R.string.ui_0080)
            setTextColor(PhoneStyle.text)
            phoneSize(AppConfig.Ui.Phone.TEXT_TITLE_DP)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val sub = buildList {
            if (!profile?.displayId.isNullOrBlank()) add(profile?.displayId.orEmpty())
            profile?.fans?.let { add("粉丝 $it") }
            profile?.follows?.let { add("关注 $it") }
        }.joinToString(" · ")
        names.addView(TextView(this).apply {
            text = sub.ifBlank { UiText.get(com.hgtv.star.shared.R.string.ui_0187) }
            setTextColor(PhoneStyle.textFaint)
            phoneSize(AppConfig.Ui.Phone.TEXT_CAPTION_DP)
            setPadding(0, dp(PhoneDimen.GAP_XS), 0, 0)
        })
        if (!profile?.signature.isNullOrBlank()) {
            names.addView(TextView(this).apply {
                text = profile?.signature
                setTextColor(PhoneStyle.textDim)
                phoneSize(AppConfig.Ui.Phone.TEXT_CAPTION_DP)
                maxLines = 2
                setPadding(0, dp(PhoneDimen.GAP_XS), 0, 0)
            })
        }
        card.addView(names, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        body.addView(card)

        body.addView(note(
            if (cached == null) "正在读取账号数据…" else "收藏 ${cached.favorites.size} · 历史 ${cached.history.size} · 点赞 ${cached.likes.size}"
        ), blockTop())
        body.addView(secondaryButton("退出登录") { confirmSignOut() }, blockTop())
    }

    private fun confirmSignOut() {
        PhoneDialog(this, UiText.get(com.hgtv.star.shared.R.string.ui_0249))
            .message(UiText.get(com.hgtv.star.shared.R.string.ui_0248))
            .button(UiText.get(com.hgtv.star.shared.R.string.ui_0046))
            .button(UiText.get(com.hgtv.star.shared.R.string.ui_0247), danger = true) {
                com.hgtv.star.shared.data.SessionBootstrap.onLogout()
                val lib = PhoneServices.library(this)
                runCatching { lib.clearAccount() }
                com.hgtv.star.shared.session.SessionGateway.clearCredentials()
                PhoneAccountSync.clear()
                PhoneIdentity.apply(this, lib)
                render()
            }
            .show()
    }



    private fun renderImport() {
        stopQr()
        body.removeAllViews()
        if (landscape) {
            body.addView(loginTitle("导入账号参数", "粘贴官方 App 的 cookieStore.xml，或一个 sessionid"))
        }
        body.addView(note(
            "参数只保存在本机，不会上传到任何服务器。导入后会先验证登录态，验证失败不会覆盖当前账号。"
        ))
        val input = EditText(this).apply {
            hint = UiText.get(com.hgtv.star.shared.R.string.ui_0205)
            setHintTextColor(PhoneStyle.textFaint)
            setTextColor(PhoneStyle.text)
            phoneSize(PhoneType.body(landscape))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            maxLines = 8
            setPadding(dp(PhoneDimen.GAP_LG), dp(PhoneDimen.GAP_LG), dp(PhoneDimen.GAP_LG), dp(PhoneDimen.GAP_LG))
            applyWell(PhoneStyle.well, PhoneStyle.RADIUS_CARD, PhoneStyle.SOFT_BAND)
        }
        if (typedImport.isNotEmpty()) {
            input.setText(typedImport)
            input.setSelection(typedImport.length)
        }
        input.keepTyped { typedImport = it }
        body.addView(input, blockTop())
        body.addView(primaryButton("导入账号参数") {
            importText(input.text?.toString().orEmpty())
        }, blockTop())
    }

    private fun importText(text: String) {
        if (text.isBlank()) return
        toast(UiText.get(com.hgtv.star.shared.R.string.ui_0161))
        scope.launch {
            val lib = PhoneServices.library(this@PhoneAccountActivity)
            val result = withContext(Dispatchers.IO) {
                runCatching { AccountLogin.importText(text, lib) }
            }
            result.onSuccess { credentials ->
                lib.saveAccount(credentials)
                PhoneIdentity.apply(this@PhoneAccountActivity, lib)
                com.hgtv.star.shared.data.AppRuntime
                    .accountController(this@PhoneAccountActivity)
                    .bindCredentials()
                com.hgtv.star.shared.data.SessionBootstrap.onAppStart(force = true)
                toast(UiText.get(com.hgtv.star.shared.R.string.ui_0231))
                PhoneMinePage.requestHistoryOnNextShow()
                finish()
            }.onFailure { failure ->
                toast(failure.message.orEmpty().ifBlank { UiText.get(com.hgtv.star.shared.R.string.ui_0066) })
            }
        }
    }


    internal fun finishLogin(credentials: AccountCredentials, how: String) {
        scope.launch {
            val lib = PhoneServices.library(this@PhoneAccountActivity)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val prepared=com.hgtv.star.shared.data.DeviceRegistration.prepareLogin(
                        lib,credentials,
                    )
                    val problem=AccountLogin.verify(prepared)
                    if(problem!=null) throw IllegalStateException(problem)
                    prepared
                }
            }
            val problem = result.exceptionOrNull()?.message
            if (problem != null) {
                toast(problem)
                render()
                return@launch
            }
            val prepared=result.getOrThrow()
            lib.saveAccount(prepared)
            PhoneIdentity.apply(this@PhoneAccountActivity, lib)
            com.hgtv.star.shared.data.AppRuntime
                .accountController(this@PhoneAccountActivity)
                .bindCredentials()
            com.hgtv.star.shared.data.SessionBootstrap.onAppStart(force = true)
            toast(UiText.get(com.hgtv.star.shared.R.string.ui_0011, how))
            PhoneMinePage.requestHistoryOnNextShow()
            finish()
        }
    }


    internal fun field(
        label: String,
        hintText: String,
        type: Int,
        maxLength: Int,
        leading: View? = null,
        trailing: View? = null,
    ): LinearLayout {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(TextView(this).apply {
            text = label
            setTextColor(PhoneStyle.textDim)
            phoneSize(PhoneType.micro(landscape))
            setPadding(
                dp(PhoneDimen.GAP_XS),
                0,
                0,
                dp(if (landscape) AppConfig.Ui.Phone.PAD_2_DP else PhoneDimen.GAP_SM),
            )
        })
        val input = EditText(this).apply {
            hint = hintText
            setHintTextColor(PhoneStyle.textFaint)
            setTextColor(PhoneStyle.text)
            phoneSize(PhoneType.body(landscape))
            setSingleLine()
            background = null
            inputType = type
            filters = arrayOf(android.text.InputFilter.LengthFilter(maxLength))
            setPadding(dp(AppConfig.Ui.Phone.PAD_14_DP), 0, dp(AppConfig.Ui.Phone.PAD_14_DP), 0)
        }
        val box = FrameLayout(this).apply {
            applyWell(PhoneStyle.well, PhoneStyle.RADIUS_PILL, PhoneStyle.SOFT_BAND)
        }
        val leadingWidth = if (leading == null) 0 else 62
        val trailingWidth = if (trailing == null) 0 else 62
        val leftInset = if (leading == null) 6 else 6 + leadingWidth + 2 + 1 + 8
        val rightInset = if (trailing == null) 6 else 6 + trailingWidth + 2 + 1 + 8
        if (leading != null) {
            box.addView(leading, FrameLayout.LayoutParams(
                dp(leadingWidth), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START
            ).apply { leftMargin = dp(PhoneDimen.GAP_SM) })
            box.addView(View(this).apply { setBackgroundColor(PhoneStyle.separator) },
                FrameLayout.LayoutParams(
                    dp(AppConfig.Ui.Phone.PAD_1_DP),
                    dp(AppConfig.Ui.Phone.Account.FIELD_DIVIDER_HEIGHT_DP),
                    Gravity.CENTER_VERTICAL,
                ).apply {
                    leftMargin = dp(6 + leadingWidth + 2)
                })
        }
        if (trailing != null) {
            box.addView(View(this).apply { setBackgroundColor(PhoneStyle.separator) },
                FrameLayout.LayoutParams(
                    dp(AppConfig.Ui.Phone.PAD_1_DP),
                    dp(AppConfig.Ui.Phone.Account.FIELD_DIVIDER_HEIGHT_DP),
                    Gravity.CENTER_VERTICAL or Gravity.END,
                ).apply {
                    rightMargin = dp(6 + trailingWidth + 2)
                })
            box.addView(trailing, FrameLayout.LayoutParams(
                dp(trailingWidth), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END
            ).apply { rightMargin = dp(PhoneDimen.GAP_SM) })
        }
        input.setPadding(dp(PhoneDimen.GAP_SM), 0, dp(AppConfig.Ui.Phone.PAD_14_DP), 0)
        box.addView(input, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ).apply {
            leftMargin = dp(leftInset)
            rightMargin = dp(rightInset)
        })
        column.addView(box, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(PhoneDimen.rowHeight(landscape))
        ))
        column.tag = input
        return column
    }

    internal val LinearLayout.input: EditText get() = tag as EditText

    internal fun primaryButton(text: String, onClick: () -> Unit): TextView =
        PhoneControls.pillButton(this, text, landscape, primary = true, onClick = onClick)

    internal fun secondaryButton(text: String, onClick: () -> Unit): TextView =
        PhoneControls.pillButton(this, text, landscape, primary = false, onClick = onClick)

    internal fun regionButton(dial: String): TextView =
        TextView(this).apply {
            text = "$dial ▾"
            setTextColor(PhoneStyle.text)
            phoneSize(PhoneType.body(landscape))
            gravity = Gravity.CENTER
            setPadding(dp(PhoneDimen.GAP_SM), dp(PhoneDimen.GAP_XS), dp(PhoneDimen.GAP_SM), dp(PhoneDimen.GAP_XS))
            applySoft(SoftStyle.RAISED, PhoneStyle.surfaceHigh, PhoneStyle.RADIUS_CHIP, PhoneStyle.SOFT_BAND_COMPACT)
            attachSoftPress(restFill = { PhoneStyle.surfaceHigh })
            isClickable = true
        }

    internal fun note(text: String): TextView =
        PhoneControls.hintText(this, text, landscape)

    internal fun blockTop() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(if (landscape) PhoneDimen.GAP_SM else PhoneDimen.GAP_LG) }

    internal fun loginTitle(heading: String, subtitle: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@PhoneAccountActivity).apply {
                text = heading
                setTextColor(PhoneStyle.text)
                phoneSize(PhoneType.title(landscape))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            addView(TextView(this@PhoneAccountActivity).apply {
                text = subtitle
                setTextColor(PhoneStyle.textDim)
                phoneSize(PhoneType.caption(landscape))
                setPadding(0, dp(PhoneDimen.GAP_XS), 0, 0)
            })
        }

    internal fun landscapeCardWidth(): Int {
        val available = (resources.displayMetrics.widthPixels - dp(AppConfig.Ui.Phone.Account.LANDSCAPE_MARGIN_DP))
            .coerceAtLeast(dp(AppConfig.Ui.Phone.Account.LANDSCAPE_MIN_AVAILABLE_DP))
        return minOf(dp(AppConfig.Ui.Phone.Account.LANDSCAPE_CARD_WIDTH_DP), (available * .64f).toInt())
            .coerceAtLeast(minOf(dp(AppConfig.Ui.Phone.Account.LANDSCAPE_MIN_CARD_DP), available))
    }

    internal fun toast(text: String) {
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    private fun applyLandscapeImmersive() {
        if (!landscape) return
        applyPhoneNavigationBar(false)
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            setSystemBarColorsCompat(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            )
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { controller ->
                controller.hide(
                    android.view.WindowInsets.Type.statusBars() or
                        android.view.WindowInsets.Type.navigationBars()
                )
                controller.systemBarsBehavior =
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        window.decorView.post {
            if (!landscape || isFinishing || isDestroyed) return@post
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                window.insetsController?.hide(
                    android.view.WindowInsets.Type.statusBars() or
                        android.view.WindowInsets.Type.navigationBars()
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (landscape) applyLandscapeImmersive()
        qrPollNow?.invoke()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && landscape) applyLandscapeImmersive()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_LOGIN_MODE, loginMode)
        outState.putString(STATE_TYPED_PHONE, typedPhone)
        outState.putString(STATE_TYPED_CODE, typedCode)
        outState.putString(STATE_TYPED_IMPORT, typedImport)
        outState.putInt(STATE_REGION, regionIndex)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        super.onPause()
        // 扫码确认通常发生在切到官方 App 之后：后台继续轮询，回到前台再立即补查一次。
        cooldownTick?.let { root.removeCallbacks(it) }
    }

    override fun onDestroy() {
        stopQr()
        cooldownTick?.let { root.removeCallbacks(it) }
        scope.cancel()
        super.onDestroy()
    }
}
