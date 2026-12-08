// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player

import android.content.Context
import android.os.Build
import com.hgtv.kernel.exo.ExoKernelFactory
import com.hgtv.kernel.system.SystemKernelFactory
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.PlayerKernel
import com.hgtv.star.core.VideoDecoderMode
import com.hgtv.star.player.api.BufferProfile
import com.hgtv.star.player.api.DecoderMode
import com.hgtv.star.player.api.PlayerKernelConfig
import com.hgtv.star.player.host.KernelHost
import com.hgtv.star.player.host.KernelOption
import com.hgtv.star.player.host.KernelLog
import com.hgtv.star.shared.BuildConfig
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 应用侧的内核入口。
 *
 * 页面不直接碰 `KernelHost`：这里负责注册内置内核、生成标准 [PlayerKernelConfig]、
 * 把设置里的 [PlayerKernel] 解析成真实描述。新增内核时，页面代码不需要改。
 */
object PlayerKernels {
    const val EXO = PlayerKernel.EXO_ID
    const val SYSTEM = PlayerKernel.SYSTEM_ID
    private const val DEBUG_KERNEL_ASSETS_DIR = "debug-plugins/kernels"

    private val installed = AtomicBoolean(false)

    fun install(context: Context, catalogUrl: String = AppConfig.Playback.KERNEL_CATALOG_URL) {
        if (!installed.compareAndSet(false, true)) return
        KernelHost.install(
            context = context.applicationContext,
            factories = listOf(ExoKernelFactory(), SystemKernelFactory()),
            catalogUrl = catalogUrl,
            preferBuiltInOverDynamic = BuildConfig.DEBUG,
            bundledAssetsDir = if (BuildConfig.DEBUG) DEBUG_KERNEL_ASSETS_DIR else "",
        )
        // Exo / System 默认走编译期内置模块；debug 构建默认装入本地随包动态内核。
        // 侧载通道：Download/HGTV/kernels/*.hgtvk 里比已安装版本新的包会在后台装入。
        KernelHost.installLocalUpdates()
    }

    fun ensureInstalled(context: Context) {
        if (!installed.get()) install(context)
    }

    fun options(context: Context): List<KernelOption> {
        ensureInstalled(context)
        return KernelHost.options()
    }

    /** 播放选择器只列本机已安装且兼容的内核；更新状态不参与。 */
    fun localOptions(context: Context): List<KernelOption> {
        ensureInstalled(context)
        return KernelHost.localOptions()
    }

    /** 内核管理页：本地内核 + 目录里可安装 / 可更新的条目。 */
    fun manageOptions(context: Context): List<KernelOption> {
        ensureInstalled(context)
        return KernelHost.manageOptions()
    }

    fun updateCount(context: Context): Int {
        ensureInstalled(context)
        return KernelHost.updateCount()
    }

    fun hasUpdates(context: Context): Boolean = updateCount(context) > 0

    fun catalogUrl(context: Context): String {
        ensureInstalled(context)
        return KernelHost.catalogUrl()
    }

    fun hasCatalog(context: Context): Boolean {
        ensureInstalled(context)
        return KernelHost.hasCatalog()
    }

    fun resolve(context: Context, kernel: PlayerKernel): PlayerKernel {
        ensureInstalled(context)
        val option = KernelHost.option(kernel.id)
        if (option != null && option.installed && option.compatible) {
            return PlayerKernel(option.id, option.label)
        }
        return PlayerKernel.EXO
    }

    /**
     * 当前内核是否声明支持某种能力（`hls` / `hevc` …）。
     *
     * 投屏 HLS 以前一律强制 Exo；现在按内核自己的能力路由：IJK / MPV / Media3
     * 都在目录里声明了 `hls`，没有理由再换回 Exo。原始转码流不在这里判断，
     * 它依赖宿主的自定义 Extractor，由页面始终强制 Exo。
     */
    fun supports(context: Context, kernel: PlayerKernel, capability: String): Boolean {
        ensureInstalled(context)
        return KernelHost.descriptor(kernel.id)?.capabilities()?.supports(capability) == true
    }

    fun label(context: Context, kernel: PlayerKernel): String {
        ensureInstalled(context)
        val option = KernelHost.option(kernel.id)
        return if (option != null && option.installed) option.label else PlayerKernel.EXO.label
    }

    fun isInstalled(context: Context, id: String): Boolean {
        ensureInstalled(context)
        if (id == EXO || id == SYSTEM) return true
        return KernelHost.isInstalled(id)
    }

    /** 在后台预加载用户已选动态内核 DEX / .so，减少首播首次选集冷启动耗时。 */
    fun preload(context: Context, id: String) {
        ensureInstalled(context)
        KernelHost.preload(id)
    }

    /** 这个内核能否在同一进程里同时存在多个实例（MPV 等单实例内核由 behavior 声明）。 */
    fun supportsConcurrentInstances(context: Context, kernel: PlayerKernel): Boolean {
        ensureInstalled(context)
        return KernelHost.descriptor(kernel.id)
            ?.behavior()
            ?.supportsConcurrentInstances()
            ?: true
    }

    fun installFromUrl(context: Context, option: KernelOption, callback: (Result<KernelOption>) -> Unit) {
        ensureInstalled(context)
        KernelHost.installFromUrl(option, callback)
    }

    fun installFromFile(context: Context, file: File, callback: (Result<KernelOption>) -> Unit) {
        ensureInstalled(context)
        KernelHost.installFromFile(file, callback)
    }

    fun refreshCatalog(context: Context, callback: (Result<List<KernelOption>>) -> Unit) {
        ensureInstalled(context)
        KernelHost.refreshCatalog(callback)
    }

    fun uninstall(context: Context, id: String, callback: (Result<Unit>) -> Unit = {}) {
        ensureInstalled(context)
        KernelHost.uninstall(id, callback)
    }

    fun config(
        context: Context,
        decoderMode: VideoDecoderMode,
        bufferProfile: Int = BufferProfile.BALANCED,
        audioFocus: Boolean = true,
        wakeLock: Boolean = true,
    ): PlayerKernelConfig {
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()
        val versionName = version?.versionName?.takeIf { it.isNotBlank() } ?: "1.0"
        return PlayerKernelConfig.builder()
            .userAgent("HGTV/$versionName (Android)")
            .decoderMode(
                when (decoderMode) {
                    VideoDecoderMode.HARDWARE -> DecoderMode.HARDWARE
                    VideoDecoderMode.SOFTWARE -> DecoderMode.SOFTWARE
                },
            )
            .bufferProfile(bufferProfile)
            .audioFocus(audioFocus)
            .wakeLock(wakeLock)
            .appVersion(version?.versionName)
            .appVersionCode(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    version?.longVersionCode ?: 0L
                } else {
                    @Suppress("DEPRECATION")
                    version?.versionCode?.toLong() ?: 0L
                },
            )
            .logger(KernelLog.logger)
            .build()
    }

    /** 把电视缓冲档位名映射成内核缓冲档位。 */
    fun bufferProfile(name: String): Int = when (name) {
        "low-end" -> BufferProfile.LOW
        "fast" -> BufferProfile.HIGH
        else -> BufferProfile.BALANCED
    }
}
