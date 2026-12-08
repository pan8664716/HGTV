// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.text.InputFilter
import android.text.InputType
import android.widget.EditText
import com.hgtv.star.phone.ui.PhoneDialog
import com.hgtv.star.phone.ui.PhoneSoft.applyWell
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.shared.data.DeviceIdSettings
import com.hgtv.star.shared.data.DeviceRegistration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun PhoneSettingsActivity.deviceIdSettingLabel(): String {
    val current=DeviceIdSettings.current(settingsLibrary)
    return current.ifBlank { "未设置" }
}

internal fun PhoneSettingsActivity.showDeviceIdSettings() {
    val current=DeviceIdSettings.current(settingsLibrary)
    PhoneDialog(this,"设备ID")
        .message("当前：${current.ifBlank { "未设置" }}")
        .message("重置会按当前设备参数重新注册一套新的设备ID与配套身份。")
        .choices(listOf("重置设备ID","自定义设备ID")) { index ->
            when(index) {
                0 -> confirmResetDeviceId()
                1 -> showCustomDeviceIdDialog()
            }
        }
        .button("关闭")
        .show()
}

private fun PhoneSettingsActivity.confirmResetDeviceId() {
    confirmImpl(
        "重置设备ID",
        "将作废当前设备身份，并按当前设备参数重新注册一套新的 device_id、iid 与注册参数。完成后下一次播放立即使用新身份。",
        false,
    ) {
        resetDeviceId()
    }
}

private fun PhoneSettingsActivity.resetDeviceId() {
    if(settingsDeviceIdBusy) {
        toastImpl("设备正在注册，请稍候")
        return
    }
    settingsDeviceIdBusy=true
    toastImpl("正在重新注册设备ID…")
    settingsScope.launch {
        val outcome=withContext(Dispatchers.IO) {
            DeviceIdSettings.reset(
                library=settingsLibrary,
                stage="settings_device_id_reset",
                detail="phone",
            )
        }
        settingsDeviceIdBusy=false
        if(outcome==DeviceRegistration.Outcome.FAILED) {
            toastImpl("设备ID重置失败，请检查网络后重试")
        } else {
            toastImpl("设备ID已重置")
            renderSettings()
        }
    }
}

private fun PhoneSettingsActivity.showCustomDeviceIdDialog() {
    val input=EditText(this).apply {
        hint="输入纯数字 device_id"
        setHintTextColor(PhoneStyle.textFaint)
        setTextColor(PhoneStyle.text)
        phoneSize(if(settingsLandscape) 12 else 15)
        inputType=InputType.TYPE_CLASS_NUMBER
        filters=arrayOf(InputFilter.LengthFilter(32))
        setSingleLine()
        gravity=android.view.Gravity.CENTER_VERTICAL
        minHeight=dp(if(settingsLandscape) 40 else 46)
        setPadding(dp(14),0,dp(14),0)
        applyWell(PhoneStyle.well,18f,4f)
    }
    PhoneDialog(this,"自定义设备ID")
        .message(DeviceIdSettings.EMERGENCY_NOTICE)
        .message(DeviceIdSettings.CUSTOM_GUIDE)
        .content(input)
        .button("取消")
        .button("保存",primary=true) {
            applyCustomDeviceId(input.text?.toString().orEmpty())
        }
        .show()
}

private fun PhoneSettingsActivity.applyCustomDeviceId(raw: String) {
    if(settingsDeviceIdBusy) {
        toastImpl("设备正在处理，请稍候")
        return
    }
    when(DeviceIdSettings.applyCustom(
        settingsLibrary,
        raw,
    )) {
        DeviceIdSettings.CustomOutcome.APPLIED -> {
            toastImpl("设备ID已更新，下次播放生效")
            renderSettings()
        }
        DeviceIdSettings.CustomOutcome.INVALID ->
            toastImpl("请输入纯数字 device_id")
        DeviceIdSettings.CustomOutcome.FAILED ->
            toastImpl("设备ID保存失败，请重试")
    }
}
