// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.content

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.hgtv.star.content.api.ContentApi
import com.hgtv.star.content.api.ContentPluginRegistry
import com.hgtv.star.content.api.PlatformDescriptor
import com.hgtv.star.content.api.ProviderLogger
import com.hgtv.star.content.host.ContentPluginHost
import com.hgtv.star.content.host.PluginEnvironment
import com.hgtv.star.content.host.PluginStatus
import com.hgtv.star.content.host.PluginStore
import com.hgtv.star.core.content.platform.ContentGateway
import com.hgtv.star.core.content.platform.GitHubPluginSource
import com.hgtv.star.core.content.platform.GitHubPluginSources
import com.hgtv.star.shared.BuildConfig
import com.hgtv.star.shared.debug.Diagnostics
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 设置页看到的一条内容平台。
 *
 * [installed] 为 true 表示本机已有插件包；[loaded] 为 false 时 [error] 给出原因。
 * [downloadUrl] 非空且 [updateAvailable] 为 true 时，选择这一项会先下载新版本。
 *
 * 管理页（内容平台管理）使用的字段与播放内核的 `KernelOption` 对齐：
 * [installedVersion] 是本机版本，[latestVersion] 是线上目录版本，
 * [managementState] 是管理行的状态文案（选择器不用它），[canInstall] /
 * [canUninstall] 决定操作弹窗里出现哪些按钮，[hasBuiltIn] 表示宿主内置平台
 * （当前没有内置内容平台，保留字段给以后随包插件）。
 * [stagedUpdate] 表示新版本已经后台下载到插件目录，但当前进程仍在使用旧版本，
 * 下一次启动才会装载新版本。
 */
data class ContentPlatformOption(
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Long,
    val installed: Boolean,
    val loaded: Boolean,
    val compatible: Boolean,
    val incompatibility: String?,
    val downloadUrl: String?,
    val sha256: String,
    val sizeBytes: Long,
    val description: String,
    val updateAvailable: Boolean = false,
    val stagedUpdate: Boolean = false,
    val error: String = "",
    val installedVersion: String = "",
    val latestVersion: String = "",
    val managementState: String = "",
    val hasBuiltIn: Boolean = false,
    val canInstall: Boolean = false,
    val canUninstall: Boolean = false,
)

/**
 * 内容平台运行时的进程入口。
 *
 * 1. 恢复用户上次选择的平台；
 * 2. 首帧之后扫描用户下载 / 导入到私有目录的 `.hgtvc`，由 [ContentPluginHost]
 *    用 DexClassLoader 加载；
 * 3. APK 不再随包任何内容插件；没有已装插件时保持空 active，由界面引导用户
 *    去「设置 → 内容平台」从目录下载或导入本地文件。
 *
 * UI 侧只需要 [ContentGateway] 和 [platforms]；所有平台都来自动态插件。
 */
object ContentPlatforms {
    private const val PREFS = "content-platforms"
    private const val KEY_ACTIVE = "active"
    private const val KEY_SOURCE_URL = "source_url"
    private const val KEY_SOURCE_REPO = "source_repo"
    private const val DEBUG_CONTENT_ASSETS_DIR = "debug-plugins/content"

    private val installed = AtomicBoolean(false)
    private val pendingLock = Any()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile private var appContext: Context? = null
    @Volatile private var pendingActiveId: String = ""
    @Volatile private var catalog: List<PluginEntry> = emptyList()
    private val stagedLock = Any()
    private val stagedIds = LinkedHashSet<String>()
    private val autoUpdating = ConcurrentHashMap.newKeySet<String>()
    private val autoUpdateExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hgtv-content-updates").apply { isDaemon = true }
    }

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val app = context.applicationContext
        appContext = app
        ContentService.install(app)
        val saved = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE, "")
            .orEmpty()
        if (saved.isNotBlank() && ContentPluginRegistry.global().get(saved) != null) {
            ContentPluginRegistry.global().setActiveId(saved)
        } else if (saved.isNotBlank()) {
            // 插件在首帧后才加载：先记住选择，注册表出现该 id 时再切过去。
            pendingActiveId = saved
            ContentPluginRegistry.global().addListener(object : ContentPluginRegistry.Listener {
                override fun onPlatformsChanged() = applyPendingActive()
            })
            applyPendingActive()
        }
        // 没有已保存选择时保持空 active：无插件空态由界面引导导入，
        // 平台注册表变化（插件装载完成）后自动接上。
    }

    /** 首帧之后调用；debug 构建默认装入并加载随包本地 `.hgtvc`，release 只扫磁盘已装插件。 */
    fun loadPlugins(context: Context) {
        val app = context.applicationContext
        appContext = app
        val bundled = if (BuildConfig.DEBUG) {
            runCatching { app.assets.list(DEBUG_CONTENT_ASSETS_DIR).orEmpty() }
                .getOrDefault(emptyArray())
                .filter { it.endsWith(".hgtvc", ignoreCase = true) }
                .sortedWith(compareBy<String>({ !it.startsWith("hongguo") }, { it }))
                .map { "$DEBUG_CONTENT_ASSETS_DIR/$it" }
        } else {
            emptyList()
        }
        ContentPluginHost.install(
            context = app,
            environment = environment(app),
            bundledAssets = bundled,
            forceReplaceBundled = BuildConfig.DEBUG,
        )
    }

    /** 后台线程调用内容网关前等待首轮动态插件装载完成，避免异常重启直达业务页时误报未安装。 */
    fun awaitLoadedOnWorker(timeoutMs: Long = 3_000L) {
        if (Looper.myLooper() == Looper.getMainLooper()) return
        if (ContentPluginHost.isInitialLoadDone()) return
        appContext?.let { loadPlugins(it) }
        ContentPluginHost.awaitInitialLoad(timeoutMs)
    }

    fun gateway(): ContentGateway = ContentGateway

    fun platforms(): List<PlatformDescriptor> = ContentPluginRegistry.global().all().map { it.descriptor }

    fun activePlatformId(): String = ContentPluginRegistry.global().activeId

    fun select(platformId: String): Boolean {
        val selected = ContentPluginRegistry.global().setActiveId(platformId)
        if (selected) {
            synchronized(pendingLock) { pendingActiveId = "" }
            appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                ?.edit()
                ?.putString(KEY_ACTIVE, platformId)
                ?.apply()
        }
        return selected
    }

    fun pluginStatuses(): List<PluginStatus> = ContentPluginHost.statuses()

    fun installPlugin(context: Context, packageFile: java.io.File): Result<PluginStatus> {
        val result = ContentPluginHost.installPackage(context.applicationContext, packageFile, environment(context))
        result.onSuccess { status ->
            if (status.loaded) {
                // 手动安装/立即更新成功后，这个 id 不再算“等下次启动”的暂存版本。
                synchronized(stagedLock) { stagedIds.remove(status.id) }
            }
        }
        return result
    }

    fun uninstallPlugin(context: Context, platformId: String): Boolean {
        val removed = ContentPluginHost.uninstall(context.applicationContext, platformId)
        if (removed) {
            synchronized(stagedLock) { stagedIds.remove(platformId) }
            com.hgtv.star.core.HgtvTls.unregisterRootCertificates(platformId)
            val fallback = ContentPluginRegistry.global().activeId
            appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                ?.edit()
                ?.putString(KEY_ACTIVE, fallback)
                ?.apply()
        }
        return removed
    }

    /** 是否已经从仓库拿到过目录；设置页用它决定先拉目录还是直接弹选择框。 */
    fun hasCatalog(): Boolean = catalog.isNotEmpty()

    private fun defaultCatalogUrl(): String =
        if (BuildConfig.DEBUG) BuildConfig.CONTENT_PLUGIN_CATALOG_URL else ""

    fun catalogUrl(context: Context? = appContext): String {
        val ctx = context?.applicationContext ?: appContext
        val saved = ctx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.getString(KEY_SOURCE_URL, "")
            ?.trim()
            .orEmpty()
        return saved.ifBlank { defaultCatalogUrl() }
    }

    fun sourceLabel(context: Context? = appContext): String {
        val ctx = context?.applicationContext ?: appContext
        val savedRepo = ctx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.getString(KEY_SOURCE_REPO, "")
            ?.trim()
            .orEmpty()
        if (savedRepo.isNotBlank()) return savedRepo
        val url = catalogUrl(ctx)
        return if (url.isBlank()) "" else GitHubPluginSources.displayLabel(url)
    }

    fun isUsingDebugDefault(context: Context? = appContext): Boolean {
        if (!BuildConfig.DEBUG) return false
        if (BuildConfig.CONTENT_PLUGIN_CATALOG_URL.isBlank()) return false
        val ctx = context?.applicationContext ?: appContext
        val saved = ctx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.getString(KEY_SOURCE_URL, "")
            ?.trim()
            .orEmpty()
        return saved.isBlank()
    }

    fun resolveGitHubSource(raw: String): GitHubPluginSource? = GitHubPluginSources.parse(raw)

    /**
     * 当前可选的平台：本机已安装（含兜底）+ 仓库里可下载的条目。
     *
     * 只返回与宿主 ABI / 最低宿主版本兼容的条目；不兼容的条目不进选择列表。
     */
    /**
     * 内容来源选择器：只列**本机已装且已加载**的平台。
     * 线上安装 / 更新 / 卸载在管理页（[manageOptions]）。
     */
    fun localOptions(context: Context): List<ContentPlatformOption> =
        options(context).filter { it.installed && it.loaded }

    /**
     * 内容平台管理页：本机已装 + 线上目录里可安装 / 可更新的条目，
     * 字段与播放内核的 `KernelOption` 对齐（状态 / 版本 / 操作开关）。
     */
    fun manageOptions(context: Context): List<ContentPlatformOption> = options(context)

    fun updateCount(context: Context): Int = options(context).count { it.updateAvailable }

    fun hasUpdates(context: Context): Boolean = updateCount(context) > 0

    fun options(context: Context): List<ContentPlatformOption> {
        val app = context.applicationContext
        val result = LinkedHashMap<String, ContentPlatformOption>()
        val statuses = pluginStatuses().associateBy { it.id }
        val installedPlugins = runCatching { PluginStore.installed(app) }
            .getOrElse { emptyList() }
            .associateBy { it.manifest.id }

        fun stateOf(
            installed: Boolean,
            loaded: Boolean,
            compatible: Boolean,
            builtIn: Boolean,
            update: Boolean,
            canInstall: Boolean,
        ): String = when {
            !compatible -> "不支持"
            update -> "可更新"
            installed && loaded && builtIn -> "内置"
            installed && loaded -> "已安装"
            installed -> "加载失败"
            canInstall -> "可安装"
            else -> "未安装"
        }

        ContentPluginRegistry.global().all().forEach { handle ->
            val descriptor = handle.descriptor
            val status = statuses[descriptor.id]
            val plugin = installedPlugins[descriptor.id]
            val installedVersion = status?.version ?: plugin?.manifest?.version ?: descriptor.version
            val staged = synchronized(stagedLock) { descriptor.id in stagedIds }
            val catalogEntry = catalog.firstOrNull { it.id == descriptor.id }
            val update = catalogEntry != null && catalogEntry.versionCode > (plugin?.manifest?.versionCode ?: 0L)
            val stagedVersion = plugin?.manifest?.version?.takeIf { staged }
            result[descriptor.id] = ContentPlatformOption(
                id = descriptor.id,
                name = descriptor.name,
                version = installedVersion,
                versionCode = plugin?.manifest?.versionCode ?: 0L,
                installed = true,
                loaded = status?.loaded ?: true,
                compatible = true,
                incompatibility = null,
                downloadUrl = catalogEntry?.url?.takeIf { update },
                sha256 = catalogEntry?.sha256.orEmpty(),
                sizeBytes = catalogEntry?.size ?: 0L,
                description = descriptor.description,
                updateAvailable = update,
                stagedUpdate = staged,
                error = status?.error.orEmpty(),
                installedVersion = installedVersion,
                latestVersion = if (update) {
                    catalogEntry?.version ?: installedVersion
                } else {
                    stagedVersion ?: catalogEntry?.version ?: installedVersion
                },
                managementState = when {
                    update -> "可更新"
                    staged -> "已下载，下次启动生效"
                    else -> stateOf(
                        installed = true,
                        loaded = status?.loaded ?: true,
                        compatible = true,
                        builtIn = descriptor.isBuiltIn,
                        update = false,
                        canInstall = catalogEntry != null,
                    )
                },
                hasBuiltIn = descriptor.isBuiltIn,
                canInstall = catalogEntry != null,
                canUninstall = true,
            )
        }

        statuses.values.forEach { status ->
            if (result.containsKey(status.id)) return@forEach
            val plugin = installedPlugins[status.id]
            val staged = synchronized(stagedLock) { status.id in stagedIds }
            result[status.id] = ContentPlatformOption(
                id = status.id,
                name = status.name,
                version = status.version,
                versionCode = plugin?.manifest?.versionCode ?: 0L,
                installed = true,
                loaded = status.loaded,
                compatible = true,
                incompatibility = null,
                downloadUrl = null,
                sha256 = "",
                sizeBytes = 0L,
                description = "",
                error = status.error,
                installedVersion = status.version,
                latestVersion = if (staged) plugin?.manifest?.version ?: status.version else "",
                stagedUpdate = staged,
                managementState = when {
                    staged -> "已下载，下次启动生效"
                    status.loaded -> "已安装"
                    else -> "加载失败"
                },
                canUninstall = true,
            )
        }

        val initialLoadDone = ContentPluginHost.isInitialLoadDone()
        installedPlugins.values.forEach { plugin ->
            val manifest = plugin.manifest
            if (result.containsKey(manifest.id)) return@forEach
            val staged = synchronized(stagedLock) { manifest.id in stagedIds }
            result[manifest.id] = ContentPlatformOption(
                id = manifest.id,
                name = manifest.name,
                version = manifest.version,
                versionCode = manifest.versionCode,
                installed = true,
                loaded = false,
                compatible = true,
                incompatibility = null,
                downloadUrl = null,
                sha256 = "",
                sizeBytes = 0L,
                description = manifest.description,
                installedVersion = manifest.version,
                latestVersion = if (staged) manifest.version else "",
                stagedUpdate = staged,
                managementState = when {
                    staged -> "已下载，下次启动生效"
                    initialLoadDone -> "加载失败"
                    else -> "正在加载"
                },
                canUninstall = true,
            )
        }

        catalog.forEach { entry ->
            val current = result[entry.id]
            val installedCode = current?.versionCode
                ?: installedPlugins[entry.id]?.manifest?.versionCode
                ?: 0L
            val update = current != null && entry.versionCode > installedCode
            val compatibility = compatibility(app, entry)
            if (!compatibility.first) return@forEach
            result[entry.id] = if (current == null) {
                ContentPlatformOption(
                    id = entry.id,
                    name = entry.name,
                    version = entry.version,
                    versionCode = entry.versionCode,
                    installed = false,
                    loaded = false,
                    compatible = true,
                    incompatibility = null,
                    downloadUrl = entry.url,
                    sha256 = entry.sha256,
                    sizeBytes = entry.size,
                    description = entry.description,
                    latestVersion = entry.version,
                    managementState = "可安装",
                    canInstall = true,
                    canUninstall = false,
                )
            } else {
                current.copy(
                    downloadUrl = entry.url.takeIf { update },
                    sha256 = entry.sha256,
                    sizeBytes = entry.size,
                    updateAvailable = update,
                    latestVersion = if (update) entry.version else current.latestVersion,
                    canInstall = true,
                    managementState = if (update) "可更新" else current.managementState,
                    description = current.description.ifBlank { entry.description },
                )
            }
        }

        return result.values.sortedBy { it.id }
    }

    fun refreshCatalog(context: Context, callback: (Result<List<ContentPlatformOption>>) -> Unit) {
        val app = context.applicationContext
        val url = catalogUrl(app)
        if (url.isBlank()) {
            callback(Result.failure(IllegalStateException("未配置内容平台源地址")))
            return
        }
        Thread({
            val result = runCatching {
                PluginRepository.fetch(url).also { catalog = it }
            }
            result.onSuccess { scheduleAutoUpdates(app) }
            mainHandler.post {
                result.onSuccess { callback(Result.success(options(app))) }
                    .onFailure { callback(Result.failure(it)) }
            }
        }, "hgtv-content-catalog").apply { isDaemon = true }.start()
    }

    /**
     * 目录刷新后，把“已安装且有更新”的插件在后台下载到插件目录。
     *
     * 只落盘、不调用 ContentPluginHost.installPackage，也不 reload：
     * 当前进程继续用旧版本，下一次启动扫描插件目录时自然装载新版本。
     */
    private fun scheduleAutoUpdates(context: Context) {
        val app = context.applicationContext
        val installed = runCatching { PluginStore.installed(app) }
            .getOrElse { emptyList() }
            .associateBy { it.manifest.id }
        val updates = selectInstalledUpdates(
            catalog = catalog,
            installedVersionCodes = installed.mapValues { it.value.manifest.versionCode },
            compatible = { compatibility(app, it).first },
        )
        updates.forEach { entry ->
            if (!autoUpdating.add(entry.id)) return@forEach
            autoUpdateExecutor.execute {
                try {
                    // 排队期间用户可能已经手动更新或卸载；落盘前再确认一次。
                    val current = PluginStore.installed(app)
                        .firstOrNull { it.manifest.id == entry.id }
                    if (current == null || entry.versionCode <= current.manifest.versionCode) {
                        return@execute
                    }
                    val file = PluginRepository.download(app, entry).getOrThrow()
                    try {
                        PluginStore.install(app, file)
                        synchronized(stagedLock) { stagedIds += entry.id }
                        Diagnostics.trace(
                            "ContentPlatform",
                            "已后台下载 ${entry.id}@${entry.version}，下次启动生效",
                        )
                    } finally {
                        file.delete()
                    }
                } catch (problem: Throwable) {
                    Diagnostics.warn("ContentPlatform", "后台更新 ${entry.id} 失败", problem)
                } finally {
                    autoUpdating.remove(entry.id)
                }
            }
        }
    }

    /**
     * 解析 GitHub 项目地址并从其 gh 加速 Release 拉取 `content-plugins.json`。
     *
     * 拉取并校验成功后才保存为当前源地址并刷新插件列表；失败时保留原有配置并把错误回调给界面提示。
     */
    fun applySource(
        context: Context,
        rawInput: String,
        callback: (Result<List<ContentPlatformOption>>) -> Unit,
    ) {
        val app = context.applicationContext
        val source = resolveGitHubSource(rawInput)
        if (source == null) {
            callback(
                Result.failure(
                    IllegalArgumentException("请输入有效的 GitHub 项目地址（如 https://github.com/用户名/仓库名 或 用户名/仓库名）"),
                ),
            )
            return
        }
        Thread({
            val result = runCatching {
                val entries = PluginRepository.fetch(source.catalogUrl)
                if (entries.isEmpty()) {
                    throw IllegalStateException("该仓库 Release 中没有可用的插件")
                }
                val compatResults = entries.map { compatibility(app, it) }
                if (compatResults.none { it.first }) {
                    val reason = compatResults.firstOrNull { !it.first }?.second ?: "版本不兼容"
                    throw IllegalStateException("仓库插件与当前应用不兼容（$reason）")
                }
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_SOURCE_URL, source.catalogUrl)
                    .putString(KEY_SOURCE_REPO, source.slug)
                    .apply()
                catalog = entries
                scheduleAutoUpdates(app)
                options(app)
            }
            mainHandler.post {
                result.onSuccess { callback(Result.success(it)) }
                    .onFailure { callback(Result.failure(it)) }
            }
        }, "hgtv-content-source").apply { isDaemon = true }.start()
    }

    fun installFromUrl(
        context: Context,
        option: ContentPlatformOption,
        callback: (Result<ContentPlatformOption>) -> Unit,
    ) {
        val app = context.applicationContext
        val entry = catalog.firstOrNull { it.id == option.id }
        if (entry == null) {
            callback(Result.failure(IllegalStateException("目录里没有 ${option.name}")))
            return
        }
        Thread({
            val result = runCatching {
                val status = PluginRepository.install(app, entry).getOrThrow()
                if (!status.loaded) {
                    // 装上了但加载失败（如签名 / 依赖 / ABI 不匹配）：立刻卸掉，
                    // 不让平台卡死在「已装未加载」的坏死状态。
                    uninstallPlugin(app, entry.id)
                    throw IllegalStateException(
                        "${status.name} ${status.version} 加载失败" +
                            "（${status.error.ifBlank { "未知错误" }}）",
                    )
                }
                select(entry.id)
                options(app).firstOrNull { it.id == entry.id }
                    ?: throw IllegalStateException("插件安装后未出现在列表中")
            }
            mainHandler.post {
                result.onSuccess { callback(Result.success(it)) }
                    .onFailure { callback(Result.failure(it)) }
            }
        }, "hgtv-content-install").apply { isDaemon = true }.start()
    }

    private fun environment(context: Context): PluginEnvironment = PluginEnvironment(
        appVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault(""),
        deviceProfile = com.hgtv.star.shared.session.SessionGateway.effectiveDeviceProfile(),
        logger = object : ProviderLogger {
            override fun log(tag: String, message: String, error: Throwable?) {
                if (error == null) Diagnostics.trace(tag, message)
                else Diagnostics.warn(tag, message, error)
            }
        },
        // 插件自持运行时会话（自己的 ContentRepository 实例）；宿主经 SessionGateway 灌状态。
        host = null,
    )

    private fun compatibility(context: Context, entry: PluginEntry): Pair<Boolean, String?> {
        if (entry.apiVersion != ContentApi.VERSION) {
            return false to "插件 ABI ${entry.apiVersion} 与宿主 ${ContentApi.VERSION} 不匹配"
        }
        if (entry.minHostVersion.isNotBlank()) {
            val appVersion = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
            }.getOrDefault("")
            if (compareVersion(appVersion, entry.minHostVersion) < 0) {
                return false to "需要宿主 ${entry.minHostVersion}，当前 $appVersion"
            }
        }
        return true to null
    }

    private fun compareVersion(left: String, right: String): Int {
        val a = left.split('.', '-').mapNotNull { it.toIntOrNull() }
        val b = right.split('.', '-').mapNotNull { it.toIntOrNull() }
        val size = maxOf(a.size, b.size)
        for (index in 0 until size) {
            val x = a.getOrElse(index) { 0 }
            val y = b.getOrElse(index) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    private fun applyPendingActive() {
        synchronized(pendingLock) {
            val pending = pendingActiveId
            if (pending.isBlank()) return
            if (ContentPluginRegistry.global().setActiveId(pending)) pendingActiveId = ""
        }
    }
}

/**
 * 自动更新只处理“已安装 + 目录版本更高 + 兼容”的插件。
 *
 * 未安装的目录条目交给用户手动安装；已是最新版本的不重复下载；
 * 已下载但尚未到下次启动的版本，其 versionCode 已计入 installedVersionCodes，
 * 因此同一版本不会被反复下载。
 */
internal fun selectInstalledUpdates(
    catalog: List<PluginEntry>,
    installedVersionCodes: Map<String, Long>,
    compatible: (PluginEntry) -> Boolean,
): List<PluginEntry> = catalog.filter { entry ->
    val current = installedVersionCodes[entry.id] ?: return@filter false
    entry.versionCode > current && compatible(entry)
}
