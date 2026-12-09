// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.content.Context
import com.hgtv.star.shared.data.AppRuntime
import com.hgtv.star.shared.data.ArtworkLoader
import com.hgtv.star.shared.data.Library
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 手机端的进程级服务入口。
 *
 * 仓库 / 书库 / 封面加载器统一委托给 [AppRuntime]，与 TV 共用同一套实例与生命周期；
 * 本对象只保留手机端独有的播放器、解码器与网络日志接线。
 */
object PhoneServices {
    internal val playbackRuntime = PhonePlaybackRuntime(library = { AppRuntime.library(it) })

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
     * 解码现场（`:shared` 的 [PlaybackMetrics]）：解码器名、初始化耗时、编码格式、丢帧、欠载。
     *
     * 进程级、只读：调试面板每秒读一次，不做任何 IO。放这里而不是各页各建一份，
     * 是因为「解码器初始化」这件事只发生一次，而读它的界面有好几个。
     */
    val metrics get() = playbackRuntime.metrics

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
