// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.shared.content.uiContent
import android.graphics.BitmapFactory
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.hgtv.star.content.api.LoginMethod
import com.hgtv.star.content.api.LoginSession
import com.hgtv.star.content.api.LoginState
import com.hgtv.star.core.AppConfig
import com.hgtv.star.shared.account.AccountLogin
import com.hgtv.star.shared.content.ContentService
import com.hgtv.star.phone.ui.PhoneDialog
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.phone.ui.roundedBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 当前插件声明的登录方式；宿主不再写死扫码 / 手机号。 */
internal fun PhoneAccountActivity.loginMethods(): List<LoginMethod> =
    uiContent.loginMethods()

internal fun PhoneAccountActivity.renderQr(method: LoginMethod? = null) {
    stopQr()
    body.removeAllViews()
    qrClosed = false
    val selected = method ?: loginMethods().firstOrNull { it.kind == LoginMethod.QR }
    if (selected == null) {
        body.addView(note("当前内容源没有提供扫码登录"))
        return
    }
    val session = uiContent.beginLogin(methodId = selected.id)
    if (session == null) {
        body.addView(note("登录方式暂时不可用，请稍后重试"))
        return
    }
    loginSession = session
    loginMethod = selected
    if (landscape) {
        body.addView(loginTitle(selected.title.ifBlank { "扫码登录" }, selected.description))
    }
    body.addView(note(
        if (landscape) "二维码过期会自动刷新。"
        else "用手机上的官方 App 扫一扫，手机确认后本机即登录。二维码过期会自动刷新。"
    ))
    val code = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = UiText.get(com.hgtv.star.shared.R.string.ui_0182)
        background = roundedBackground(android.graphics.Color.WHITE, dp(AppConfig.Ui.Phone.RADIUS_ACTION_CARD_DP).toFloat())
        val inset = dp(AppConfig.Ui.Phone.PAD_10_DP)
        setPadding(inset, inset, inset, inset)
    }
    val qrSide = if (landscape) {
        val available = (landscapeCardWidth() - dp(36)).coerceAtLeast(dp(AppConfig.Ui.Phone.Account.QR_LANDSCAPE_MAX_DP))
        minOf(
            dp(AppConfig.Ui.Phone.Account.QR_LANDSCAPE_MAX_DP),
            (available * .72f).toInt(),
            (resources.displayMetrics.heightPixels * .30f).toInt(),
        ).coerceAtLeast(dp(AppConfig.Ui.Phone.Account.QR_LANDSCAPE_MIN_DP))
    } else {
        val available = resources.displayMetrics.widthPixels - dp(PhoneDimen.GAP_XL) * 2
        minOf(dp(AppConfig.Ui.Phone.Account.QR_PORTRAIT_MAX_DP), (available * .92f).toInt())
            .coerceAtLeast(dp(AppConfig.Ui.Phone.Account.QR_PORTRAIT_MIN_DP))
    }
    val qrFrame = FrameLayout(this).apply {
        setPadding(dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_MD))
        com.hgtv.star.phone.ui.PhoneSoft.run {
            applySoft(
                com.hgtv.star.shared.ui.SoftStyle.RAISED,
                PhoneStyle.surface,
                PhoneStyle.RADIUS_CARD,
                PhoneStyle.SOFT_BAND,
            )
        }
        addView(code, FrameLayout.LayoutParams(qrSide, qrSide, Gravity.CENTER))
    }
    body.addView(FrameLayout(this).apply {
        clipChildren = false
        clipToPadding = false
        addView(qrFrame, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))
    }, blockTop())
    val state = TextView(this).apply {
        text = UiText.get(com.hgtv.star.shared.R.string.ui_0158)
        setTextColor(PhoneStyle.textDim)
        phoneSize(AppConfig.Ui.Phone.TEXT_BODY_SM_DP)
        gravity = Gravity.CENTER
    }
    body.addView(state, blockTop())
    body.addView(secondaryButton("换一张二维码") { qrRefresh?.invoke() }, blockTop())
    startQr(session, code, state)
}

private fun PhoneAccountActivity.startQr(session: LoginSession, code: ImageView, state: TextView) {
    qrTimer?.let { root.removeCallbacks(it) }
    qrTimer = null
    var started = false
    fun paint(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val bitmap = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
        if (bitmap != null) code.setImageBitmap(bitmap)
    }
    var poll: () -> Unit = {}
    var pollInFlight = false
    var pollAgain = false
    fun schedule(delayMs: Long) {
        if (qrClosed || isFinishing) return
        qrTimer?.let { root.removeCallbacks(it) }
        val run = Runnable { poll() }
        qrTimer = run
        root.postDelayed(run, delayMs)
    }
    fun pollNow() {
        if (qrClosed || isFinishing) return
        qrTimer?.let { root.removeCallbacks(it) }
        qrTimer = null
        if (pollInFlight) {
            pollAgain = true
            return
        }
        poll()
    }
    fun apply(result: LoginState?, fallback: String) {
        if (result == null) {
            state.text = fallback
            return
        }
        if (result.hasQrPng()) paint(result.qrPng)
        when (result.phase) {
            LoginState.WAITING -> state.text = result.message.ifBlank {
                UiText.get(com.hgtv.star.shared.R.string.ui_0224)
            }
            LoginState.SCANNED -> state.text = result.message.ifBlank {
                UiText.get(com.hgtv.star.shared.R.string.ui_0077)
            }
            LoginState.SUCCESS -> {
                state.text = UiText.get(com.hgtv.star.shared.R.string.ui_0189)
                stopQr()
                finishLogin(AccountLogin.credentialsOf(result.credentials), loginMethod?.title ?: "扫码登录")
            }
            LoginState.FAILED, LoginState.EXPIRED ->
                state.text = result.message.ifBlank { UiText.get(com.hgtv.star.shared.R.string.ui_0107) }
            else -> state.text = result.message.ifBlank {
                UiText.get(com.hgtv.star.shared.R.string.ui_0224)
            }
        }
    }
    fun fetchCode(manual: Boolean) {
        qrTimer?.let { root.removeCallbacks(it) }
        qrTimer = null
        state.text = if (manual) UiText.get(com.hgtv.star.shared.R.string.ui_0145)
        else UiText.get(com.hgtv.star.shared.R.string.ui_0158)
        scope.launch {
            val fresh = withContext(Dispatchers.IO) { runCatching { session.start() }.getOrNull() }
            if (qrClosed || isFinishing) return@launch
            if (fresh == null || fresh.isFailed()) {
                state.text = fresh?.message?.ifBlank { UiText.get(com.hgtv.star.shared.R.string.ui_0021) }
                    ?: UiText.get(com.hgtv.star.shared.R.string.ui_0021)
                schedule(
                    com.hgtv.star.core.AppConfig.Network.QR_POLL_MS *
                        com.hgtv.star.core.AppConfig.Ui.QR_REFRESH_POLL_MULTIPLIER,
                )
                return@launch
            }
            apply(fresh, UiText.get(com.hgtv.star.shared.R.string.ui_0021))
            started = true
            schedule(com.hgtv.star.core.AppConfig.Network.QR_POLL_MS)
        }
    }
    poll = poll@{
        if (qrClosed || isFinishing) return@poll
        if (!started) return@poll
        if (pollInFlight) {
            pollAgain = true
            return@poll
        }
        pollInFlight = true
        scope.launch {
            val outcome = withContext(Dispatchers.IO) { runCatching { session.poll() }.getOrNull() }
            pollInFlight = false
            if (qrClosed || isFinishing) return@launch
            apply(outcome, UiText.get(com.hgtv.star.shared.R.string.ui_0107))
            if (qrClosed) return@launch
            if (pollAgain) {
                pollAgain = false
                pollNow()
            } else {
                schedule(
                    if (outcome?.isFailed() == true) {
                        com.hgtv.star.core.AppConfig.Ui.QR_FAILURE_RETRY_MS
                    } else {
                        com.hgtv.star.core.AppConfig.Network.QR_POLL_MS
                    },
                )
            }
        }
    }
    fetchCode(manual = false)
    qrRefresh = { fetchCode(manual = true) }
    qrPollNow = ::pollNow
}

internal fun PhoneAccountActivity.stopQr() {
    qrClosed = true
    qrTimer?.let { root.removeCallbacks(it) }
    qrTimer = null
    runCatching { loginSession?.cancel() }
    loginSession = null
    loginMethod = null
    qrRefresh = null
    qrPollNow = null
}

internal fun PhoneAccountActivity.renderPhoneLogin(method: LoginMethod? = null) {
    stopQr()
    body.removeAllViews()
    val selected = method ?: loginMethods().firstOrNull { it.kind == LoginMethod.PHONE }
    if (selected == null) {
        body.addView(note("当前内容源没有提供手机号登录"))
        return
    }
    val session = uiContent.beginLogin(methodId = selected.id)
    if (session == null) {
        body.addView(note("登录方式暂时不可用，请稍后重试"))
        return
    }
    loginSession = session
    loginMethod = selected
    if (landscape) {
        body.addView(loginTitle(selected.title.ifBlank { "手机号登录" }, selected.description))
    }
    body.addView(note(
        if (landscape) "本机不会保存验证码。"
        else "未注册的手机号会自动创建账号。验证码由平台短信发出，本机不会保存它。"
    ))
    val region = regionButton(com.hgtv.star.core.PhoneRegion.dialOf(regionIndex))
    region.setOnClickListener {
        if (regionDialog?.isShowing == true) return@setOnClickListener
        val dialog = PhoneDialog(this, UiText.get(com.hgtv.star.shared.R.string.ui_0251))
            .choices(com.hgtv.star.core.PhoneRegion.labels, regionIndex) { index ->
                regionIndex = index
                region.text = "${com.hgtv.star.core.PhoneRegion.dialOf(index)} ▾"
            }
        regionDialog = dialog
        dialog.show { regionDialog = null }
    }
    val phone = field("手机号", "请输入手机号", InputType.TYPE_CLASS_PHONE, 20, leading = region)
    if (typedPhone.isNotBlank()) {
        phone.input.setText(typedPhone)
        phone.input.setSelection(typedPhone.length)
    } else if (pendingPhone.isNotBlank()) {
        val (index, local) = com.hgtv.star.core.PhoneRegion.split(pendingPhone)
        regionIndex = index
        region.text = "${com.hgtv.star.core.PhoneRegion.dialOf(index)} ▾"
        phone.input.setText(local)
        phone.input.setSelection(local.length)
        typedPhone = local
    }
    phone.input.keepTyped { typedPhone = it }
    body.addView(phone, blockTop())
    fun normalizedNumber(): String? =
        com.hgtv.star.core.PhoneRegion.normalize(phone.input.text?.toString().orEmpty(), regionIndex)
    val state = TextView(this).apply {
        setTextColor(PhoneStyle.textDim)
        phoneSize(AppConfig.Ui.Phone.TEXT_CAPTION_DP)
        visibility = View.GONE
    }
    lateinit var send: TextView
    fun setState(text: String, show: Boolean = text.isNotEmpty()) {
        state.text = text
        state.visibility = if (show) View.VISIBLE else View.GONE
    }
    fun refreshCooldown() {
        val left = ((cooldownUntil - System.currentTimeMillis()) / 1000L).toInt()
        if (left <= 0) {
            cooldownUntil = 0
            send.isEnabled = true
            send.alpha = 1f
            send.text = UiText.get(com.hgtv.star.shared.R.string.ui_0212)
            return
        }
        send.isEnabled = false
        send.alpha = .45f
        send.text = if (landscape) UiText.get(com.hgtv.star.shared.R.string.ui_0006, left)
        else UiText.get(com.hgtv.star.shared.R.string.ui_0007, left)
        val tick = object : Runnable { override fun run() = refreshCooldown() }
        cooldownTick = tick
        root.postDelayed(tick, 1000L)
    }
    fun sendCodeNow(number: String) {
        cooldownTick?.let { root.removeCallbacks(it) }
        send.isEnabled = false
        send.alpha = .45f
        send.text = UiText.get(com.hgtv.star.shared.R.string.ui_0045)
        setState("正在发送验证码…")
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { session.sendCode(number) }.getOrNull() }
            when {
                result == null -> {
                    setState("网络异常，请稍后重试")
                    send.isEnabled = true
                    send.alpha = 1f
                    send.text = UiText.get(com.hgtv.star.shared.R.string.ui_0212)
                }
                result.phase == LoginState.NEED_UPSMS -> {
                    pendingPhone = number
                    renderUpsms(session, result.upsmsNumber, result.upsmsContent)
                }
                result.isSuccess() -> {
                    pendingPhone = number
                    stopQr()
                    finishLogin(AccountLogin.credentialsOf(result.credentials), loginMethod?.title ?: "手机号登录")
                }
                result.isFailed() -> {
                    setState(result.message)
                    send.isEnabled = true
                    send.alpha = 1f
                    send.text = UiText.get(com.hgtv.star.shared.R.string.ui_0212)
                }
                else -> {
                    pendingPhone = number
                    setState(result.message.ifBlank { "验证码已发送到 $number" })
                    cooldownUntil = System.currentTimeMillis() +
                        result.cooldownSeconds.coerceAtLeast(60) * 1000L
                    cooldownTick?.let { root.removeCallbacks(it) }
                    refreshCooldown()
                }
            }
        }
    }
    send = secondaryButton("获取验证码") {
        val number = normalizedNumber()
        if (number == null) {
            setState("请先填手机号")
            return@secondaryButton
        }
        PhoneConsent.confirmSms(this) { sendCodeNow(number) }
    }
    if (landscape) {
        send.background = null
        send.setTextColor(PhoneStyle.accent)
        send.phoneSize(AppConfig.Ui.Phone.TEXT_MICRO_LANDSCAPE_DP)
        send.setPadding(0, 0, 0, 0)
        send.includeFontPadding = false
        send.maxLines = 2
        send.gravity = Gravity.CENTER
    }
    val code = field("验证码", "收到短信后填入", InputType.TYPE_CLASS_NUMBER, 8, trailing = send.takeIf { landscape })
    if (typedCode.isNotBlank()) {
        code.input.setText(typedCode)
        code.input.setSelection(typedCode.length)
    }
    code.input.keepTyped { typedCode = it }
    body.addView(code, blockTop())
    body.addView(state, blockTop())
    val loginButton = primaryButton("登录") {
        val number = normalizedNumber()
        val value = code.input.text?.toString()?.trim().orEmpty()
        if (number == null) { setState("请先填手机号"); return@primaryButton }
        if (value.isEmpty()) { setState("请先填验证码"); return@primaryButton }
        pendingPhone = number
        pendingCode = value
        setState("正在登录…")
        doLogin(session, number, value)
    }
    if (!landscape) body.addView(send, blockTop())
    body.addView(loginButton, blockTop())
}

private fun PhoneAccountActivity.doLogin(
    session: LoginSession,
    number: String,
    value: String,
) {
    scope.launch {
        val result = withContext(Dispatchers.IO) { runCatching { session.submitCode(number, value) }.getOrNull() }
        when {
            result == null -> toast(UiText.get(com.hgtv.star.shared.R.string.ui_0184))
            result.phase == LoginState.NEED_UPSMS ->
                renderUpsms(session, result.upsmsNumber, result.upsmsContent)
            result.isSuccess() -> {
                stopQr()
                finishLogin(AccountLogin.credentialsOf(result.credentials), loginMethod?.title ?: "手机号登录")
            }
            result.isFailed() -> toast(result.message)
            else -> toast(result.message.ifBlank { UiText.get(com.hgtv.star.shared.R.string.ui_0184) })
        }
    }
}

private fun PhoneAccountActivity.renderUpsms(
    session: LoginSession,
    number: String,
    content: String,
) {
    body.removeAllViews()
    body.addView(note("平台要求再做一次验证：用本机号码把下面这条短信发出去，然后回来点「我已发送」。"))
    body.addView(note("收件号码：$number\n短信内容：$content"), blockTop())
    val state = TextView(this).apply {
        setTextColor(PhoneStyle.textDim)
        phoneSize(AppConfig.Ui.Phone.TEXT_CAPTION_DP)
        visibility = View.GONE
    }
    body.addView(state, blockTop())
    lateinit var verifyButton: TextView
    verifyButton = primaryButton("我已发送") {
        verifyButton.isEnabled = false
        verifyButton.alpha = .45f
        state.visibility = View.VISIBLE
        state.text = UiText.get(com.hgtv.star.shared.R.string.ui_0157)
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { session.resumeUpsms() }.getOrNull() }
            when {
                result == null -> {
                    state.text = UiText.get(com.hgtv.star.shared.R.string.ui_0207)
                    verifyButton.isEnabled = true
                    verifyButton.alpha = 1f
                }
                result.phase == LoginState.NEED_UPSMS -> {
                    renderUpsms(session, result.upsmsNumber, result.upsmsContent)
                }
                result.isSuccess() -> {
                    stopQr()
                    finishLogin(AccountLogin.credentialsOf(result.credentials), loginMethod?.title ?: "手机号登录")
                }
                result.isFailed() -> {
                    state.text = result.message
                    toast(result.message)
                    verifyButton.isEnabled = true
                    verifyButton.alpha = 1f
                }
                else -> {
                    state.text = result.message.ifBlank { UiText.get(com.hgtv.star.shared.R.string.ui_0089) }
                    verifyButton.isEnabled = true
                    verifyButton.alpha = 1f
                }
            }
        }
    }
    body.addView(verifyButton, blockTop())
    body.addView(secondaryButton("上一步") { renderPhoneLogin() }, blockTop())
}

/** 把输入框内容实时记到 Activity 字段里，转屏重建后原样带回。 */
internal fun EditText.keepTyped(update: (String) -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = update(s?.toString().orEmpty())
    })
}
