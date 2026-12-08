// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.cast

import android.content.Context

/**
 * 设备互联客户端 SPI。
 *
 * TV 设置页 / 播放页只依赖这一份能力：开关、发现、配对、探测、断开与模式读取。
 * 当前实现是局域网 mDNS + HTTP 的 [CastClient]；以后接其它投屏协议时，
 * 页面不需要改，只换 [CastProviders.create] 的实现。
 *
 * 服务端（手机）仍由 `PhoneCastServer` / `PhoneCastService` 提供，不在这个 SPI 里。
 */
interface CastProvider {
    fun isEnabled(): Boolean
    fun setEnabled(enabled: Boolean)

    fun endpoint(): CastEndpoint?
    fun paired(): Boolean

    fun decryptEnabled(): Boolean
    fun h264TranscodeEnabled(): Boolean

    fun phoneMode(): CastPhoneMode
    fun setPhoneMode(mode: CastPhoneMode)

    fun rememberEndpoint(endpoint: CastEndpoint)
    fun probe(endpoint: CastEndpoint): CastPhoneMode

    fun pair(endpoint: CastEndpoint, clientName: String)
    fun disconnect(): Boolean
    fun clearPairing()

    fun discover(
        windowMs: Long,
        onPeers: (List<CastEndpoint>) -> Unit,
        onError: (String) -> Unit,
    ): CastDiscoverySession
}

object CastProviders {
    fun create(context: Context): CastProvider = CastClient(context)
}
