// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.player

import com.hgtv.star.core.Detail
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.core.RecoveryLayer
import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.player.api.PlayerKernelCapabilities
import com.hgtv.star.shell.BuildConfig
import com.hgtv.star.shared.architecture.player
import com.hgtv.star.shared.player.uiKernel
import com.hgtv.star.tv.*

/** 一次片源加载 / 播放器补建 / 媒体源应用的完整输入。 */
internal data class TvPlaybackSourceLaunchInput(
    val data: Detail,
    val plan: TvPlaybackStartPlan,
    val session: Int,
    val positionMs: Long,
    val autoplay: Boolean,
    val prefetched: RemoteVideo?,
    val playbackStarted: Long,
)

/**
 * 启动片源加载：先并行预热类与播放器，再取地址，最后按内核能力应用媒体源。
 *
 * 这里只做异步编排；地址准备与媒体源应用分别在 [loadEpisodeSource] 和 [applyEpisodeSource]。
 */
internal fun TvMainActivity.launchPlaybackSource(
    input: TvPlaybackSourceLaunchInput,
) {
    val data = input.data
    val plan = input.plan
    val requestedId = data.episodes[episodeIndex]
    val maxQuality = playbackMaxQuality
    // 起播分阶段计时：`Playback ready ... elapsedMs` 只给出总时长，看不出钱花在哪儿
    //（取地址 / 拉视频头 / 建播放器 / 等首帧）。调试包里逐个阶段记一行，正式包被 R8 删掉。
    val stageAt = android.os.SystemClock.elapsedRealtime()
    fun stage(name: String) {
        if (BuildConfig.DEBUG) {
            android.util.Log.i(
                "HGTV",
                "Stage $name +${android.os.SystemClock.elapsedRealtime() - stageAt}ms",
            )
        }
    }
    // 新的一次起播：允许（重新）建播放器。上一次 releasePlayer 可能刚把它拆掉（见 [playerDisposed]）。
    playerDisposed = false
    // 解码器清单预热**与网络并行**：它要枚举本机全部解码器（550~600ms），
    // 排进下面这次取地址之前就是白等半秒。放在独占线程上，正好用掉「等网络」的那段时间。
    appScope.player { runCatching { primePlaybackClasses() } }
    // 建播放器也**立刻**派出去，不等 `work` 在 io 池里拿到线程（见 [buildPlayerAsync]）。
    // 它与上面的类预热、下面的取地址三条并行；`work` 里只等它的结果，不重复建。
    val playerBuild = runCatching { buildPlayerAsync() }.getOrNull()
    var failureLayer = RecoveryLayer.ADDRESS

    val sourceRequest = TvEpisodeSourceRequest(
        data = data,
        requestedId = requestedId,
        selectedIndex = plan.selectedIndex,
        maxQuality = maxQuality,
        positionMs = input.positionMs,
        modelQueue = plan.modelQueue,
        directRequest = plan.directRequest,
        recommendEntry = plan.recommendEntry,
        prefetched = input.prefetched,
        keepMedia = plan.keep,
    )
    val applyContext = TvPlaybackSourceApplyContext(
        ticket = generation,
        session = input.session,
        requestedId = requestedId,
        positionMs = input.positionMs,
        autoplay = input.autoplay,
        recommendEntry = plan.recommendEntry,
        prefetched = input.prefetched != null,
        reuse = plan.reuse,
        softSwitch = plan.softSwitch,
        playbackStarted = input.playbackStarted,
    )
    work({
        // 这一段在跑 = 正在起播（建播放器 / 取播放地址 / 本地准备）。下一集预热
        //（[maybePrefetch]）看到这个标志就让路：两条取地址请求叠在一起会把这一轮两边都
        // 打成空响应（见 ContentRepository.videoModel）。
        //
        // 置位必须在**最外层**、并且用下面那个 `try` 兜住：它是「有起播在跑」的唯一判据，
        // 漏掉任何一条退出路径（提前抛异常、被网络回调取消后重来）都会让它永远挂着，
        // 之后所有下一集预热都被悄悄挡掉。
        val fetchSeq = playbackFetchSeq.incrementAndGet()
        playbackFetching = true
        try {
            // 播放器与「取地址 + 本地准备」并行建：两件互不依赖的活，串行时白等 0.5 秒
            //（见 [warmPlayer]）。它已经不在这条线程上（上面 [buildPlayerAsync] 先派出去了），
            // 这里只等它——等的这段时间如果超过几十毫秒，说明是**主线程**在建视图，
            // 日志与 `Stage playerBuild` 一比就能看出来。
            runCatching { playerBuild?.get(3, java.util.concurrent.TimeUnit.SECONDS) }
            stage("playerBuild")
            // 幂等兜底：3 秒还没建完（或提交失败）就在这条线程上补一次。
            warmPlayer()
            // 这两件都在 `Stage register` 之前，早先把它们算进 register 那一栏，
            // 读日志时看起来像「注册接口慢」。分开记，免得再被误导。
            stage("warmPlayer")
            // 解码器清单 / 提取器 / AES 的一次性初始化（[primePlaybackClasses]）**不在这里做**：
            // 它要枚举本机全部解码器，实测 550~600ms，排在这里等于把取地址推后半秒
            // （日志：`Stage warmPlayer +371ms` → `Stage primeClasses +965ms`）。
            // 现在由 [playbackPrime] 那条线程与网络并行跑。
            // 播放用的是**平台注册过的**设备身份（本机随机值已经不再参与签名）：
            // 注册还没落地时先补一次，免得取地址落到内置那份被拉黑的档案上。
            if (!library.deviceRegistered()) registerDeviceOnce()
            stage("register")
            // 播放固定按 4 档请求，不再因空响应动态升档。
            stage("deviceLevel ${com.hgtv.star.shared.session.SessionGateway.deviceLevel()}")
            val remote = loadEpisodeSource(sourceRequest, stage = { stage(it) }) { failureLayer = it }
            remote
        } finally {
            // 只由**这一次**起播来放下这个标志。
            //
            // 网络刚恢复时 [refetchAddressOnNetwork] 会把在途那一发作废（`generation++`）并
            // 立刻重来一次；旧那一发被取消后，`finally` 紧跟着就会跑到这里。若无条件清零，
            // 它会把**新**那一发的「正在取地址」一并抹掉：`maybePrefetch` 于是以为没人取地址、
            // 叠上第二条并发请求（这条接口对并发极敏感），下一次网络回调也认不出「正卡在取地址」。
            // 判据用 [playbackFetchSeq] 而不是 `generation`：后者在「退到后台 / 返回详情页」
            // 那种单纯取消时也会变，而那时并没有新的起播接手，标志必须照常放下。
            if (playbackFetchSeq.get() == fetchSeq) playbackFetching = false
        }
    }, { remote ->
        stage("workDone")
        // 播放器已被彻底拆除（Activity 销毁 / 清空数据）：这一集不再起播。
        // 否则下面那次补建会造出一个没有页面、也没人释放的播放器（解码器与音频输出都留着）。
        if (playerDisposed) {
            runCatching { remote.close() }
            return@work
        }
        video = remote
        quality = remote.info.quality
        PlaybackDiag.quality = quality
        // 在线 / 系统内核可能不上报 onVideoFormat：先把片源声明的编码记下来，
        // 调试面板与失败报告在收到内核格式之前也有内容可显示。
        PlaybackDiag.sourceCodec = remote.info.videoCodec.ifBlank {
            // 落盘地址缓存不带编码字段；官方片源全站 HEVC，投屏 HLS / 原始流由手机
            // 固定转成 H.264。内核随后上报真实格式时会覆盖这一份兜底。
            if (remote.info.hls || remote.info.raw) "h264" else "hevc"
        }
        // 原始转码流只有 PlaybackPlayer 的自定义 Extractor 能读；投屏 HLS 按所选内核的
        // `hls` 能力路由：IJK / MPV / Media3 都声明了 HLS，不能再强制换回 Exo。
        // 只有没声明 HLS 的内核（例如系统 MediaPlayer）才在这一次起播回落。
        // 预热线程可能已经按设置建好了别的实例，下面先放掉再补建。
        val selectedKernel = effectivePlayerKernel()
        // 判定能力时必须看“实际锁定的引擎”。系统 + 软解的受控重建实际是 Exo，
        // 不能因为用户偏好还是系统就误报片源不兼容。
        val actualKernel = builtPlayerKernel
            ?: effectiveEngineKernel()
        val needsExo = remote.info.raw ||
            (remote.info.hls && !uiKernel.supports(
                this,
                actualKernel,
                PlayerKernelCapabilities.HLS,
            ))
        // 记下这一次起播按用户设置选的内核；tick 不再用它实时重建。
        appliedUserKernelId = selectedKernel.id
        if (needsExo && actualKernel.id != PlayerKernel.EXO_ID) {
            runCatching { remote.close() }
            if (video === remote) {
                video = null
                quality = ""
            }
            cancelRecovery(); cancelPrefetch()
            player?.pause()
            showHint("当前内核不支持此片源，请退出播放后在设置中更换内核")
            return@work
        }
        if (remote.info.hls || remote.info.raw) {
            android.util.Log.i(
                "HGTV",
                "Cast source hls=${remote.info.hls} raw=${remote.info.raw}" +
                    " kernel=${selectedKernel.id} needsExo=$needsExo",
            )
        }
        val wantedKernel = effectiveEngineKernel(needsExo = needsExo)
        releasePlayerForKernelMismatch(wantedKernel)
        // 正常情况这一步在 io 线程的 [warmPlayer] 已经建好（并行那半秒）；
        // 没建起来（预热超时 / 内核不匹配重建 / 解码方式切换）走异步补建：
        // 成功回调已经在主线程，同步 `KernelHost.create` 会阻塞 bundled 安装等待与
        // 工厂创建（含 MediaCodecList 扫描，实测 500ms），改为异步创建 + 回调继续。
        val readyPlayer = player
        if (readyPlayer != null) {
            applyEpisodeSource(remote, readyPlayer, applyContext, stage = { stage(it) })
        } else {
            val fallbackProfile = resolveTvBufferProfile()
            createPlayerAsync(
                playbackDecoderMode,
                fallbackProfile,
                forceExo = needsExo,
            ) { result ->
                result.fold(
                    onSuccess = { built ->
                        val committed = synchronized(playerBuildLock) {
                            if (player == null && !playerDisposed &&
                                generation == applyContext.ticket && !isDestroyed
                            ) {
                                player = built.player
                                builtPlayerDecoderMode = playbackDecoderMode
                                builtPlayerKernel = built.kernel
                                builtPlayerBufferProfile = fallbackProfile
                                true
                            } else false
                        }
                        if (committed) {
                            applyEpisodeSource(remote, built.player, applyContext, stage = { stage(it) })
                        } else {
                            runCatching { built.player.release() }
                        }
                    },
                    onFailure = { problem ->
                        handleUnifiedPlaybackFailure(problem, RecoveryLayer.PREPARE)
                    },
                )
            }
        }
    }, { problem ->
        handleUnifiedPlaybackFailure(problem, failureLayer)
    })
}
