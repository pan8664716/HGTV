// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.page

import android.content.Context
import android.graphics.Typeface
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.hgtv.star.core.Series
import com.hgtv.star.phone.PhoneAccountSync
import com.hgtv.star.phone.ui.PhoneMainTabSwipeTarget
import com.hgtv.star.phone.PhoneServices
import com.hgtv.star.phone.ui.PhoneCards
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.phoneNav
import com.hgtv.star.phone.ui.PhoneTopBar
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.shared.content.uiContent
import com.hgtv.star.shared.data.AppRuntime
import com.hgtv.star.shared.data.account
import com.hgtv.star.shared.data.accountCache
import com.hgtv.star.shared.nav.Route
import com.hgtv.star.shared.shell.HomeShelfOrchestrator
import com.hgtv.star.shared.shell.ShellLayoutRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 手机「首页」：剧架页（清单驱动，协议 docs/壳布局声明协议-JSON方案.md §4.5）。
 *
 * 清单 `home.shelves` 声明行顺序与数据源：
 * * `source.type=="local"` + `params.column`（history / favorites / reserves / later）
 *   → 壳侧数据：history / favorites 是本机 + 账号合并；reserves（追剧）是账号预约，
 *   未登录或为空时整行隐藏；later 是本机稍后看；
 * * `source.type=="home"` + `params.shelfId` → 插件 `home()` 返回的剧架按 id 挑选
 *   （推荐 / 热播榜单）；声明之外的插件剧架不铺（清单是唯一编排来源）。
 *
 * 每行固定 20 张卡（产品规格）；空数据行不占位。无清单时该页不会被创建
 * （tab 0 仍是推荐流），因此不存在「无清单默认布局」。
 */
class PhoneHomePage(
    context: Context,
) : FrameLayout(context), PhoneMainTabSwipeTarget {

    private val topBar = PhoneTopBar(context)
    private val listHost = ScrollView(context).apply {
        clipToPadding = false
        isVerticalScrollBarEnabled = false
    }
    private val rows = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val emptyView = TextView(context).apply {
        text = "首页暂无内容，进入「我的」导入账号后即可铺出剧架"
        setTextColor(PhoneStyle.textDim)
        setPadding(context.dp(PhoneDimen.PAGE_INSET), context.dp(80), context.dp(PhoneDimen.PAGE_INSET), 0)
        visibility = GONE
    }
    private val loadingView = TextView(context).apply {
        text = "正在加载首页…"
        setTextColor(PhoneStyle.textDim)
        setPadding(context.dp(PhoneDimen.PAGE_INSET), context.dp(80), context.dp(PhoneDimen.PAGE_INSET), 0)
    }
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loadJob: Job? = null
    private var refreshJob: Job? = null
    private val sourceId = uiContent.activeSourceId()

    override var canSwipeToMainTab: ((Int) -> Boolean)? = null
    override var onSwipeToMainTab: ((Int) -> Unit)? = null

    init {
        setBackgroundColor(PhoneStyle.background)
        topBar.setTitle("首页")
        addView(
            topBar,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        addView(
            loadingView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        listHost.addView(
            rows,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        addView(
            listHost,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        addView(
            emptyView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
    }

    /** 切到首页：刷一次账号栏（登录才有数据）并重铺剧架。 */
    fun onShown() {
        ensureScope()
        refreshAccountIfSignedIn()
        load()
    }

    private fun ensureScope() {
        if (scope.coroutineContext[Job]?.isActive != true) {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        }
    }

    private fun signedIn(): Boolean = runCatching {
        val library = PhoneServices.library(context)
        library.account().configured || com.hgtv.star.shared.session.SessionGateway.isSignedIn()
    }.getOrDefault(false)

    /** 登录时后台补一次历史 / 收藏 / 预约；失败静默（首页用的是缓存兜底）。 */
    private fun refreshAccountIfSignedIn() {
        if (!signedIn()) return
        if (refreshJob?.isActive == true) return
        refreshJob = scope.launch {
            runCatching {
                val controller = AppRuntime.accountController(context)
                controller.ensureBoundCredentials()
                withContext(Dispatchers.IO) {
                    runCatching {
                        controller.refresh(setOf("历史", "收藏", "预约"))
                    }
                }
                load()
            }
        }
    }

    /** 一行剧架的渲染模型。 */
    private data class HomeRow(
        val key: String,
        val title: String,
        val items: List<Series>,
    )

    private fun load() {
        loadJob?.cancel()
        loadJob = scope.launch {
            val rowsData = withContext(Dispatchers.IO) { assembleRows() }
            renderRows(rowsData)
        }
    }

    private fun assembleRows(): List<HomeRow> {
        val manifestHome = runCatching {
            ShellLayoutRuntime.manifestHome(context, userLayers = userLayers())
        }.getOrNull() ?: return emptyList()
        val pluginBoards = runCatching { uiContent.home() }
            .map { result -> result.shelves.associateBy { sourced -> sourced.value.id } }
            .getOrDefault(emptyMap())
        val library = runCatching { PhoneServices.library(context) }.getOrNull()
        val account = PhoneAccountSync.data
            ?: runCatching { library?.accountCache() }.getOrNull()?.data

        val rowsData = mutableListOf<HomeRow>()
        manifestHome.shelves.forEach { section ->
            val source = section.source ?: return@forEach
            val title = section.title.ifBlank { section.id }
            val hiddenFilter: (Series) -> Boolean = { series ->
                runCatching { library?.hidden(series) == true }.getOrDefault(false)
            }
            val items: List<Series> = when (source.type) {
                "local" -> when (source.params["column"]) {
                    "history" -> com.hgtv.star.shared.account.AccountMerge.history(
                        library?.history().orEmpty(),
                        account?.history.orEmpty(),
                        sourceId,
                    ).map { it.series }
                    "favorites" -> com.hgtv.star.shared.account.AccountMerge.favorites(
                        library?.favorites().orEmpty(),
                        account?.favorites.orEmpty(),
                        sourceId,
                    )
                    "later" -> library?.later().orEmpty().filter { it.platformId == sourceId }
                    // 预约（追剧）：账号数据，未登录 / 为空时整行隐藏。
                    "reserves" -> account?.reserves.orEmpty().map { it.series }
                    else -> emptyList()
                }
                "home" -> pluginBoards[source.params["shelfId"].orEmpty()]?.value?.items.orEmpty()
                else -> emptyList()
            }.filterNot(hiddenFilter)
            if (items.isEmpty()) return@forEach
            rowsData += HomeRow(section.id, title, items.take(HOME_SHELF_SIZE))
        }
        return rowsData
    }

    private fun userLayers(): List<com.hgtv.star.core.shell.ShellLayoutLayer> = runCatching {
        val store = com.hgtv.star.shell.ShellConfigStore.get(context)
        listOf(
            store.globalLayer(),
            store.formLayer(com.hgtv.star.core.shell.ShellForm.PHONE_PORTRAIT),
        )
    }.getOrDefault(emptyList())

    private fun renderRows(rowsData: List<HomeRow>) {
        rows.removeAllViews()
        loadingView.visibility = GONE
        emptyView.visibility = if (rowsData.isEmpty()) VISIBLE else GONE
        val artwork = PhoneServices.artwork(context)
        val inset = context.dp(PhoneDimen.PAGE_INSET)
        rowsData.forEach { row ->
            val section = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                clipToPadding = false
            }
            val heading = TextView(context).apply {
                text = row.title
                setTextColor(PhoneStyle.text)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(inset, context.dp(PhoneDimen.GAP_XS), inset, context.dp(PhoneDimen.GAP_XS))
            }
            section.addView(
                heading,
                LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            val strip = PhoneCards.row(
                context = context,
                artwork = artwork,
                items = row.items,
                currentId = "",
                onOpen = { series ->
                    context.phoneNav().open(Route.Detail(series.id, series.title, series.platformId))
                },
            )
            section.addView(
                strip,
                LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            rows.addView(
                section,
                LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
    }

    companion object {
        /** 产品规格：首页每个剧架固定 20 张卡。 */
        const val HOME_SHELF_SIZE = 20
    }
}
