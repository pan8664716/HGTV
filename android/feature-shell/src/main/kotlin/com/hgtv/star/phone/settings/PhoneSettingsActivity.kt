// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.shared.content.uiContent
import android.content.Intent
import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.hgtv.star.core.DANMAKU_MERGE_MIN_RANGE
import com.hgtv.star.core.BackupData
import com.hgtv.star.core.DanmakuMode
import com.hgtv.star.core.DanmakuSpeed
import com.hgtv.star.core.DanmakuStyle
import com.hgtv.star.core.EpisodePageSize
import com.hgtv.star.core.PLAYER_PANEL_TIMEOUT_RANGE
import com.hgtv.star.core.PlaybackQuality
import com.hgtv.star.core.PlaybackSpeed
import com.hgtv.star.core.SearchSource
import com.hgtv.star.core.VideoDecoderMode
import com.hgtv.star.core.VideoFrameMode
import com.hgtv.star.phone.ui.PhoneDialog
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneSettingSlider
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneTabSwipeHost
import com.hgtv.star.phone.ui.PhoneTopBar
import com.hgtv.star.phone.ui.PhoneSwitchRow
import com.hgtv.star.phone.ui.PhoneType
import com.hgtv.star.phone.ui.PhoneUiScale
import com.hgtv.star.phone.ui.applyPhoneNavigationBar
import com.hgtv.star.phone.ui.bindPhoneInsets
import com.hgtv.star.phone.ui.phoneEdgeToEdge
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneBottomInsetPx
import com.hgtv.star.phone.ui.phoneNavigationBarUsesLightIcons
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.shared.ProjectInfo
import com.hgtv.star.shared.compat.DeviceForm
import com.hgtv.star.shared.compat.DeviceFormSelection
import com.hgtv.star.shared.data.LocalReset
import com.hgtv.star.shared.data.RecoveryPermissions
import com.hgtv.star.shared.data.RecoverySnapshotManager
import com.hgtv.star.shared.architecture.AppRelaunch
import com.hgtv.star.content.api.PlatformSettingsProvider
import com.hgtv.star.shared.content.ContentService
import com.hgtv.star.shared.content.PlatformSettingsCoordinator
import com.hgtv.star.shared.feature.settings.SettingRowSpec
import com.hgtv.star.shared.feature.settings.SettingsController
import com.hgtv.star.shared.ui.SoftStyle
import com.hgtv.star.shared.ui.TvTheme
import com.hgtv.star.shared.ui.TvThemeStore
import com.hgtv.star.shared.update.AppUpdateController
import com.hgtv.star.shared.update.AppUpdateState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 手机设置页的四个大项，名称和内容边界与电视端 `SETTINGS_TABS` 一致。 */
enum class PhoneSettingsPage(val label: String, val hint: String) {
    PLAYBACK("播放交互", "播放与弹幕"),
    APPEARANCE("外观导航", "主题与列表"),
    RECOMMEND("内容推荐", "推荐与来源"),
    SYSTEM("系统高级", "数据与性能"),
}

private const val LAN_SYNC_SOURCE_TTL_MS = Long.MAX_VALUE
internal const val SETTINGS_DENSITY_SCALE = 1f
internal const val SETTINGS_TEXT_SCALE = 1f

/**
 * 设置页：**与 TV 端一一对应**。
 *
 * 电视端 `MainActivitySettings.kt` 里的四大组（播放交互 / 外观导航 / 内容推荐 / 系统高级）
 * 在这里全部重建了一遍，写的是**同一份落盘数据**（`Library` 的各个属性、`TvThemeStore`），
 * 因此在手机上改完，电视端读到的就是同一个值（同一台设备上两端不会同时存在，但备份与
 * 以后的多端同步都不会出现两套设置）。
 *
 * 两端只有**呈现方式**不同：
 *
 * * TV 是「四个大项 + 遥控器焦点」，手机是「四个大项 + 页签」——触摸屏没有焦点，
 *   当前页签与分组标题就是层级；
 * * TV 的「点开选一项」是右侧弹出的选择器，手机用同一套胶囊选项的 `PhoneDialog`；
 * * TV 的滑动条是自绘的 `SettingSlider`，手机用同一结构的 `PhoneSettingSlider`
 *   （手指点按或拖动），读数与区间完全一致。
 *
 * 遥控器按键、顶部导航显隐这类只在电视形态生效的项不在手机上重复列出。
 */
class PhoneSettingsActivity : PhoneActivity() {

    private lateinit var container: LinearLayout
    internal val settingsContainer get()=container
    internal val settingsContainerInitialized get()=::container.isInitialized
    /** 外层滚动容器：重建列表时用它保住当前的滚动位置。 */
    private lateinit var scroller: ScrollView
    internal val settingsScroller get()=scroller
    internal val settingsScrollerInitialized get()=::scroller.isInitialized
    /** 顶部导航栏：直接复用主界面的 PhoneTopBar，页签样式、字号与间距与推荐/分类/榜单页一致。 */
    private lateinit var topBar: PhoneTopBar
    internal val settingsTopBar get()=topBar
    internal val settingsTopBarInitialized get()=::topBar.isInitialized
    /** 设置页横向切页容器，与分类 / 榜单 / 我的页共用同一套滑动与邻页预览参数。 */
    private lateinit var swipeHost: PhoneTabSwipeHost
    private var landscape = false
    internal val settingsLandscape get()=landscape
    /** 当前分区面板；竖屏为 null，继续使用原来的平铺列表。 */
    private var sectionHost: LinearLayout? = null
    internal var settingsSectionHost: LinearLayout?
        get()=sectionHost
        set(value) { sectionHost=value }
    /** 横屏当前分节的两列流式容器；竖屏为 null，设置项保持整宽一行一个。 */
    internal var settingsFlow: LinearLayout? = null
    /** 横屏当前正在填的半行；已有两项后置空，下一次设置项自动换行。 */
    internal var settingsFlowRow: LinearLayout? = null
    private val library by lazy { PhoneServices.library(this) }
    internal val settingsLibrary get()=library
    private val settingsController by lazy { SettingsController(this, library) }
    internal val settingsControllerInstance get()=settingsController
    internal val platformSettingsCoordinator by lazy {
        PlatformSettingsCoordinator.forLibrary(library)
    }
    private var observedPlatformSourceId: String = ""
    private val platformSettingsObserver = PlatformSettingsProvider.Observer {
        runOnUiThread {
            if (!isDestroyed && library.isLoaded &&
                (page == PhoneSettingsPage.RECOMMEND || page == PhoneSettingsPage.SYSTEM)
            ) {
                renderSettings()
            }
        }
    }
    private val updateController by lazy { AppUpdateController.get(this) }
    internal val settingsUpdateController get()=updateController
    private var updateState=AppUpdateState()
    internal val settingsUpdateState get()=updateState
    internal var settingsResetStorageAsked=false
    internal var settingsDeviceIdBusy=false
    internal var enableBackgroundAfterPermission=false
    private var updateCollector: Job? = null
    private var page = PhoneSettingsPage.PLAYBACK
    internal var settingsPage: PhoneSettingsPage
        get()=page
        set(value) { page=value }
    private val syncHandler = Handler(Looper.getMainLooper())
    internal val settingsSyncHandler get()=syncHandler
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val settingsScope get()=scope

    /**
     * 设置页重建时恢复到的位置。
     *
     * 只记像素不够：字体或主题换档后每一行的高度会变，同一个 scrollY 已经指着另一项。
     * 这里记「第一项可见设置」的稳定 key 与它相对屏幕顶部的偏移，重建后按同一个 key 找回。
     */
    private var pendingScrollAnchor: ScrollAnchor? = null
    private var scrollRestoreListener: ViewTreeObserver.OnGlobalLayoutListener? = null
    internal var settingsScrollRestoreListener: ViewTreeObserver.OnGlobalLayoutListener?
        get()=scrollRestoreListener
        set(value) { scrollRestoreListener=value }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val storedPage = savedInstanceState?.getString(KEY_PAGE)
            ?: intent.getStringExtra(EXTRA_PAGE)
        page = PhoneSettingsPage.entries.firstOrNull { it.name == storedPage }
            ?: PhoneSettingsPage.PLAYBACK
        enableBackgroundAfterPermission =
            savedInstanceState?.getBoolean(KEY_BACKGROUND_PERMISSION_PENDING) ?: false
        PhoneStyle.ensure(this)
        phoneEdgeToEdge()
        landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (!landscape) applyPhoneNavigationBar(phoneNavigationBarUsesLightIcons())
        savedInstanceState?.let { state ->
            val key = state.getString(KEY_SCROLL_ANCHOR).orEmpty()
            if (key.isNotBlank()) {
                pendingScrollAnchor = ScrollAnchor(key, state.getInt(KEY_SCROLL_OFFSET, 0))
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(PhoneStyle.background)
        }

        topBar = PhoneTopBar(this).apply {
            hideAction()
        }
        buildPageTabs()
        root.addView(topBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val insetH = dp(PhoneDimen.pageInset(landscape))
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(
                insetH,
                dp(PhoneDimen.GAP_XS),
                insetH,
                dp(if (landscape) PhoneDimen.GAP_MD else 40) + phoneBottomInsetPx(),
            )
        }
        scroller = ScrollView(this).apply {
            isFillViewport = true
            clipChildren = true
            clipToPadding = true
            addView(container, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        swipeHost = PhoneTabSwipeHost(this).apply {
            clipChildren = true
            clipToPadding = true
            setContent(scroller)
            canSwipe = { direction ->
                val pages = PhoneSettingsPage.entries
                pages.indexOf(page) + direction in pages.indices
            }
            onSwipe = { direction ->
                val pages = PhoneSettingsPage.entries
                val target = (pages.indexOf(page) + direction).coerceIn(pages.indices)
                val next = pages[target]
                if (page != next) {
                    page = next
                    render(resetScroll = true)
                }
            }
            onFocusDirection = { direction ->
                val pages = PhoneSettingsPage.entries
                val target = (pages.indexOf(page) + direction).coerceIn(pages.indices)
                topBar.applyTabSelection(target)
            }
            previewProvider = ::previewFor
            refreshSwipeSetting()
        }
        root.addView(swipeHost, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        setContentView(root)
        root.bindPhoneInsets { bottom ->
            if (!landscape) {
                container.setPadding(
                    insetH,
                    dp(PhoneDimen.GAP_XS),
                    insetH,
                    dp(com.hgtv.star.core.AppConfig.Ui.Phone.PAD_40_DP) + bottom,
                )
            }
        }
        if (landscape) applyLandscapeImmersive()

        if (library.isLoaded) render()
        else library.loadAsync(onFailure = { runOnUiThread { render() } }, onReady = { runOnUiThread { render() } })
    }

    override fun onResume() {
        super.onResume()
        if (landscape) applyLandscapeImmersive()
        updateCollector?.cancel()
        updateCollector=settingsScope.launch {
            updateController.state.collect { state ->
                val hadUpdate=updateState.hasUpdate
                updateState=state
                if(hadUpdate!=state.hasUpdate && library.isLoaded) renderSettings()
            }
        }
        updateController.check()
        // 内核目录是纯静态 JSON；打开设置时顺手刷新一次，让“内核管理”的红点
        // 与目录里的 per-kernel versionCode 保持一致。只有数量变化才重建页面，
        // 避免每次进设置都把滚动位置弹回顶部。
        val kernelUpdatesBefore = com.hgtv.star.shared.player.PlayerKernels.updateCount(this)
        com.hgtv.star.shared.player.PlayerKernels.refreshCatalog(this) { result ->
            if (isDestroyed || result.isFailure || !library.isLoaded) return@refreshCatalog
            val after = com.hgtv.star.shared.player.PlayerKernels.updateCount(this)
            if (after != kernelUpdatesBefore) renderSettings()
        }
        val activeSource = uiContent.activeSourceId()
        if (observedPlatformSourceId.isNotBlank() && observedPlatformSourceId != activeSource) {
            uiContent.observePlatformSettings(observedPlatformSourceId, null)
        }
        observedPlatformSourceId = activeSource
        if (activeSource.isNotBlank()) {
            uiContent.observePlatformSettings(activeSource, platformSettingsObserver)
        }
    }

    override fun onPause() {
        if (observedPlatformSourceId.isNotBlank()) {
            uiContent.observePlatformSettings(observedPlatformSourceId, null)
        }
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && landscape) applyLandscapeImmersive()
    }

    // ---------------------------------------------------------------- 渲染

    private fun render(resetScroll: Boolean = false) {
        // 改一项就整页重建（值是同一份落盘数据，重建最省事），但**滚动位置要保住**：
        // 否则在页面下半部分拨一下开关，视线就被弹回顶部，用户会以为点错了。
        val anchor = if (resetScroll) null else pendingScrollAnchor ?: currentScrollAnchor()
        pendingScrollAnchor = null
        container.removeAllViews()
        sectionHost = null
        settingsFlow = null
        settingsFlowRow = null
        if (!library.isLoaded) {
            container.addView(TextView(this).apply {
                text = UiText.get(com.hgtv.star.shared.R.string.ui_0221)
                setTextColor(PhoneStyle.textFaint)
                phoneSize(com.hgtv.star.core.AppConfig.Ui.Phone.TEXT_BODY_SM_DP)
                gravity = Gravity.CENTER
                setPadding(0, dp(com.hgtv.star.core.AppConfig.Ui.Phone.PAD_40_DP), 0, 0)
            })
            return
        }

        renderPageSelector()
        if (::swipeHost.isInitialized) swipeHost.refreshSwipeSetting()
        // 设置页只保留一份 Schema：竖屏单列、横屏分节面板由 sectionImpl 自己适配，
        // 不再为同一页维护竖屏 / 横屏两套渲染函数。
        renderPageContent(page)

        restoreScroll(anchor, resetTop = resetScroll)
    }

    private fun renderPageContent(targetPage: PhoneSettingsPage) {
        when (targetPage) {
            PhoneSettingsPage.PLAYBACK -> renderUnifiedPlayback()
            PhoneSettingsPage.APPEARANCE -> renderUnifiedAppearance()
            PhoneSettingsPage.RECOMMEND -> renderUnifiedRecommend()
            PhoneSettingsPage.SYSTEM -> renderUnifiedSystem()
        }
        container.addView(TextView(this).apply {
            text = UiText.get(com.hgtv.star.shared.R.string.ui_0017)
            setTextColor(PhoneStyle.textFaint)
            phoneSize(com.hgtv.star.core.AppConfig.Ui.Phone.TEXT_MICRO_DP)
            setPadding(dp(PhoneDimen.GAP_SM), dp(com.hgtv.star.core.AppConfig.Ui.Phone.PAD_22_DP), dp(PhoneDimen.GAP_SM), 0)
        })
    }

    private fun previewFor(direction: Int): View? {
        if (!library.isLoaded) return null
        val pages = PhoneSettingsPage.entries
        val targetIndex = pages.indexOf(page) + direction
        val targetPage = pages.getOrNull(targetIndex) ?: return null
        val insetH = dp(PhoneDimen.pageInset(landscape))
        val previewContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(
                insetH,
                dp(PhoneDimen.GAP_XS),
                insetH,
                dp(if (landscape) PhoneDimen.GAP_MD else 40) + phoneBottomInsetPx(),
            )
        }
        val previewScroller = ScrollView(this).apply {
            isFillViewport = true
            clipChildren = true
            clipToPadding = true
            setBackgroundColor(PhoneStyle.background)
            addView(previewContainer, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        val savedContainer = container
        val savedSectionHost = sectionHost
        val savedFlow = settingsFlow
        val savedFlowRow = settingsFlowRow
        try {
            container = previewContainer
            sectionHost = null
            settingsFlow = null
            settingsFlowRow = null
            renderPageContent(targetPage)
        } finally {
            container = savedContainer
            sectionHost = savedSectionHost
            settingsFlow = savedFlow
            settingsFlowRow = savedFlowRow
        }
        return previewScroller
    }
    internal fun renderSettings(resetScroll: Boolean = false) = render(resetScroll)

    @Deprecated("Activity 的旧回调；不引 androidx.activity 也能用，见 feature-phone 的依赖说明")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        handleActivityResultImpl(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        if (Build.VERSION.SDK_INT >= 23) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        }
        if (requestCode == PhoneNotificationPermission.REQUEST_CODE) {
            val shouldEnable = enableBackgroundAfterPermission
            enableBackgroundAfterPermission = false
            if (shouldEnable && PhoneNotificationPermission.isGranted(this)) {
                settingsControllerInstance.setBackgroundAudio(true)
            } else {
                settingsControllerInstance.setBackgroundAudio(false)
                PhoneNotificationPermission.showRequired(
                    this,
                    PhoneNotificationPermission.Feature.BACKGROUND_PLAYBACK,
                )
            }
            renderSettings()
            return
        }
        if (requestCode != RecoveryPermissions.RESET_REQUEST_CODE) return
        RecoverySnapshotManager.onPermissionChanged(
            this,
            RecoveryPermissions.isGranted(grantResults),
        )
        performReset()
    }

    // ---------------------------------------------------------------- 控件

    private fun targetHost(): LinearLayout = targetHostImpl()
    private fun settingsDp(value: Number): Int = settingsDpImpl(value)
    private fun TextView.settingsTextSize(value: Number): TextView =
        settingsTextSizeImpl(value)
    private fun settingRowHeight(): Int = settingRowHeightImpl()
    private fun settingRowGap(): Int = settingRowGapImpl()

    private fun section(title: String) {
        sectionImpl(title)
    }

    private fun hint(text: String) {
        hintImpl(text)
    }

    /** 一行设置：与电视端设置按钮同一种胶囊行，左项名、右读数。 */
    private fun row(title: String, value: String, onClick: () -> Unit) {
        rowImpl(title, value, badge = false, onClick = onClick)
    }

    /** 整行开关：与电视端同一枚自绘轨道，点整行切换。 */
    private fun switch(title: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
        switchImpl(title, checked, onToggle = onToggle)
    }

    /** 动作行：与电视端设置项同一种单行胶囊，右侧小字说明去向。 */
    private fun action(title: String, subtitle: String, onClick: () -> Unit) {
        actionImpl(title, subtitle, badge = false, onClick = onClick)
    }

    /** 滑动条与电视端同一种整行控件：项名、轨道、读数在一块胶囊底板里。 */
    private fun slider(
        title: String, min: Float, max: Float, step: Float, value: Float,
        format: (Float) -> String,
        onChange: (Float) -> Unit
    ) {
        sliderImpl(title, min, max, step, value, format, onChange = onChange)
    }

    private fun anchorKey(kind: String, title: String): String = anchorKeyImpl(kind, title)

    internal fun openDeviceFormSelector() {
        val current=DeviceForm.ofStored(settingsLibrary.deviceForm)
        startActivityForResult(
            DeviceFormSelection.intent(
                this,
                firstRun=false,
                currentForm=current?.let { DeviceForm.storedValue(it) },
                tvStyle=false,
            ),
            REQUEST_DEVICE_FORM,
        )
    }

    /** 找出当前视口顶部第一枚带稳定 key 的设置项。 */
    private fun currentScrollAnchor(): ScrollAnchor? {
        return currentScrollAnchorImpl()
    }

    /**
     * 新内容完成布局后再滚动。
     *
     * 之前直接在 `post` 里恢复：那一刻新加的行还没 measure，ScrollView 的纵向范围仍是
     * 空的，scrollTo 会被夹回 0。这里等到目标行真正有高度再恢复，并只消费一次。
     */
    private fun restoreScroll(anchor: ScrollAnchor?, resetTop: Boolean = false) {
        restoreScrollImpl(anchor, resetTop)
    }

    private fun pick(title: String, labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
        pickImpl(title, labels, selected, onPick)
    }

    private fun confirm(title: String, message: String, danger: Boolean = false, onOk: () -> Unit) {
        confirmImpl(title, message, danger, onOk)
    }

    private fun toast(text: String) = toastImpl(text)

    // ---------------------------------------------------------------- 文案

    private fun genderLabel(v: String) = genderLabelImpl(v)

    private fun genderIndex(v: String) = genderIndexImpl(v)

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(KEY_PAGE, page.name)
        outState.putBoolean(KEY_BACKGROUND_PERMISSION_PENDING, enableBackgroundAfterPermission)
        currentScrollAnchor()?.let { anchor ->
            outState.putString(KEY_SCROLL_ANCHOR, anchor.key)
            outState.putInt(KEY_SCROLL_OFFSET, anchor.offset)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (observedPlatformSourceId.isNotBlank()) {
            uiContent.observePlatformSettings(observedPlatformSourceId, null)
            observedPlatformSourceId = ""
        }
        updateCollector?.cancel()
        updateCollector=null
        scope.cancel()
        syncHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        const val REQUEST_EXPORT = 7001
        const val REQUEST_IMPORT = 7002
        const val REQUEST_DEVICE_FORM = 7003
        const val KEY_SCROLL_ANCHOR = "settings-scroll-anchor"
        const val KEY_SCROLL_OFFSET = "settings-scroll-offset"
        const val KEY_PAGE = "settings-page"
        const val KEY_BACKGROUND_PERMISSION_PENDING = "background-permission-pending"
        const val TAG_THEME_GRID = "grid:theme"
        const val TAG_SETTINGS_FLOW_ROW = "settings-flow-row"
        const val TAG_SETTINGS_FLOW_SPACER = "settings-flow-spacer"
        const val EXTRA_PAGE = "settings-page-extra"

        fun open(context: Context, page: PhoneSettingsPage) {
            context.startActivity(Intent(context, PhoneSettingsActivity::class.java).apply {
                putExtra(EXTRA_PAGE, page.name)
            })
        }
    }

    /** 导出前先编好的 JSON：等用户在文件选择器里点完「保存」再写。 */
    private var pendingExport: String? = null
    internal var settingsPendingExport: String?
        get()=pendingExport
        set(value) { pendingExport=value }
}
