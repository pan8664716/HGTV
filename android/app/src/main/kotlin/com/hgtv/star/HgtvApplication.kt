// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star
import android.app.Application
import android.app.Activity
import android.content.Context
import android.os.Bundle
import androidx.multidex.MultiDex
import com.hgtv.star.shared.data.RecoveryPermissions
import com.hgtv.star.shared.data.RecoverySnapshotManager
import com.hgtv.star.shared.content.ContentPlatforms
import com.hgtv.star.shared.player.PlayerKernels
import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.shell.ShellRenderers

/**
 * 进程入口。
 *
 * `Application` 只保留 Android 4.4 / 5.0 的 MultiDex 安装。Dalvik 只认一个
 * `classes.dex`，这一步必须在任何应用类被使用前完成，不能移到 Activity。
 *
 * 书库预热、运行时预热、友盟与网络日志统一由 `LaunchActivity` 在首帧后启动，
 * 避免进程入口先做一轮初始化再显示第一个窗口。
 */
class HgtvApplication: Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        if(android.os.Build.VERSION.SDK_INT<21) MultiDex.install(this)
    }

    override fun onCreate() {
        super.onCreate()
        UiText.init(this)
        // P6.2：形态入口由 feature-shell 工厂选择，LaunchActivity 不再直接 import 两端 Activity。
        ShellRenderers.registerDefaults()
        // 注册内置播放内核；动态内核目录只读一个小 JSON，真正的 dex 在选中时才加载。
        PlayerKernels.install(this)
        // 内容平台注册：用户下载 / 导入的 .hgtvc 在首帧后由 HgtvStartup 动态加载（APK 不随包插件）。
        ContentPlatforms.install(this)
        AppIntegrityGuard.install(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                // 崩溃重启、后台进程回收恢复或外部直达非启动页时，跳过 LaunchActivity 会漏掉首帧后初始化，
                // 这里在首个业务页创建时幂等补齐内容插件加载、缓存目录与会话存储。
                if (activity !is LaunchActivity) {
                    HgtvStartup.afterFirstFrame(activity.applicationContext)
                }
            }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) {
                if (RecoveryPermissions.hasPublicAccess(activity)) {
                    RecoverySnapshotManager.onForeground(activity.applicationContext)
                }
            }
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) {
                RecoverySnapshotManager.schedule(activity.applicationContext, 0L)
            }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
