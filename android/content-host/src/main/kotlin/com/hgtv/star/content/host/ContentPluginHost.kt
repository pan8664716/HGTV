// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.host

import android.content.Context
import com.hgtv.star.content.api.ContentPluginRegistry
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 动态内容插件宿主。
 *
 * APK 不再随包内容插件；这里只负责用户下载 / 导入到磁盘的插件。
 * 加载放到后台线程，启动首帧不等待 dex 优化。
 */
object ContentPluginHost {
    private val started = AtomicBoolean(false)
    private val initialLoadLatch = CountDownLatch(1)
    private val lock = Any()
    private val loaded = ConcurrentHashMap<String, PluginStatus>()
    private val loadedIds = CopyOnWriteArraySet<String>()

    /** 进程内只启动一次；重复调用返回已加载状态。 */
    fun install(
        context: Context,
        environment: PluginEnvironment,
        bundledAssets: List<String> = emptyList(),
        forceReplaceBundled: Boolean = false,
    ) {
        if (!started.compareAndSet(false, true)) return
        Thread({
            try {
                runCatching {
                    bundledAssets.filter { it.isNotBlank() }.forEach { asset ->
                        PluginStore.installBundled(
                            context.applicationContext,
                            asset,
                            forceReplace = forceReplaceBundled,
                        )
                    }
                    reload(context.applicationContext, environment)
                }
                    .onFailure { error ->
                        environment.logger.log("ContentPlugin", "扫描内容插件失败", error)
                    }
            } finally {
                initialLoadLatch.countDown()
            }
        }, "hgtv-content-plugins").apply { isDaemon = true }.start()
    }

    /** 同步重扫目录；热更新 / 调试面板用。 */
    fun reload(context: Context, environment: PluginEnvironment): List<PluginStatus> = synchronized(lock) {
        loadedIds.forEach { id ->
            ContentPluginRegistry.global().unregister(id)
            loadedIds.remove(id)
        }
        loaded.clear()
        PluginStore.installed(context.applicationContext).forEach { plugin ->
            val status = PluginLoader.load(context.applicationContext, plugin, environment)
            loaded[status.id] = status
            if (status.loaded) loadedIds += status.id
        }
        initialLoadLatch.countDown()
        statuses()
    }

    fun isInitialLoadDone(): Boolean = initialLoadLatch.count == 0L

    fun awaitInitialLoad(timeoutMs: Long = 3_000L): Boolean {
        if (!started.get() || initialLoadLatch.count == 0L) return true
        return runCatching {
            initialLoadLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
    }

    /** 安装一个 zip 包并立即加载；失败时包已回滚。 */
    fun installPackage(
        context: Context,
        packageFile: File,
        environment: PluginEnvironment,
    ): Result<PluginStatus> = synchronized(lock) { runCatching {
        val installed = PluginStore.install(context.applicationContext, packageFile)
        val status = PluginLoader.load(context.applicationContext, installed, environment)
        loaded[status.id] = status
        if (status.loaded) loadedIds += status.id
        status
    } }

    fun uninstall(context: Context, id: String): Boolean = synchronized(lock) {
        val registry = ContentPluginRegistry.global()
        registry.unregister(id)
        loadedIds.remove(id)
        loaded.remove(id)
        SharedPrefsPluginSettingsStore.clearForPlugin(context.applicationContext, id)
        PluginStore.uninstall(context.applicationContext, id)
    }

    fun statuses(): List<PluginStatus> = loaded.values.sortedBy { it.id }

    fun loadedCount(): Int = loadedIds.size
}
