// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import com.hgtv.star.player.api.C
import com.hgtv.star.shared.player.uiKernel
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.player.api.AudioAttributes
import com.hgtv.star.player.api.PlayerKernelCapabilities
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.core.VideoDecoderMode
import com.hgtv.star.player.host.KernelLog
import com.hgtv.star.shared.player.PlayerKernels
import com.hgtv.star.shared.player.session.AdaptiveBufferStats
import com.hgtv.star.shared.player.session.BufferTier
import com.hgtv.star.shared.player.session.KernelSelectionPolicy
import com.hgtv.star.shared.player.session.PlaybackEngine
import com.hgtv.star.shared.compat.isMeteredConnection
import com.hgtv.star.shared.compat.lowEndTv
import com.hgtv.star.shared.debug.PlaybackStartupTrace

/**
 * 电视端缓冲档位。
 *
 * 数值只用于构造 [DefaultLoadControl]，不替换 PlaybackPlayer 的缓冲算法。
 */
internal data class TvBufferProfile(
    val name: String,
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int = AppConfig.Playback.TvBuffer.DEFAULT_BUFFER_FOR_PLAYBACK_MS,
    val bufferForPlaybackAfterRebufferMs: Int =
        AppConfig.Playback.TvBuffer.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
    val targetBufferBytes: Int,
)

/** 建播放器的结果：播放器 + **实际**使用的内核（动态内核失败时会回落到 exo）。 */
internal data class BuiltPlayer(
    val player: PlaybackPlayer,
    val kernel: PlayerKernel,
)

internal fun TvMainActivity.resolveTvBufferProfile(): TvBufferProfile {
    val lowEnd = runCatching { lowEndTv() }.getOrDefault(true)
    val metered = runCatching { connectivity.isMeteredConnection() }.getOrDefault(true)
    val firstFrameMs = AdaptiveBufferStats.firstFrameEwmaMs(this)
    return when (KernelSelectionPolicy.resolveBufferTier(lowEnd, metered, firstFrameMs)) {
        BufferTier.LOW_END -> TvBufferProfile(
            name = BufferTier.LOW_END.tierName,
            minBufferMs = AppConfig.Playback.TvBuffer.LOW_END_MIN_BUFFER_MS,
            maxBufferMs = AppConfig.Playback.TvBuffer.LOW_END_MAX_BUFFER_MS,
            targetBufferBytes = AppConfig.Playback.TvBuffer.LOW_END_TARGET_BYTES,
        )
        BufferTier.SLOW_NETWORK -> TvBufferProfile(
            name = BufferTier.SLOW_NETWORK.tierName,
            minBufferMs = AppConfig.Playback.TvBuffer.SLOW_MIN_BUFFER_MS,
            maxBufferMs = AppConfig.Playback.TvBuffer.SLOW_MAX_BUFFER_MS,
            targetBufferBytes = AppConfig.Playback.TvBuffer.SLOW_TARGET_BYTES,
        )
        BufferTier.FAST -> TvBufferProfile(
            name = BufferTier.FAST.tierName,
            minBufferMs = AppConfig.Playback.TvBuffer.FAST_MIN_BUFFER_MS,
            maxBufferMs = AppConfig.Playback.TvBuffer.FAST_MAX_BUFFER_MS,
            targetBufferBytes = AppConfig.Playback.TvBuffer.FAST_TARGET_BYTES,
        )
        BufferTier.BALANCED -> TvBufferProfile(
            name = BufferTier.BALANCED.tierName,
            minBufferMs = AppConfig.Playback.TvBuffer.BALANCED_MIN_BUFFER_MS,
            maxBufferMs = AppConfig.Playback.TvBuffer.BALANCED_MAX_BUFFER_MS,
            targetBufferBytes = AppConfig.Playback.TvBuffer.BALANCED_TARGET_BYTES,
        )
    }
}

internal fun TvMainActivity.recordFirstFrameForBuffer(elapsedMs: Long) {
    AdaptiveBufferStats.recordFirstFrame(this, elapsedMs)
}

internal fun TvMainActivity.setTvPlayerAudioFocus(player: PlaybackPlayer, enabled: Boolean) {
    runCatching {
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            enabled,
        )
    }
}

/**
 * 设置里选择的播放内核。
 *
 * 原始转码流只有 PlaybackPlayer 的自定义 Extractor 能读；投屏 HLS 则按内核声明的
 * `hls` 能力决定是否回落。两条都由 [playEpisode] 在拿到实际片源后按 `needsExo`
 * 单次回落，不影响普通剧集。
 */
internal fun TvMainActivity.effectivePlayerKernel(): PlayerKernel =
    uiKernel.resolve(this, library.playerKernel)

/**
 * 真正要拿来建播放器的引擎。
 *
 * 系统内核（`MediaPlayer`）没有公开的「选软解 / 硬解」接口：硬解档继续用系统播放器，
 * 软解档改走内置 PlaybackPlayer 的软件选择器。这样用户切到「软件解码」时看到的是真正的
 * 软解，而不是一个被 MediaPlayer 忽略的设置。
 *
 * 原始转码流只有 Exo 能读；HLS 在所选内核没有声明 `hls` 能力时才落到 Exo
 *（`needsExo`）。
 */
internal fun TvMainActivity.effectiveEngineKernel(
    mode: VideoDecoderMode = playbackDecoderMode,
    needsExo: Boolean = false,
): PlayerKernel {
    // 播放会话内锁定实际内核。设置页改了偏好也只保存，不在重建 / 错误恢复时偷换。
    val locked = builtPlayerKernel
    if (locked != null &&
        builtPlayerDecoderMode == mode &&
        !forceExoForSession &&
        !needsExo
    ) {
        return locked
    }
    return KernelSelectionPolicy.resolveEngineKernel(
        context = this,
        requested = library.playerKernel,
        decoderMode = mode,
        forceExo = forceExoForSession,
    )
}

/** raw 流固定要求 Exo；HLS 只允许声明了 HLS 能力的内核。不满足时直接终止，不回落。 */
internal fun TvMainActivity.sourceRequiresExo(
    hls: Boolean,
    raw: Boolean,
): Boolean = raw || (hls && !uiKernel.supports(
    this,
    effectivePlayerKernel(),
    PlayerKernelCapabilities.HLS,
))

/**
 * 设置页换了内核之后，播放页要自己发现并重建。
 *
 * TV 是单 Activity：从设置页返回播放页不会触发 `onResume`，`playEpisode` 也不会重跑，
 * 旧实例会一直用着旧内核。tick 每秒比对一次「用户选择」与「这次起播实际采用的选择」，
 * 不一致就按当前位置重起播——`playEpisode` 内部会做内核不匹配的释放与重建。
 */
internal fun TvMainActivity.maybeApplyKernelChange() {
    // 设置只在播放会话外生效；TV 单 Activity 的 tick 不再实时重建内核。
    if(screen=="player" || screen=="recommend") return
    val applied=appliedUserKernelId ?: return
    if(player==null) return
    if(detail==null) return
    val wanted=effectivePlayerKernel().id
    if(applied==wanted) return
    android.util.Log.i(
        "HGTV",
        "kernel setting changed $applied -> $wanted; rebuilding playback",
    )
    playEpisode(
        episodeIndex,
        currentPosition(),
        requestedAutoplay,
        recovering=true,
    )
}

/**
 * 设置页改了内核之后，后台留着的旧实例不能继续复用。
 *
 * 与解码档位那条（[releasePlayerForDecoderMismatch]）同一个判据：下次起播前发现
 * 实例的内核与设置不一致，就整台放掉；`playEpisode` 随后按新内核重建。
 */
internal fun TvMainActivity.releasePlayerForKernelMismatch() {
    val old=player ?: return
    val wanted=effectiveEngineKernel()
    releasePlayerForKernelMismatch(wanted)
}

/**
 * 片源要求切换内核时，旧实例也必须整台放掉。
 *
 * 与无参版本的区别：`wanted` 已经结合了片源能力（原始转码 / 投屏 HLS），
 * 而不是只看设置页选择的内核。
 */
internal fun TvMainActivity.releasePlayerForKernelMismatch(wanted: PlayerKernel) {
    val old=player ?: return
    val built=builtPlayerKernel ?: PlayerKernel.EXO
    if(built.id==wanted.id) return
    android.util.Log.i(
        "HGTV",
        "Releasing player for kernel mismatch built=${built.id} requested=${wanted.id}",
    )
    detachStablePlayerListener()
    playerView?.player=null
    playerBuildEpoch++
    player=null
    configuredPlayer=null
    builtPlayerDecoderMode=null
    builtPlayerKernel=null
    builtPlayerBufferProfile=null
    // `playbackReady=false` 是只读投影的兼容层；prepared 已经为 true 时不会清。
    // 旧播放器现在已停止，必须显式把状态机退回 IDLE，否则下一次 open 前仍会读到“可播”。
    playbackSessionState.release()
    runCatching { old.stop(); old.clearMediaItems(); old.release() }
}

/**
 * 首帧指标更新后，旧播放器仍持有旧的 LoadControl。下一次真正起播时在这里释放，
 * 让新播放器按最新档位重建；当前正在播放的这一集不会被打断。
 */
internal fun TvMainActivity.releasePlayerForBufferMismatch() {
    // 系统内核的硬解档没有 PlaybackPlayer 的 LoadControl，缓冲档位变化与它无关；
    // 软解档实际走的是 Exo，仍要按新档位重建。
    if(effectivePlayerKernel().isSystem && playbackDecoderMode==VideoDecoderMode.HARDWARE) return
    val old=player ?: return
    val built=builtPlayerBufferProfile ?: return
    val wanted=resolveTvBufferProfile()
    if(built==wanted) return
    android.util.Log.i(
        "HGTV-BUFFER",
        "Rebuilding player for buffer profile ${built.name} -> ${wanted.name}",
    )
    detachStablePlayerListener()
    playerView?.player=null
    playerBuildEpoch++
    player=null
    configuredPlayer=null
    builtPlayerDecoderMode=null
    builtPlayerKernel=null
    builtPlayerBufferProfile=null
    playbackSessionState.release()
    runCatching { old.stop(); old.clearMediaItems(); old.release() }
}

/**
 * 建一个播放器（**不含挂 Surface，也不做构造后的配置**）。
 *
 * 分成两步是因为它现在需要**在 io 线程上建**：构造一次要 0.5 秒
 * （实测 `Stage player +509ms`，其中大头是 `TvRenderersFactory` → `MediaCodecList` 全表能力扫描），
 * 而它原先排在「取地址 + 本地准备」之后串行执行。两件事互不依赖，并起来省下半秒。
 *
 * 这个方法只碰播放器自己的状态与 `library` 里的偏好，**不碰任何 View**；
 * 挂 Surface 与构造后的配置都在主线程做，见 [attachPlayerView] / [configurePlayer]。
 */
internal fun TvMainActivity.buildPlayer(
    mode: com.hgtv.star.core.VideoDecoderMode = playerDecoderMode(),
    profile: TvBufferProfile = resolveTvBufferProfile(),
    handleAudioFocus: Boolean = true,
    forceExo: Boolean = false,
): BuiltPlayer {
    val selected = effectiveEngineKernel(mode, needsExo = forceExo)
    val target = if (selected.id == PlayerKernel.EXO_ID && !uiKernel.isInstalled(this, PlayerKernel.EXO_ID)) {
        PlayerKernel.SYSTEM
    } else {
        selected
    }
    val player = runCatching {
        PlaybackEngine.create(
            this,
            target.id,
            mode,
            uiKernel.bufferProfile(profile.name),
            audioFocus = handleAudioFocus,
            wakeLock = true,
        )
    }.getOrElse { problem ->
        KernelLog.error("Kernel ${target.id} failed to load, fallback to system", problem)
        PlaybackEngine.create(
            this,
            PlayerKernel.SYSTEM_ID,
            mode,
            uiKernel.bufferProfile(profile.name),
            audioFocus = handleAudioFocus,
            wakeLock = true,
        )
    }
    PlaybackStartupTrace.point("player.built", "tv-${target.id}")
    return BuiltPlayer(player, target)
}

/**
 * 异步创建 TV 播放器；回调固定在主线程。
 *
 * bundled 内核等待与 ClassLoader 工作在 [com.hgtv.star.player.host.KernelHost] 专用线程上，
 * 真正的内核工厂创建回主线程，避免主线程等待 bundled 安装。
 */
internal fun TvMainActivity.createPlayerAsync(
    mode: com.hgtv.star.core.VideoDecoderMode = playerDecoderMode(),
    profile: TvBufferProfile = resolveTvBufferProfile(),
    handleAudioFocus: Boolean = true,
    forceExo: Boolean = false,
    callback: (Result<BuiltPlayer>) -> Unit,
) {
    val selected = effectiveEngineKernel(mode, needsExo = forceExo)
    val target = if (selected.id == PlayerKernel.EXO_ID && !uiKernel.isInstalled(this, PlayerKernel.EXO_ID)) {
        PlayerKernel.SYSTEM
    } else {
        selected
    }
    val bufferProfile = uiKernel.bufferProfile(profile.name)
    PlaybackEngine.createAsync(
        this,
        target.id,
        mode,
        bufferProfile,
        audioFocus = handleAudioFocus,
        wakeLock = true,
    ) { result ->
        result.fold(
            onSuccess = { player ->
                PlaybackStartupTrace.point("player.built", "tv-${target.id}")
                callback(Result.success(BuiltPlayer(player, target)))
            },
            onFailure = { problem ->
                KernelLog.error("Kernel ${target.id} failed to load, async fallback to system", problem)
                PlaybackEngine.createAsync(
                    this,
                    PlayerKernel.SYSTEM_ID,
                    mode,
                    bufferProfile,
                    audioFocus = handleAudioFocus,
                    wakeLock = true,
                ) { fallbackResult ->
                    fallbackResult.fold(
                        onSuccess = { player ->
                            PlaybackStartupTrace.point("player.built", "tv-system")
                            callback(Result.success(BuiltPlayer(player, PlayerKernel.SYSTEM)))
                        },
                        onFailure = { callback(Result.failure(it)) },
                    )
                }
            },
        )
    }
}
