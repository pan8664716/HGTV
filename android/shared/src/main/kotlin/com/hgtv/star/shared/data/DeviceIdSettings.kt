// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.data

import com.hgtv.star.core.DeviceIdRules

/**
 * 设置页的设备 ID 操作。
 *
 * 重置会按当前设备档案重新注册一套身份；自定义进入仅 `device_id` 的临时身份模式，
 * 同时清除 IID、device_token、klink_egdi 和注册 Cookie。后者是接口变化导致无法播放时的救急入口。
 */
object DeviceIdSettings {
    const val EMERGENCY_NOTICE =
        "临时救急方案：仅在官方修改接口后无法播放时使用。自定义后会清除当前 IID、device_token 和注册 Cookie，只使用这个 device_id。"

    const val CUSTOM_GUIDE =
        "打开红果 App → 设置 → 关于红果 → 连续点击版本号 9 次 → 复制 did"

    enum class CustomOutcome {
        APPLIED,
        INVALID,
        FAILED,
    }

    fun current(library: Library): String =
        library.deviceIdentity()["device_id"].orEmpty()

    fun normalize(raw: String): String? =
        DeviceIdRules.normalizeManualDeviceId(raw)

    fun applyCustom(
        library: Library,
        raw: String,
    ): CustomOutcome {
        val deviceId=normalize(raw) ?: return CustomOutcome.INVALID
        if(library.customDeviceId()==deviceId &&
            library.deviceIdentity()==mapOf("device_id" to deviceId) &&
            library.registrationCookies().isEmpty()) {
            return CustomOutcome.APPLIED
        }

        library.saveCustomDeviceId(deviceId)
        com.hgtv.star.shared.session.SessionGateway.setCustomDeviceId(deviceId)
        SessionBootstrap.sessionStore?.clearDeviceCookies()
        DeviceRegistration.bindRegisteredIdentity(library)
        com.hgtv.star.shared.session.SessionGateway.apply { provider ->
            SessionBootstrap.updateDevice(provider.effectiveDeviceProfile())
        }
        return if(library.deviceIdentity()["device_id"]==deviceId &&
            library.deviceIdentity().keys==setOf("device_id") &&
            library.registrationCookies().isEmpty()) {
            CustomOutcome.APPLIED
        } else {
            CustomOutcome.FAILED
        }
    }

    fun reset(
        library: Library,
        stage: String,
        detail: String,
    ): DeviceRegistration.Outcome {
        library.discardPendingProfile()
        return DeviceRegistration.registerOnce(
            library=library,
            force=true,
            regenerate=true,
            stage=stage,
            detail=detail,
        )
    }
}
