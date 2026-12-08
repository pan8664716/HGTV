// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import android.view.View
import com.hgtv.star.core.PhoneSearchServer
import com.hgtv.star.shared.data.DeviceIdSettings
import com.hgtv.star.shared.data.DeviceRegistration

internal fun TvMainActivity.deviceIdSettingLabel(): String {
    val current=DeviceIdSettings.current(library)
    return "设备ID  ·  ${current.ifBlank { "未设置" }}"
}

internal fun TvMainActivity.showDeviceIdSettings(
    anchor: View,
    onUpdated: (() -> Unit)? = null,
) {
    val current=DeviceIdSettings.current(library)
    val dialog=TvDialog(this,"设备ID")
    dialog.message("当前：${current.ifBlank { "未设置" }}")
    dialog.message("重置会按当前设备参数重新注册一套新的设备ID与配套身份。")
    dialog.choices(
        labels=listOf("重置设备ID","自定义设备ID"),
        onChoice={ index ->
            when(index) {
                0 -> confirmResetDeviceId(anchor, onUpdated)
                1 -> confirmCustomDeviceId(anchor, onUpdated)
            }
        },
    )
    dialog.button("关闭")
    tvTools.show(dialog,anchor)
}

private fun TvMainActivity.confirmResetDeviceId(anchor: View, onUpdated: (() -> Unit)?) {
    tvTools.confirm(
        "重置设备ID",
        "将作废当前设备身份，并按当前设备参数重新注册一套新的 device_id、iid 与注册参数。完成后下一次播放立即使用新身份。",
        anchor,
    ) {
        if(deviceRegistering) {
            showHint("设备正在注册，请稍候")
            return@confirm
        }
        deviceRegistering=true
        showCenterLoading("正在重新注册设备ID…")
        io.submit {
            val outcome=DeviceIdSettings.reset(
                library=library,
                stage="settings_device_id_reset",
                detail="tv",
            )
            main.post {
                deviceRegistering=false
                if(isDestroyed) return@post
                hideCenterLoading()
                if(outcome==DeviceRegistration.Outcome.FAILED) {
                    showHint("设备ID重置失败，请检查网络后重试")
                } else {
                    anchor.contentDescription=deviceIdSettingLabel()
                    (anchor as? TvButton)?.text=deviceIdSettingLabel()
                    onUpdated?.invoke()
                    showHint("设备ID已重置")
                }
            }
        }
    }
}

private fun TvMainActivity.confirmCustomDeviceId(anchor: View, onUpdated: (() -> Unit)?) {
    tvTools.confirm(
        "自定义设备ID",
        "${DeviceIdSettings.EMERGENCY_NOTICE}\n\n${DeviceIdSettings.CUSTOM_GUIDE}",
        anchor,
    ) {
        if(DeviceIdSettings.current(library).isBlank()) {
            showHint("当前设备尚未注册，请先重置设备ID")
            return@confirm
        }
        tvTools.phoneInput(
            anchor=anchor,
            title="自定义设备ID",
            instructions="用手机相机扫下面的码，在一次性页面填写 device_id\n" +
                "${DeviceIdSettings.CUSTOM_GUIDE}\n" +
                "保存后会清除当前 IID、device_token 和注册 Cookie，只使用这个 device_id",
            form=PhoneSearchServer.Form.deviceId,
            validate={ raw ->
                if(DeviceIdSettings.normalize(raw)==null) {
                    "请输入红果 App「关于红果」页显示的纯数字 device_id"
                } else {
                    null
                }
            },
        ) { raw ->
            when(DeviceIdSettings.applyCustom(library,raw)) {
                DeviceIdSettings.CustomOutcome.APPLIED -> {
                    anchor.contentDescription=deviceIdSettingLabel()
                    (anchor as? TvButton)?.text=deviceIdSettingLabel()
                    onUpdated?.invoke()
                    showHint("设备ID已更新，下次播放生效")
                }
                DeviceIdSettings.CustomOutcome.INVALID ->
                    showHint("设备ID格式不正确，请重新填写")
                DeviceIdSettings.CustomOutcome.FAILED ->
                    showHint("设备ID保存失败，请重试")
            }
        }
    }
}
