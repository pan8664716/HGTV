// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.page

import android.content.Context
import com.hgtv.star.shared.content.uiContent
import android.widget.LinearLayout
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.CatalogPage
import com.hgtv.star.core.CatalogPaging
import com.hgtv.star.core.ComicRanking
import com.hgtv.star.core.RANK_PAGE_SIZE
import com.hgtv.star.phone.PhoneServices
import com.hgtv.star.shared.content.ContentService
import com.hgtv.star.shared.content.RankTab
import com.hgtv.star.shared.feature.rank.RankStore
import com.hgtv.star.shared.feature.rank.ServiceRankBackend
import com.hgtv.star.phone.phoneNav
import com.hgtv.star.shared.nav.Route
import com.hgtv.star.phone.ui.PhoneCardMenu
import com.hgtv.star.phone.ui.PhoneMainTabSwipeTarget
import com.hgtv.star.phone.ui.PhonePosterFeed
import com.hgtv.star.phone.ui.PhoneTabSwipeHost
import com.hgtv.star.phone.ui.PhoneTopBar
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.tabBarInset

/**
 * 榜单页：顶部入口由当前内容插件声明，宿主只负责画与翻页。
 *
 * 红果插件返回八个榜单（推荐 / 热播 / 预约 / 新剧 / 热搜 / 追更 / 必看 / 收藏）；
 * 其他插件可以返回任意数量、任意标题，页面不再写死 `RankBoard`。
 *
 * 顶栏与分类页一样固定常驻，不随海报列表滚动自动收起。
 */
class PhoneRankPage(
    context: Context,
    initialState: State? = null,
) : LinearLayout(context), PhoneMainTabSwipeTarget {

    data class State(
        val selected: Int,
        val feed: PhonePosterFeed.Snapshot,
        val feeds: Map<String, PhonePosterFeed.Snapshot> = emptyMap(),
    )

    private val topBar = PhoneTopBar(context)
    private val feed = PhonePosterFeed(context)
    private val swipeHost = PhoneTabSwipeHost(context)
    override var canSwipeToMainTab: ((Int) -> Boolean)? = null
    override var onSwipeToMainTab: ((Int) -> Unit)? = null
    private var selected = initialState?.selected ?: 0
    private val feedCache = linkedMapOf<String, PhonePosterFeed.Snapshot>().apply {
        putAll(initialState?.feeds.orEmpty())
    }

    private val boards: List<RankTab> = uiContent.rankTabs()
    private val rankStore: RankStore by lazy {
        val lib = PhoneServices.library(context)
        RankStore(
            ServiceRankBackend(
                hiddenProvider = { runCatching { lib.hidden() }.getOrDefault(emptySet()) },
                legacyCached = { legacy -> runCatching { lib.cachedHome(legacy) }.getOrNull() },
                legacySaver = { legacy, page ->
                    post { lib.cacheHome(legacy, page.items, page.hasMore, page.ranking) }
                },
            ),
        )
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(com.hgtv.star.phone.ui.PhoneStyle.background)

        feed.ranked = true
        // 分类 / 榜单默认 2 列：封面够大，一屏也能扫到几张。
        // 列数跟着设置：竖屏 1–3，横屏映射为 4–6，与分类页同一份。
        feed.applyColumnsFromSettings()
        applySystemBottomInset(0)
        // 点海报先进详情页（与 TV 一致）。
        feed.onOpen = { series ->
            context.phoneNav().open(Route.Detail(series.id, series.title, series.platformId))
        }
        // 长按：榜单多一项「不在热播榜中显示」（`library.hide`，与 TV 的隐藏同一份落盘值）。
        // 隐藏之后只把那一格从列表里摘掉（`removeItem`）：重取整页会闪一下、位置顶回顶部。
        // 「收藏 / 稍后看」只是状态变化，重绑可见项即可。
        feed.onLongPress = { series ->
            PhoneCardMenu.show(
                anchor = feed,
                series = series,
                hotList = true,
                onChanged = { selectBoard(selected) },
                onItemChanged = { feed.refreshItems() },
                onItemRemoved = { id -> feed.removeItem(id) },
            )
        }

        topBar.setTabs(boards.map { it.label }, selected) { index ->
            if(index!=selected) selectBoard(index)
        }
        topBar.hideAction()
        swipeHost.setContent(feed)
        swipeHost.canSwipe = { direction -> selected + direction in boards.indices }
        swipeHost.onSwipe = { direction ->
            selectBoard((selected + direction).coerceIn(boards.indices))
        }
        swipeHost.onFocusDirection = { direction ->
            topBar.applyTabSelection((selected + direction).coerceIn(boards.indices))
        }
        swipeHost.previewProvider = ::previewFor
        swipeHost.previewReleaser = { (it as? PhonePosterFeed)?.release() }
        swipeHost.canHandOffSwipe = { direction ->
            onSwipeToMainTab != null && canSwipeToMainTab?.invoke(direction) == true
        }
        swipeHost.onHandOffSwipe = { direction -> onSwipeToMainTab?.invoke(direction) }
        swipeHost.refreshSwipeSetting()
        // 顶栏在上、网格在下：垂直排列，网格不会被顶栏盖住。
        addView(topBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(swipeHost, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        val restored = initialState?.feed
        if (boards.isEmpty()) {
            feed.restore(
                PhonePosterFeed.Snapshot(
                    items = emptyList(),
                    page = 1,
                    ended = true,
                    heatBy = emptyMap(),
                    emptyVisible = true,
                    emptyText = if (uiContent.needsOnboarding()) {
                        "尚未安装内容平台，请前往「我的 → 设置 → 内容平台管理」安装或添加源"
                    } else {
                        "当前内容来源暂不支持榜单"
                    },
                    loaded = true,
                ),
            )
        } else if (restored?.loaded == true) {
            feedCache[boards[selected.coerceIn(boards.indices)].id] = restored
            restoreBoard(selected.coerceIn(boards.indices), restored)
        } else {
            selectBoard(selected.coerceIn(boards.indices))
        }
    }

    internal fun applySystemBottomInset(@Suppress("UNUSED_PARAMETER") bottomInsetPx: Int) {
        feed.bottomInset = context.tabBarInset() + context.dp(AppConfig.Ui.Phone.GAP_MD_DP)
    }

    fun snapshotState(): State {
        rememberCurrentFeed()
        return State(
            selected = selected,
            feed = feed.snapshot(),
            feeds = feedCache.toMap(),
        )
    }

    private fun restoreBoard(index: Int, snapshot: PhonePosterFeed.Snapshot) {
        selected = index
        topBar.applyTabSelection(index)
        val board = boards[index]
        feed.ranked = true
        feed.restore(snapshot,loaderFor(board))
    }

    private fun selectBoard(index: Int) {
        rememberCurrentFeed()
        selected = index
        topBar.applyTabSelection(index)
        showSelectedBoard()
    }

    private fun showSelectedBoard() {
        val board = boards[selected]
        // 榜单都显示服务端名次。
        feed.ranked = true
        val loader=loaderFor(board)
        val cachedFeed=feedCache[board.id]
        if(cachedFeed?.loaded==true) {
            feed.restore(cachedFeed,loader)
            return
        }
        val cached = rankStore.cachedPage(board)
        if (cached != null) {
            feed.restore(snapshotOf(cached), loader = loader)
            return
        }
        feed.load(loader)
    }

    private fun snapshotOf(page: CatalogPage): PhonePosterFeed.Snapshot =
        PhonePosterFeed.Snapshot(
            items=page.items,
            // 旧缓存可能只有 20 条：下一次先补第 1 页；完整首屏则从第 2 页续接。
            page=CatalogPaging.nextPageForRestored(page.items.size,page.hasMore,RANK_PAGE_SIZE),
            ended=!page.hasMore,
            heatBy=page.ranking?.positions?.mapValues { it.value.heat }.orEmpty(),
            ranking=page.ranking,
            emptyVisible=false,
            emptyText="",
            loaded=true,
        )

    private fun rememberCurrentFeed() {
        val snapshot=feed.snapshot()
        if(!snapshot.loaded) return
        val board=boards.getOrNull(selected) ?: return
        feedCache.remove(board.id)
        feedCache[board.id]=snapshot
        while(feedCache.size>8) {
            feedCache.remove(feedCache.keys.firstOrNull() ?: break)
        }
    }

    /**
     * 榜单取数统一出口：第 1 页同步更新首页 / 榜单共用的持久缓存，
     * 后续页只负责续接当前 [PhonePosterFeed]。
     */
    private fun loaderFor(board: RankTab): suspend (Int, ComicRanking?) -> CatalogPage? {
        return { page, previous ->
            rankStore.fetchPage(board = board, page = page, previousRanking = previous)
        }
    }

    private fun previewFor(direction: Int): PhonePosterFeed? {
        val index = selected + direction
        if (index !in boards.indices) return null
        val board = boards[index]
        val loader = loaderFor(board)
        val preview = PhonePosterFeed(context).apply {
            ranked = true
            applyColumnsFromSettings()
            bottomInset = context.tabBarInset() + context.dp(AppConfig.Ui.Phone.GAP_MD_DP)
        }
        val cachedFeed = feedCache[board.id]
        if (cachedFeed?.loaded == true) {
            preview.restore(cachedFeed, loader)
            return preview
        }
        val cached = rankStore.cachedPage(board)
        if (cached != null) {
            preview.restore(snapshotOf(cached), loader)
            return preview
        }
        preview.load(loader)
        return preview
    }

    fun scrollToTop() = feed.scrollToTop()

    fun applyColumnsFromSettings() {
        feed.applyColumnsFromSettings()
        swipeHost.refreshSwipeSetting()
    }

    /** 从设置页返回时重新对齐「列表每行」。 */
    fun onShown() {
        applyColumnsFromSettings()
        feed.refreshVisibleCovers()
    }

    override fun onDetachedFromWindow() {
        swipeHost.cancelSwipe()
        super.onDetachedFromWindow()
    }
}
