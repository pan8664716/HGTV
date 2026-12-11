// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.player

import com.hgtv.star.core.PictureWatchdog
import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.core.PreparedSlot
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.core.VideoDecoderMode
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.player.api.Player
import com.hgtv.star.tv.TvBufferProfile

/**
 * TV 播放会话状态。
 *
 * 从 [com.hgtv.star.tv.TvMainActivity] 抽出的第一步：把「播放器实例、当前流、
 * 会话身份、位置进度、预取、看门狗」这六组字段收进来，Activity 保留同名
 * 投影属性（读 / 写都转发到这里），既有扩展函数不需要改动即可工作。
 *
 * 后续步骤把 `TvMainActivity.xxx` 扩展函数逐文件迁到 `TvPlaybackSession.xxx`，
 * 最终 Activity 只做 Android 生命周期壳。
 */
internal class TvPlaybackSession {

    // ---- 播放器实例 ----

    @Volatile var player: PlaybackPlayer? = null
    val playerBuildLock = Any()
    /** 解码方式 / 销毁会推进；异步建播放器完成后必须仍匹配，避免旧渲染器回装。 */
    @Volatile var playerBuildEpoch = 0L
    @Volatile var playerBuildPending = false
    /** 当前 [player] 实际创建时使用的解码档位；设置页改档后用它发现旧实例。 */
    @Volatile var builtPlayerDecoderMode: VideoDecoderMode? = null
    /** 当前 [player] 实际使用的内核；设置页改档后用它发现旧实例。 */
    @Volatile var builtPlayerKernel: PlayerKernel? = null
    /** 最近一次起播按用户设置选的内核；tick 用它发现「设置页换了内核但还没重建」。 */
    @Volatile var appliedUserKernelId: String? = null
    /** 播放期已经切过一次内置 Exo；同一次播放会话不再来回跳。 */
    @Volatile var kernelFallbackUsed = false
    /** 本会话强制走内置 Exo（播放期回退），不改用户设置。 */
    @Volatile var forceExoForSession = false
    @Volatile var builtPlayerBufferProfile: TvBufferProfile? = null
    @Volatile var playerDisposed = false
    @Volatile var configuredPlayer: PlaybackPlayer? = null
    var playerListener: Player.Listener? = null
    var playerListenerPlayer: PlaybackPlayer? = null

    // ---- 当前流与资源 ----

    /** 当前详情页加载的剧（详情页与播放共用；详情页进来时也写这里）。 */
    var detail: com.hgtv.star.core.Detail? = null
    /** 当前选中的集号（详情页选集列表与播放器共用同一份）。 */
    var episodeIndex = 0
    /** 当前播放会话所属的剧 id；换剧时由 playEpisode 覆写。 */
    var sessionSeriesId = ""
    var video: RemoteVideo? = null
    var playbackHttp: okhttp3.OkHttpClient? = null
    @Volatile var lastStreamHost = ""
    val playbackResources = TvPlaybackResourceRegistry()
    /** 下一次取到地址后把备用 CDN host 提升为主地址。 */
    var hostSwitchPending = false

    // ---- 会话身份与切集清理 ----

    var failureHandledSession = -1
    var failureHandledAt = 0L
    /** 去重窗的第二半键：同一次 1.5 秒内，同集只处理第一条错误。 */
    var failureHandledEpisode = ""
    var playedItemPending = false
    var playedItemId = ""
    var transitionCleanupToken = 0
    var transitionMediaId = ""
    var transitionReady = false
    var transitionFirstFrame = false
    var transitionDropRequested = false
    var transitionConfirmAttempts = 0
    var lastRenderedMediaId = ""

    // ---- 位置与进度 ----

    var pendingSeek: Long? = null
    var startPosition = 0L
    var lastEpisodeDuration = 0L
    var advancedAt = 0L
    var readySince = 0L

    // ---- 预取 ----

    var prefetchHttp: okhttp3.OkHttpClient? = null
    @Volatile var playbackFetching = false
    val playbackFetchSeq = java.util.concurrent.atomic.AtomicInteger(0)
    val preparedNext = PreparedSlot<RemoteVideo>(clock = { android.os.SystemClock.elapsedRealtime() })
    var prefetchJob: java.util.concurrent.Future<*>? = null
    var prefetchScope: com.hgtv.star.core.RequestScope? = null
    var prefetchedFor = ""

    // ---- 缓冲指示 ----

    var bufferingSuppressed = false
    /** 用户是否要求这一集自动播放（暂停 / sleep timer 会临时改写）。 */
    var requestedAutoplay = true
    /** 生命周期暂停标志：onPause 时置位，onResume 清掉；不视为用户主动暂停。 */
    var pausedForLifecycle = false
    /** 本次起播是否来自推荐页（决定上报与返回路径）。 */
    var playbackFromRecommend = false

    // ---- 切集清理状态机 ----

    /** Activity 主线程 Handler；Activity onCreate 时注入，onDestroy 置 null。 */
    var mainHandler: android.os.Handler? = null
    /** Activity 是否已销毁；Activity 注入，防止销毁后的 post 回调触达 UI。 */
    var isActivityDestroyed: () -> Boolean = { true }
    /** 旧集资源释放回调（Activity 侧 closeTransport / releaseRetiring）。 */
    var onRetirePreviousEpisode: (() -> Unit)? = null
    /** 缓冲指示变化回调（Activity 侧 syncBufferingDots 刷新三点动画）。 */
    var onBufferingIndicatorChanged: (() -> Unit)? = null
    private val restoreBufferingRunnable = Runnable {
        bufferingSuppressed = false
        onBufferingIndicatorChanged?.invoke()
    }

    /**
     * 无感切集时的缓冲指示：过渡那一两百毫秒不转圈，画面停在上一集最后一帧就够了。
     *
     * 默认只关到新源 READY 为止，而且**最多 [timeoutMs]**——万一预热的数据被换出、
     * 新源还得走网络，转圈该回来就得回来，不能让用户对着一帧静止画面干等。
     */
    fun suppressBufferingUi(timeoutMs: Long = 1200L) {
        bufferingSuppressed = true
        onBufferingIndicatorChanged?.invoke()
        mainHandler?.removeCallbacks(restoreBufferingRunnable)
        mainHandler?.postDelayed(restoreBufferingRunnable, timeoutMs)
    }

    fun restoreBufferingUi() {
        if (!bufferingSuppressed) return
        bufferingSuppressed = false
        mainHandler?.removeCallbacks(restoreBufferingRunnable)
        onBufferingIndicatorChanged?.invoke()
    }

    /**
     * 作废当前自动切集的清理任务：下一次自动切集会生成新令牌。
     */
    fun cancelAutoTransitionCleanup() {
        transitionCleanupToken++
        transitionMediaId = ""
        transitionReady = false
        transitionFirstFrame = false
        transitionDropRequested = false
        transitionConfirmAttempts = 0
        playedItemPending = false
        playedItemId = ""
    }

    /**
     * 开始一次自动切集清理：只记录旧项，不在这里删除。
     *
     * 新集必须同时满足「播放器 READY」和「首帧已上屏」，才允许修改播放列表。
     */
    fun startAutoTransitionCleanup(mediaId: String, playedId: String) {
        transitionCleanupToken++
        transitionMediaId = mediaId
        transitionReady = player?.playbackState == com.hgtv.star.player.api.Player.STATE_READY
        transitionFirstFrame = lastRenderedMediaId == mediaId
        transitionDropRequested = false
        transitionConfirmAttempts = 0
        playedItemPending = playedId.isNotEmpty()
        playedItemId = playedId
        val token = transitionCleanupToken
        mainHandler?.post {
            if (!isActivityDestroyed() && token == transitionCleanupToken) maybeDropPlayedItem()
        }
    }

    /** 新集 READY 后补一次稳定条件。 */
    fun markAutoTransitionReady(mediaId: String) {
        if (mediaId.isEmpty() || mediaId != transitionMediaId) return
        transitionReady = true
        maybeDropPlayedItem()
    }

    /** 新集首帧后补一次稳定条件。 */
    fun markAutoTransitionFirstFrame(mediaId: String) {
        if (mediaId.isEmpty()) return
        lastRenderedMediaId = mediaId
        if (mediaId != transitionMediaId) return
        transitionFirstFrame = true
        maybeDropPlayedItem()
    }

    /**
     * 只有新集 READY 且首帧已上屏，才移除上一集。
     *
     * `removeMediaItem` 只是把任务交给播放线程；这里发起后仍保持 `playedItemPending=true`，
     * 等 `onTimelineChanged` 或下一拍确认旧项真的不在列表里，再关闭它的数据源。
     */
    fun maybeDropPlayedItem() {
        val token = transitionCleanupToken
        if (!playedItemPending || transitionDropRequested || !transitionReady || !transitionFirstFrame) return
        val p = player ?: return
        if (p.currentMediaItem?.mediaId != transitionMediaId) return
        val index = p.currentMediaItemIndex
        val target = if (index > 0) {
            (0 until index).firstOrNull { p.getMediaItemAt(it).mediaId == playedItemId }
        } else null
        if (target == null) {
            // 旧项已经不在列表里：只等播放线程确认一次。
            transitionDropRequested = true
            transitionConfirmAttempts = 0
            mainHandler?.postDelayed({
                if (!isActivityDestroyed() && token == transitionCleanupToken) confirmPlayedItemRemoved()
            }, 200)
            return
        }
        transitionDropRequested = true
        transitionConfirmAttempts = 0
        if (runCatching { p.removeMediaItem(target) }.isFailure) {
            transitionDropRequested = false
            return
        }
        // onTimelineChanged 正常会先到；这里再兜一拍，防止个别播放器不回调。
        mainHandler?.postDelayed({
            if (!isActivityDestroyed() && token == transitionCleanupToken) confirmPlayedItemRemoved()
        }, 200)
    }

    /**
     * 播放线程确认旧项已经不在列表里后，再释放它持有的视频与传输。
     *
     * 这里不直接信任 `removeMediaItem()` 的返回：该 API 返回时删除消息可能还在播放线程队列中。
     */
    fun confirmPlayedItemRemoved() {
        if (!playedItemPending || !transitionDropRequested) return
        val p = player ?: return
        if (p.currentMediaItem?.mediaId != transitionMediaId) return
        val stillListed = playedItemId.isNotEmpty() && (0 until p.mediaItemCount).any {
            p.getMediaItemAt(it).mediaId == playedItemId
        }
        if (stillListed) {
            if (transitionConfirmAttempts++ < 8) {
                val token = transitionCleanupToken
                mainHandler?.postDelayed({
                    if (!isActivityDestroyed() && token == transitionCleanupToken) confirmPlayedItemRemoved()
                }, 250)
            }
            return
        }
        playedItemPending = false
        playedItemId = ""
        transitionDropRequested = false
        onRetirePreviousEpisode?.invoke()
    }

    // ---- 看门狗 ----

    var playbackWatchdog: Runnable? = null
    var playbackWatchdogSession = -1
    val playbackWatchdogState = PictureWatchdog(clock = { android.os.SystemClock.elapsedRealtime() })
    var playbackStallWatchdog: Runnable? = null

    // ---- 自动恢复 ----

    var retryPending = false
    var autoRecovery = false
    var retryPosition = 0L
    var retryEpisodeId = ""
    var retryAutoplay = true

    // ---- 决策门面 ----

    /** 播放状态机（`PlaybackMachine.reduce` 的唯一写入口）。 */
    val playback = com.hgtv.star.shared.architecture.PlaybackController()
    /** 按集计的自动重试 / 队列重开 / 地址自愈预算。 */
    val ledger = com.hgtv.star.core.PlaybackAttemptLedger()
    /** 会话级降档 / 重建 / 手动处置状态。 */
    val sessionPlayback = com.hgtv.star.core.SessionPlaybackPolicy()
    /**
     * 播放行为共享门面：controller / ledger / policy 收在一起。
     * [com.hgtv.star.shared.feature.player.PlaybackCoordinator] 在 Activity 侧持有
     * （它需要 PlayerHost 回调 playEpisode），这里只提供它依赖的三件套。
     */
    val playbackSessionState = com.hgtv.star.shared.architecture.PlaybackSession(
        controller = playback,
        ledger = ledger,
        policy = sessionPlayback,
    )
    val playbackToasts = com.hgtv.star.core.ToastDeduper()
    /** 取地址 / 索引 / 缓存的共享协调器；预取与起播走同一份。 */
    val playbackSource = com.hgtv.star.shared.architecture.PlaybackSourceCoordinator()

    /**
     * 播放行为共享编排门面。
     *
     * [com.hgtv.star.shared.feature.player.PlayerHost]、[Library] 和
     * [AccountController] 由 Activity 注入；session 只持有 coordinator 引用，
     * 不自己构造它们。
     */
    @Volatile var playbackCoordinator: com.hgtv.star.shared.feature.player.PlaybackCoordinator? = null

    fun createCoordinator(
        host: com.hgtv.star.shared.feature.player.PlayerHost,
        library: com.hgtv.star.shared.data.Library,
        account: com.hgtv.star.shared.feature.account.AccountController?,
    ): com.hgtv.star.shared.feature.player.PlaybackCoordinator {
        val coordinator = com.hgtv.star.shared.feature.player.PlaybackCoordinator(
            session = playbackSessionState,
            source = playbackSource,
            host = host,
            library = library,
            account = account,
        )
        playbackCoordinator = coordinator
        return coordinator
    }

    /**
     * 销毁时的全量重置：Activity 重建 / 换剧时调用，防止旧会话的代际号、
     * 预取槽、去重窗和看门狗状态泄漏到新一轮起播。
     *
     * 不重置 [playerBuildLock]（无状态）与 [playbackToasts]（提示去重跨轮有效）。
     * 决策门面（playback / ledger / sessionPlayback / playbackSessionState）由
     * 调用方显式走 [com.hgtv.star.shared.architecture.PlaybackSession.release]。
     */
    fun reset() {
        player = null
        playerBuildEpoch = 0L
        playerBuildPending = false
        builtPlayerDecoderMode = null
        builtPlayerKernel = null
        appliedUserKernelId = null
        kernelFallbackUsed = false
        forceExoForSession = false
        builtPlayerBufferProfile = null
        playerDisposed = false
        configuredPlayer = null
        playerListener = null
        playerListenerPlayer = null

        video = null
        playbackHttp = null
        lastStreamHost = ""
        hostSwitchPending = false

        failureHandledSession = -1
        failureHandledAt = 0L
        failureHandledEpisode = ""
        playedItemPending = false
        playedItemId = ""
        transitionCleanupToken = 0
        transitionMediaId = ""
        transitionReady = false
        transitionFirstFrame = false
        transitionDropRequested = false
        transitionConfirmAttempts = 0
        lastRenderedMediaId = ""

        pendingSeek = null
        startPosition = 0L
        lastEpisodeDuration = 0L
        advancedAt = 0L
        readySince = 0L
        detail = null
        episodeIndex = 0
        sessionSeriesId = ""

        prefetchHttp = null
        playbackFetching = false
        playbackFetchSeq.set(0)
        preparedNext.clear()
        prefetchJob = null
        prefetchScope = null
        prefetchedFor = ""

        bufferingSuppressed = false

        playbackWatchdog = null
        playbackWatchdogSession = -1
        playbackStallWatchdog = null

        retryPending = false
        autoRecovery = false
        retryPosition = 0L
        retryEpisodeId = ""
        retryAutoplay = true
        requestedAutoplay = true
        pausedForLifecycle = false
        playbackFromRecommend = false
    }
}
