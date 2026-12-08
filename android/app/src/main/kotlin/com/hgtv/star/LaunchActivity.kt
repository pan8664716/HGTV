// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star

import com.hgtv.star.shared.ui.UiText
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.hgtv.star.phone.PhoneMainActivity
import com.hgtv.star.shared.compat.DeviceForm
import com.hgtv.star.shared.compat.DeviceFormSelection
import com.hgtv.star.shared.compat.detectDeviceForm
import com.hgtv.star.shared.compat.setSystemBarColorsCompat
import com.hgtv.star.shared.data.RecoveryPermissions
import com.hgtv.star.shared.data.RecoverySnapshotManager
import com.hgtv.star.shared.debug.StartupTrace
import com.hgtv.star.shared.debug.PlaybackStartupTrace
import com.hgtv.star.shared.ui.LoadingDotsView
import com.hgtv.star.tv.TvMainActivity

/**
 * 启动页与形态路由：唯一带 `LAUNCHER` / `LEANBACK_LAUNCHER` 的组件。
 *
 * Logo 由系统启动画面显示；这一页只显示三点加载动画并立即转发，本地初始化由目标页
 * 在首帧之后继续完成：
 *
 * * 电视 / 盒子 → [TvMainActivity]（横屏、遥控器焦点导航、1280×720 设计画布）
 * * 手机 / 平板 → [PhoneMainActivity]（竖屏、触摸、手势播放）
 *
 * ## 为什么必须是正常窗口
 *
 * NoDisplay 的活动**不建窗口**。`startActivity` 之后立刻 `finish()`，部分国产 TV 固件
 * 会先把任务清掉、再丢掉刚起来的目标页——用户读到的是「点图标没反应」，而且没有任何
 * 提示可循。透明窗口也不参与系统启动画面，进程初始化稍慢时用户会以为点击没有生效。
 * 因此这里使用不透明的正常 Activity，让点击后的第一帧就有明确反馈。
 *
 * ## 为什么必须在这一层分叉
 *
 * TV 与手机是两套完全独立的页面实现，任何一端都不该为了「能启动」去依赖另一端。
 * 放在 `:app` 里，两个 feature 模块彼此不可见，依赖方向保持单向。
 *
 * ## 首次启动必须选择设备类型
 *
 * 新安装不再自动探测。用户先选手机 / 平板 / 电视，再用对应输入方式确认：
 * 手机 / 平板必须触屏点击，电视必须遥控器确定。确认后写入 `Library.deviceForm`，
 * 之后启动直接按这份选择路由。
 *
 * 等待选择期间，缓存、书库、运行时和友盟初始化仍在后台线程继续；设备注册与备用
 * 设备要等形态确认后才启动，避免先按错误形态生成身份。
 */
class LaunchActivity : Activity() {

    private lateinit var root: FrameLayout
    private lateinit var dots: LoadingDotsView
    private lateinit var errorText: TextView
    private lateinit var retryButton: TextView
    private var routed=false
    private var choosingForm=false
    private var traceStartedAt=0L
    private var recoveryStarted=false
    private var recoveryFinished=false
    private val recoveryTimeout=Runnable {
        if (!recoveryFinished) finishRecoveryAndRoute(false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        traceStartedAt=StartupTrace.now()
        StartupTrace.mark("launch.onCreate.start")
        PlaybackStartupTrace.point("launch.onCreate")
        super.onCreate(savedInstanceState)
        val theme = com.hgtv.star.shared.ui.TvThemeStore.load(this)
        window.setBackgroundDrawable(ColorDrawable(theme.base))
        applyFullscreen(theme.base)
        buildStartupView(theme)
        setContentView(root)
        StartupTrace.done("launch.onCreate",traceStartedAt)
        // 首帧可见后先完成权限与旧快照恢复，再启动书库和页面。
        // 这样重装后的第一次初始化不会先写出新数据，再被旧快照覆盖。
        root.postOnAnimation {
            StartupTrace.done("launch.firstFrame",traceStartedAt)
            PlaybackStartupTrace.point("launch.firstFrame")
            if(!isFinishing && !isDestroyed) {
                beginRecovery()
            }
        }
    }

    private fun beginRecovery() {
        if (recoveryStarted || recoveryFinished) return
        recoveryStarted=true
        val requesting=runCatching {
            RecoveryPermissions.request(this, RecoveryPermissions.LAUNCH_REQUEST_CODE)
        }.getOrDefault(false)
        if (requesting) {
            // 个别电视 ROM 不回调权限结果；超时按拒绝处理，页面仍可正常进入。
            root.postDelayed(recoveryTimeout,30_000L)
            return
        }
        finishRecoveryAndRoute(RecoveryPermissions.hasPublicAccess(this))
    }

    private fun finishRecoveryAndRoute(publicPermissionGranted: Boolean) {
        if (recoveryFinished) return
        recoveryFinished=true
        root.removeCallbacks(recoveryTimeout)
        Thread({
            runCatching {
                RecoverySnapshotManager.restoreAtLaunch(this,publicPermissionGranted)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                HgtvStartup.afterFirstFrame(this)
                routeToTarget()
            }
        },"hgtv-launch-recovery").apply { isDaemon=true }.start()
    }

    private fun buildStartupView(theme: com.hgtv.star.shared.ui.TvTheme) {
        root=FrameLayout(this).apply { setBackgroundColor(theme.base) }
        val content=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER_HORIZONTAL
        }
        dots=LoadingDotsView(this).apply { label=UiText.get(com.hgtv.star.shared.R.string.ui_0325) }
        content.addView(dots,LinearLayout.LayoutParams(dp(360),ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin=dp(26)
        })
        errorText=TextView(this).apply {
            text=UiText.get(com.hgtv.star.shared.R.string.ui_0038)
            setTextColor(theme.text)
            textSize=15f
            gravity=Gravity.CENTER
            visibility=View.GONE
        }
        content.addView(errorText,LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin=dp(24) })
        retryButton=TextView(this).apply {
            text=UiText.get(com.hgtv.star.shared.R.string.ui_0261)
            setTextColor(theme.focus)
            textSize=15f
            gravity=Gravity.CENTER
            isClickable=true
            isFocusable=true
            setPadding(dp(24),dp(10),dp(24),dp(10))
            background=GradientDrawable().apply {
                shape=GradientDrawable.RECTANGLE
                cornerRadius=dp(24).toFloat()
                setColor(theme.surface)
            }
            visibility=View.GONE
            setOnClickListener {
                showLoading()
                routeToTarget()
            }
        }
        content.addView(retryButton,LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin=dp(14) })
        root.addView(content,FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER,
        ))
    }

    private fun routeToTarget() {
        if(routed || choosingForm) return
        val form=storedDeviceForm()
        if(!deviceFormPromptCompleted() || form==null) {
            openDeviceFormSelector()
            return
        }
        routed=true
        val routeStarted=StartupTrace.now()
        StartupTrace.mark("launch.route.start")
        PlaybackStartupTrace.point("launch.route", "target=${form.label}")
        // 选择已经落盘：后台补绑设备身份，不阻塞目标页首帧。
        HgtvStartup.onDeviceFormSelected(this)
        val target = targetFor(form)
        val targetIntent = Intent(this, target)
        if (target == PhoneMainActivity::class.java) {
            targetIntent.putExtra(
                com.hgtv.star.core.AppConfig.Navigation.PHONE_LAUNCH_TAB_EXTRA,
                storedPhoneLaunchTab(),
            )
        }
        // 用 `Log.w` 而不是 `Log.i`：R8 的 `-assumenosideeffects` 会把 `Log.i` 整条删掉，
        // 正式包里就再也看不到这一行——而「点图标没反应」恰恰只在正式包上出现过一次
        // （小明 Q1 Pro，2026-11）。这两条是现场唯一能把
        // 「路由没跑 / 路由跑了但目标没起来 / 目标起来了但画面没上屏」分开的证据，必须留住。
        android.util.Log.w("HGTV-FORM", "route -> ${target.simpleName}")
        var started = runCatching { startActivity(targetIntent) }.isSuccess
        if (!started) {
            // 目标页起不来（理论上不会发生，但不能赌）：换成另一套界面再试一次。
            // 进错界面用户至少能看见东西、能从设置里切回来；什么都不显示就彻底没救。
            val fallback = if (target == TvMainActivity::class.java) {
                PhoneMainActivity::class.java
            } else {
                TvMainActivity::class.java
            }
            android.util.Log.w("HGTV-FORM", "route failed, falling back to ${fallback.simpleName}")
            started = runCatching { startActivity(Intent(this, fallback)) }
                .onFailure { android.util.Log.e("HGTV-FORM", "两套界面都起不来", it) }
                .isSuccess
        }
        if(started) {
            StartupTrace.done("launch.route",routeStarted, "target=${target.simpleName}")
            PlaybackStartupTrace.done(
                "launch.route",
                routeStarted,
                "target=${target.simpleName}",
            )
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        } else {
            StartupTrace.done("launch.route.failed",routeStarted)
            routed=false
            showFailure()
        }
    }

    private fun targetFor(form: DeviceForm): Class<*> {
        android.util.Log.w("HGTV-FORM", "selected=${DeviceForm.storedValue(form)}")
        val shellForm = if (form == DeviceForm.TV) {
            com.hgtv.star.core.shell.ShellForm.TV
        } else {
            com.hgtv.star.core.shell.ShellForm.PHONE_PORTRAIT
        }
        return com.hgtv.star.shell.ShellRendererFactory.mainActivityOf(shellForm)
            ?: if (form == DeviceForm.TV) TvMainActivity::class.java else PhoneMainActivity::class.java
    }

    private fun storedDeviceForm(): DeviceForm? {
        val stored=runCatching {
            devicePrefs().getString(KEY_DEVICE_FORM, "auto")
        }.getOrNull().orEmpty()
        return DeviceForm.ofStored(stored)
    }

    private fun devicePrefs() =
        getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun storedPhoneLaunchTab(): String {
        val prefs = devicePrefs()
        val saved = prefs.getString("phoneLaunchTab", null)
        if (saved != null && saved in com.hgtv.star.core.AppConfig.Navigation.PHONE_TAB_KEYS) {
            return saved
        }
        return if (prefs.getBoolean("launchRecommend", true)) {
            com.hgtv.star.core.AppConfig.Navigation.PHONE_LAUNCH_TAB_DEFAULT
        } else {
            "category"
        }
    }

    private fun firstRunPrefs() =
        getSharedPreferences(FIRST_RUN_PREFS, Context.MODE_PRIVATE)

    private fun deviceFormPromptCompleted(): Boolean =
        firstRunPrefs().getBoolean(KEY_DEVICE_FORM_CONFIRMED, false)

    private fun openDeviceFormSelector() {
        if(choosingForm || isFinishing || isDestroyed) return
        choosingForm=true
        showLoading()
        val profile=detectDeviceForm()
        val leanbackLaunch=intent.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        // 首次选择兼顾遥控器：只有 TV 启动入口、判定为电视、无触屏，或高分电视特征且带方向键时
        // 才走 TV 弹窗；手机 / 平板即便挂载了虚拟或外设方向键，仍保持与手机端一致的弹窗尺寸。
        val tvLike = leanbackLaunch ||
            profile.form == DeviceForm.TV ||
            !profile.touch ||
            (profile.remote && profile.score >= 3)
        val intent=DeviceFormSelection.intent(
            this,
            firstRun=true,
            currentForm=storedDeviceForm()?.let { DeviceForm.storedValue(it) },
            tvStyle=tvLike,
        )
        val started=runCatching { startActivityForResult(intent,REQUEST_DEVICE_FORM) }.isSuccess
        if(!started) {
            choosingForm=false
            showFailure()
        }
    }

    private fun showLoading() {
        dots.visibility=View.VISIBLE
        errorText.visibility=View.GONE
        retryButton.visibility=View.GONE
    }

    private fun showFailure() {
        dots.visibility=View.GONE
        errorText.visibility=View.VISIBLE
        retryButton.visibility=View.VISIBLE
        retryButton.requestFocus()
    }

    @Suppress("DEPRECATION")
    private fun applyFullscreen(barColor: Int) {
        window.addFlags(
            android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN or
                android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        )
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN)
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
            // 即使个别 ROM 暂时没有隐藏状态栏，也让它与启动页同色，避免露出系统黑底。
            setSystemBarColorsCompat(barColor, barColor)
        }
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        window.decorView.systemUiVisibility=(
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            )
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let { controller ->
                controller.hide(
                    android.view.WindowInsets.Type.statusBars() or
                        android.view.WindowInsets.Type.navigationBars()
                )
                controller.systemBarsBehavior =
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        // MIUI 在首帧前可能重新挂回系统栏背景，布局完成后再隐藏一次。
        window.decorView.post {
            if (isFinishing || isDestroyed) return@post
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                window.insetsController?.hide(
                    android.view.WindowInsets.Type.statusBars() or
                        android.view.WindowInsets.Type.navigationBars()
                )
            }
        }
    }

    override fun onDestroy() {
        StartupTrace.mark("launch.onDestroy", "routed=$routed")
        root.removeCallbacks(recoveryTimeout)
        super.onDestroy()
    }

    @Deprecated("Activity 的旧回调；项目不引入 AndroidX Activity Result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if(requestCode!=REQUEST_DEVICE_FORM) return
        choosingForm=false
        if(!isFinishing && !isDestroyed) routeToTarget()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        }
        if (requestCode != RecoveryPermissions.LAUNCH_REQUEST_CODE) return
        root.removeCallbacks(recoveryTimeout)
        val granted=RecoveryPermissions.isGranted(grantResults)
        if (!recoveryFinished) {
            finishRecoveryAndRoute(granted)
        } else {
            RecoverySnapshotManager.onPermissionChanged(this,granted)
        }
    }

    private fun dp(value: Int): Int =
        (value*resources.displayMetrics.density+0.5f).toInt()

    private companion object {
        const val REQUEST_DEVICE_FORM=0x61
        /** 与 `Library` 用的是同一个偏好文件（见 `Library.prefs`）。 */
        const val PREFS = "native-library-v1"
        const val KEY_DEVICE_FORM = "deviceForm"
    }
}
