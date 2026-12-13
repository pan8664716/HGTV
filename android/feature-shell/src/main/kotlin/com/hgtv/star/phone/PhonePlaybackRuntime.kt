// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.core.VideoDecoderMode
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.shared.data.Library
import com.hgtv.star.shared.debug.PlaybackStartupTrace
import com.hgtv.star.shared.player.PlayerKernels
import com.hgtv.star.shared.player.session.PlaybackEngine
import com.hgtv.star.shared.player.session.PlaybackEngineLock
import com.hgtv.star.shared.player.session.SessionPlaybackPlayer
import com.hgtv.star.shared.player.uiKernel

/**
 * Phone 端进程级播放运行时。
 *
 * 它拥有“当前主播放器”所有权、播放期内核回退状态、预热任务和诊断指标；
 * 页面只能通过明确的生命周期方法交接 / 读取播放器。`PhoneServices` 保留为门面，
 * 后续页面逐步迁移到 runtime 后，门面可以继续退役。
 */
class PhonePlaybackRuntime(
    private val library: (Context) -> Library,
) {
    // 只在异步创建 / 预热路径访问；纯所有权测试不依赖 Android Looper。
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    /**
     * 正式播放页当前接手的播放器。
     *
     * 推荐页使用有上限的播放器池；当前活动实例通过 [activate] 登记到这里，
     * 正式播放页仍能原样接手，相邻页独立播放器不会被全局字段覆盖。
     */
    @Volatile private var activePlayer: PlaybackPlayer? = null

    /** 当前播放会话锁定的引擎；null = 还没有进入任何播放会话。 */
    @Volatile private var engineLock: PlaybackEngineLock? = null
    private var warmPlayerScheduled = false

    /** 解码现场：解码器名、初始化耗时、编码格式、丢帧、欠载。 */
    val metrics = com.hgtv.star.shared.media.PlaybackMetrics()

    /**
     * 异步创建一台不接管进程主播放器的实例；回调固定在主线程。
     *
     * 相邻集预热和播放器池都应使用这条路径，避免推荐页滚动时等待内核安装、
     * DexClassLoader 和 MediaCodec 扫描。
     */
    fun newPlayerAsync(
        context: Context,
        decoder: VideoDecoderMode? = null,
        handleAudioFocus: Boolean = true,
        allowDecoderRebuild: Boolean = false,
        callback: (Result<PlaybackPlayer>) -> Unit,
    ) {
        val selected = desiredKernel(context, decoder, allowDecoderRebuild = false)
        if (!uiKernel.supportsConcurrentInstances(context, selected)) {
            synchronized(this) {
                val idleWarm = activePlayer
                if (idleWarm != null &&
                    !idleWarm.isReleased() &&
                    idleWarm.mediaItemCount == 0 &&
                    idleWarm.playbackState == com.hgtv.star.player.api.Player.STATE_IDLE
                ) {
                    activePlayer = null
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
            // 引擎锁不允许自动回落；动态内核创建失败必须走显式错误 / 终止会话。
            allowFallback = false,
        ) { result ->
            result.onSuccess { player ->
                runCatching { metrics.attach(player) }
                PlaybackStartupTrace.point("player.built", "phone-${selected.id}")
                bindEngineLock(player, decoder ?: PhoneDecoder.mode)
            }
            callback(result)
        }
    }

    /**
     * 异步获取/创建正式播放页主播放器；回调固定在主线程。
     *
     * 已有目标内核实例直接复用；内核变化时按能力决定并行候选还是顺序重建。
     */
    fun playerAsync(
        context: Context,
        decoder: VideoDecoderMode? = null,
        callback: (Result<PlaybackPlayer>) -> Unit,
    ) {
        val deliver: (Result<PlaybackPlayer>) -> Unit = { result ->
            mainHandler.post { callback(result) }
        }
        val desired = desiredKernel(context, decoder, allowDecoderRebuild = true)
        // 解码方式是「受控重建」维度：engineLock 里记录的是**旧实例**的解码模式。
        // 只比对内核 ID 会让同内核硬↔软切换直接复用旧实例——新模式永远不生效
        // （进程级缓存跨集存活，旧模式一直用到进程被杀）。ID 相同但解码模式
        // 不同时必须按内核变更同一条重建路径走：并发内核建候选后回收旧实例，
        // 串行内核先释放旧实例再建候选。
        val mode = decoder ?: PhoneDecoder.mode
        val currentLock = engineLock
        val decoderMismatch = currentLock != null && currentLock.decoderMode != mode
        val reusable = synchronized(this) {
            activePlayer?.takeIf {
                kernelIdOf(it) == desired.id && !it.isReleased() && !decoderMismatch
            }
        }
        if (reusable != null) {
            deliver(Result.success(reusable))
            return
        }
        val stale = synchronized(this) { activePlayer }
        // 同内核换解码模式：新候选与旧实例要的是**同一路硬件解码器**，
        // 旧实例的异步释放还没交还窗口/实例时，新实例 configure 同一
        // Surface 会 nativeWindowConnect -22（真机 18:36 实证）。必须
        // 串行：先释放旧实例，再创建候选。
        val needsSequential = stale != null &&
            (needsSequentialPlayerSwap(context, desired, stale) ||
                (decoderMismatch && kernelIdOf(stale) == desired.id))
        if (stale != null && decoderMismatch) {
            android.util.Log.i(
                "HGTV-PHONE",
                "decoder changed ${engineLock?.decoderMode} -> $mode on ${desired.id};" +
                    " controlled rebuild player",
            )
        }
        if (stale != null && needsSequential) {
            android.util.Log.i(
                "HGTV-PHONE",
                "kernel changed ${kernelIdOf(stale)} -> ${desired.id}; async rebuild player",
            )
            runCatching { stale.release() }
            synchronized(this) { activePlayer = null; metrics.reset() }
        }
        newPlayerAsync(
            context,
            decoder,
            handleAudioFocus = true,
            allowDecoderRebuild = true,
        ) { result ->
            result.onSuccess { player ->
                synchronized(this) {
                    if (activePlayer == null || activePlayer === stale) activePlayer = player
                }
                bindEngineLock(player, decoder ?: PhoneDecoder.mode)
                if (stale != null && !needsSequential) {
                    // 支持并发的目标内核已经 READY 才释放旧实例；候选失败时旧实例还能继续播。
                    // deliver 先把候选交给页面 attach，随后再回收旧输出面。
                    deliver(result)
                    mainHandler.post {
                        runCatching { stale.release() }
                    }
                    return@onSuccess
                }
                synchronized(this) {
                    if (activePlayer == null) activePlayer = player
                }
                bindEngineLock(player, decoder ?: PhoneDecoder.mode)
            }
            deliver(result)
        }
    }

    private fun createPlayerWithFallbackAsync(
        context: Context,
        kernelId: String,
        decoder: VideoDecoderMode?,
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
                    // 动态内核停用时只有内置 Exo 可用，再回退到 system 只会多报一次
                    // “内核未安装”。保留回退代码，恢复多内核时把开关打开即可。
                    if (!allowFallback || !PlayerKernels.DYNAMIC_KERNELS_ENABLED) {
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
                        com.hgtv.star.core.PlayerKernel.SYSTEM_ID,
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

    /**
     * 显式终止播放会话时调用。设置页不再调用它：改内核只保存偏好，
     * 当前会话仍按 [PlaybackEngineLock] 继续播放和预热。
     */
    fun invalidateKernel() {
        synchronized(this) {
            engineLock = null
            val current = activePlayer
            activePlayer = null
            if (current != null) {
                runCatching { current.release() }
                metrics.reset()
            }
        }
    }

    fun desiredKernelId(
        context: Context,
        decoder: VideoDecoderMode? = null,
    ): String = desiredKernel(context, decoder, allowDecoderRebuild = true).id

    fun matchesDesiredKernel(
        context: Context,
        player: PlaybackPlayer?,
        decoder: VideoDecoderMode? = null,
    ): Boolean = kernelIdOf(player) == desiredKernel(context, decoder, allowDecoderRebuild = false).id

    /** 当前设置的内核是否允许相邻集预热 / 多实例并存。 */
    fun supportsConcurrentPlayers(context: Context): Boolean =
        uiKernel.supportsConcurrentInstances(context, desiredKernel(context, null, allowDecoderRebuild = false))

    private fun desiredKernel(
        context: Context,
        decoder: VideoDecoderMode?,
        allowDecoderRebuild: Boolean,
    ): com.hgtv.star.core.PlayerKernel {
        val mode = decoder ?: PhoneDecoder.mode
        val lock = engineLock
        if (lock != null) {
            if (lock.decoderMode == mode || !allowDecoderRebuild) {
                return com.hgtv.star.core.PlayerKernel(lock.kernelId, lock.kernelId)
            }
            // 解码方式是唯一允许的受控重建维度；内核仍从会话开始时的偏好解析。
        }
        val requested = runCatching {
            val preference = library(context).playerKernel
            val requestedId = lock?.requestedKernelId ?: preference.id
            if (requestedId == preference.id) preference else PlayerKernel(requestedId, requestedId)
        }.getOrNull()
        return com.hgtv.star.shared.player.session.KernelSelectionPolicy.resolveEngineKernel(
            context = context,
            requested = requested,
            decoderMode = mode,
        )
    }

    private fun bindEngineLock(player: PlaybackPlayer, decoder: VideoDecoderMode) {
        kernelIdOf(player)?.let { actualKernelId ->
            val old = engineLock
            val requestedKernelId = when {
                old == null -> actualKernelId
                old.decoderMode != decoder -> old.requestedKernelId
                else -> old.requestedKernelId
            }
            engineLock = PlaybackEngineLock(actualKernelId, decoder, requestedKernelId)
        }
    }

    private fun kernelIdOf(player: PlaybackPlayer?): String? =
        (player as? SessionPlaybackPlayer)?.kernelId

    /**
     * MPV 这类单实例内核，以及共用同一个解密器的加密 MP4，必须先释放旧实例；
     * HLS / 原始明文且目标内核支持并发时，可以先建候选再换。
     */
    private fun needsSequentialPlayerSwap(
        context: Context,
        desired: com.hgtv.star.core.PlayerKernel,
        old: PlaybackPlayer,
    ): Boolean {
        if (!uiKernel.supportsConcurrentInstances(context, desired)) return true
        val remote = old.currentMediaItem?.localConfiguration?.tag as? RemoteVideo
        return remote != null && !remote.info.hls && !remote.info.raw
    }

    /**
     * 把推荐页池中的当前播放器登记为正式播放页可接手的实例。
     *
     * 只切换“当前”指针，不释放旧实例：旧实例可能仍是推荐池里的相邻页。
     */
    fun activate(player: PlaybackPlayer) {
        synchronized(this) { activePlayer = player }
        if (engineLock == null) {
            kernelIdOf(player)?.let {
                engineLock = PlaybackEngineLock(it, PhoneDecoder.mode)
            }
        }
        runCatching { metrics.attach(player) }
    }

    /** 池内播放器被回收时清掉全局当前指针；只清同一实例，不影响新接手的播放器。 */
    fun deactivate(player: PlaybackPlayer) {
        synchronized(this) {
            if (activePlayer === player) activePlayer = null
        }
    }

    /** 首屏之后预热一台空播放器，把 MediaCodec 扫描从首帧路径挪开。 */
    fun warmPlayer(
        context: Context,
        decoder: VideoDecoderMode? = null,
        delayMs: Long = 120L,
    ) {
        val app = context.applicationContext
        synchronized(this) {
            if (activePlayer != null || warmPlayerScheduled) return
            warmPlayerScheduled = true
        }
        Handler(Looper.getMainLooper()).postDelayed({
            var shouldBuild = false
            synchronized(this) {
                warmPlayerScheduled = false
                shouldBuild = activePlayer == null
            }
            if (shouldBuild) {
                playerAsync(app, decoder = decoder) { result ->
                    result.onFailure { problem ->
                        android.util.Log.w(
                            "HGTV-PHONE",
                            "播放器预热失败 ${problem.javaClass.simpleName}",
                            problem,
                        )
                    }
                }
            }
        }, delayMs.coerceAtLeast(0L))
    }

    /** 把播放器从某个 `PlaybackView` 上解下来（切页时调，别 release）。 */
    fun detach(view: com.hgtv.star.shared.player.ui.PlaybackView?) {
        if (view != null && view.player === activePlayer) view.player = null
    }

    /**
     * 页面退出时清掉 SurfaceView 保留的最后一帧。
     *
     * 正式播放页会复用两个 PlaybackView。若只解绑 player，keep-content 会让旧集的
     * 最后一帧留在 Surface 上，下一次复用时就会在首帧前露出上一集。
     */
    fun detachAndClear(view: com.hgtv.star.shared.player.ui.PlaybackView?) {
        if (view == null || view.player !== activePlayer) return
        view.setKeepContentOnPlayerReset(false)
        view.player = null
        view.setKeepContentOnPlayerReset(true)
    }

    /** 用户主动退出：释放进程级播放器，随后由 AppExit 结束进程。 */
    fun releaseForExit() {
        synchronized(this) {
            runCatching { activePlayer?.release() }
            activePlayer = null
            engineLock = null
            metrics.reset()
        }
    }

    /**
     * 看一眼现在的播放器，**不新建**。
     *
     * 给「接手」用：判断进程里是不是已经有一路在放。
     */
    fun peekPlayer(): PlaybackPlayer? = activePlayer

    /**
     * 用户在设置里换了播放内核：作废 engineLock，下一次 playerAsync 按
     * 新偏好解析内核。旧实例的内核 ID 与 desired 不同，自然走内核变更
     * 的重建路径（并发建候选后回收 / 串行先释放再建）。
     */
    fun invalidateKernelPreference() {
        synchronized(this) { engineLock = null }
    }

    /**
     * 相邻预渲染播放器必须关闭音频焦点，否则 0 音量播放也会抢走当前集的焦点，
     * 系统会把正在播放的实例暂停。真正切为当前集时再重新启用。
     */
    fun enableAudioFocus(player: PlaybackPlayer, enabled: Boolean) {
        runCatching {
            player.setAudioAttributes(
                com.hgtv.star.player.api.AudioAttributes.Builder()
                    .setUsage(com.hgtv.star.player.api.C.USAGE_MEDIA)
                    .setContentType(com.hgtv.star.player.api.C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                enabled,
            )
        }
    }
}
