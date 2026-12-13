// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import java.math.BigInteger
import java.security.SecureRandom
import java.util.UUID

/**
 * 通用设备标识生成工具。
 *
 * cdid / clientudid 用 UUID；openudid 优先取 Android ID（无效时随机 80-bit hex）。
 * 生成结果由调用方持久化，不能每次请求重新生成。平台私有的格式要求由插件自行校验。
 *
 * * cdid: UUID.randomUUID()
 * * clientudid: UUID.randomUUID()
 * * openudid: 优先使用有效 Android ID；否则使用 80-bit SecureRandom 十六进制值，
 *   长度不足 13 位时左侧补 `F`
 *
 * 生成结果必须由调用方持久化，不能每次请求重新生成。
 */
object DeviceIds {
    const val ANDROID_ID_PLACEHOLDER = "9774d56d682e549c"
    private val random = SecureRandom()

    fun validAndroidId(value: String?): Boolean {
        val id = value?.trim().orEmpty()
        return id.length >= 13 &&
            !id.equals(ANDROID_ID_PLACEHOLDER, ignoreCase = true) &&
            id.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }

    fun openudid(androidId: String?): String {
        val id = androidId?.trim().orEmpty()
        if (validAndroidId(id)) return id

        var value = BigInteger(80, random).toString(16)
        if (value.startsWith("-")) value = value.substring(1)
        if (value.length < 13) value = "F".repeat(13 - value.length) + value
        return value
    }

    fun cdid(): String = UUID.randomUUID().toString()

    fun clientudid(): String = UUID.randomUUID().toString()
}
