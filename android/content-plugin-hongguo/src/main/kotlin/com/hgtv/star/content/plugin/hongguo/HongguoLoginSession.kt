// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.hongguo

import com.hgtv.star.content.api.ContentException
import com.hgtv.star.content.api.LoginField
import com.hgtv.star.content.api.LoginState
import com.hgtv.star.content.api.LoginSession
import com.hgtv.star.core.AccountCredentials
import com.hgtv.star.core.ContentRepository
import com.hgtv.star.core.PhoneLogin
import com.hgtv.star.core.QrLogin

/**
 * 把红果的扫码 / 手机号协议包成通用登录会话。
 *
 * 宿主只看到 [LoginState]：二维码字节、手机号字段、上行短信提示与成功凭据；
 * 平台协议（Passport、TGS、上行短信）全部留在这个插件里。
 */
internal class HongguoLoginSession(
    private val repository: ContentRepository,
    private val methodId: String,
) : LoginSession {

    private val qr: QrLogin? = if (methodId == HongguoContentProvider.LOGIN_QR) {
        QrLogin().apply {
            device = repository.effectiveDeviceProfile()
            repository.credentials?.cookie?.let { useDeviceCookies(cookieMap(it)) }
            log = {}
        }
    } else {
        null
    }

    private val phone: PhoneLogin? = if (methodId == HongguoContentProvider.LOGIN_PHONE) {
        PhoneLogin().apply {
            device = repository.effectiveDeviceProfile()
            repository.credentials?.cookie?.let { useDeviceCookies(cookieMap(it)) }
            log = {}
        }
    } else {
        null
    }

    private var token: String = ""
    private var lastPhone: String = ""
    private var lastCode: String = ""
    private var cancelled = false

    override fun start(): LoginState {
        qr?.let { session ->
            val code = session.fetchCode()
                ?: return LoginState.failed(session.lastError.ifBlank { "二维码获取失败" })
            token = code.token
            return LoginState(
                LoginState.WAITING,
                "请用手机上的官方 App 扫码",
                code.png,
                null,
                null,
                "",
                0,
                "",
                "",
            )
        }
        phone ?: return LoginState.failed("不支持的登录方式")
        return LoginState(
            LoginState.NEED_INPUT,
            "未注册的手机号会自动创建账号",
            null,
            listOf(
                LoginField("phone", "手机号", "请输入手机号", LoginField.PHONE, 20, true),
                LoginField("code", "验证码", "收到短信后填入", LoginField.CODE, 8, true),
            ),
            null,
            "",
            0,
            "",
            "",
        )
    }

    override fun poll(): LoginState {
        if (cancelled) return LoginState.failed("登录已取消")
        val session = qr ?: return LoginState.waiting("等待输入")
        return when (val outcome = session.check(token)) {
            is QrLogin.Outcome.Waiting -> LoginState.waiting("请用手机上的官方 App 扫码")
            is QrLogin.Outcome.Scanned -> LoginState(LoginState.SCANNED, "已扫码，请在手机上确认", null, null, null, "", 0, "", "")
            is QrLogin.Outcome.Confirmed -> {
                cancelled = true
                LoginState.success(outcome.nickname, outcome.credentials.toMap())
            }
            is QrLogin.Outcome.Renewed -> {
                token = outcome.code.token
                LoginState(LoginState.WAITING, "二维码已刷新", outcome.code.png, null, null, "", 0, "", "")
            }
            is QrLogin.Outcome.Failed -> LoginState.failed(outcome.message)
        }
    }

    override fun sendCode(phoneNumber: String): LoginState {
        if (cancelled) return LoginState.failed("登录已取消")
        val session = phone ?: return LoginState.failed("当前方式不需要验证码")
        lastPhone = phoneNumber
        return when (val result = session.sendCode(phoneNumber) { null }) {
            is PhoneLogin.Result.Sent -> LoginState(
                LoginState.NEED_INPUT,
                "验证码已发送",
                null,
                null,
                null,
                "",
                session.retryAfterSeconds.coerceAtLeast(60),
                "",
                "",
            )
            is PhoneLogin.Result.NeedUpsms -> LoginState(
                LoginState.NEED_UPSMS,
                "平台要求发送一条上行短信",
                null,
                null,
                null,
                "",
                0,
                result.number,
                result.content,
            )
            is PhoneLogin.Result.LoggedIn -> {
                cancelled = true
                LoginState.success("", result.credentials.toMap())
            }
            is PhoneLogin.Result.Failed -> LoginState.failed(result.message)
        }
    }

    override fun submitCode(phoneNumber: String, code: String): LoginState {
        if (cancelled) return LoginState.failed("登录已取消")
        val session = phone ?: return LoginState.failed("当前方式不需要验证码")
        lastPhone = phoneNumber
        lastCode = code
        return when (val result = session.login(phoneNumber, code)) {
            is PhoneLogin.Result.LoggedIn -> {
                cancelled = true
                LoginState.success("", result.credentials.toMap())
            }
            is PhoneLogin.Result.NeedUpsms -> LoginState(
                LoginState.NEED_UPSMS,
                "平台要求发送一条上行短信",
                null,
                null,
                null,
                "",
                0,
                result.number,
                result.content,
            )
            is PhoneLogin.Result.Failed -> LoginState.failed(result.message)
            is PhoneLogin.Result.Sent -> LoginState.waiting("请先获取验证码")
        }
    }

    override fun resumeUpsms(): LoginState {
        if (cancelled) return LoginState.failed("登录已取消")
        val session = phone ?: return LoginState.failed("当前方式不需要上行短信")
        return when (val result = session.verifyUpsms()) {
            is PhoneLogin.UpsmsResult.Ticket -> {
                if (session.mfaFromSendCode) {
                    sendCode(lastPhone)
                } else {
                    when (val logged = session.login(lastPhone, lastCode, result.value)) {
                        is PhoneLogin.Result.LoggedIn -> {
                            cancelled = true
                            LoginState.success("", logged.credentials.toMap())
                        }
                        is PhoneLogin.Result.NeedUpsms -> LoginState(
                            LoginState.NEED_UPSMS,
                            "平台要求重新发送上行短信",
                            null,
                            null,
                            null,
                            "",
                            0,
                            logged.number,
                            logged.content,
                        )
                        is PhoneLogin.Result.Failed -> LoginState.failed(logged.message)
                        is PhoneLogin.Result.Sent -> LoginState.waiting("请先获取验证码")
                    }
                }
            }
            is PhoneLogin.UpsmsResult.Pending -> LoginState.waiting("还没有收到上行短信")
            is PhoneLogin.UpsmsResult.Failed -> LoginState.failed(result.message)
        }
    }

    override fun cancel() {
        cancelled = true
    }

    private fun AccountCredentials.toMap(): Map<String, String> = buildMap {
        put("cookie", cookie)
        put("token", token)
        put("tsSign", tsSign)
        put("deviceId", deviceId)
        put("installId", installId)
        put("cdid", cdid)
        put("openudid", openudid)
        put("expiresAt", expiresAt.toString())
        putAll(device)
    }

    private fun cookieMap(header: String): Map<String, String> =
        header.split(';').mapNotNull { part ->
            val at = part.indexOf('=')
            if (at <= 0) null else part.substring(0, at).trim() to part.substring(at + 1).trim()
        }.toMap()
}
