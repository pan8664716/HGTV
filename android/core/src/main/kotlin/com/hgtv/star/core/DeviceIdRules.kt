// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

/**
 * 手动录入设备 ID 的校验规则（宿主与插件共用一份）。
 *
 * 平台认的 `device_id` 是 6~32 位十进制数字，且不能全零；其余一律拒绝。
 */
object DeviceIdRules {
    fun normalizeManualDeviceId(value: String): String? {
        val clean=value.trim()
        if(clean.length !in 6..32) return null
        if(clean.any { it !in '0'..'9' }) return null
        if(clean.all { it=='0' }) return null
        return clean
    }
}
