// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.hongguo.sign

import com.hgtv.star.core.HongguoSigning
import com.hgtv.star.core.PassportSigner
import com.hgtv.star.core.Signer

/**
 * 红果插件里的签名实现入口。
 *
 * 宿主只认 [HongguoSigning.Signer]；本类把 V5 请求签名与 Passport 登录签名
 * 组合成同一份实现，由 `HongguoPlugin` 通过反射安装到宿主。
 */
class HongguoSignerImpl : HongguoSigning.Signer {
    private val requestSigner = Signer()
    private val passportSigner = PassportSigner()

    override fun updateDevice(values: Map<String, String>) {
        requestSigner.updateDevice(values)
        passportSigner.updateDevice(values)
    }

    override fun sign(
        base: String,
        values: Map<String, String>,
        body: ByteArray?,
        method: String?,
        deviceOverride: Map<String, String>?,
        gzipBody: Boolean,
    ): HongguoSigning.SignedRequest =
        requestSigner.sign(base, values, body, method, deviceOverride, gzipBody).toSigned()

    override fun branch(query: String, body: ByteArray?, ts: Int): Int =
        requestSigner.branch(query, body, ts)

    override fun passportSign(
        base: String,
        values: Map<String, String>,
        body: ByteArray?,
    ): HongguoSigning.SignedRequest =
        passportSigner.sign(base, values, body).toSigned()
}

private fun Signer.Request.toSigned(): HongguoSigning.SignedRequest =
    HongguoSigning.SignedRequest(url, headers, body, method)

private fun PassportSigner.Request.toSigned(): HongguoSigning.SignedRequest =
    HongguoSigning.SignedRequest(url, headers, body)
