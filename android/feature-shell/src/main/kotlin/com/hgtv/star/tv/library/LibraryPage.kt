// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.tv.list.attachBackToTop
import com.hgtv.star.tv.list.HomeScreen
import com.hgtv.star.tv.list.recycleGridRow

import android.app.Activity
import android.graphics.Typeface
import android.view.*
import android.widget.*
import com.hgtv.star.core.*
import com.hgtv.star.tv.TvMainActivity.DeferredUi
import com.hgtv.star.shared.data.ArtworkLoader
import com.hgtv.star.shared.data.searchToken
import com.hgtv.star.tv.TvButton
import com.hgtv.star.tv.TvStyle
import com.hgtv.star.tv.list.showCatalog
import com.hgtv.star.shared.debug.Diagnostics
import com.hgtv.star.shared.debug.StartupTrace
import com.hgtv.star.shared.architecture.network
import com.hgtv.star.shared.ui.LoadingDotsView
import kotlinx.coroutines.launch

// 本文件是从 TvMainActivity.kt 拆出来的「本机库加载、封面取图、异步任务封装与空页 / 错误提示」这一块。
// 这些成员仍然属于 TvMainActivity，只是以扩展成员（TvMainActivity.xxx）的形式放在这里，
// 逻辑与拆之前逐行一致；改这里等于改 Activity 本体。

fun TvMainActivity.showLibraryError(problem: Throwable) {
    StartupTrace.mark(
        "main.library.error",
        "error=${problem.javaClass.simpleName}:${problem.message.orEmpty().take(120)}",
    )
    val body=base(); error(body,problem,stage="library_load") { showStartupLoading(); loadLibrary() }
}
/** 首帧只依赖这层轻量动态壳，不读取主题文件、书库、图片加载器或网络对象。 */
fun TvMainActivity.showStartupShell() {
    root.removeAllViews()
    root.setBackgroundColor(TvStyle.background)
    val center=LinearLayout(this).apply {
        orientation=LinearLayout.VERTICAL
        gravity=Gravity.CENTER
        addView(LoadingDotsView(this@showStartupShell).apply {
            label=UiText.get(com.hgtv.star.shared.R.string.ui_0325)
        })
    }
    root.addView(center,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
}

/** 冷启动初始化遮罩：主设备注册完成前不建推荐首屏。 */
fun TvMainActivity.showStartupLoading() {
    val startedAt=StartupTrace.now()
    StartupTrace.mark("main.startupLoading.start")
    startupInitializing=true
    val body=base()
    val center=LinearLayout(this).apply {
        orientation=LinearLayout.VERTICAL
        gravity=Gravity.CENTER
        addView(LoadingDotsView(this@showStartupLoading).apply {
            label=UiText.get(com.hgtv.star.shared.R.string.ui_0328)
        })
    }
    body.addView(center,LinearLayout.LayoutParams(-1,0,1f))
    StartupTrace.done("main.startupLoading.render",startedAt)
}
fun TvMainActivity.loadLibrary() {
    val traceStarted=StartupTrace.now()
    StartupTrace.mark("main.library.start")
    libraryLoadError=null
    library.loadAsync(onFailure={ problem ->
        StartupTrace.done(
            "main.library.failed",
            traceStarted,
            "error=${problem.javaClass.simpleName}:${problem.message.orEmpty().take(120)}",
        )
        if(!isDestroyed) { libraryLoadError=problem; if(foreground) showLibraryError(problem) }
    }) {
        StartupTrace.done("main.library.ready",traceStarted)
        if(!isDestroyed) {
            applySessionToken()
            com.hgtv.star.shared.data.IdentityBinder.bind(library)
            ensureSearchCollector()
        }
        if(!isDestroyed && foreground) {
            applyAccount()
            // 本机设置读回来了：把「减少动画」偏好合进性能档位（见 [applyPerformanceProfile]）。
            // 必须在建第一页之前跑——首页那一屏的卡片是按当时的档位建的
            //（跑马灯 / 柔光位图都在构造时定下来）。
            applyPerformanceProfile()
            // 设备类型也是本机设置：第一屏马上要建了，必须在这一步之前按用户选择
            // 重新落一次形态（触屏手势层 / 底部控制条都按它决定建不建）。
            applyDeviceForm()
            // 凭据就绪之后再起心跳：冷启动那一次 `boot` 心跳必须有完整身份（cookie + 设备档案）。
            com.hgtv.star.shared.data.SessionBootstrap.onAppStart()
            // TV 首次读取书库时把未保存过的“打开应用进入推荐”落成关闭；
            // 用户之后在设置里主动开启，仍按保存值进入推荐。
            ensureTvLaunchRecommendDefault(library)
            val startRecommend=launchRecommendPending && library.launchRecommend
            launchRecommendPending=false
            // applyAccount() 已经把注册放到后台；首屏不再等待网络。推荐流自己的
            // ensureRegistered 会在真正需要接口数据时兜底，不把网络波动变成启动门禁。
            startupInitializing=false
            builtSourceId = com.hgtv.star.shared.content.ContentService.activeSourceId()
            builtSourceMode = com.hgtv.star.shared.content.ContentService.mode()
            val contentStarted=StartupTrace.now()
            if(startRecommend) openRecommend() else showCatalog(load=true)
            StartupTrace.done(
                "main.firstContent.render",
                contentStarted,
                "target=${if(startRecommend) "recommend" else "catalog"}",
            )
            root.post { StartupTrace.mark("main.firstContent.firstFrame") }
            favoriteMonitor.check()
            if(com.hgtv.star.shared.session.SessionGateway.isSignedIn()) loadAccount(columns=setOf("历史","收藏"))
        }
    }
}

/**
 * TV 专用默认值：共享层对旧数据仍按开启兼容，但电视首次运行默认落在首页。
 *
 * 只处理磁盘上从未保存过这一项的电视；已经保存过开启 / 关闭的用户设置不受影响。
 */
internal fun TvMainActivity.ensureTvLaunchRecommendDefault(library: com.hgtv.star.shared.data.Library) {
    if (!library.isLoaded || library.launchRecommendStored) return
    library.launchRecommend = false
}

/**
 * 搜索状态收集器必须晚于书库加载。
 *
 * `SearchController` 的构造会读取 `library.searchSource`，而 `Library.state()` 在
 * `loadAsync` 完成前会直接抛 `IllegalStateException`。启动优化把首屏提前后，
 * onCreate 里原来的无条件收集器正好撞上这个时间窗。
 */
fun TvMainActivity.ensureSearchCollector() {
    if(searchCollectorStarted || isDestroyed || !library.isLoaded) return
    searchCollectorStarted=true
    appScope.launch {
        StartupTrace.mark("main.collector.search.start")
        searchController.state.collect { state ->
            if(screen!="catalog" || tab!=TAB_SEARCH) return@collect
            if(hongguoKeyboardMode()) {
                // 中间那一列：有输入是联想词，没有输入是搜索记录（见 renderHongguoSideList）。
                renderHongguoSideList()
                return@collect
            }
            val typed=(searchInput as? EditText)?.text?.toString()?.trim().orEmpty()
            when {
                typed.isEmpty() -> renderHintRow(state.emptyPrompts())
                state.query==typed -> renderHintRow(state.suggestions.map { it.name })
            }
        }
    }
}
/**
 * 搜索登录态（可选）跟着本机设置走：留空时按匿名设备请求，填上后带着它请求。
 * 设置里改完立刻作用于后面的搜索请求。
 */
fun TvMainActivity.applySessionToken() {
    com.hgtv.star.shared.session.SessionGateway.setSessionToken(
        library.searchToken.ifBlank { "" },
    )
}
fun TvMainActivity.base(title: String?=null): LinearLayout {
    root.removeAllViews(); root.setBackgroundColor(bg)
    val container=column().apply { clipChildren=false; clipToPadding=false }
    // 纵向留白保持改造前的 12 个设计像素。
    //
    // 曾经为「电视过扫描」在这里补过 24（合计约 5%）。撤销的原因：那一改会改变
    // 电视上原有的版面留白（一屏行数、首行位置都跟着动），而它只是 P2 级的观感优化，
    // 不值得拿已经调好的版式去换。真要支持过扫描，应该做成设置项（默认关闭），
    // 而不是默认加边距。
    val horizontal=pageInset()-pageBleed(); val vertical=dp(AppConfig.Ui.Tv.GAP_INLINE)
    container.setPadding(horizontal,vertical,horizontal,vertical); root.addView(container,FrameLayout.LayoutParams(-1,-1))
    // 「回到顶部」浮层挂在 root 上：root 刚被清空，这里把它重新挂上（收着，等滚动来定显隐）。
    attachBackToTop()
    // 调试面板同理：整页重建会把它一起清掉，打开调试模式时在这里重挂。
    reattachDebugOverlay()
    // 屏幕正中的等待也是挂在 root 上的：正在等待时整页重建一次，它得补挂回去，
    // 否则「刷新 / 清空」中途重建一下，那三个点就凭空消失了。
    reattachCenterLoading()
    if(title!=null) {
        // 二级界面（详情页加载中）不再放返回按钮：返回键与顶部导航就是返回入口，页头只留标题。
        // 页头行补回焦点余量，标题仍从内容线开始。
        val heading=row().apply { setPadding(pageBleed(), 0, pageBleed(), dp(AppConfig.Ui.Tv.PAD_SM)) }
        heading.addView(text(title,20f).apply { setTypeface(null,Typeface.BOLD) },lp(0,dp(TvStyle.BUTTON_NORMAL)).apply { weight=1f })
        container.addView(heading)
    }
    return container
}
/**
 * 加载一张封面（卡片 / 详情页大图 / 头像都走这里）。
 *
 * 预取不走这个入口——它需要「按整份列表的索引取 URL」，与 View 无关，
 * 因此由 [TvMainActivity.prefetchAroundWindow] 直接调 `artwork.prefetchWindow`。
 */
fun TvMainActivity.loadCover(view: ImageView,url: String) {
    artwork.load(view,url,coverPriority(view))
}
/**
 * 这张封面该按哪一档排队——**按它此刻是不是真的在屏幕上**分。
 *
 * 物化窗口是「视口上下各多留一行」算出来的（一屏约 17 行 × 6 列 ≈ 102 张），
 * 而真正在屏幕上的只有约 3 行 ≈ 18 张。早先这 102 张全拿 [ArtworkLoader.PRIORITY_VISIBLE]，
 * 于是屏幕上那 18 张要排在另外 84 张**看不见的**后面——
 * 实测 `visQAvg=162ms`、灰框 p50=265ms，而单张只要 11ms。
 *
 * 判据用「有没有和视口相交」：`getLocalVisibleRect` 在没和任何祖先相交时返回 false，
 * 因此窗口上下多留的那几行会落到 [ArtworkLoader.PRIORITY_NEARBY]（它们也是接下来要看的，
 * 只是不在屏幕上）。焦点那一张仍然最高。
 */
fun TvMainActivity.coverPriority(view: View): Int {
    var ancestor: View?=view
    var focused=false
    while(ancestor!=null && ancestor!==root) {
        if(ancestor.isFocused) { focused=true; break }
        ancestor=ancestor.parent as? View
    }
    if(focused) return ArtworkLoader.PRIORITY_FOCUSED
    val rect=android.graphics.Rect()
    return if(view.getGlobalVisibleRect(rect)) ArtworkLoader.PRIORITY_VISIBLE
    else ArtworkLoader.PRIORITY_NEARBY
}
fun TvMainActivity.cancelWork() {
    deferredWork?.discard?.invoke(); deferredWork=null
    workScope?.cancel(); workScope=null
    workJob?.cancel(true); workJob=null
    (io as? java.util.concurrent.ThreadPoolExecutor)?.purge()
}
fun TvMainActivity.invalidatePage() {
    generation++; cancelWork(); artwork.cancelPage()
    // 详情页下方那一块的重铺入口随页面一起作废：旧引用留着会指到已经拆掉的视图树。
    detailBottomRefresh=null
    detailInlineRelatedRefresh=null
    detailAuthorRefresh=null
    detailAuthorLoading=false
    detailAuthorToken++
    // 播放页那两块作品浮层的重铺入口同理（见 `player/PlayerActions.kt`）。
    playerStripRefresh=null
}
fun TvMainActivity.releaseCatalogViews() {
    homeScreen?.let {
        homePosition=it.capturePosition()
        cachedHomeScreen=it.takeIf(HomeScreen::isFullyBuilt)
    }
    // 换榜单 / 换分类时 [catalogPageKey] 还是**上一条列表**的 key（它要到 seriesList 里才重算），
    // 因此这里照记没错：记的是上一条列表自己的浏览位置，用户切回来时还能回到原处。
    catalogScroll?.let { rememberScroll(catalogPageKey,it.scrollY) }
    catalogBody=null
    homeScreen=null; catalogScroll=null
    // 低内存摘封面的计数跟着旧页面一起作废，否则新页面上会一直走「检查是否回视口」那条路。
    suspendedCovers=0
    nav.clear(); navKeyed.clear(); recommendIcon=null; updateIcon=null; updateHolder=null; updateDot=null; settingsUpdateButton=null; boardButtons.clear(); accountButtons.clear(); profileHeadRow=null; profileAvatar=null
    historyFilterButtons.clear(); reserveFilterButtons.clear()
    // 页面整块重建：内嵌登录面板跟着旧页面一起作废，在途的一次性会话立刻关掉。
    closeAccountPanelSession()
    accountPanelHost=null; accountPanelMode=null; accountPanelTrigger=null
    // 顶部那两枚「二维码登录 / 手机登录」随页面一起丢掉：旧引用留着会让焦点链指向不在树上的控件。
    loginModeChips.clear()
    categoryFilterButtons.clear()
    cancelSearchInputMethod()
    searchInput=null; searchButton=null; voiceButton=null; searchActions.clear()
    hongguoKeyboard=null; hongguoHistoryColumn=null
    hongguoResultsColumn=null; hongguoSwitch=null
    suggestRow=null; suggestViewport=null; suggestLine=null; suggestButtons.clear()
    // 提示词那一行连同在途的请求一起作废：它属于上一页的输入框，换页后不该再往新页面里塞。
    suggestRun.getAndSet(null)?.let { main.removeCallbacks(it) }
    suggestJob?.cancel(true); suggestJob=null
    suggestToken.incrementAndGet()
    rankSubtitle=null; moreButton=null
    favoriteStatus=null; historyClear=null; historyClearInline=false
    // 栅格连同它的追加状态一起作废：在途的预取结果不能再往新页面上接。
    gridPrefetchJob?.cancel(true); gridPrefetchJob=null
    gridList=null; gridScroll=null; gridPaging=null; moreCount=null; pagingHasMore=false
    gridWindow=null; gridTopSpacer=null; gridBottomSpacer=null
    gridItems=emptyList(); gridRowStride=0; gridWindowStart=-1
    // 换页时把窗口里与回收池里的封面一起摘掉：这两处位图不在缓存账上，
    // 只清引用不清 View 的话，换页后的旧图要等到 GC 才走（见 [recycleGridRow]）。
    // 当前窗口回收进池；池里的卡片 View 保留给下一页复用，封面位图已在 recycle 时摘掉。
    gridRows.toList().forEach(::recycleGridRow)
    gridRows.clear()
    gridWindow=null
    gridTopSpacer=null; gridBottomSpacer=null
    gridCardWidth=0; gridGap=0; gridPosterHeight=0
    moreInFlight=false; moreInFlightPage=0; moreVisible=false; moreFocusWanted=false
    moreFailed=false; moreFailedAt=0L
    // 页头收展状态：同一页原地追加（加载更多）保留，其余换页都从展开态开始。
    val keepTopArea=keepTopAreaState
    keepTopAreaState=false
    if(!keepTopArea) topAreaHidden=false
    // 运行中的页头动画先快照、再清表、最后取消。
    // ValueAnimator.cancel() 会**同步**回调 onAnimationEnd，而那条回调会从这张表里摘掉自己；
    // 边遍历这张表边取消就是 ConcurrentModificationException——页头有两行以上
    // （搜索行 / 榜单标题行 / 集合页标题行）时必现，而收展动画那 200ms 里
    // 「展示更多」「刷新榜单」、切分类、进详情都会重建页面，表现出来就是偶发崩溃。
    val running=topAreaAnimators.values.toList()
    topAreaAnimators.clear()
    running.forEach { it.cancel() }
    topArea.clear(); topAreaHeights.clear(); topAreaRestore.clear()
}
fun <T> TvMainActivity.work(action: ()->T,done: (T)->Unit,failed: (Throwable)->Unit) {
    cancelWork()
    val ticket=generation; val scope=RequestScope(); workScope=scope
    workJob=io.submit {
        try {
            val result=scope.run(action)
            main.post {
                val discard={ if(result is RemoteVideo) result.close(); Unit }
                if(isDestroyed || generation!=ticket) discard()
                else if(foreground) done(result)
                else { deferredWork?.discard?.invoke(); deferredWork=DeferredUi({ done(result) },discard) }
            }
        } catch(e: Throwable) {
            if(e is VirtualMachineError && e !is StackOverflowError) throw e
            main.post {
                if(!isDestroyed && generation==ticket) {
                    if(foreground) failed(e) else deferredWork=DeferredUi({ failed(e) })
                }
            }
        }
    }
}
/**
 * 错误页的标题（也是 logcat 里那条现场行的标题）：**按异常类型给常量**。
 *
 * 不能把 message 拼进来——那里面带主机名、带 HTTP 码、带每次不同的中文，
 * 每台设备都会各自变成一条 issue。
 */
private fun contentErrorTitle(problem: Throwable): String = when(problem) {
    is java.net.UnknownHostException -> "内容加载失败：无法连接服务器"
    is java.net.SocketTimeoutException -> "内容加载失败：连接超时"
    is SignInRequiredException -> "内容加载失败：需要先导入账号"
    is SearchSessionExpiredException -> "内容加载失败：搜索会话过期"
    is DeviceNotRegisteredException -> "内容加载失败：设备正在初始化"
    else -> "内容加载失败"
}

/** 详情那一行：给用户看的短句，同时作为上报附件。 */
private fun contentErrorDetail(problem: Throwable): String =
    if(problem is java.net.UnknownHostException) "无法连接内容网站"
    else if(problem is java.net.SocketTimeoutException) "连接超时"
    else if(problem is DeviceNotRegisteredException) "设备正在初始化，请稍后重试"
    else problem.message.orEmpty().replace(Regex("https?://\\S+"),"[地址]").take(160)

fun TvMainActivity.message(parent: LinearLayout,label: String) {
    parent.addView(
        text(label, AppConfig.Ui.Tv.BUTTON_TEXT_HERO, muted)
            .apply { setPadding(pageBleed(), dp(AppConfig.Ui.Tv.PAD_28), pageBleed(), dp(AppConfig.Ui.Tv.PAD_XL)) },
    )
}

/** 列表请求中的统一动画：全站使用同一枚三点加载。 */
fun TvMainActivity.loadingView(heightDp: Int = 140): FrameLayout =
    FrameLayout(this).apply {
        addView(
            LoadingDotsView(this@loadingView),
            FrameLayout.LayoutParams(
                dp(AppConfig.Ui.Shell.LOADING_DOTS_WIDTH_DP),
                dp(AppConfig.Ui.Shell.LOADING_DOTS_HEIGHT_DP),
                Gravity.CENTER,
            ),
        )
        minimumHeight=dp(heightDp)
    }

fun TvMainActivity.loading(parent: LinearLayout,heightDp: Int = 140) {
    parent.addView(loadingView(heightDp),LinearLayout.LayoutParams(-1,dp(heightDp)))
}

/**
 * 屏幕正中的等待：三点 + 一句文案，**样式与「进入第一屏」那个加载完全一致**
 * （`LoadingDotsView` 直接贴在 `root` 正中，没有底板、没有遮罩、没有新控件）。
 *
 * 为什么必须浮在 `root` 上而不是插进页面：页面里那一行一出现就会把下面的内容整体推走，
 * 结束时再弹回来——用户读到的就是「界面先变形一下再恢复」。
 *
 * 它不抢焦点、不吃按键；整页重建（`base()` 里 `root.removeAllViews()`）会把它摘掉，
 * 因此状态存在 [TvMainActivity.centerLoadingMessage] 上，重建后由 [reattachCenterLoading] 补挂。
 */
fun TvMainActivity.showCenterLoading(message: String) {
    centerLoadingMessage=message
    val existing=centerLoading
    if(existing!=null && existing.parent===root) {
        existing.label=message
        existing.alpha=1f
        return
    }
    val dots=com.hgtv.star.shared.ui.LoadingDotsView(this).apply {
        label=message
        isFocusable=false
        isClickable=false
    }
    centerLoading=dots
    root.addView(dots,FrameLayout.LayoutParams(-2,-2,Gravity.CENTER))
    // 播放器那枚「正在缓冲…」立刻让位（见 `syncBufferingDots`）：同一时刻只留一处等待。
    runCatching { syncBufferingDots() }
}

/** 收起屏幕正中的等待（动作结束、失败、被取消都要调，否则它会一直转）。 */
fun TvMainActivity.hideCenterLoading() {
    centerLoadingMessage=null
    // 保留 View，只隐藏绘制。推荐页换作时反复 add/remove 会触发整棵 root
    // measure/layout，低端电视上会把 pager 的下一帧推迟数百毫秒。
    centerLoading?.alpha=0f
    // 刚揭黑就把「正在加载《…》」换成第二枚三点「正在缓冲…」，屏幕上等于重新亮起一次，
    // 观感就是又一轮「亮暗」。给一个短窗口：真正还要 buffering 时窗口结束照常显示。
    // 复用缓冲抑制器，超时后它会自己调 syncBufferingDots() 恢复。
    runCatching { suppressBufferingUi(700L) }
}

/** 整页重建之后补挂（见 [showCenterLoading] 的说明）。 */
fun TvMainActivity.reattachCenterLoading() {
    val message=centerLoadingMessage ?: return
    centerLoading=null
    showCenterLoading(message)
}
/**
 * 加载失败时的说明 + 「重试」按钮；返回那枚按钮，调用方可以把它接进自己的焦点链。
 *
 * **这是全站唯一的错误页出口**（首页 / 榜单 / 搜索 / 详情 / 本机记录都走它），
 * 因此上报也放在这里，一处覆盖五条最常见的「打不开」反馈。
 *
 * [stage] 只用来区分是哪一页（`content_home` / `content_rank` / `content_search` /
 * `content_detail` / `library_load`）——它决定 issue 的分组，必须稳定。
 */
fun TvMainActivity.error(parent: LinearLayout,problem: Throwable,stage: String,retry: ()->Unit): TvButton {
    // 上报：错误页出现 = 用户真的什么都看不到了，属于「可感知的失败」。
    // 消息是常量（见 Diagnostics 的聚合说明），具体原因走 detail。
    Diagnostics.fail(stage,contentErrorTitle(problem),contentErrorDetail(problem),problem)
    // 右上角调试面板单独记一条「这一页为什么空」：上报那条会去重，面板这条每次刷新都能看到。
    notePageFailure(stage,problem)
    // 设备还没注册上不是网络问题：这时候让用户去检查路由器只会把问题推远一步。
    message(parent,if(problem is DeviceNotRegisteredException) UiText.get(com.hgtv.star.shared.R.string.ui_0217) else UiText.get(com.hgtv.star.shared.R.string.ui_0130))
    val detail=contentErrorDetail(problem)
    parent.addView(text(detail,13f,muted).apply { setPadding(pageBleed(),0,pageBleed(),0) })
    // 重试按钮与上面的提示文字共用同一条内容线：纵向间距由 addButton 给，横向自己补回焦点余量。
    return addButton(parent,"重试",onClick=retry).apply { (layoutParams as LinearLayout.LayoutParams).leftMargin=pageBleed(); requestFocus() }
}
