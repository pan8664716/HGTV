// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.content.Context
import com.hgtv.star.shared.content.uiContent
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.hgtv.star.content.api.PageRequest
import com.hgtv.star.core.AppConfig
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneGlyph
import com.hgtv.star.phone.ui.PhonePageBlockRenderer
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.attachSoftPress
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneTopBar
import com.hgtv.star.phone.ui.applyPhoneNavigationBar
import com.hgtv.star.phone.ui.bindPhoneInsets
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneBottomInsetPx
import com.hgtv.star.phone.ui.phoneEdgeToEdge
import com.hgtv.star.phone.ui.phoneNavigationBarUsesLightIcons
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.shared.content.ContentService
import com.hgtv.star.shared.content.PluginActionOutcome
import com.hgtv.star.shared.content.PluginActionSpec
import com.hgtv.star.shared.content.PluginBlockSpec
import com.hgtv.star.shared.nav.Route
import com.hgtv.star.shared.ui.SoftStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 手机 / 平板端托管插件自定义页面的宿主容器。
 *
 * 与详情 / 设置页沿用完全相同的顶部返回栏、色彩、新拟态材质和 inset 适配。
 */
class PhonePluginPageActivity : PhoneActivity() {

    companion object {
        const val EXTRA_PLATFORM_ID = "platform_id"
        const val EXTRA_PAGE_ID = "page_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_PARAMS = "params_bundle"

        fun intent(
            context: Context,
            platformId: String,
            pageId: String,
            title: String = "",
            params: Map<String, String> = emptyMap(),
        ): Intent = Intent(context, PhonePluginPageActivity::class.java).apply {
            putExtra(EXTRA_PLATFORM_ID, platformId)
            putExtra(EXTRA_PAGE_ID, pageId)
            putExtra(EXTRA_TITLE, title)
            if (params.isNotEmpty()) {
                val bundle = Bundle()
                params.forEach { (k, v) -> bundle.putString(k, v) }
                putExtra(EXTRA_PARAMS, bundle)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var topBar: PhoneTopBar
    private lateinit var refreshLayout: SwipeRefreshLayout
    private lateinit var scroller: ScrollView
    private lateinit var column: LinearLayout
    private lateinit var stateText: TextView
    private lateinit var loadMoreButton: TextView

    private var platformId: String = ""
    private var pageId: String = ""
    private var initialTitle: String = ""
    private var params: Map<String, String> = emptyMap()
    private val renderedBlocks = ArrayList<PluginBlockSpec>()
    private var nextCursor: String = ""
    private var hasMore: Boolean = false
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        PhoneStyle.ensure(this)
        super.onCreate(savedInstanceState)
        phoneEdgeToEdge()
        applyPhoneNavigationBar(phoneNavigationBarUsesLightIcons())
        readArgs(intent)
        buildUi()
        loadPage(reset = true)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent ?: return
        setIntent(intent)
        readArgs(intent)
        topBar.setTitle(initialTitle.ifBlank { "专题页" })
        loadPage(reset = true)
    }

    private fun readArgs(source: Intent) {
        platformId = source.getStringExtra(EXTRA_PLATFORM_ID)
            ?.ifBlank { uiContent.activeSourceId() }
            ?: uiContent.activeSourceId()
        pageId = source.getStringExtra(EXTRA_PAGE_ID).orEmpty()
        initialTitle = source.getStringExtra(EXTRA_TITLE).orEmpty()
        val extraBundle = source.getBundleExtra(EXTRA_PARAMS)
        params = buildMap {
            extraBundle?.keySet()?.forEach { key ->
                extraBundle.getString(key)?.let { value -> put(key, value) }
            }
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(PhoneStyle.background)
            clipChildren = false
            clipToPadding = false
        }

        topBar = PhoneTopBar(this).apply {
            setTitle(initialTitle.ifBlank { "专题页" })
            setAction(PhoneGlyph.Kind.BACK, "返回") { finish() }
        }
        root.addView(topBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))

        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(
                dp(AppConfig.Ui.Phone.PAD_14_DP),
                dp(AppConfig.Ui.Phone.PAD_10_DP),
                dp(AppConfig.Ui.Phone.PAD_14_DP),
                dp(AppConfig.Ui.Phone.PAD_24_DP),
            )
        }
        scroller = ScrollView(this).apply {
            clipToPadding = false
            addView(column, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
        refreshLayout = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(PhoneStyle.accent)
            setProgressBackgroundColorSchemeColor(PhoneStyle.surfaceHigh)
            setOnRefreshListener { loadPage(reset = true) }
            addView(scroller, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ))
        }
        root.addView(refreshLayout, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f,
        ))

        stateText = TextView(this).apply {
            setTextColor(PhoneStyle.textDim)
            phoneSize(AppConfig.Ui.Phone.TEXT_BODY_DP)
            gravity = Gravity.CENTER
            setPadding(
                dp(PhoneDimen.GAP_XL),
                dp(AppConfig.Ui.Phone.PluginPage.EMPTY_PAD_V_DP),
                dp(PhoneDimen.GAP_XL),
                dp(AppConfig.Ui.Phone.PluginPage.EMPTY_PAD_V_DP),
            )
            visibility = View.GONE
        }
        loadMoreButton = TextView(this).apply {
            text = "加载更多"
            setTextColor(PhoneStyle.accent)
            phoneSize(AppConfig.Ui.Phone.TEXT_BODY_SM_DP)
            gravity = Gravity.CENTER
            setPadding(
                dp(AppConfig.Ui.Phone.GAP_XL_DP),
                dp(AppConfig.Ui.Phone.PAD_10_DP),
                dp(AppConfig.Ui.Phone.GAP_XL_DP),
                dp(AppConfig.Ui.Phone.PAD_10_DP),
            )
            applySoft(SoftStyle.RAISED, PhoneStyle.surface, PhoneStyle.RADIUS_PILL, PhoneStyle.SOFT_BAND_COMPACT)
            attachSoftPress()
            visibility = View.GONE
            setOnClickListener {
                if (hasMore && !loading) loadPage(reset = false)
            }
        }
        setContentView(root)
        root.bindPhoneInsets { bottom ->
            column.setPadding(
                dp(AppConfig.Ui.Phone.PAD_14_DP),
                dp(AppConfig.Ui.Phone.PAD_10_DP),
                dp(AppConfig.Ui.Phone.PAD_14_DP),
                dp(AppConfig.Ui.Phone.PAD_24_DP) + bottom + phoneBottomInsetPx(),
            )
        }
    }

    private fun currentFormFactor(): String =
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            PageRequest.FORM_PHONE_LANDSCAPE
        } else {
            PageRequest.FORM_PHONE_PORTRAIT
        }

    private fun loadPage(reset: Boolean) {
        if (pageId.isBlank()) {
            renderEmpty("未指定插件页面标识")
            return
        }
        if (loading && !reset) return
        loading = true
        if (reset) {
            nextCursor = ""
            hasMore = false
            if (renderedBlocks.isEmpty()) {
                stateText.text = "正在加载…"
                stateText.visibility = View.VISIBLE
            }
        }
        refreshLayout.isRefreshing = true
        val cursorToLoad = if (reset) "" else nextCursor
        val reqForm = currentFormFactor()
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                ContentService.loadPluginPage(
                    sourceId = platformId,
                    pageId = pageId,
                    formFactor = reqForm,
                    cursor = cursorToLoad,
                    params = params,
                )
            }
            if (isFinishing || isDestroyed) return@launch
            loading = false
            refreshLayout.isRefreshing = false
            if (loaded == null) {
                if (reset && renderedBlocks.isEmpty()) renderEmpty("该页面暂不可用或加载失败")
                else Toast.makeText(this@PhonePluginPageActivity, "加载失败", Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (loaded.title.isNotBlank()) topBar.setTitle(loaded.title)
            if (reset) renderedBlocks.clear()
            renderedBlocks += loaded.blocks
            hasMore = loaded.hasMore
            nextCursor = loaded.nextCursor
            renderContent()
        }
    }

    private fun renderEmpty(message: String) {
        column.removeAllViews()
        stateText.text = message
        stateText.visibility = View.VISIBLE
        column.addView(stateText, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
    }

    private fun renderContent() {
        if (renderedBlocks.isEmpty()) {
            renderEmpty("暂无内容")
            return
        }
        stateText.visibility = View.GONE
        PhonePageBlockRenderer.renderBlocks(
            context = this,
            container = column,
            blocks = renderedBlocks,
            onAction = ::handleAction,
        )
        loadMoreButton.visibility = if (hasMore) View.VISIBLE else View.GONE
        if (hasMore) {
            (loadMoreButton.parent as? ViewGroup)?.removeView(loadMoreButton)
            column.addView(loadMoreButton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(PhoneDimen.GAP_MD)
            })
        }
    }

    private fun handleAction(action: PluginActionSpec) {
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                ContentService.dispatchPluginPageAction(platformId, action)
            }
            if (isFinishing || isDestroyed) return@launch
            when (outcome) {
                is PluginActionOutcome.OpenDetail ->
                    phoneNav().open(Route.Detail(outcome.seriesId, outcome.title, outcome.platformId))
                is PluginActionOutcome.PlayEpisode -> phoneNav().open(
                    Route.Player(
                        seriesId = outcome.seriesId,
                        title = outcome.title,
                        platformId = outcome.platformId,
                        episode = outcome.episode,
                        positionMs = outcome.positionMs,
                    ),
                )
                is PluginActionOutcome.OpenPage -> {
                    if (outcome.message.isNotBlank()) {
                        Toast.makeText(this@PhonePluginPageActivity, outcome.message, Toast.LENGTH_SHORT).show()
                    }
                    phoneNav().open(Route.PluginPage(outcome.platformId, outcome.pageId, outcome.title, outcome.params))
                }
                is PluginActionOutcome.FilterCatalog -> {
                    phoneNav().open(Route.Home)
                }
                is PluginActionOutcome.OpenUrl -> {
                    val uri = runCatching { Uri.parse(outcome.url) }.getOrNull()
                    val scheme = uri?.scheme?.lowercase()
                    if (scheme == "http" || scheme == "https") {
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    }
                }
                is PluginActionOutcome.CommandCompleted -> {
                    if (outcome.message.isNotBlank()) {
                        Toast.makeText(this@PhonePluginPageActivity, outcome.message, Toast.LENGTH_SHORT).show()
                    }
                    if (outcome.reloadPage) loadPage(reset = true)
                }
                PluginActionOutcome.Unhandled -> Unit
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
