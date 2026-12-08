// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.content.Context
import android.os.Looper
import android.os.Handler
import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.shared.data.AppRuntime
import com.hgtv.star.shared.data.ArtworkLoader
import com.hgtv.star.shared.data.Library
import com.hgtv.star.shared.debug.PlaybackStartupTrace
import com.hgtv.star.shared.player.PlayerKernels
import com.hgtv.star.shared.player.session.PlaybackEngine
import com.hgtv.star.shared.player.session.SessionPlaybackPlayer
import com.hgtv.star.player.api.PlaybackPlayer
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 手机端的进程级服务入口。
 *
 * 仓库 / 书库 / 封面加载器统一委托给 [AppRuntime]，与 TV 共用同一套实例与生命周期；
 * 本对象只保留手机端独有的播放器、解码器与网络日志接线。
 */
object PhoneServices {
    private val mainHandler = Handler(Looper.getMainLooper())

    init {
        PhoneNetDebug.install()
    }


    fun library(context: Context): Library = AppRuntime.library(context)

    fun artwork(context: Context): ArtworkLoader = AppRuntime.artwork(context)

    /**
     * 等书库读盘完成再返回。
     *
     * `Library` 的所有读取接口（`history` / `favorites` / `progress` / `hiddenNav` …）
     * 都走 `state()`，没读完就抛 `IllegalStateException: Load the local library before accessing it`。
     * TV 端是在 `loadAsync` 的回调里才建界面，所以碰不到这个坑；
     * 手机端页面是「先建视图、再填数据」，必须先在这里等一次。
     *
     * 失败也返回实例：读盘失败时书库是空表，界面显示「还没有记录」比崩掉好。
     */
    suspend fun awaitLibrary(context: Context): Library {
        val lib = library(context)
        if (lib.isLoaded) return lib
        return suspendCancellableCoroutine { cont ->
            lib.loadAsync(
                onFailure = { if (cont.isActive) cont.resume(lib) },
                onReady = { if (cont.isActive) cont.resume(lib) },
            )
        }
    }

    /**
     * 正式播放页当前接手的播放器。
     *
     * 推荐页使用有上限的播放器池；当前活动实例会通过 [activate] 登记到这里，
     * 因此正式播放页仍能原样接手，而相邻页的独立播放器不会被全局字段覆盖。
     *
     * 必须在主线程调用（`PlaybackPlayer.Builder().build()` 要求）。
     */
    @Volatile private var exo: PlaybackPlayer? = null
    /**
     * 播放期回退用的临时内核。
     *
     * 只在**当前播放会话**里生效：插件内核在播放中报了解码 / 插件类错误，下一次重建
     * 强制走内置 Exo；用户重新选内核（[invalidateKernel]）时清掉，设置本身不被改写。
     */
    @Volatile private var forcedKernel: PlayerKernel? = null
    private var warmPlayerScheduled=false

    /**
     * 建播放器，并把「视频解码」那一档装进去。
     *
     * 解码方式只能在**建渲染器时**定死，而推荐池会复用实例；不能为了换一档就重建它。
     * 这里走的是「选择器读一个可变值」：
     * [PhoneDecoder.mode] 由每次取播放器时按设置写入，渲染器在下一次初始化解码器时读到的
     * 就是新值——效果与 TV 的「改完下一次起播生效」一致，且不会把正在用它的信息流打断。
     */
    fun player(context: Context, decoder: com.hgtv.star.core.VideoDecoderMode? = null): PlaybackPlayer {
        val desired = desiredKernel(context, decoder)
        return synchronized(this) {
            val current = exo
            if (current != null && kernelIdOf(current) == desired.id) {
                return current
            }
            if (current != null) {
                val previous = kernelIdOf(current)
                android.util.Log.i(
                    "HGTV-PHONE",
                    "kernel changed $previous -> ${desired.id}; rebuild player",
                )
                runCatching { current.release() }
                exo = null
                metrics.reset()
            }
            newPlayer(context, decoder).also { exo = it }
        }
    }

    /**
     * 建一台不自动成为进程主播放器的实例，供推荐页播放器池使用。
     *
     * 池内当前页会把实例登记到 [activate]；相邻页的播放器只在本页池里存在，
     * 不参与正式播放页的全局接手，回收时也不会误伤正在播放的那一台。
     */
    fun newPlayer(
        context: Context,
        decoder: com.hgtv.star.core.VideoDecoderMode? = null,
        handleAudioFocus: Boolean = true,
    ): PlaybackPlayer {
        val selected = desiredKernel(context, decoder)
        if (!PlayerKernels.supportsConcurrentInstances(context, selected)) {
            synchronized(this) {
                val idleWarm = exo
                if (idleWarm != null &&
                    (idleWarm as? SessionPlaybackPlayer)?.isReleased != true &&
                    idleWarm.mediaItemCount == 0 &&
                    idleWarm.playbackState == com.hgtv.star.player.api.Player.STATE_IDLE
                ) {
                    exo = null
                    runCatching { idleWarm.release() }
                    metrics.reset()
                }
            }
        }
        val mode = decoder ?: PhoneDecoder.mode
        val bufferProfile = com.hgtv.star.shared.player.session.KernelSelectionPolicy
            .resolveBufferTier(context)
            .apiBufferProfile
        val player = runCatching {
            PlaybackEngine.create(
                context,
                selected.id,
                mode,
                bufferProfile = bufferProfile,
                audioFocus = handleAudioFocus,
            )
        }.getOrElse { problem ->
            android.util.Log.e("HGTV", "Kernel ${selected.id} unavailable, fallback to system", problem)
            PlaybackEngine.create(
                context,
                PlayerKernel.SYSTEM_ID,
                mode,
                bufferProfile = bufferProfile,
                audioFocus = handleAudioFocus,
            )
        }
        runCatching { metrics.attach(player) }
        PlaybackStartupTrace.point("player.built", "phone-${selected.id}")
        return player
    }

    /**
     * 异步创建一台不接管进程主播放器的实例；回调固定在主线程。
     *
     * 相邻集预热和播放器池都应使用这条路径，避免推荐页滚动时在主线程等待
     * bundled 内核安装 / DexClassLoader / MediaCodec 扫描。
     */
    fun newPlayerAsync(
        context: Context,
        decoder: com.hgtv.star.core.VideoDecoderMode? = null,
        handleAudioFocus: Boolean = true,
        callback: (Result<PlaybackPlayer>) -> Unit,
    ) {
        val selected = desiredKernel(context, decoder)
        if (!PlayerKernels.supportsConcurrentInstances(context, selected)) {
            synchronized(this) {
                val idleWarm = exo
                if (idleWarm != null &&
                    (idleWarm as? SessionPlaybackPlayer)?.isReleased != true &&
                    idleWarm.mediaItemCount == 0 &&
                    idleWarm.playbackState == com.hgtv.star.player.api.Player.STATE_IDLE
                ) {
                    exo = null
                    runCatching { idleWarm.release() }
                    metrics.reset()
                }
            }
        }
        createPlayerWithFallbackAsync(
            context = context,
            kernelId = selected.id,
            decoder = decoder,
            handleAudioFocus = handleAudioFocus,
            allowFallback = selected.id != PlayerKernel.SYSTEM_ID,
        ) { result ->
            result.onSuccess { player ->
                runCatching { metrics.attach(player) }
                PlaybackStartupTrace.point("player.built", "phone-${selected.id}")
            }
            callback(result)
        }
    }

    /**
     * 异步获取/创建正式播放页主播放器；回调固定在主线程。
     *
     * 如果进程里已有目标内核实例，直接复用；否则走 [newPlayerAsync] 并登记到 [exo]。
     */
    fun playerAsync(
        context: Context,
        decoder: com.hgtv.star.core.VideoDecoderMode? = null,
        callback: (Result<PlaybackPlayer>) -> Unit,
    ) {
        val deliver: (Result<PlaybackPlayer>) -> Unit = { result ->
            mainHandler.post { callback(result) }
        }
        val desired = desiredKernel(context, decoder)
        val reusable = synchronized(this) { exo?.takeIf { kernelIdOf(it) == desired.id } }
        if (reusable != null) {
            deliver(Result.success(reusable))
            return
        }
        val stale = synchronized(this) { exo }
        if (stale != null) {
            android.util.Log.i(
                "HGTV-PHONE",
                "kernel changed ${kernelIdOf(stale)} -> ${desired.id}; async rebuild player",
            )
            runCatching { stale.release() }
            synchronized(this) { exo = null; metrics.reset() }
        }
        newPlayerAsync(context, decoder, handleAudioFocus = true) { result ->
            result.onSuccess { player ->
                synchronized(this) {
                    if (exo == null && kernelIdOf(player) == desired.id) exo = player
                }
            }
            deliver(result)
        }
    }

    private fun createPlayerWithFallbackAsync(
        context: Context,
        kernelId: String,
        decoder: com.hgtv.star.core.VideoDecoderMode?,
        handleAudioFocus: Boolean,
        allowFallback: Boolean,
        callback: (Result<PlaybackPlayer>) -> Unit,
    ) {
        val mode = decoder ?: PhoneDecoder.mode
        val bufferProfile = com.hgtv.star.shared.player.session.KernelSelectionPolicy
            .resolveBufferTier(context)
            .apiBufferProfile
        PlaybackEngine.createAsync(
            context,
            kernelId,
            mode,
            bufferProfile = bufferProfile,
            audioFocus = handleAudioFocus,
        ) { result ->
            result.fold(
                onSuccess = { callback(Result.success(it)) },
                onFailure = { problem ->
                    if (!allowFallback) {
                        callback(Result.failure(problem))
                        return@createAsync
                    }
                    android.util.Log.e(
                        "HGTV",
                        "Kernel $kernelId unavailable, async fallback to system",
                        problem,
                    )
                    PlaybackEngine.createAsync(
                        context,
                        PlayerKernel.SYSTEM_ID,
                        mode,
                        bufferProfile = bufferProfile,
                        audioFocus = handleAudioFocus,
                    ) { fallbackResult ->
                        fallbackResult.onFailure { fallbackProblem ->
                            android.util.Log.e(
                                "HGTV",
                                "System kernel fallback unavailable",
                                fallbackProblem,
                            )
                        }
                        callback(fallbackResult)
                    }
                },
            )
        }
    }

    /** 设置页换了内核后调用：丢掉进程级实例，下一次起播按新设置重建。 */
    fun invalidateKernel() {
        synchronized(this) {
            forcedKernel = null
            val current = exo
            exo = null
            if (current != null) {
                runCatching { current.release() }
                metrics.reset()
            }
        }
    }

    /** 播放期回退：只影响本会话后续重建，不写用户设置。 */
    fun forceKernelForSession(kernel: PlayerKernel?) {
        synchronized(this) { forcedKernel = kernel }
    }

    /** 当前设置最终会落到哪个内核（含系统内核 + 软解的映射），给「回到播放页」比对用。 */
    fun desiredKernelId(
        context: Context,
        decoder: com.hgtv.star.core.VideoDecoderMode? = null,
    ): String = desiredKernel(context, decoder).id

    fun matchesDesiredKernel(
        context: Context,
        player: PlaybackPlayer?,
        decoder: com.hgtv.star.core.VideoDecoderMode? = null,
    ): Boolean = kernelIdOf(player) == desiredKernel(context, decoder).id

    /** 当前设置的内核是否允许相邻集预热 / 多实例并存。 */
    fun supportsConcurrentPlayers(context: Context): Boolean =
        PlayerKernels.supportsConcurrentInstances(context, desiredKernel(context))

    private fun desiredKernel(
        context: Context,
        decoder: com.hgtv.star.core.VideoDecoderMode? = null,
    ): PlayerKernel {
        val requested = runCatching { library(context).playerKernel }.getOrNull()
        val mode = decoder ?: PhoneDecoder.mode
        return com.hgtv.star.shared.player.session.KernelSelectionPolicy.resolveEngineKernel(
            context = context,
            requested = requested,
            decoderMode = mode,
            forcedKernel = forcedKernel,
        )
    }

    private fun kernelIdOf(player: PlaybackPlayer?): String? =
        (player as? SessionPlaybackPlayer)?.kernelId

    /**
     * 相邻预渲染播放器必须关闭音频焦点，否则 0 音量播放也会抢走当前集的焦点，
     * 系统会把正在播放的实例暂停。真正切为当前集时再调用 [enableAudioFocus]。
     */
    fun enableAudioFocus(player: PlaybackPlayer, enabled: Boolean) {
        runCatching { player.setAudioAttributes(phoneAudioAttributes(), enabled) }
    }

    private fun phoneAudioAttributes() =
        com.hgtv.star.player.api.AudioAttributes.Builder()
            .setUsage(com.hgtv.star.player.api.C.USAGE_MEDIA)
            .setContentType(com.hgtv.star.player.api.C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()


    /**
     * 把推荐页池中的当前播放器登记为正式播放页可接手的实例。
     *
     * 只切换“当前”指针，不释放旧实例：旧实例可能仍是推荐池里的相邻页，
     * 由池按距离统一回收。
     */
    fun activate(player: PlaybackPlayer) {
        synchronized(this) {
            exo = player
        }
        runCatching { metrics.attach(player) }
    }

    /** 池内播放器被回收时清掉全局当前指针；只清同一实例，不影响新接手的播放器。 */
    fun deactivate(player: PlaybackPlayer) {
        synchronized(this) {
            if (exo === player) exo = null
        }
    }

    /**
     * 首屏之后的播放器预热。
     *
     * PlaybackPlayer 必须在主线程构建，但构建会扫描 MediaCodec；放到首屏动画之后再跑，
     * 可以把它与推荐、注册和详情请求重叠，而不是等视频索引准备完才串行创建。
     */
    fun warmPlayer(
        context: Context,
        decoder: com.hgtv.star.core.VideoDecoderMode? = null,
        delayMs: Long = 120L,
    ) {
        val app=context.applicationContext
        synchronized(this) {
            if(exo!=null || warmPlayerScheduled) return
            warmPlayerScheduled=true
        }
        Handler(Looper.getMainLooper()).postDelayed({
            var shouldBuild=false
            synchronized(this) {
                warmPlayerScheduled=false
                shouldBuild=exo==null
            }
            if(shouldBuild) {
                playerAsync(app, decoder) { result ->
                    result.onFailure { problem ->
                        android.util.Log.w(
                            "HGTV-PHONE",
                            "播放器预热失败 ${problem.javaClass.simpleName}",
                            problem,
                        )
                    }
                }
            }
        },delayMs.coerceAtLeast(0L))
    }

    /** 把播放器从某个 `PlaybackView` 上解下来（切页时调，别 release）。 */
    fun detach(view: com.hgtv.star.shared.player.ui.PlaybackView?) {
        if (view != null && view.player === exo) view.player = null
    }

    /**
     * 页面退出时清掉 SurfaceView 保留的最后一帧。
     *
     * 正式播放页会复用两个 PlaybackView。若只解绑 player，keep-content 会让旧集的
     * 最后一帧留在 Surface 上，下一次复用时就会在首帧前露出上一集。
     */
    fun detachAndClear(view: com.hgtv.star.shared.player.ui.PlaybackView?) {
        if (view == null || view.player !== exo) return
        view.setKeepContentOnPlayerReset(false)
        view.player = null
        view.setKeepContentOnPlayerReset(true)
    }

    /** 用户主动退出：释放进程级播放器，随后由 [com.hgtv.star.shared.architecture.AppExit] 结束进程。 */
    fun releaseForExit() {
        synchronized(this) {
            runCatching { exo?.release() }
            exo=null
            metrics.reset()
        }
    }

    /**
     * 看一眼现在的播放器，**不新建**。
     *
     * 给「接手」用：判断进程里是不是已经有一路在放。用 [player] 会顺手建一个空播放器，
     * 那等于凭空多一次解码器初始化。
     */
    fun peekPlayer(): PlaybackPlayer? = exo

    /**
     * 解码现场（`:shared` 的 [PlaybackMetrics]）：解码器名、初始化耗时、编码格式、丢帧、欠载。
     *
     * 进程级、只读：调试面板每秒读一次，不做任何 IO。放这里而不是各页各建一份，
     * 是因为「解码器初始化」这件事只发生一次，而读它的界面有好几个。
     */
    val metrics = com.hgtv.star.shared.media.PlaybackMetrics()

    /** 当前装进播放器的那一档解码方式（只用于日志 / 排查）。 */
    val decoderMode: com.hgtv.star.core.VideoDecoderMode get() = PhoneDecoder.mode

    /** 预热：把冷启动最贵的一次握手挪到用户还在看首屏骨架的时候。 */
    fun warm(context: Context) {
        runCatching { com.hgtv.star.shared.session.SessionGateway.preconnect() }
    }
}

/**
 * 视频解码方式的选择器：**每次取播放器时**把用户设置写进 [mode]。
 *
 * 与 TV 的 `decoderSelector`（`MainActivityPlayer.kt`）同一条规则：音频不受影响，
 * 视频按档位筛——硬件档只给非软解的实现，软件档只给软解的实现。
 *
 * 筛空不在这里兜底：硬解一颗都没有时 PlaybackPlayer 会抛 `DecoderQueryException`，
 * 由播放页的错误处理提示用户换软解（与 TV 一致，不静默改档）。
 */
object PhoneDecoder {
    @Volatile var mode: com.hgtv.star.core.VideoDecoderMode =
        com.hgtv.star.core.VideoDecoderMode.HARDWARE
}
