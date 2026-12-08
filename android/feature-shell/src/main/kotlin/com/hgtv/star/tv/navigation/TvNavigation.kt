// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import com.hgtv.star.shared.ui.UiText
import android.app.Activity
import android.view.*
import android.widget.*
import com.hgtv.star.core.*
import com.hgtv.star.tv.TvMainActivity.CatalogState
import com.hgtv.star.tv.ToggleChip
import com.hgtv.star.tv.list.showCatalog
import com.hgtv.star.shared.compat.attachedToWindow
import com.hgtv.star.shared.data.thirdPartyAccepted
import com.hgtv.star.shared.content.RankTab
import com.hgtv.star.shared.content.toRankTab
import com.hgtv.star.core.shell.ShellForm
import com.hgtv.star.shell.ShellConfigStore

// 本文件是从 TvMainActivity.kt 拆出来的「顶部五个入口、切换页面、分类与榜单芯片、页头导航与页标题」这一块。
// 这些成员仍然属于 TvMainActivity，只是以扩展成员（TvMainActivity.xxx）的形式放在这里，
// 逻辑与拆之前逐行一致；改这里等于改 Activity 本体。

fun TvMainActivity.switchTab(next: Int) {
    if(tab==TAB_HOME && next!=TAB_HOME) homeFocusRequested=false
    // 本次运行第一次进这一页（见 [tabVisited]）。
    val firstVisit=tabVisited.add(next)
    // 首次进入分类页：回到当前平台第一个一级入口；有缓存时直接铺出小分类。
    if(firstVisit && next==TAB_CATEGORY) {
        val sourceId=com.hgtv.star.shared.content.ContentService.activeSourceId()
        val firstTab=com.hgtv.star.shared.content.ContentService.catalogTabs(sourceId).firstOrNull()
        categorySelection=CategorySelection.initialFor(sourceId, firstTab?.catalogId)
        categoryPanel=CategoryPanelCache.load(categorySelection.genre, sourceId)
    }
    if(next!=TAB_RANK && tab==TAB_RANK) boardButtons.values.firstOrNull { it.hasFocus() }?.clearFocus()
    if(next!=TAB_CATEGORY && tab==TAB_CATEGORY) {
        categoryFilterButtons.values.flatMap { it.values }.firstOrNull { it.hasFocus() }?.clearFocus()
    }
    // 从本机记录集合页（收藏 / 历史 / 稍后观看）切到顶部入口：集合页挂在首页标签上，
    // 但它是独立的一层。不清理的话，目标页仍会按 [collection] 渲染——标题还是集合名、
    // 内容还是那一份本机记录，用户读到的就是「点分类 / 榜单，显示的还是当前的数据」。
    // 同时丢掉目标标签缓存的那份内容 / 页码：集合页的列表不属于任何顶部标签，
    // 目标页若要内容就重新取一份（见下面的 [needsLoad]）。
    if(collection!=null) {
        collection=null
        catalogFocus=""
        tabState.remove(next); tabFocus.remove(next)
    }
    // 从别的页面重新进搜索页：输入框清空，回到「热搜词 + 空结果」的初始状态。
    // 上一次的关键词与它那一页结果都属于上一次搜索，留着会让用户以为这次还是搜那个词；
    // 输入框的初值就取自 [query]（见 searchBar），因此这里必须连同缓存一起清掉。
    // 只处理「从别的标签进来」：搜索页内部按搜索键、从详情 / 播放返回都还在同一次搜索里。
    if(next==TAB_SEARCH && tab!=TAB_SEARCH) {
        query=""
        hongguoDraft=""
        hongguoLandFirstCard=false
        tabState.remove(TAB_SEARCH); tabFocus.remove(TAB_SEARCH)
    }
    // 换榜单 / 换分类的请求还在路上时，屏上那份列表属于**上一条**选择：
    // 照存会让用户切回来时看到别的分类 / 榜单的剧集。这时只存一个空页占位，
    // 切回来自然会重新取一次（见 [chipFocusKey]）。
    tabState[tab]=CatalogState(page,if(chipFocusKey!=null) emptyList() else catalog,hasMore,ranking); tabFocus[tab]=catalogFocus
    tab=next; val saved=tabState[next]; page=saved?.page ?: 1; catalog=saved?.items ?: emptyList(); hasMore=saved?.hasMore ?: false; ranking=saved?.ranking; catalogFocus=tabFocus[next].orEmpty()
    val pageSize=if(next==TAB_RANK) RANK_PAGE_SIZE else CATALOG_FIRST_PAGE_SIZE
    catalogPageOneFresh=saved?.let { it.page>1 || it.items.size>=pageSize } ?: false
    var seededRank=false
    if(next==TAB_RANK && catalog.isEmpty()) {
        cachedRankPage(rankTab)?.let { cached ->
            catalog=cached.items
            // 旧首页缓存只有 20 条：先允许补拉第 1 页，避免直接跳第 2 页漏内容。
            hasMore=cached.hasMore || cached.items.size<RANK_PAGE_SIZE
            ranking=cached.ranking
            seededRank=true
            catalogPageOneFresh=false
        }
    }
    // 首页的八个剧架就在内存里（[homeFeed]），切回来不需要重新打八次网络；
    // 想要最新的一份按顶部圆形「刷新」。搜索页与榜单页仍然是「没内容才去取」。
    val needsLoad=when(next) {
        TAB_HOME -> !isHomeLoaded()
        TAB_RANK -> catalog.isEmpty() || seededRank
        TAB_CATEGORY -> catalog.isEmpty()
        TAB_SEARCH -> query.isNotBlank() && catalog.isEmpty()
        else -> false
    }
    // 落点分两种：
    // - **首次**进分类 / 榜单 / 我的页：焦点落在页头那枚芯片上——分类页是二级分类的「全部」
    //   （默认选中「漫剧 · 全部」），榜单页是当前榜单「漫剧」，我的页是第一栏「历史」。
    //   这三页都是「先挑一个再看」，焦点直接跳到内容第一张卡会让人不知道自己看的是哪一类。
    // - 其余情况（含首页、搜索页、再次进这几页）：落到内容第一张卡，用户是来看内容的。
    if(firstVisit && (next==TAB_RANK || next==TAB_CATEGORY || next==TAB_PROFILE)) {
        chipFocusKey=when(next) {
            TAB_RANK -> "board:"+rankTab.id
            TAB_CATEGORY -> categoryChipKey(CategorySelection.TYPE_GENRE,categorySelection.genre)
            else -> "account:"+accountTab
        }
        focusFirstCardOnLanding=false
    } else if(needsLoad) focusFirstCardOnLanding=true
    showCatalog(load=needsLoad,keepCatalog=seededRank)
    if(next==TAB_PROFILE) {
        main.post {
            if(!isDestroyed && foreground && tab==TAB_PROFILE) loadCurrentAccountTab()
        }
    }
    // 进「我的」页先交代一次「这是第三方客户端」：这一页是唯一会用到账号（登录 / 收藏 / 历史）
    // 的入口，声明放在这里最贴题。确认过就不再弹（见 [ensureThirdPartyAccepted]）。
    //
    // 用 `post` 而不是当场弹：这一次 `showCatalog` 刚把页面建好，弹窗要等它挂上窗口
    // 才有锚点；而且焦点落点也在这之后才定，抢在它前面弹会让关掉弹窗时焦点无处可去。
    if(next==TAB_PROFILE && !library.thirdPartyAccepted) {
        main.post {
            if(isDestroyed || tab!=TAB_PROFILE) return@post
            ensureThirdPartyAccepted(navEntry()) {}
        }
    }
}
/**
 * 切换排行榜页看的榜单。首页八个剧架的「查看全部」走的也是这里——
 * 它们与榜单页读的是同一份数据（[ContentRepository.rank]），只是入口不同。
 *
 * [fromHome] 为真表示这是从首页剧架进来的：顺手把顶部标签切到排行榜，
 * 让用户看到的就是榜单页本身（页面名、来源行、底部加载都是同一套）。
 */
fun TvMainActivity.switchRankBoard(board: RankBoard,fromHome: Boolean=false) =
    switchRankTab(board.toRankTab(), fromHome)

/**
 * 切换排行榜页看的榜单。榜单入口来自当前插件（[com.hgtv.star.shared.content.ContentService.rankTabs]），
 * 不再写死红果的八个枚举；首页剧架仍按旧 [RankBoard] 走 [switchRankBoard] 包装。
 */
fun TvMainActivity.switchRankTab(tab: RankTab,fromHome: Boolean=false) {
    if(rankTab.id==tab.id && !fromHome && this.tab==TAB_RANK) return
    // 先把当前榜单已经加载到的页数收进缓存；榜单之间切换时直接恢复，
    // 与分类页的 categoryStates 使用同一套语义。
    if(this.tab==TAB_RANK && chipFocusKey==null && catalog.isNotEmpty()) rememberRankState(rankTab)
    // 从首页剧架「查看全部」进来也算进过榜单页：之后点「榜单」图标不该再按「首次进入」处理。
    tabVisited.add(TAB_RANK)
    // 这一下是「点了榜单页里的芯片」还是「从首页剧架进来的」，落点完全不同：
    // 前者焦点留在那枚芯片上（用户还在挑榜单），后者落到内容第一张卡（用户是来看榜单的）。
    val fromChip=!fromHome && this.tab==TAB_RANK && boardButtons.values.any { it.hasFocus() }
    boardButtons.values.firstOrNull { it.hasFocus() }?.clearFocus()
    rankTab=tab
    boardButtons.forEach { (option,chip) -> (chip as? ToggleChip)?.setActive(option==tab.id) }
    // 榜单页的内容与页码都跟着榜单走：换榜就是换一份列表。
    tabState.remove(TAB_RANK); tabFocus.remove(TAB_RANK)
    releaseCatalogViews()
    // 只重置页码与「记住的焦点卡」：列表本身留给 [showCatalog] 决定清不清——
    // 点了芯片时它要留着旧的一屏顶住这一段时间（否则页面上只剩一行「正在加载…」，看起来就是闪屏）。
    page=1; catalogFocus=""
    val cachedState=rankStates[tab.id]
    if(cachedState!=null) {
        page=cachedState.page
        catalog=cachedState.items
        hasMore=cachedState.hasMore
        ranking=cachedState.ranking
        catalogPageOneFresh=cachedState.page>1 || cachedState.items.size>=RANK_PAGE_SIZE
        if(fromHome) this.tab=TAB_RANK
        chipFocusKey=if(fromChip) "board:"+tab.id else null
        focusFirstCardOnLanding=!fromChip
        showCatalog(load=false,keepCatalog=true,keepChip=true)
        // 缓存恢复不会再有请求落地来消费这个标记；留着会让 requestNextPage 永远认为
        // 「还在换榜单」，表现就是只显示缓存里的 20 部、点加载更多也没反应。
        chipFocusKey=null
        return
    }
    val cached=cachedRankPage(tab)
    if(cached!=null) {
        catalog=cached.items
        hasMore=cached.hasMore || cached.items.size<RANK_PAGE_SIZE
        ranking=cached.ranking
        catalogPageOneFresh=false
    }
    // 从首页剧架进来：顺手把顶部标签切到排行榜，用户看到的就是榜单页本身
    // （页面名、来源行、底部加载都是同一套）。少了这一步，[showCatalog] 会按当前标签
    // 重新渲染首页，表现出来就是「在剧架最右边按右键 / 点『查看全部』进不去榜单」。
    if(fromHome) this.tab=TAB_RANK
    // 换榜单就是换一份列表。落点分两种：在榜单页点了另一枚芯片 → 焦点留在那枚芯片上；
    // 从首页剧架进来（用户是来看榜单的）→ 内容落地后落到第一张卡。
    chipFocusKey=if(fromChip) "board:"+tab.id else null
    focusFirstCardOnLanding=!fromChip
    showCatalog(load=true,keepCatalog=cached!=null)
}
/** 榜单页首屏优先复用当前平台缓存（仅红果复用首页剧架），随后再由网络刷新。 */
private fun TvMainActivity.cachedRankPage(tab: RankTab): CatalogPage? {
    if (tab.sourceId == Series.PLATFORM_HONGGUO) {
        val board = RankBoard.entries.firstOrNull { it.storedValue == tab.id }
        if (board != null) {
            homeFeed[board]?.let { return it }
            runCatching { library.cachedHome(board) }.getOrNull()?.let { return it }
        }
    }
    return CatalogPageCache.loadRank(tab.id, tab.sourceId)
}
/** 分类页某一行里一枚芯片的焦点 key。 */
fun categoryChipKey(type: String,id: String?): String = "filter:$type:${id.orEmpty()}"

/**
 * 分类 / 榜单的选择请求是否真的还在途。
 *
 * [chipFocusKey] 只表示“焦点要留在哪枚芯片”，不能单独当作请求锁：缓存恢复、
 * 快速连续切换、旧请求被取消时它都可能短暂保留。真正决定能否续页的是页面请求本身。
 */
fun TvMainActivity.catalogSelectionInFlight(): Boolean =
    chipFocusKey!=null &&
        (tab==TAB_CATEGORY || tab==TAB_RANK) &&
        workJob?.isDone==false

/** 把已经落地的分类列表按完整筛选条件记下来，切回时不再请求。 */
fun TvMainActivity.rememberCategoryState(selection: CategorySelection) {
    if(catalog.isEmpty()) return
    val key=selection.key()
    categoryStates.remove(key)
    categoryStates[key]=CatalogState(page,catalog,hasMore,ranking)
    while(categoryStates.size>16) {
        categoryStates.remove(categoryStates.keys.firstOrNull() ?: break)
    }
}

/** 把当前榜单已经加载到的页数与内容记下来，切换 Tab 时不再重新请求。 */
fun TvMainActivity.rememberRankState(board: RankTab) {
    if(catalog.isEmpty()) return
    rankStates.remove(board.id)
    rankStates[board.id]=CatalogState(page,catalog,hasMore,ranking)
    while(rankStates.size>8) {
        rankStates.remove(rankStates.keys.firstOrNull() ?: break)
    }
}

private fun TvMainActivity.rememberCurrentCategoryState() {
    if(tab==TAB_CATEGORY && chipFocusKey==null) rememberCategoryState(categorySelection)
}

/**
 * 选中 / 取消一个筛选条件，并重新取第 1 页。
 *
 * * 「体裁」必须有一个值，点同一枚不取消；换体裁判定面板里与它相关的行会变，
 *   因此把面板置空，下一次优先读该大类的分类缓存；
 * * 其余行点已选中的芯片 = 回到「全部」（[id] 传 null）；
 * * 选中的芯片在重建后由 [categorySelection] 重新算，焦点留在刚点的那一枚上。
 */
fun TvMainActivity.selectCategoryFilter(type: String,id: String?) {
    if(tab!=TAB_CATEGORY) return
    val current=categorySelection.valueOf(type)
    // 体裁不允许取消；其余行再点一次就是「全部」。
    if(current==id && type==CategorySelection.TYPE_GENRE) return
    // 其余行（含「推荐」）再点一次就是「全部」。
    val target=if(current==id) null else id
    tabVisited.add(TAB_CATEGORY)
    rememberCurrentCategoryState()
    val oldGenre=categorySelection.genre
    categorySelection=if(type==CategorySelection.TYPE_GENRE) {
        categorySelection.newGenre(target)
    } else {
        categorySelection.with(type,target)
    }
    // 换体裁：同步读取当前平台该大类的小分类缓存，命中时页面不会先闪成空。
    val sourceId=com.hgtv.star.shared.content.ContentService.activeSourceId()
    if(type==CategorySelection.TYPE_GENRE && oldGenre!=categorySelection.genre) {
        categoryPanel=CategoryPanelCache.load(categorySelection.genre, sourceId)
    }
    tabState.remove(TAB_CATEGORY); tabFocus.remove(TAB_CATEGORY)
    releaseCatalogViews()
    catalogFocus=""
    chipFocusKey=categoryChipKey(type,target)
    focusFirstCardOnLanding=false
    val cached=if(categoryPanel!=null) categoryStates[categorySelection.key()] else null
    if(cached!=null) {
        page=cached.page
        catalog=cached.items
        hasMore=cached.hasMore
        ranking=cached.ranking
        showCatalog(load=false,keepCatalog=true,keepChip=true)
        // 与榜单缓存命中相同：本次重建只负责恢复内容，不消费掉芯片标记就会阻断续页。
        chipFocusKey=null
        return
    }
    page=1
    showCatalog(load=true)
}
/** 本机记录集合页（收藏 / 历史 / 稍后观看）；远端列表只有榜单页一种，不再有「热门集合页」。 */
fun TvMainActivity.showCollection(kind: String) {
    collection=kind; page=1; catalogFocus=""; showCatalog()
}
/** 集合页标题（本机记录页专用）。 */
fun TvMainActivity.collectionName(kind: String)=when(kind) {
    "favorites" -> "我的收藏"; "history" -> "历史记录"; "later" -> "稍后观看"; else -> "本机记录"
}
/**
 * 顶部导航栏左侧显示的页面名。
 *
 * 首页与搜索 / 设置页显示品牌「HGTV」；二级界面（收藏 / 历史 / 稍后观看）显示自己的名字，
 * 榜单页统一显示「榜单」——这些页面原来的标题行因此可以整行去掉。
 */
fun TvMainActivity.pageTitle(): String {
    // 页名可以被「设置 → 外观导航 → 界面定制」改掉；没改过时仍用出厂名。
    val key=navKeyOf(tab)
    val configured=key?.let { pageKey ->
        ShellConfigStore.get(this).layout(ShellForm.TV).pages
            .firstOrNull { it.key==pageKey }?.title
    }
    return when {
        // 「我的」页优先：它下面那四个栏目也是 collection，但页面名固定是「我的」。
        tab==TAB_PROFILE -> configured ?: "我的"
        collection!=null -> collectionName(collection.orEmpty())
        tab==TAB_RANK -> configured ?: "榜单"
        tab==TAB_CATEGORY -> configured ?: "分类"
        // 搜索页的导航栏里还挤着输入框与三个按钮，标题只留两个字给它们让宽度。
        tab==TAB_SEARCH -> configured ?: "搜索"
        tab==TAB_SETTINGS -> configured ?: "设置"
        else -> "HGTV"
    }
}
/**
 * 当前标签对应的顶部图标入口。`nav` 是五个页面入口（搜索 / 分类 / 榜单 / 设置 / 个人信息），
 * 顺序与 [TAB_SEARCH]…[TAB_SETTINGS] 一一对应。
 *
 * 首页（[TAB_HOME]）没有自己的入口：品牌「HGTV」是标识而不是按钮，不参与焦点链，
 * 这里返回 null——调用方跳过聚焦即可（回主界面走返回键）。
 */
fun TvMainActivity.navEntry(index: Int = tab): View? = navKeyed[navKeyOf(index)]

/**
 * 标签页对应的圆形入口 key（与 [NAV_ENTRIES] 一一对应）。
 *
 * 入口可以逐个隐藏，因此不能再按下标去 [TvMainActivity.nav] 里取——那样一旦隐藏了中间某一枚，
 * 后面所有页面拿到的都是别人的按钮。这里先映射成 key，再去 [TvMainActivity.navKeyed] 查。
 */
fun navKeyOf(tab: Int): String? = when(tab) {
    TAB_SEARCH -> "search"
    TAB_CATEGORY -> "category"
    TAB_RANK -> "rank"
    TAB_SETTINGS -> "settings"
    TAB_PROFILE -> "profile"
    else -> null
}
/**
 * 顶部这一排图标入口。
 *
 * 这里按 `visibility` 过滤而**不是** `isShown`：页面是在挂上窗口之前建好的，
 * 那时 `isShown` 一律是 false，用它过滤会得到一张空表——
 * 于是「圆形入口按下键进内容」这条焦点链根本没接上（表现出来就是「按上回不到按钮 / 按下不动」）。
 */
fun TvMainActivity.navIcons(): List<View> =
    (listOfNotNull(recommendIcon)+nav+listOfNotNull(updateIcon)).filter { it.visibility==View.VISIBLE }

/**
 * 导航栏圆形入口关掉之后的**页面切换兜底**：遥控器「菜单」键弹一个页面列表。
 *
 * 圆入口是切换五个标签的唯一常驻入口；整排关掉之后，返回键只能回首页、搜索键只能进搜索页，
 * 分类 / 榜单 / 我的 / 设置就没有别的路了。这里补一条：菜单键在任何内容页都能直达。
 * 卡片上的菜单键（长按菜单）优先——只有焦点**不在**卡片上时才由这里接管。
 */
fun TvMainActivity.showNavPicker(anchor: View?) {
    // 隐藏的入口也要留在这里：这排圆钮整排关掉之后，菜单键是回到各页的唯一通道。
    val pages=ShellConfigStore.get(this).layout(ShellForm.TV).pages.mapNotNull { page ->
        when(page.key) {
            "search" -> page to TAB_SEARCH
            "category" -> page to TAB_CATEGORY
            "rank" -> page to TAB_RANK
            "settings" -> page to TAB_SETTINGS
            "profile" -> page to TAB_PROFILE
            else -> null
        }
    }
    val labels=pages.map { it.first.title }
    val tabs=pages.map { it.second }
    tvTools.choose(UiText.get(com.hgtv.star.shared.R.string.ui_0355),labels,anchor,{ index -> switchTab(tabs[index]) })
}
/**
 * 页头里「把焦点交回页头」时该落到哪一枚控件。
 *
 * 榜单页是八个榜单芯片、分类页是大类芯片（两页都有自己的切换行），其余页面退到顶部圆形入口。
 * 首页返回 null：品牌不是按钮，调用方改落到第一栏第一张卡。
 */
fun TvMainActivity.firstHeadControl(): View? {
    return when(tab) {
    // 榜单页是八个榜单芯片、分类页是大类芯片（两页都有自己的切换行）。
    TAB_RANK -> boardButtons[rankTab.id]
    // 分类页：体裁那一行里当前选中的芯片（分类页始终有一个体裁）。
    TAB_CATEGORY -> categoryFilterButtons[CategorySelection.TYPE_GENRE]?.get(categorySelection.genre.orEmpty())
        ?: categoryFilterButtons.values.firstOrNull()?.values?.firstOrNull()
    // 搜索页的内容入口就是输入框：焦点落在它上面，而不是顶部那排圆形入口。
    TAB_SEARCH -> searchInput
    // 「我的」页：内容第一行按上键先回身份行（头像 / 退出 / 刷新），
    // 那一行在芯片与内容之间，方向上是连续的。
    TAB_PROFILE -> profileHeadControl() ?: accountButtons[accountTab] ?: accountButtons.values.firstOrNull()
    // 首页：品牌不是按钮，调用方改落到第一栏第一张卡。
    TAB_HOME -> null
    // 圆形入口整排关掉时 navEntry() 是 null：页头里没有可落的控件，
    // 调用方退回内容区第一张卡（那是这一页唯一确定的落点）。
    else -> navEntry()
    }
}
/**
 * 把 [chipFocusKey] 的 key 查回页面上**当前那一枚**芯片。
 *
 * 查不到（芯片还没建好、或换了页面）就返回 null，调用方退回原来的落点规则。
 */
fun TvMainActivity.chipControl(key: String?): View? {
    val parts=key?.split(':',limit=2)?.takeIf { it.size==2 } ?: return null
    return when(parts[0]) {
        "board" -> boardButtons[parts[1]]
        "filter" -> {
            val rest=key.removePrefix("filter:").split(':',limit=2)
            val type=rest.getOrNull(0).orEmpty()
            val id=rest.getOrNull(1).orEmpty()
            categoryFilterButtons[type]?.get(id)
        }
        "account" -> accountButtons[parts[1]]
        else -> null
    }
}
/**
 * 栅格第一行按上键时该落到哪一枚控件：页头里「与内容直接相邻」的那一个。
 *
 * 搜索页是输入框、分类页是当前二级分类芯片、榜单页是当前榜单芯片，
 * 其余页面退到顶部圆形入口。
 * 没有可落的目标时返回 null，调用方把按键交回框架。
 */
fun TvMainActivity.headFocusTarget(): View? {
    return when(tab) {
    // 搜索页：内容第一行按上键先进输入框下面那一行（提示词 / 热搜词），
    // 那一行收起来时才直接回输入框——方向上是连续的。
    // HG键盘模式下这两样都不可用：提示词行不建、输入框只是显示器（不可聚焦），
    // 落点改为顶栏最左那枚「切换键盘」圆形入口，再退到那排圆形入口。
    TAB_SEARCH -> if(hongguoKeyboardMode()) hongguoSwitch ?: navEntry()
        else suggestButtons.firstOrNull() ?: searchInput
    // 分类页：最靠近内容的最后一行**可见**筛选，优先它的选中项。
    // 不能从完整 rows 取最后一行：时间 / 状态两行虽然由接口返回，但页面不显示，
    // 取到它们会让首卡的上键指向不存在的芯片，焦点因此回不到页头。
    TAB_CATEGORY -> categoryPanel?.visibleRows()?.lastOrNull()?.let { row ->
        categoryFilterButtons[row.type]?.get(categorySelection.valueOf(row.type).orEmpty())
            ?: categoryFilterButtons[row.type]?.values?.firstOrNull()
    } ?: categoryFilterButtons[CategorySelection.TYPE_GENRE]?.get(categorySelection.genre.orEmpty())
        ?: categoryFilterButtons[CategorySelection.TYPE_GENRE]?.values?.firstOrNull()
    TAB_RANK -> boardButtons[rankTab.id] ?: boardButtons.values.firstOrNull()
    TAB_PROFILE -> accountButtons[accountTab] ?: accountButtons.values.firstOrNull()
    TAB_HOME -> nav.firstOrNull() ?: navIcons().firstOrNull()
    else -> navEntry()
    }
}
/**
 * 把焦点交给页头里的一个控件。
 *
 * 页头随列表滚动收起时，那一行的高度是 0、alpha 也是 0：焦点请求本身会成功，
 * 但用户什么都看不见（读到的就是「按上没反应」）。因此凡是往页头里落焦点，
 * 一律先把它展开。
 */
fun TvMainActivity.focusHead(view: View) {
    if(topAreaHidden) setTopAreaHidden(false)
    view.requestFocus()
}
/**
 * 换榜单 / 换分类之后，把焦点交回**用户刚点的那一枚**芯片。
 *
 * 页面重建会把旧的芯片整行摘掉，不显式指定的话系统会把焦点交给新布局里第一个可聚焦控件
 * （分类页就是第一枚大类芯片）——表现出来就是「选完二级分类，焦点先跑到一级分类，
 * 再跟着内容落地跳到别处」。芯片建好之后立刻调一次，焦点从头到尾都停在那一枚上。
 * [prefix] 限定这一页该认哪一类芯片（榜单页 `board:`、分类页 `group:` / `tag:`）。
 */
fun TvMainActivity.restoreChipFocus(prefix: String) {
    val key=chipFocusKey ?: return
    if(!key.startsWith(prefix)) return
    val chip=chipControl(key) ?: return
    focusHead(chip)
    // 芯片刚建出来时还没走完布局，这一下请求可能不生效（焦点会落到新布局里第一个
    // 可聚焦控件上，也就是第一枚大类芯片）。等它挂上窗口再补一次。
    // 补的条件收紧到「焦点空着，或落在另一枚芯片上」：用户在这一帧里已经移走焦点时不抢回来。
    chip.post {
        val current=root.findFocus()
        if(chip.attachedToWindow && !chip.hasFocus() && (current==null || current is ToggleChip)) focusHead(chip)
    }
}
/**
 * 分类页当前的筛选摘要（空列表文案用）：体裁 + 已选的主题 / 设定 / 背景 / 受众。
 * 名字全部来自接口返回的面板，客户端不再维护中文名。
 */
fun TvMainActivity.categoryDescription(): String {
    val sourceId=com.hgtv.star.shared.content.ContentService.activeSourceId()
    val tabs=com.hgtv.star.shared.content.ContentService.catalogTabs(sourceId)
    val panel=categoryPanel
    val parts=mutableListOf<String>()
    val activeGenre=categorySelection.genre.orEmpty()
    val tabLabel=tabs.firstOrNull { it.catalogId==activeGenre }?.label
        ?: panel?.labelOf(CategorySelection.TYPE_GENRE,categorySelection.genre)
        ?: tabs.firstOrNull()?.label
        ?: "全部"
    parts += tabLabel
    panel?.let { p ->
        p.visibleRows().forEach { row ->
            p.labelOf(row.type,categorySelection.valueOf(row.type))?.let { parts+=it }
        }
    }
    return parts.joinToString(" · ")
}
/**
 * 页头那一行的切换芯片（分类页的三个一级分类）是否放进导航栏里。
 * 榜单页的八枚两字芯片始终使用下方固定横滑区，避免挤压右侧圆形按钮。
 * 屏幕窄或字号放大时退回导航栏下方单独一行——芯片本身按文字宽度排布，
 * 挤在导航栏里会把右边的圆形入口顶出屏幕。
 */
fun TvMainActivity.inlineHeadChips()=resources.configuration.fontScale<=1.2f && widthDp()>=900
/**
 * 一行芯片的四向焦点。
 *
 * - 左右在行内按顺序走；[after] 非空时「最后一枚往右」接它（[after] 往左回最后一枚），
 *   为空时走到两端**停在原地**（不跳出行外）；
 * - 向上交给 [up]：页头最上面那一行传自己（按上键停在原地），
 *   分类页的二级分类传它所属的一级分类芯片；
 * - 向下由 `wireGridFocus` 接上内容区的第一张卡。
 *
 * 左右键在这里**显式接管**：只写 `nextFocusRightId` 时，遥控器右移会被
 * 行外的控件（导航栏那一排圆形入口）抢走，表现出来就是「右键切不动焦点」。
 *
 * [onDown] 按「下」时先问一次（返回 true = 这一下已处理，不再走 `nextFocusDownId`）。
 * 设置页拿它做「在非当前大项的芯片上按下 → 切到那一块并进它的第一行」：
 * 那一块在切换前是 `GONE` 的，`nextFocusDownId` 指过去也拿不到焦点。
 * 默认 `null`，其余页面照旧由 `nextFocusDownId` 决定。
 */
fun TvMainActivity.wireChipRow(
    chips: List<View>,
    up: (Int)->View?,
    after: View?=null,
    onDown: ((Int)->Boolean)?=null
) {
    chips.forEachIndexed { index, chip ->
        val left=chips[(index-1).coerceAtLeast(0)]
        val right=if(index==chips.lastIndex) (after ?: chip) else chips[index+1]
        val above=up(index) ?: chip
        chip.nextFocusLeftId=left.id
        chip.nextFocusRightId=right.id
        chip.nextFocusUpId=above.id
        chip.setOnKeyListener { view,key,event ->
            if(event.action!=KeyEvent.ACTION_DOWN) false
            else when(key) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { if(left!==view) { focusHead(left); true } else true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { if(right!==view) { focusHead(right); true } else true }
                KeyEvent.KEYCODE_DPAD_UP -> { if(above!==view) { focusHead(above); true } else true }
                KeyEvent.KEYCODE_DPAD_DOWN -> onDown?.invoke(index) ?: false
                else -> false
            }
        }
    }
    // 同一视觉行里紧跟在这些芯片后面的那一枚（导航栏的圆形入口）往左回最后一枚芯片。
    if(after!=null) after.nextFocusLeftId=chips.last().id
}
/**
 * 远端长列表：排行榜页的八个榜单，以及搜索结果。
 * 这些列表都是「往下接」而不是「翻页」：已显示的剧集不动，新的一页接在末尾。
 */
fun TvMainActivity.appendCatalog()=collection==null && (tab==TAB_RANK || tab==TAB_CATEGORY || tab==TAB_SEARCH)
/**
 * 一次全量铺出来的长列表：本机记录集合页（收藏 / 历史 / 稍后观看）与「我的」页的四个栏目。
 *
 * 这些列表的数据全在内存里（本机记录，或已经拉到手的账号数据），**不分页**：
 * 一次全交给栅格，由窗口化只物化视口附近那几行。以前集合页走的是「上一页 / 下一页」，
 * 一页 20 条、每翻一次整页重建，滚动位置还得自己记——与分类页那套长列表不是一套东西。
 */
fun TvMainActivity.fullList()=collection!=null || tab==TAB_PROFILE
/**
 * 所有远端卡片列表都不再给「展示更多」按钮：滚到剩余 50 条（或焦点接近末尾）
 * 就自动取下一页，底部只留一行不可聚焦的进度文字。
 */
fun TvMainActivity.autoAppendCatalog()=appendCatalog() || accountHistoryPaging()
/** 本机记录集合页（我的收藏 / 历史记录 / 稍后观看）。 */
fun TvMainActivity.localCatalog()=collection!=null
/**
 * 本机记录集合页的内容：登录后读账号同步后的本机缓存，未登录时读本机记录。
 *
 * 共享控制器已把远端结果整表镜像到本机，因此这里不再把登录前的本地独有条目补进来。
 */
fun TvMainActivity.localItems(): List<Series> = when(collection) {
    "favorites" -> com.hgtv.star.shared.account.AccountMerge.favorites(
        library.favorites(),
        accountData?.favorites.orEmpty(),
        com.hgtv.star.shared.content.ContentService.activeSourceId(),
    )
    // 完成度筛选与「我的 → 历史」共用（见 [accountHistoryFilter]）：两处看到的是同一档。
    "history" -> com.hgtv.star.shared.account.AccountMerge.history(
        library.history(),
        accountData?.history.orEmpty(),
        com.hgtv.star.shared.content.ContentService.activeSourceId(),
    )
        .filterNot { library.historyDeleted(it.series) }
        .filter { row -> accountHistoryFilter?.let { want -> historyFinished(row)==want } ?: true }
        .map(::mergedHistoryCard)
    "later" -> library.later().filter {
        it.platformId == com.hgtv.star.shared.content.ContentService.activeSourceId()
    }
    else -> library.history().map { it.series }
}
/** 登录后本机缓存已经是远端镜像；这里只保留离线 / 未登录时的去重兜底。 */
fun TvMainActivity.mergeAccount(local: List<Series>,account: ()->List<Series>): List<Series> =
    // 合并规则搬到 `:shared`（`AccountMerge`）：手机端「我的」页用的是同一份，
    // 两边各写一遍迟早会出现条数对不上。
    com.hgtv.star.shared.account.AccountMerge.series(local,account())
