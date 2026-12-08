// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.hgtv.star.phone.ui.PhoneDialog

/**
 * 设备互联与后台听剧共用的通知权限入口。
 *
 * 两项功能都以前台服务运行，系统要求通知栏持续展示服务状态；Android 13+ 还需要
 * `POST_NOTIFICATIONS` 运行时权限。权限缺失或被系统关闭时，调用方必须停止启动功能。
 */
internal object PhoneNotificationPermission {
    const val REQUEST_CODE = 7021

    internal enum class Feature(val message: String) {
        DEVICE_LINK("设备互联服务必须要有通知栏权限才可以运行。请允许通知后再试。"),
        BACKGROUND_PLAYBACK("后台听剧必须要有通知栏权限才可以运行。请允许通知后再试。"),
    }

    fun isGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(false)
    }

    /** 仅在 Android 13+ 缺少运行时权限时拉起系统授权框。 */
    fun request(activity: Activity): Boolean {
        if (Build.VERSION.SDK_INT < 33 ||
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        activity.requestPermissions(
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            REQUEST_CODE,
        )
        return true
    }

    fun showRequired(activity: Activity, feature: Feature) {
        if (activity.isFinishing || activity.isDestroyed) return
        PhoneDialog(activity, "需要通知权限")
            .message(feature.message)
            .buttonsInRow()
            .button("暂不")
            .button("去设置", primary = true) { openNotificationSettings(activity) }
            .show()
    }

    private fun openNotificationSettings(activity: Activity) {
        val notificationSettings = if (Build.VERSION.SDK_INT >= 26) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:${activity.packageName}"))
        }
        runCatching { activity.startActivity(notificationSettings) }
            .onFailure {
                runCatching {
                    activity.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.parse("package:${activity.packageName}")),
                    )
                }
            }
    }
}
