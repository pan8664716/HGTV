// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.device

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import com.hgtv.star.phone.PhoneActivity
import com.hgtv.star.phone.PhoneNotificationPermission
import com.hgtv.star.phone.PhoneServices
import com.hgtv.star.phone.cast.PhoneCastRuntime
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneTabSwipeHost
import com.hgtv.star.phone.ui.PhoneTopBar
import com.hgtv.star.phone.ui.applyPhoneNavigationBar
import com.hgtv.star.phone.ui.bindPhoneInsets
import com.hgtv.star.phone.ui.phoneBottomInsetPx
import com.hgtv.star.phone.ui.phoneEdgeToEdge
import com.hgtv.star.phone.ui.phoneNavigationBarUsesLightIcons
import com.hgtv.star.shared.cast.CastEndpoint
import com.hgtv.star.shared.compat.setSystemBarColorsCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class PhoneDeviceLinkActivity : PhoneActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null
    private lateinit var topBar: PhoneTopBar
    private lateinit var swipeHost: PhoneTabSwipeHost
    private lateinit var bodyHost: FrameLayout
    private lateinit var controlView: PhoneDeviceLinkControlView
    private lateinit var syncView: PhoneDeviceLinkSyncView
    private lateinit var playbackSheet: PhoneDeviceLinkPlaybackSheet
    private lateinit var serviceSheet: PhoneDeviceLinkServiceSheet
    private var selectedTab = 0
    private var startAfterPermission = false
    private var landscape = false
    private var lastServiceState: PhoneCastRuntime.State? = null
    private var lastLinkError = ""
    private var pendingConnect: CastEndpoint? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PhoneStyle.ensure(this)
        phoneEdgeToEdge()
        landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (!landscape) applyPhoneNavigationBar(phoneNavigationBarUsesLightIcons())
        selectedTab = (savedInstanceState?.getInt(KEY_TAB) ?: 0).coerceIn(0, 1)
        startAfterPermission = savedInstanceState?.getBoolean(KEY_START_AFTER_PERMISSION) ?: false

        val root = FrameLayout(this).apply {
            setBackgroundColor(PhoneStyle.background)
        }
        val pageColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(PhoneStyle.background)
        }

        topBar = PhoneTopBar(this).apply {
            hideAction()
            setTabs(
                labels = TAB_LABELS,
                selected = selectedTab,
                descriptions = TAB_DESCRIPTIONS,
                activeSuffix = "，当前选中",
            ) { index ->
                selectTab(index)
            }
        }
        pageColumn.addView(
            topBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        bodyHost = FrameLayout(this).apply {
            clipChildren = true
            clipToPadding = true
        }
        controlView = PhoneDeviceLinkControlView(
            context = this,
            onStart = { PhoneDeviceLinkRuntime.discover(this) },
            onConnect = ::connectTv,
            onStop = { PhoneDeviceLinkRuntime.disconnect(this) },
            onToggleDecrypt = ::toggleDecrypt,
            onToggleH264 = ::toggleH264,
            onPlaybackSettings = { remote -> playbackSheet.show(remote) },
            onBackgroundSettings = { serviceSheet.show(ServiceSheetMode.BACKGROUND) },
            onPairedTvs = { serviceSheet.show(ServiceSheetMode.PAIRED_TVS) },
            landscape = landscape,
        )
        syncView = PhoneDeviceLinkSyncView(
            this,
            scope,
            PhoneServices.library(this),
            landscape,
        )
        bodyHost.addView(controlView, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        bodyHost.addView(syncView, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)

        swipeHost = PhoneTabSwipeHost(this).apply {
            clipChildren = true
            clipToPadding = true
            setContent(bodyHost)
            canSwipe = { direction -> selectedTab + direction in TAB_LABELS.indices }
            onSwipe = { direction ->
                val next = (selectedTab + direction).coerceIn(TAB_LABELS.indices)
                if (next != selectedTab) selectTab(next)
            }
            onFocusDirection = { direction ->
                val target = (selectedTab + direction).coerceIn(TAB_LABELS.indices)
                topBar.applyTabSelection(target)
            }
            previewProvider = ::previewFor
            previewReleaser = { view -> (view as? ImageView)?.setImageDrawable(null) }
            refreshSwipeSetting()
        }
        pageColumn.addView(
            swipeHost,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )

        root.addView(
            pageColumn,
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        )

        playbackSheet = PhoneDeviceLinkPlaybackSheet(this)
        serviceSheet = PhoneDeviceLinkServiceSheet(this)
        root.addView(playbackSheet, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        root.addView(serviceSheet, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)

        val initialBottom = if (landscape) 0 else phoneBottomInsetPx()
        applyBottomInsets(initialBottom)
        root.bindPhoneInsets { bottom ->
            applyBottomInsets(if (landscape) 0 else bottom)
        }

        setContentView(root)
        if (landscape) applyLandscapeImmersive()
        selectTab(selectedTab)

        PhoneDeviceLinkRuntime.attach(this)
        PhoneDeviceLinkRuntime.discover(this)

        stateJob = scope.launch {
            combine(PhoneCastRuntime.state, PhoneCastRuntime.remoteState) { service, remote ->
                service to remote
            }.collect { (service, remote) ->
                val serviceChanged = service != lastServiceState
                lastServiceState = service
                if (service.error != lastLinkError) {
                    lastLinkError = service.error
                    if (service.error.isNotBlank() && service.active) {
                        Toast.makeText(this@PhoneDeviceLinkActivity, service.error, Toast.LENGTH_SHORT).show()
                    }
                }
                controlView.update(service, remote)
                syncView.update(service, remote)
                playbackSheet.update(remote)
                if (serviceChanged) serviceSheet.refreshIfShowing()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (landscape) applyLandscapeImmersive()
        if (::swipeHost.isInitialized) swipeHost.refreshSwipeSetting()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && landscape) applyLandscapeImmersive()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (::playbackSheet.isInitialized && playbackSheet.visibility == View.VISIBLE) {
            playbackSheet.hide()
            return
        }
        if (::serviceSheet.isInitialized && serviceSheet.visibility == View.VISIBLE) {
            serviceSheet.hide()
            return
        }
        super.onBackPressed()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_TAB, selectedTab)
        outState.putBoolean(KEY_START_AFTER_PERMISSION, startAfterPermission)
        super.onSaveInstanceState(outState)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val nextLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (nextLandscape != landscape) recreate()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        if (Build.VERSION.SDK_INT >= 23) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        }
        if (requestCode != PhoneNotificationPermission.REQUEST_CODE) return
        val shouldStart = startAfterPermission
        startAfterPermission = false
        val pending = pendingConnect
        pendingConnect = null
        val granted = PhoneNotificationPermission.isGranted(this)
        if (!granted) {
            PhoneNotificationPermission.showRequired(
                this,
                PhoneNotificationPermission.Feature.DEVICE_LINK,
            )
        }
        if (pending != null) {
            // 通知权限被拒绝也允许连接；只是没有后台媒体通知。
            PhoneDeviceLinkRuntime.connect(this, pending)
            return
        }
        if (!granted) return
        if (shouldStart) {
            PhoneCastRuntime.setPhoneDecryptEnabled(this, true)
            PhoneCastRuntime.start(this)
            PhoneDeviceLinkRuntime.refreshMedia(this)
        }
    }

    override fun onDestroy() {
        PhoneDeviceLinkRuntime.stopDiscovery()
        stateJob?.cancel()
        syncView.dispose()
        scope.cancel()
        super.onDestroy()
    }

    private fun applyBottomInsets(bottomPx: Int) {
        controlView.applyBottomInset(bottomPx)
        syncView.applyBottomInset(bottomPx)
        playbackSheet.setBottomInset(bottomPx)
        serviceSheet.setBottomInset(bottomPx)
    }

    private fun selectTab(index: Int) {
        selectedTab = index.coerceIn(TAB_LABELS.indices)
        controlView.visibility = if (selectedTab == 0) View.VISIBLE else View.GONE
        syncView.visibility = if (selectedTab == 1) View.VISIBLE else View.GONE
        controlView.setPageVisible(selectedTab == 0)
        topBar.applyTabSelection(selectedTab)
    }

    private fun previewFor(direction: Int): View? {
        val target = selectedTab + direction
        if (target !in TAB_LABELS.indices) return null
        val w = bodyHost.width
        val h = bodyHost.height
        if (w <= 0 || h <= 0) return null
        val targetView: View = if (target == 0) controlView else syncView
        if (targetView.width != w || targetView.height != h) {
            targetView.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
            )
            targetView.layout(0, 0, w, h)
        }
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(PhoneStyle.background)
        targetView.draw(canvas)
        return ImageView(this).apply {
            setBackgroundColor(PhoneStyle.background)
            scaleType = ImageView.ScaleType.FIT_XY
            setImageBitmap(bitmap)
        }
    }

    private fun toggleDecrypt(enabled: Boolean) {
        if (!enabled) {
            PhoneCastRuntime.setPhoneDecryptEnabled(this, false)
            PhoneDeviceLinkRuntime.refreshMedia(this)
            return
        }
        if (!PhoneNotificationPermission.isGranted(this)) {
            if (startAfterPermission) return
            startAfterPermission = PhoneNotificationPermission.request(this)
            if (!startAfterPermission) {
                PhoneNotificationPermission.showRequired(
                    this,
                    PhoneNotificationPermission.Feature.DEVICE_LINK,
                )
            }
            return
        }
        PhoneCastRuntime.setPhoneDecryptEnabled(this, true)
        PhoneCastRuntime.start(this)
        PhoneDeviceLinkRuntime.refreshMedia(this)
    }

    private fun connectTv(endpoint: CastEndpoint) {
        if (PhoneNotificationPermission.isGranted(this)) {
            PhoneDeviceLinkRuntime.connect(this, endpoint)
            return
        }
        pendingConnect = endpoint
        if (!PhoneNotificationPermission.request(this)) {
            pendingConnect = null
            PhoneNotificationPermission.showRequired(
                this,
                PhoneNotificationPermission.Feature.DEVICE_LINK,
            )
            // 没有通知权限时仍允许建立链路，前台通知不会出现。
            PhoneDeviceLinkRuntime.connect(this, endpoint)
        }
    }

    private fun toggleH264(enabled: Boolean) {
        PhoneCastRuntime.setH264TranscodeEnabled(this, enabled)
    }

    @Suppress("DEPRECATION")
    private fun applyLandscapeImmersive() {
        if (!landscape) return
        applyPhoneNavigationBar(false)
        if (Build.VERSION.SDK_INT >= 21) {
            setSystemBarColorsCompat(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        window.decorView.post {
            if (!landscape || isFinishing || isDestroyed) return@post
            if (Build.VERSION.SDK_INT >= 30) {
                window.insetsController?.hide(
                    WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
                )
            }
        }
    }

    companion object {
        private const val KEY_TAB = "device-link-tab"
        private const val KEY_START_AFTER_PERMISSION = "device-link-start-after-permission"
        private val TAB_LABELS = listOf("控制", "同步")
        private val TAB_DESCRIPTIONS = listOf("控制页签", "同步页签")

        fun open(context: Context) {
            context.startActivity(Intent(context, PhoneDeviceLinkActivity::class.java))
        }
    }
}
