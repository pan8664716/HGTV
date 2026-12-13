// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv
import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.shared.content.uiContent
import com.hgtv.star.shared.debug.DebugLog

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.*
import android.net.ConnectivityManager
import android.widget.*
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.Player
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.shared.player.ui.PlaybackView
import com.hgtv.star.core.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import com.hgtv.star.shared.data.ArtworkLoader
import com.hgtv.star.shared.data.AppRuntime
import com.hgtv.star.shared.media.DanmakuLayer
import com.hgtv.star.shared.lan.LanLibrarySyncSession
import com.hgtv.star.tv.player.EpisodePanel
import com.hgtv.star.shared.data.FavoriteMonitor
import com.hgtv.star.tv.list.HomeScreen
import com.hgtv.star.shared.data.Library
import com.hgtv.star.shared.compat.lowEndTv
import com.hgtv.star.shared.media.PlayerLetterboxMask
import com.hgtv.star.tv.player.PlaybackMenu
import com.hgtv.star.tv.player.TvPlaybackResourceRegistry
import com.hgtv.star.tv.PosterCard
import com.hgtv.star.tv.SeekIndicator
import com.hgtv.star.tv.TvButton
import com.hgtv.star.tv.TvDialog
import com.hgtv.star.shared.media.MediaSessionHost
import com.hgtv.star.tv.TvStyle
import com.hgtv.star.shared.ui.TvTheme
import com.hgtv.star.tv.TvTools
import com.hgtv.star.tv.list.showCatalog
import com.hgtv.star.shared.compat.Cancellable
import com.hgtv.star.shared.debug.Diagnostics
import com.hgtv.star.shared.debug.PlaybackStartupTrace
import com.hgtv.star.shared.debug.StartupTrace
import com.hgtv.star.shared.debug.compactTls
import com.hgtv.star.shared.nav.Navigator
import com.hgtv.star.shared.nav.Route
import com.hgtv.star.shared.update.AppUpdateController
import com.hgtv.star.shared.update.AppUpdateState
import com.hgtv.star.shared.content.RankTab
import com.hgtv.star.shared.content.defaultRankTab


class TvMainActivity: Activity() {
    /** P0-03：播放会话状态从本 Activity 拆出的载体；下方字段全部转发到这里。 */
    internal val playbackStore=com.hgtv.star.tv.player.TvPlaybackSession()
    val bg get()=TvStyle.background
    val white get()=TvStyle.text
    val muted get()=TvStyle.muted
    val themeRows=linkedMapOf<TvTheme,TvButton>()
    val main=Handler(Looper.getMainLooper())
    val appScope=CoroutineScope(SupervisorJob() + com.hgtv.star.shared.architecture.AppExecutors.main)
    val io get()=com.hgtv.star.shared.architecture.AppExecutors.network.executor
    val playbackPrime get()=com.hgtv.star.shared.architecture.AppExecutors.player.executor
    val playerBuildWorker get()=com.hgtv.star.shared.architecture.AppExecutors.player.executor
    init { setupNetworkLogging() }
    val accountController get()=AppRuntime.accountController(this)
    val detailController by lazy {
        com.hgtv.star.shared.feature.detail.DetailController(
            library = AppRuntime.library(this),
            scope = appScope,
            account = accountController,
        )
    }
    val searchController by lazy {
        com.hgtv.star.shared.feature.search.SearchController(
            library = AppRuntime.library(this),
            scope = appScope,
            sourceProvider = { uiContent.activeSourceId() },
        )
    }
    val lanSyncController by lazy {
        com.hgtv.star.shared.feature.lan.LanSyncController(
            context = this,
            library = AppRuntime.library(this),
            scope = appScope,
            targetForm = com.hgtv.star.shared.compat.DeviceForm.TV,
        )
    }
    val updateController by lazy { AppUpdateController.get(this) }
    var updateState=AppUpdateState()
    var updateIcon: View?=null
    var updateHolder: View?=null
    var updateDot: View?=null
    var settingsUpdateButton: TvSettingButton?=null
    val recommendPlaybackController by lazy {
        com.hgtv.star.shared.feature.recommend.RecommendPlaybackController(
            library = AppRuntime.library(this),
            source = playbackSource,
            store = recommendStore(),
        )
    }
    val playbackSource: com.hgtv.star.shared.architecture.PlaybackSourceCoordinator
        get()=playbackStore.playbackSource

    val networkCleanup get()=com.hgtv.star.shared.architecture.AppExecutors.network.executor
    private val sessionExpiredReceiver=object: android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context,intent: android.content.Intent) {
            if(intent.action!=com.hgtv.star.shared.data.SessionEvents.ACTION_SESSION_EXPIRED) return
            val reason=intent.getStringExtra(com.hgtv.star.shared.data.SessionEvents.EXTRA_REASON).orEmpty()
            android.util.Log.w("HGTV-SESSION","session expired: $reason")
            if(isDestroyed) return
            com.hgtv.star.shared.session.SessionGateway.clearCredentials()
            com.hgtv.star.shared.session.SessionGateway.setSessionToken("")
            applySessionToken(); applyAccount()
            showCatalog()
            runCatching { tvTools.toast(UiText.get(com.hgtv.star.shared.R.string.ui_0186)) }
        }
    }
    internal val initializationSessionExpiredReceiver get()=sessionExpiredReceiver
    val prefetchWorker get()=com.hgtv.star.shared.architecture.AppExecutors.network.executor
    val danmakuWorker get()=com.hgtv.star.shared.architecture.AppExecutors.danmaku.executor
    var prefetchHttp: okhttp3.OkHttpClient?
        get()=playbackStore.prefetchHttp
        set(value) { playbackStore.prefetchHttp=value }
    var playbackFetching: Boolean
        get()=playbackStore.playbackFetching
        set(value) { playbackStore.playbackFetching=value }
    /** 下一次取到地址后把备用 CDN host 提升为主地址。 */
    var hostSwitchPending: Boolean
        get()=playbackStore.hostSwitchPending
        set(value) { playbackStore.hostSwitchPending=value }
    /** 非阻塞恢复提示是否占用播放状态行。 */
    var recoveryHintActive=false
    var recoveryRetry: (() -> Unit)?=null
    val playbackFetchSeq: java.util.concurrent.atomic.AtomicInteger get()=playbackStore.playbackFetchSeq
    var playbackHttp: okhttp3.OkHttpClient?
        get()=playbackStore.playbackHttp
        set(value) { playbackStore.playbackHttp=value }
    val preparedNext: PreparedSlot<RemoteVideo> get()=playbackStore.preparedNext
    var prefetchJob: java.util.concurrent.Future<*>?
        get()=playbackStore.prefetchJob
        set(value) { playbackStore.prefetchJob=value }
    var prefetchScope: RequestScope?
        get()=playbackStore.prefetchScope
        set(value) { playbackStore.prefetchScope=value }
    var prefetchedFor: String
        get()=playbackStore.prefetchedFor
        set(value) { playbackStore.prefetchedFor=value }
    var readySince: Long
        get()=playbackStore.readySince
        set(value) { playbackStore.readySince=value }
    val ledger: com.hgtv.star.core.PlaybackAttemptLedger get()=playbackStore.ledger
    var recommendRestored: Boolean
        get()=recommendStore().restored
        set(value) { recommendStore().restored=value }
    var recommendStarted=false
    var recommendFeedPending=false
    var recommendFeedTimer: Runnable?=null
    var recommendAfterFirstFrameScheduled=false
    var bufferingSuppressed: Boolean
        get()=playbackStore.bufferingSuppressed
        set(value) { playbackStore.bufferingSuppressed=value }
    var bufferingDots: com.hgtv.star.shared.ui.LoadingDotsView?=null
    var advancedAt: Long
        get()=playbackStore.advancedAt
        set(value) { playbackStore.advancedAt=value }
    val playback: com.hgtv.star.shared.architecture.PlaybackController get()=playbackStore.playback
    val playbackPower by lazy { com.hgtv.star.shared.architecture.PlaybackPower(this) }
    val playbackSession: Int get()=playback.sessionId.toInt()
    var failureHandledSession: Int
        get()=playbackStore.failureHandledSession
        set(value) { playbackStore.failureHandledSession=value }
    var failureHandledAt: Long
        get()=playbackStore.failureHandledAt
        set(value) { playbackStore.failureHandledAt=value }
    /**
     * 去重窗的第二半键：同一次 1.5 秒内，同集只处理第一条错误；
     * 换集（playEpisode 或 finishSeamlessAdvance）后立即作废，
     * 不会吞掉新一集开播后的第一个真实错误。
     */
    var failureHandledEpisode: String
        get()=playbackStore.failureHandledEpisode
        set(value) { playbackStore.failureHandledEpisode=value }
    var playedItemPending: Boolean
        get()=playbackStore.playedItemPending
        set(value) { playbackStore.playedItemPending=value }
    var playedItemId: String
        get()=playbackStore.playedItemId
        set(value) { playbackStore.playedItemId=value }
    var transitionCleanupToken: Int
        get()=playbackStore.transitionCleanupToken
        set(value) { playbackStore.transitionCleanupToken=value }
    var transitionMediaId: String
        get()=playbackStore.transitionMediaId
        set(value) { playbackStore.transitionMediaId=value }
    var transitionReady: Boolean
        get()=playbackStore.transitionReady
        set(value) { playbackStore.transitionReady=value }
    var transitionFirstFrame: Boolean
        get()=playbackStore.transitionFirstFrame
        set(value) { playbackStore.transitionFirstFrame=value }
    var transitionDropRequested: Boolean
        get()=playbackStore.transitionDropRequested
        set(value) { playbackStore.transitionDropRequested=value }
    var transitionConfirmAttempts: Int
        get()=playbackStore.transitionConfirmAttempts
        set(value) { playbackStore.transitionConfirmAttempts=value }
    var lastRenderedMediaId: String
        get()=playbackStore.lastRenderedMediaId
        set(value) { playbackStore.lastRenderedMediaId=value }
    internal val playbackResources: TvPlaybackResourceRegistry get()=playbackStore.playbackResources
    var lastEpisodeDuration: Long
        get()=playbackStore.lastEpisodeDuration
        set(value) { playbackStore.lastEpisodeDuration=value }
    lateinit var artwork: ArtworkLoader
    val artworkReady: Boolean get() = ::artwork.isInitialized
    private val artworkReleaseCallback={ releaseOffscreenCovers() }
    internal val initializationArtworkReleaseCallback get()=artworkReleaseCallback
    data class DeferredUi(val apply: ()->Unit,val discard: ()->Unit={})
    class GridRow(val line: LinearLayout) {
        var index=0
        val cards=mutableListOf<PosterCard>()
    }
    var deferredWork: DeferredUi?=null
    var initialCatalogPending=true
    private var restoreBundle: Bundle?=null
    internal var resumeRestoreBundle: Bundle?
        get()=restoreBundle
        set(value) { restoreBundle=value }
    var restoreStoppedPage=false
    var pendingDetail: Series?=null
    var detailAutoplay=true
    var libraryLoadError: Throwable?=null
    var workScope: RequestScope?=null
    var workJob: java.util.concurrent.Future<*>?=null
    var playerListener: Player.Listener?
        get()=playbackStore.playerListener
        set(value) { playbackStore.playerListener=value }
    var playerListenerPlayer: PlaybackPlayer?
        get()=playbackStore.playerListenerPlayer
        set(value) { playbackStore.playerListenerPlayer=value }
    /** P1-02：绑定状态由 session 持有，UI 通过 coordinator 读写。 */
    internal var playbackBinding: com.hgtv.star.shared.player.session.PlaybackBinding?
        get()=playbackCoordinator.session.binding
        set(value){ playbackCoordinator.session.binding=value }
    var recommendSwitchStartedAt=0L
    var pendingCodecReport: Runnable?=null
    var playbackWatchdog: Runnable?
        get()=playbackStore.playbackWatchdog
        set(value) { playbackStore.playbackWatchdog=value }
    var playbackWatchdogSession: Int
        get()=playbackStore.playbackWatchdogSession
        set(value) { playbackStore.playbackWatchdogSession=value }
    val playbackWatchdogState: com.hgtv.star.core.PictureWatchdog get()=playbackStore.playbackWatchdogState
    internal val debugOverlayState=TvDebugOverlayState()
    var debugPanel: LinearLayout?
        get()=debugOverlayState.panel
        set(value) { debugOverlayState.panel=value }
    var debugBody: LinearLayout?
        get()=debugOverlayState.body
        set(value) { debugOverlayState.body=value }
    var debugRowLabels: List<String>
        get()=debugOverlayState.rowLabels
        set(value) { debugOverlayState.rowLabels=value }
    val debugRowValues get()=debugOverlayState.rowValues
    var debugTick: Runnable?
        get()=debugOverlayState.tick
        set(value) { debugOverlayState.tick=value }
    var debugIdleTicks: Int
        get()=debugOverlayState.idleTicks
        set(value) { debugOverlayState.idleTicks=value }
    var debugProblem: String
        get()=debugOverlayState.problem
        set(value) { debugOverlayState.problem=value }
    var debugProblemAt: Long
        get()=debugOverlayState.problemAt
        set(value) { debugOverlayState.problemAt=value }
    var debugProblemPage: String
        get()=debugOverlayState.problemPage
        set(value) { debugOverlayState.problemPage=value }
    var debugCapability: com.hgtv.star.shared.data.PlaybackCapability.DebugCapability?
        get()=debugOverlayState.capability
        set(value) { debugOverlayState.capability=value }
    var debugCapabilityLoading: Boolean
        get()=debugOverlayState.capabilityLoading
        set(value) { debugOverlayState.capabilityLoading=value }
    var playbackStallWatchdog: Runnable?
        get()=playbackStore.playbackStallWatchdog
        set(value) { playbackStore.playbackStallWatchdog=value }
    lateinit var playbackTitle: TextView
    var playerClock: TextView?=null
    var playbackInfo: View?=null
    var playbackEpisode: TextView?=null
    var playbackSpeedText: TextView?=null
    var videoWidth=0
    var videoHeight=0
    var directPlayback=false
    var collection: String?=null
    var exitArmedAt=0L
    var accountTab="history"
    var accountHistoryFilter: Boolean?=null
    val historyFilterButtons=mutableMapOf<Boolean,View>()
    var accountReserveFilter: Boolean?=null
    val reserveFilterButtons=mutableMapOf<Boolean,View>()
    val pageSize=100
    var backToTopView: View?=null
    var backToTopShown=false
    var backToTopReturn=View.NO_ID
    var catalogScroll: ScrollView?=null
    var catalogBody: LinearLayout?=null
    var homePosition: HomeScreen.Position?=null
    var catalogPageKey=""
    var accountData: AccountData?
        get()=accountController.data
        set(value) {
            if(value==null) accountController.clear() else accountController.replace(value)
        }
    var pendingAccountUri: android.net.Uri?=null
    var accountError: Throwable?=null
    var accountLoading=false
    var accountLoadingColumns: Set<String> = emptySet()
    var accountRefreshing=false
    var accountToken=0
    var accountRetry=0
    var accountHistoryVisibleCount=20
    var accountHistoryOffset=0
    var accountHistoryHasMore=true
    var accountHistoryLoading=false
    var accountHistoryToken=0
    var accountHistoryEmptyPages=0
    /** 权限授予后最多补读一次旧镜像，避免每次 onResume 都触发 MediaStore 查询。 */
    var deviceRegistering=false
    var playbackHevcSupported=true
    val sessionPlayback: com.hgtv.star.core.SessionPlaybackPolicy get()=playbackStore.sessionPlayback
    val playbackSessionState: com.hgtv.star.shared.architecture.PlaybackSession
        get()=playbackStore.playbackSessionState
    private val playerHost=object:com.hgtv.star.shared.feature.player.PlayerHost {
        override fun currentPositionMs(): Long =
            runCatching { player?.currentPosition ?: startPosition }.getOrDefault(startPosition)
        override fun durationMs(): Long =
            runCatching { player?.duration ?: 0L }.getOrDefault(0L).coerceAtLeast(0L)
        override fun playbackState(): Int = player?.playbackState ?: Player.STATE_IDLE
        override fun playWhenReady(): Boolean = player?.playWhenReady==true
        override fun isPlaying(): Boolean = player?.isPlaying==true
        override fun play() { player?.play() }
        override fun pause() { player?.pause() }
        override fun seekTo(positionMs: Long) { player?.seekTo(positionMs) }
        override fun rebuildSameQuality(positionMs: Long) {
            playEpisode(episodeIndex,positionMs,requestedAutoplay,recovering=true,keepMedia=true)
        }
    }
    val playbackCoordinator: com.hgtv.star.shared.feature.player.PlaybackCoordinator by lazy {
        playbackStore.createCoordinator(
            host=playerHost,
            library=library,
            account=accountController,
        )
    }
    var sessionSeriesId: String
        get()=playbackStore.sessionSeriesId
        set(value) { playbackStore.sessionSeriesId=value }
    val playbackToasts: com.hgtv.star.core.ToastDeduper get()=playbackStore.playbackToasts
    @Volatile internal var hardwareHevcAvailable=true
    var consentShowing=false
    var consentShownThisRun=false
    var prefetchChain=0
    var prefetchCenterRow=-1
    val deviceRegisterLock=Any()

    var centerLoading: com.hgtv.star.shared.ui.LoadingDotsView?=null
    var centerLoadingMessage: String?=null
    val scrollPositions=mutableMapOf<String,Int>()

    fun rememberScroll(key: String,value: Int) = rememberScrollImpl(key,value)

    val topArea=mutableListOf<View>()
    val topAreaHeights=mutableMapOf<View,Int>()
    val topAreaRestore=mutableMapOf<View,Int>()
    val topAreaAnimators=mutableMapOf<View,android.animation.ValueAnimator>()
    var topAreaHidden=false
    var keepTopAreaState=false
    var listScrollY=0
    var topAreaSettleUntil=0L

    fun registerTopAreaRow(row: View) = registerTopAreaRowImpl(row)

    fun onListScroll(y: Int,force: Boolean=false) = onListScrollImpl(y,force)

    fun syncHeaderState() = syncHeaderStateImpl()

    fun headerShouldHide(y: Int): Boolean = headerShouldHideImpl(y)

    fun gridAtBottom(slack: Int): Boolean = gridAtBottomImpl(slack)

    fun setTopAreaHidden(hide: Boolean,animate: Boolean=true) = setTopAreaHiddenImpl(hide,animate)
    var prefetchAttemptAt=0L
    var prefetchAttempts=0
    var homeScreen: HomeScreen?=null
    var cachedHomeScreen: HomeScreen?=null
    var homeFromCache=false
    /** 首页已经完成首次稳定落焦；后续异步刷新不再主动抢焦点。 */
    var homeFocusRequested=false

    var homeUpdateCount=0
    var launchStarted=android.os.SystemClock.elapsedRealtime()
    val activityStarted=launchStarted
    var homeContentLogged=false
    lateinit var library: Library
    val libraryReady: Boolean get() = ::library.isInitialized
    lateinit var tvTools: TvTools
    internal val tvToolsReady: Boolean get() = ::tvTools.isInitialized
    var mediaSession: MediaSessionHost?=null
    var mediaSessionFailed=false
    val sleepTimer=SleepTimer { android.os.SystemClock.elapsedRealtime() }
    var sleepStopped=false
    var playerView: PlaybackView?=null
    var overlayLayer: FrameLayout?=null
    /** 片尾无感切集时盖住解码器重建黑场的上一集最后一帧。 */
    internal val seamlessFrameHold by lazy {
        com.hgtv.star.shared.player.ui.SeamlessFrameHold(
            alive = { !isDestroyed },
            overlayContainer = { overlayLayer },
            playerViewProvider = { playerView },
            onBeforeAdvance = { suppressBufferingUi(1_500L) },
        )
    }
    var danmakuView: DanmakuLayer?=null
    var playerLetterboxMask: PlayerLetterboxMask?=null
    val danmakuLoader by lazy {
        com.hgtv.star.shared.media.DanmakuLoader(
            scope = appScope,
            source = com.hgtv.star.shared.media.DanmakuMemoryCache.cached(
                com.hgtv.star.shared.media.ContentDanmakuSource(),
            ),
            mode = { library.danmakuMode },
            target = { danmakuView },
            post = { block -> main.post(block) },
            alive = { !isDestroyed && (screen=="player" || screen=="recommend") },
            onLoaded = { episodeId, count ->
                android.util.Log.i("HGTV","Danmaku episode=$episodeId count=$count mode=${library.danmakuMode.storedValue}")
                updatePlaybackText()
            },
            onFailed = { episodeId, problem ->
                Diagnostics.warn("HGTV-DANMAKU","fetch failed episode=$episodeId",problem)
            },
        )
    }
    val danmakuFor: String get()=danmakuLoader.episode
    val danmakuLoaded: Boolean get()=danmakuLoader.loaded
    val danmakuCount: Int get()=danmakuLoader.count
    internal var danmakuPrefetchingFor=""
    lateinit var favoriteMonitor: FavoriteMonitor
    var favoriteStatus: TextView?=null
    var historyClear: View?=null
    var historyClearInline=false
    var episodePanel: EpisodePanel?=null
    var retryPending: Boolean
        get()=playbackStore.retryPending
        set(value) { playbackStore.retryPending=value }
    var autoRecovery: Boolean
        get()=playbackStore.autoRecovery
        set(value) { playbackStore.autoRecovery=value }
    var startPosition: Long
        get()=playbackStore.startPosition
        set(value) { playbackStore.startPosition=value }
    var retryPosition: Long
        get()=playbackStore.retryPosition
        set(value) { playbackStore.retryPosition=value }
    var retryEpisodeId: String
        get()=playbackStore.retryEpisodeId
        set(value) { playbackStore.retryEpisodeId=value }
    var requestedAutoplay: Boolean
        get()=playbackStore.requestedAutoplay
        set(value) { playbackStore.requestedAutoplay=value }
    var retryAutoplay: Boolean
        get()=playbackStore.retryAutoplay
        set(value) { playbackStore.retryAutoplay=value }
    var foreground=false
    lateinit var connectivity: ConnectivityManager
    private var networkWatch: Cancellable?=null
    internal var initializationNetworkWatch: Cancellable?
        get()=networkWatch
        set(value) { networkWatch=value }
    val retryRunnable=Runnable {
        retryPending=false
        val retryId=detail?.episodes?.getOrNull(episodeIndex).orEmpty()
        if(retryEpisodeId.isNotEmpty() && retryId!=retryEpisodeId) {
            cancelRecovery()
        } else if(foreground && screen=="player" && playError && autoRecovery) {
            if(!networkAvailable()) scheduleRecovery()
            else if(playbackCoordinator.consumeAutoRetry()) {
                android.util.Log.i("HGTV","Automatic playback recovery ${playbackCoordinator.autoRetryAttempts}/3 at ${retryPosition}ms")
                prepareFreshPlaybackRetry()
                playEpisode(episodeIndex,retryPosition,retryAutoplay,recovering=true)
            }
        }
    }
    var resetting=false
    lateinit var root: FrameLayout
    var generation=0
    var networkWasUp=false
    var screen="catalog"
    var launchRecommendPending=true
    var startupInitializing=true
    var startupCreateTraceAt=0L
    var mainInitialized=false
    var recommendStoreRef: com.hgtv.star.shared.feed.RecommendStore?=null
    var searchCollectorStarted=false
    var recommendItems: List<Series>
        get()=recommendStore().items
        set(value) { recommendStore().replaceItems(value) }
    var recommendIndex=0
    var recommendPage: Int
        get()=recommendStore().page
        set(value) { recommendStore().page=value }
    var recommendHasMore: Boolean
        get()=recommendStore().hasMore
        set(value) { recommendStore().hasMore=value }
    var recommendLoading: Boolean
        get()=recommendStore().loading
        set(value) { recommendStore().loading=value }
    var recommendTasteCache: com.hgtv.star.core.RecommendTaste?
        get()=recommendStore().tasteCache
        set(value) { recommendStore().tasteCache=value }
    var recommendFilterMiss: Int
        get()=recommendStore().filterMiss
        set(value) { recommendStore().filterMiss=value }
    var recommendFilterUnsupported: Boolean
        get()=recommendStore().filterIdsOff
        set(value) { recommendStore().filterIdsOff=value }
    var recommendGenderOff: Boolean
        get()=recommendStore().genderOff
        set(value) { recommendStore().genderOff=value }
    var recommendGenderProbe: Boolean
        get()=recommendStore().genderProbe
        set(value) { recommendStore().genderProbe=value }
    val recommendGenderFilter: com.hgtv.star.core.OptionalFilter
        get()=recommendStore().gender

    var recommendWatchingId=""
    var recommendWatchStart=0L
    var recommendAdvancePending=0
    var recommendAdvanceWaiterQueued=false
    var recommendLookaheadAt=0L
    val recommendWaiters=mutableListOf<() -> Unit>()
    var recommendSession: String
        get()=recommendStore().sessionId
        set(value) { recommendStore().sessionId=value }
    var recommendNext: Int
        get()=recommendStore().nextOffset
        set(value) { recommendStore().nextOffset=value }
    var recommendGenderOptions: List<com.hgtv.star.core.CategoryFilterOption>?=null
    var recommendGenderLoading=false
    val recommendDetails=LinkedHashMap<String,Detail>(8,0.75f,true)
    val recommendDetailLoading=mutableSetOf<String>()
    val recommendWarmJobs=HashMap<String,RecommendWarm>()
    val recommendPrepared=RecommendPreparedSource()
    val recommendPlaybackBatchState=com.hgtv.star.shared.feed.RecommendPlaybackBatchState()
    var recommendBatchKey=""
    var recommendBatchJob: java.util.concurrent.Future<*>?=null
    var formalBatchKey=""
    var formalBatchJob: java.util.concurrent.Future<*>?=null
    val recommendWarmWorker get()=com.hgtv.star.shared.architecture.AppExecutors.network.executor
    var recommendLastSwitchAt=0L
    var recommendPrefetchDir=1
    // 低配电视首帧后稍让出一点时间，再优先准备**下一部**；其余相邻作品由完成后的
    // 预热链继续补。窗口总延迟仍由 preloadGateOpen 按当前缓冲决定是否让路。
    val slideCache=com.hgtv.star.core.SlideCacheManager(
        firstFrameDelayMs=if(runCatching { lowEndTv() }.getOrDefault(true)) 500L else 300L,
    )
    var preloadSchedulerRef: com.hgtv.star.shared.feed.PreloadScheduler?=null
    val recommendToken=java.util.concurrent.atomic.AtomicLong(0)
    val recommendPageToken=java.util.concurrent.atomic.AtomicLong(0)
    var recommendHistoryPending=false
    var recommendShift=0
    var playbackMenuOpenPress=false
    var pictureRecoveries=0
    var pictureRecoveryAt=0L
    var recommendCover: View?=null
    var recommendCoverShownAt=0L
    var recommendCoverToken=0
    var recommendOverlay: View?=null
    var recommendTitle: TextView?=null
    var recommendEpisode: TextView?=null

    var recommendProgress: com.hgtv.star.tv.SeekIndicator?=null
    var recommendSpan: TextView?=null
    var recommendScrubbing=false
    var recommendNotice=""
    var recommendNoticeAt=0L
    var recommendPlaybackFailures=0
    /** 当前推荐作品本次起播是否真的出过画面；用于区分“放不了”和“播放中断”。 */
    var recommendPlaybackHasFrame=false
    var recommendIcon: View?=null
    var playbackFromRecommend: Boolean
        get()=playbackStore.playbackFromRecommend
        set(value) { playbackStore.playbackFromRecommend=value }
    var tab=0
    var page=1
    var query=""
    var catalog=emptyList<Series>()
    var hasMore=false
    /** 当前榜单的第 1 页是否已经由网络刷新过；缓存种子不算。 */
    var catalogPageOneFresh=false
    var catalogFocus=""
    data class CatalogState(val page: Int,val items: List<Series>,val hasMore: Boolean,val ranking: ComicRanking?)
    var ranking: ComicRanking?=null
    var rankTab: RankTab = defaultRankTab()
    /** 非红果 / 聚合模式下的通用首页剧架；红果单源时为空。 */
    var genericHomeShelves: List<com.hgtv.star.shared.content.Sourced<com.hgtv.star.core.content.platform.HomeShelf>> = emptyList()
    var contentHomeFailures: List<com.hgtv.star.shared.content.SourceFailure> = emptyList()
    /** 清单 home.shelves 的插件 banner 区块（A3）：随 TAB_HOME 一次后台加载，无清单为空。 */
    var pluginHomeBanners: List<com.hgtv.star.shared.content.PluginBlockSpec.Banner> = emptyList()
    var pluginHomeBannerSource: String = ""
    var builtSourceId: String = ""
    var builtSourceMode: com.hgtv.star.shared.content.SourceMode =
        com.hgtv.star.shared.content.SourceMode.SINGLE
    var contentPluginCleanup: (() -> Unit)? = null
    var focusFirstCardOnLanding=false
    var chipFocusKey: String?=null
    var rankSubtitle: TextView?=null
    var moreButton: View?=null
    var moreFocus: String?=null

    var gridList: LinearLayout?=null
    var gridScroll: ScrollView?=null
    var gridPaging: LinearLayout?=null
    var moreCount: TextView?=null
    var pagingHasMore=false
    var gridWindow: LinearLayout?=null
    var gridTopSpacer: View?=null
    var gridBottomSpacer: View?=null
    var gridItems: List<Series> = emptyList()
    var gridRowStride=0
    var gridWindowStart=-1
    var gridSyncing=false
    val gridRows=mutableListOf<GridRow>()
    val gridRowPool=mutableListOf<GridRow>()

    /** 卡片样式（圆角 / 比例 / 标题行数 / 标签）变了：缓存卡片按旧配置建，必须丢掉重来。 */
    fun invalidateCardStyleCaches() {
        cachedHomeScreen=null
        gridRowPool.forEach { row -> row.cards.forEach { it.releaseCover() } }
        gridRowPool.clear()
    }
    var gridCardWidth=0
    var gridGap=0
    var gridPosterHeight=0
    var gridRestoring=true
    var moreInFlight=false
    var moreInFlightPage=0
    var moreVisible=false
    var moreFocusWanted=false
    var moreFailed=false
    var moreFailedAt=0L
    var gridPrefetchJob: java.util.concurrent.Future<*>?=null
    val tabState=mutableMapOf<Int,CatalogState>()
    val categoryStates=linkedMapOf<String,CatalogState>()
    val rankStates=linkedMapOf<String,CatalogState>()
    val tabFocus=mutableMapOf<Int,String>()
    val tabVisited=mutableSetOf<Int>()
    val nav=mutableListOf<View>()
    val navKeyed=linkedMapOf<String,View>()
    val boardButtons=mutableMapOf<String,View>()
    val accountButtons=mutableMapOf<String,View>()
    var profileHeadRow: View?=null
    var profileAvatar: android.widget.ImageView?=null
    var accountPanelHost: android.widget.LinearLayout?=null
    var accountPanelMode: String?=null
    var loginMode: String=ACCOUNT_LOGIN_MODES.firstOrNull()?.first ?: ACCOUNT_PANEL_QR
    val loginModeChips=linkedMapOf<String,View>()
    var accountPanelTrigger: View?=null
    var accountPanelSession: java.io.Closeable?=null
    var accountPanelGeneration=0
    var categorySelection=CategorySelection()
    var categoryPanel: CategoryPanel?=null
    val categoryFilterButtons=mutableMapOf<String,MutableMap<String,View>>()
    var searchInput: View?=null
    var searchButton: View?=null
    var tvKeyboard: TvKeyboard?=null
    var tvHistoryColumn: LinearLayout?=null
    var tvResultsColumn: LinearLayout?=null
    var tvSwitch: View?=null
    var tvLandFirstCard=false
    var tvDraft: String=""
    var voiceButton: View?=null
    val searchActions=mutableListOf<View>()
    var searchImeToken=0
    var voiceLaunching=false
    var voiceReturned=false
    var voiceDraft: String?=null
    var pendingVoiceQuery: String?=null
    var suppressSearchFocusOnce=false
    var suggestRow: HorizontalScrollView?=null
    var suggestViewport: View?=null
    var suggestLine: LinearLayout?=null
    val suggestButtons=mutableListOf<View>()
    val suggestToken=java.util.concurrent.atomic.AtomicLong(0)
    var suggestJob: java.util.concurrent.Future<*>?=null
    val suggestRun=java.util.concurrent.atomic.AtomicReference<Runnable?>(null)
    var detail: Detail?
        get()=playbackStore.detail
        set(value) { playbackStore.detail=value }
    val detailMemo=LinkedHashMap<String,Detail>()
    var episodeIndex: Int
        get()=playbackStore.episodeIndex
        set(value) { playbackStore.episodeIndex=value }
    var relatedOpen=false
    var detailBottomRefresh: (() -> Unit)?=null
    var detailInlineRelatedRefresh: (() -> Unit)?=null
    var detailAuthorRefresh: ((String) -> Unit)?=null
    var detailAuthorLoading=false
    var detailAuthorToken=0
    var relatedWorks: RelatedWorks?=null
    var relatedLoading=false
    var relatedFailed=false
    val relatedToken=java.util.concurrent.atomic.AtomicLong(0)
    var relatedJob: java.util.concurrent.Future<*>?=null
    var relatedFor=""
    var authorOpen=false
    var authorWorks: List<Series>?=null
    var authorLoading=false
    var authorFailed=false
    val authorToken=java.util.concurrent.atomic.AtomicLong(0)
    var authorJob: java.util.concurrent.Future<*>?=null
    var authorFor=""
    // P0-03：以下播放器实例字段全部由 [playbackSession] 持有，这里只做投影转发。
    internal var player: PlaybackPlayer?
        get()=playbackStore.player
        set(value) { playbackStore.player=value }
    val playerBuildLock: Any get()=playbackStore.playerBuildLock
    /** 解码方式 / 销毁会推进；异步建播放器完成后必须仍匹配，避免旧渲染器回装。 */
    internal var playerBuildEpoch: Long
        get()=playbackStore.playerBuildEpoch
        set(value) { playbackStore.playerBuildEpoch=value }
    internal var playerBuildPending: Boolean
        get()=playbackStore.playerBuildPending
        set(value) { playbackStore.playerBuildPending=value }
    /** 当前 [player] 实际创建时使用的解码档位；设置页改档后用它发现旧实例。 */
    internal var builtPlayerDecoderMode: VideoDecoderMode?
        get()=playbackStore.builtPlayerDecoderMode
        set(value) { playbackStore.builtPlayerDecoderMode=value }
    /** 当前 [player] 实际使用的内核；设置页改档后用它发现旧实例。 */
    internal var builtPlayerKernel: PlayerKernel?
        get()=playbackStore.builtPlayerKernel
        set(value) { playbackStore.builtPlayerKernel=value }
    /** 最近一次起播按用户设置选的内核；tick 用它发现「设置页换了内核但还没重建」。 */
    internal var appliedUserKernelId: String?
        get()=playbackStore.appliedUserKernelId
        set(value) { playbackStore.appliedUserKernelId=value }
    /** 播放期已经切过一次内置 Exo；同一次播放会话不再来回跳。 */
    internal var kernelFallbackUsed: Boolean
        get()=playbackStore.kernelFallbackUsed
        set(value) { playbackStore.kernelFallbackUsed=value }
    /** 本会话强制走内置 Exo（播放期回退），不改用户设置。 */
    internal var forceExoForSession: Boolean
        get()=playbackStore.forceExoForSession
        set(value) { playbackStore.forceExoForSession=value }
    internal var builtPlayerBufferProfile: TvBufferProfile?
        get()=playbackStore.builtPlayerBufferProfile
        set(value) { playbackStore.builtPlayerBufferProfile=value }
    internal var playerDisposed: Boolean
        get()=playbackStore.playerDisposed
        set(value) { playbackStore.playerDisposed=value }
    internal var configuredPlayer: PlaybackPlayer?
        get()=playbackStore.configuredPlayer
        set(value) { playbackStore.configuredPlayer=value }
    var video: RemoteVideo?
        get()=playbackStore.video
        set(value) { playbackStore.video=value }
    internal var lastStreamHost: String
        get()=playbackStore.lastStreamHost
        set(value) { playbackStore.lastStreamHost=value }
    /** 只读投影：唯一写入口是内核事件（PlaybackStateSink）与显式恢复动作。 */
    val playbackReady: Boolean
        get()=playback.prepared
    var pausedForLifecycle: Boolean
        get()=playbackStore.pausedForLifecycle
        set(value) { playbackStore.pausedForLifecycle=value }
    lateinit var hud: LinearLayout
    internal val hudReady: Boolean get() = ::hud.isInitialized
    lateinit var playbackText: TextView
    lateinit var progressBar: SeekIndicator
    lateinit var controls: LinearLayout
    var transportIcon: ImageView?=null
    var qualityOption: TextView?=null
    var speedOption: TextView?=null
    var frameOption: TextView?=null
    var danmakuOption: TextView?=null
    var sleepOption: TextView?=null
    var phoneDecryptStatus: TextView?=null
    var phoneDecodeStatus: TextView?=null
    var touchArmed=false
    var touchLayer: FrameLayout?=null
    var touchBar: LinearLayout?=null
    var touchPlayLabel: com.hgtv.star.tv.TvButton?=null
    var touchEntryTitle: TextView?=null
    var touchEntryHint: TextView?=null
    var hudEpisodeArrow: ImageView?=null
    var touchSeekHint: TextView?=null
    var touchBoostHint: TextView?=null
    var touchScrubHint: TextView?=null
    var playbackBoost=false
    var scrubbing=false
    var panel=false
    var playbackMenu: PlaybackMenu?=null
    var playbackMenuShell: View?=null
    /** 播放设置面板打开期间冻结弹幕时钟，避免面板建帧 / 滚动时叠加弹幕层每帧重绘。 */
    var playerDanmakuSuspendedForMenu=false
    var playbackMenuCache: PlaybackMenu?=null
    var playbackMenuCacheShape: String?=null
    var warmPlaybackMenuTask: Runnable?=null
    var playerStripRefresh: (() -> Unit)?=null
    var sleepChoice=0
    var speedDialog: TvDialog?=null
    var homeColumnsDialog: TvDialog?=null
    var backToTopDialog: TvDialog?=null
    var settingsPendingFocus: String?=null
    var settingsTab=0
    val settingsTabChips=mutableListOf<View>()
    var settingsTopRows: (Int)->List<View> = { emptyList() }
    var settingsScroll: android.widget.ScrollView?=null

    var finishedPanel: com.hgtv.star.tv.player.RelatedPanel?=null
    var nextSeason: Series?=null
    var nextSeasonFor=""
    var nextSeasonLoading=false
    val nextSeasonToken=java.util.concurrent.atomic.AtomicLong(0)
    var nextSeasonJob: java.util.concurrent.Future<*>?=null
    var nextSeasonDetail: Detail?=null
    var nextSeasonDetailFor=""
    var nextSeasonDetailLoading=false
    val nextSeasonDetailToken=java.util.concurrent.atomic.AtomicLong(0)
    var nextSeasonDetailJob: java.util.concurrent.Future<*>?=null
    var lanSyncSession: LanLibrarySyncSession?=null
    val lanSyncToken=java.util.concurrent.atomic.AtomicLong(0)
    var autoNextSeasonPending=false
    var nextSeasonOpening=false
    var nextSeasonFinishedFor=""
    var nextSeasonNotice: TextView?=null
    var pendingSeek: Long?
        get()=playbackStore.pendingSeek
        set(value) { playbackStore.pendingSeek=value }
    /** 只读投影：FAILED 只能由 [PlaybackMachine] 的 Failed 事件进入、Recovered 退出。 */
    val playError: Boolean
        get()=playback.failed
    var quality=""
    private val tick=object: Runnable {
        override fun run() = runTvMainTick(this)
    }
    internal val initializationTick get()=tick
    val overlayAutoHide=Runnable {
        runOverlayAutoHide()
    }
    val seekRunnable=Runnable { runPendingSeek() }
    val restoreBuffering=Runnable { restoreBufferingUi() }
    val retireForced=Runnable {
        runForcedRetire()
    }

    override fun onCreate(state: Bundle?) {
        startupCreateTraceAt=StartupTrace.now()
        StartupTrace.mark("main.onCreate.start")
        PlaybackStartupTrace.point("tvMain.onCreate")
        super.onCreate(state)
        initializeMainShell(state)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        saveMainState(outState)
    }

    override fun onActivityResult(requestCode: Int,resultCode: Int,data: android.content.Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        handleActivityResultImpl(requestCode,resultCode,data)
    }

    override fun onRequestPermissionsResult(requestCode: Int,permissions: Array<out String>,results: IntArray) {
        if(android.os.Build.VERSION.SDK_INT>=23) super.onRequestPermissionsResult(requestCode,permissions,results)
        handleRequestPermissionsResultImpl(requestCode,results)
    }


    val navigator: Navigator by lazy { TvNavigator(this) }

    @Deprecated("TV remote back is handled through the activity")
    override fun onBackPressed()=goBackImpl()
    override fun onSearchRequested(): Boolean = false
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        prepareDispatchTouchEvent(event)
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        return handleDispatchKeyEvent(event) ?: super.dispatchKeyEvent(event)
    }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        reloadAfterConfigurationChange()
    }
    override fun onResume() {
        val resumeStarted=StartupTrace.now()
        StartupTrace.mark("main.onResume.start")
        PlaybackStartupTrace.point("tvMain.onResume")
        super.onResume()
        resumeAfterSuper(resumeStarted)
    }
    override fun onPause() {
        onPauseImpl { super.onPause() }
    }
    override fun onStop() {
        onStopImpl { super.onStop() }
    }
    var suspendedCovers=0

    override fun onLowMemory() {
        super.onLowMemory()
        handleLowMemory()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        handleTrimMemory(level)
    }
    override fun onDestroy() {
        handleDestroy { super.onDestroy() }
    }
}
