// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 上行短信那一步在**这一页自己**的轮询预算：3 秒一次、五次（≈15 秒）。
 *
 * 参考实现的客户端是「3 秒 × 30 次」的 90 秒轮询，但那是它的桌面/电视端在做轮询；
 * 这一页是同步页面，用户的浏览器会一直转圈，因此只替用户等十几秒就把控制权还回去
 * （页面会原样保留「我已发送」按钮，再点一次继续等）。
 */
private const val UPSMS_POLLS=AppConfig.Account.UPSMS_SERVER_POLLS
private const val UPSMS_POLL_MS=AppConfig.Account.UPSMS_SERVER_POLL_MS

/**
 * 手机号登录的一次性局域网页面：**在手机上**输手机号、收验证码、填验证码。
 *
 * ## 为什么要在手机上做
 *
 * 手机号 + 4–8 位验证码，用遥控器在电视上敲要按几十下方向键；
 * 而项目里「手机输入 / 搜索登录态 / 备份恢复 / 导入账号参数」已经都走
 * 「电视出二维码 → 手机扫码打开一次性页面」这套（见 [PhoneSearchServer] / [AccountImportServer]），
 * 这里沿用同一套约束：随机地址、只监听局域网、限时、用完即关。
 *
 * ## 三步（都在这个页面上完成）
 *
 * ```
 * ① 填手机号 → 发验证码        走 LoginSession.sendCode
 * ② 填验证码 → 换会话          走 LoginSession.submitCode
 * ③ 若平台要求上行短信：       显示平台给的号码与内容，用户发完点「我已发送」
 *    显示收件号码 + 短信内容   → 走 LoginSession.resumeUpsms（插件内部完成重发码 / 带票据重登）
 * ```
 *
 * 登录成功时把凭据交给 [onLoggedIn]（电视侧据此保存并刷新「我的」页）。
 * 凭据**只在电视本机落盘**，页面上不回显任何凭证。
 */
private const val LOGIN_FOOTER = "仅本次端口打开期间有效，最长 10 分钟；凭据只保存在电视本机。"

class PhoneLoginServer(
    address: String,
    private val session: com.hgtv.star.content.api.LoginSession,
    private val callback: com.hgtv.star.content.api.WebLoginCallback,
    ttlMillis: Long = 600_000
) : Closeable {
    private val stopped=AtomicBoolean(false)
    private val consumed=AtomicBoolean(false)
    private val local=InetAddress.getByName(address).also { require(it.isLoopbackAddress || it.isSiteLocalAddress) }
    private val listener=ServerSocket(0,4,local).apply { soTimeout=250 }
    // 短信往返比「输剧名」慢得多，因此时限比其它一次性页面长（默认 10 分钟）。
    private val deadline=System.nanoTime()+ttlMillis.coerceIn(1,900_000)*1_000_000
    private val token=ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 255) }
    private val host="${local.hostAddress}:${listener.localPort}"
    /** 手机扫码打开的就是这个地址。 */
    val url="http://$host/$token"
    /** 当前这一步的手机号与验证码（上行短信那一步要重新登录，需要它们）。 */
    @Volatile private var phone=""
    @Volatile private var code=""
    /** 上行短信那一步要展示的收件号码与短信内容（重试时页面要原样再摆一次）。 */
    @Volatile private var smsNumber=""
    @Volatile private var smsContent=""
    init { Thread({ serve() },"hgtv-phone-login").apply { isDaemon=true; start() } }
    override fun close() { stopped.set(true); runCatching { listener.close() } }

    private fun serve() {
        try {
            while(!stopped.get() && System.nanoTime()<deadline) {
                val socket=try { listener.accept() } catch(_: SocketTimeoutException) { continue }
                socket.use { it.soTimeout=30_000; if(!stopped.get()) runCatching { handle(it) } }
            }
        } catch(_: Exception) { /* 关闭弹窗会打断 accept */ }
        finally { val expired=!stopped.get() && !consumed.get(); close(); if(expired) callback.onExpired() }
    }

    private fun line(input: InputStream,max: Int): String {
        val out=ByteArrayOutputStream()
        while(out.size()<max) {
            val next=input.read()
            if(next<0) throw java.io.EOFException()
            if(next==10) return out.toString("US-ASCII").trimEnd('\r')
            out.write(next)
        }
        throw java.io.IOException("Header too large")
    }

    private fun handle(socket: Socket) {
        if(!socket.inetAddress.let { it.isLoopbackAddress || it.isSiteLocalAddress }) return
        val input=socket.getInputStream().buffered()
        val request=line(input,1024).split(' ')
        if(request.size!=3) return
        val headers=mutableMapOf<String,String>()
        var size=0
        while(true) {
            // 单个头 8 KB、总量 16 KB：手机浏览器（微信 / QQ 内置）的 UA 与 Sec-CH-UA 系列很长。
            val next=line(input,8192); size+=next.length+2
            if(size>16384) return respond(socket,431,"请求过大")
            if(next.isEmpty()) break
            val at=next.indexOf(':'); if(at<=0) return respond(socket,400,"请求格式错误")
            if(headers.put(next.substring(0,at).lowercase(Locale.ROOT),next.substring(at+1).trim())!=null) return respond(socket,400,"重复请求头")
        }
        if(stopped.get() || System.nanoTime()>=deadline) return respond(socket,410,"页面已失效，请在电视上重新打开")
        if(headers["host"]!=host || !request[1].startsWith("/$token")) return respond(socket,404,"页面不存在")
        // 来源校验：只拦能明确指认的第三方站点（扫码 App 的内置浏览器会把 Origin 变成 null，那种放行）。
        val origin=headers["origin"]
        if(origin!=null && origin!="null" && origin!="http://$host" &&
            (origin.startsWith("http://") || origin.startsWith("https://"))) return respond(socket,403,"来源不匹配")
        val path=request[1].removePrefix("/$token")
        // 扫码打开的就是首页（`/`）；其余路径都只走 POST。
        if(request[0]=="GET") return respond(socket,200,if(path.isEmpty() || path=="/") phonePage() else phonePage())
        if(request[0]!="POST") return respond(socket,405,"不支持的操作")
        if(headers.containsKey("transfer-encoding")) return respond(socket,400,"请求格式错误")
        if(headers["content-type"]?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)!="application/x-www-form-urlencoded")
            return respond(socket,400,"请求格式错误")
        val length=headers["content-length"]?.toIntOrNull()?.takeIf { it in 1..8192 } ?: return respond(socket,413,"内容过长")
        val body=ByteArray(length); var offset=0
        while(offset<body.size) { val n=input.read(body,offset,body.size-offset); if(n<0) return; offset+=n }
        val fields=String(body,Charsets.UTF_8).split('&').mapNotNull {
            val at=it.indexOf('='); if(at<=0) null else it.substring(0,at) to runCatching { URLDecoder.decode(it.substring(at+1),"UTF-8") }.getOrDefault("")
        }.toMap()
        when(path) {
            "/send" -> respond(socket,200,send(fields["phone"].orEmpty().trim()))
            "/login" -> respond(socket,200,submit(fields["code"].orEmpty().trim()))
            "/verify" -> respond(socket,200,verify())
            else -> respond(socket,404,"页面不存在")
        }
    }

    /** ① 发验证码。 */
    private fun send(value: String): String {
        val state=runCatching { session.sendCode(value) }.getOrNull()
            ?: return phonePage("验证码发送失败，请稍后重试")
        return when(state.phase) {
            com.hgtv.star.content.api.LoginState.NEED_INPUT -> { phone=value; codePage("验证码已发送到 $value") }
            com.hgtv.star.content.api.LoginState.NEED_UPSMS -> {
                // 发码这一步先被要求发一条上行短信：这一步还没有验证码可提交。
                phone=value; code=""; smsNumber=state.upsmsNumber; smsContent=state.upsmsContent
                upsmsPage(state.upsmsNumber,state.upsmsContent)
            }
            com.hgtv.star.content.api.LoginState.SUCCESS -> { finish(state.credentials); PhonePage.done("已登录到电视") }
            com.hgtv.star.content.api.LoginState.FAILED -> phonePage(state.message)
            else -> phonePage("验证码发送失败，请稍后重试")
        }
    }

    /** ② 提交验证码。 */
    private fun submit(value: String): String {
        val state=runCatching { session.submitCode(phone,value) }.getOrNull()
            ?: return codePage("登录失败，请稍后重试")
        return when(state.phase) {
            com.hgtv.star.content.api.LoginState.SUCCESS -> {
                finish(state.credentials)
                PhonePage.done("已登录到电视")
            }
            com.hgtv.star.content.api.LoginState.NEED_UPSMS -> {
                code=value; smsNumber=state.upsmsNumber; smsContent=state.upsmsContent
                upsmsPage(state.upsmsNumber,state.upsmsContent)
            }
            com.hgtv.star.content.api.LoginState.FAILED -> codePage(state.message)
            else -> codePage("登录失败，请稍后重试")
        }
    }

    /**
     * ③ 上行短信验证：用户发出短信之后。
     *
     * 平台通常要过几秒才看得到这条短信，那期间它回 `error_code=1045`（LoginState phase=waiting），
     * **不是失败**。参考实现是「间隔 3 秒、最多 30 次」的 90 秒轮询；这一页是同步页面，
     * 浏览器会一直转圈，因此这里只替用户轮询 [UPSMS_POLLS] 轮就交还：
     * 页面把号码与内容原样再摆一遍，用户点一次「我已发送」即可接着等。
     *
     * 只有平台明确结束这次验证（`9001` / 「长时间未操作，验证已过期」这类）才回到
     * 「获取新验证码」那一页——与参考实现同一条规则，且不重复发短信。
     */
    private fun verify(): String {
        for(round in 0 until UPSMS_POLLS) {
            if(round>0) Thread.sleep(UPSMS_POLL_MS)
            val state=runCatching { session.resumeUpsms() }.getOrNull() ?: continue
            when(state.phase) {
                // 平台还没看到短信：继续等（不是失败）。
                com.hgtv.star.content.api.LoginState.WAITING -> Unit
                // 挑战来自发码那一步时没有验证码可登：插件会话已重新发了一张新码。
                com.hgtv.star.content.api.LoginState.NEED_INPUT -> {
                    return codePage("验证通过，新的验证码已发到 $phone")
                }
                com.hgtv.star.content.api.LoginState.NEED_UPSMS -> {
                    smsNumber=state.upsmsNumber; smsContent=state.upsmsContent
                    return upsmsPage(state.upsmsNumber,state.upsmsContent,state.message)
                }
                com.hgtv.star.content.api.LoginState.SUCCESS -> {
                    finish(state.credentials)
                    return PhonePage.done("已登录到电视")
                }
                // 平台明确结束这次验证（9001 / 长时间未操作）：回「获取新验证码」那一页。
                com.hgtv.star.content.api.LoginState.FAILED,
                com.hgtv.star.content.api.LoginState.EXPIRED -> {
                    return if(smsNumber.isNotBlank()) upsmsPage(smsNumber,smsContent,state.message)
                        else phonePage(state.message)
                }
            }
        }
        return upsmsPage(smsNumber,smsContent,
            "平台还没看到这条短信。请确认已经用本机号码发出，稍等几秒再点一次下面的按钮。")
    }

    /** 登录成功：一次性页面到此为止。 */
    private fun finish(credentials: Map<String, String>) {
        if(!consumed.compareAndSet(false,true)) return
        close()
        callback.onCredentials(credentials)
    }

    // ------------------------------------------------------------------ 页面

    /** 三页共用一套外壳（见 [PhonePage]）：手机竖屏、新拟态卡片、凹陷输入框。 */
    private fun shell(title: String,body: String,footer: String=LOGIN_FOOTER) = PhonePage.shell(title,body,footer)

    private fun phonePage(error: String="") = shell("手机号登录",
        """<span class="pill">手机号登录</span>""" +
        """<h1>用手机号登录</h1>""" +
        """<p class="lead">填写手机号并收取验证码，登录结果自动回到电视。</p>""" +
        (if(error.isNotBlank()) """<p class="err">$error</p>""" else "") +
        """<div class="card">""" +
        """<form method="post" action="/$token/send">""" +
        """<input name="phone" inputmode="tel" autocomplete="tel" maxlength="20" required autofocus """ +
        """placeholder="手机号（可带国家区号）">""" +
        """<button class="btn-primary" type="submit">发送验证码</button>""" +
        """</form>""" +
        """<p class="hint">未注册号码会自动创建账号。</p>""" +
        """</div>""",
        footer = "仅本次端口打开期间有效，最长 10 分钟；凭据只保存在电视本机。")

    private fun codePage(hint: String) = shell("填写验证码",
        """<span class="pill">手机号登录</span>""" +
        """<h1>填写验证码</h1>""" +
        """<p class="lead">$hint</p>""" +
        """<div class="card">""" +
        """<form method="post" action="/$token/login">""" +
        """<input name="code" inputmode="numeric" autocomplete="one-time-code" maxlength="8" required autofocus """ +
        """placeholder="短信里的验证码">""" +
        """<button class="btn-primary" type="submit">登录</button>""" +
        """</form>""" +
        """</div>""" +
        """<div class="card">""" +
        """<form method="post" action="/$token/send">""" +
        """<input type="hidden" name="phone" value="$phone">""" +
        """<button class="btn-ghost" type="submit">重新发送验证码</button>""" +
        """</form>""" +
        """</div>""",
        footer = "仅本次端口打开期间有效，最长 10 分钟；凭据只保存在电视本机。")

    private fun upsmsPage(number: String,content: String,error: String="") = shell("上行短信验证",
        """<span class="pill">手机号登录</span>""" +
        """<h1>还需要一条短信</h1>""" +
        (if(error.isNotBlank()) """<p class="err">$error</p>""" else "") +
        """<p class="lead">平台要求用本机号码主动发一条短信来确认是本人操作。请用刚才那个手机号发送下面这条短信。</p>""" +
        """<div class="card">""" +
        """<h2>收件号码</h2><code class="block">$number</code>""" +
        """<h2>短信内容</h2><code class="block">$content</code>""" +
        """</div>""" +
        """<div class="card">""" +
        """<form method="post" action="/$token/verify"><button class="btn-primary" type="submit">我已发送</button></form>""" +
        """<p class="hint">这一步请在几分钟内做完：平台的验证码与本次验证都有时效。</p>""" +
        """</div>""",
        footer = "仅本次端口打开期间有效，最长 10 分钟；凭据只保存在电视本机。")

    private fun respond(socket: Socket,code: Int,message: String) {
        // 2xx 的 message 已经是一整页 HTML；4xx / 5xx 由这里统一套成错误页。
        val html=if(code in 200..299) message else PhonePage.failed("手机号登录",message,"回到电视重新打开登录窗口即可。")
        val body=html.toByteArray(Charsets.UTF_8)
        val header="HTTP/1.1 $code Response\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\nContent-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'\r\n\r\n"
        socket.getOutputStream().apply { write(header.toByteArray(Charsets.US_ASCII)); write(body); flush() }
    }
}
