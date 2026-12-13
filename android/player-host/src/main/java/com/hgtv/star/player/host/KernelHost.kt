// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import android.content.Context
import android.os.Environment
import com.hgtv.star.player.api.KernelErrorCode
import com.hgtv.star.player.api.KernelListener
import com.hgtv.star.player.api.PlayerApi
import com.hgtv.star.player.api.PlayerKernel
import com.hgtv.star.player.api.PlayerKernelConfig
import com.hgtv.star.player.api.PlayerKernelDescriptor
import com.hgtv.star.player.api.PlayerKernelFactory
import com.hgtv.star.player.api.PlayerKernelWarmup
import java.io.File
import java.util.zip.ZipFile
import org.json.JSONObject
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 播放内核宿主。
 *
 * 负责三件事，页面不碰：
 * 1. **目录 / 安装**：内置内核 + 本机已安装 + 远端可下载，合并成一份可展示列表；
 * 2. **加载**：内置直接实例化，动态走 `DexClassLoader` + 子优先 classloader；
 * 3. **生命周期**：创建、初始化、失败回退、释放。
 *
 * 页面只通过 [options]、[create]、[installFromUrl] 这几个入口工作；新增一个内核
 * 不需要改这里，只需要提供一个 [PlayerKernelFactory]（内置）或一个 `.hgtvk` 包（动态）。
 */
object KernelHost {
    private const val PREFS = "hgtv-player-kernels"
    private const val KEY_CATALOG_URL = "catalog-url"

    private val lock = Any()
    private val builtIns = LinkedHashMap<String, PlayerKernelFactory>()
    private val builtInDescriptors = LinkedHashMap<String, PlayerKernelDescriptor>()
    /** 本次进程里加载 / 初始化失败的内置 id 覆盖插件；失败后先用回内置代码。 */
    private val failedOverrides = HashSet<String>()
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hgtv-kernel-host").apply { isDaemon = true }
    }

    @Volatile private var appContext: Context? = null
    @Volatile private var store: KernelStore? = null
    @Volatile private var catalog: KernelCatalog = KernelCatalog(1, "", emptyList())
    @Volatile private var catalogUrl: String = ""
    /** 当前阶段是否允许 `.hgtvk` 动态内核参与加载。内置工厂不受这个开关影响。 */
    @Volatile private var dynamicKernelsAllowed: Boolean = true
    @Volatile private var optionsCache: List<KernelOption>? = null
    @Volatile private var bundledInstallFuture: Future<*>? = null

    fun install(
        context: Context,
        factories: List<PlayerKernelFactory>,
        catalogUrl: String = "",
        preferBuiltInOverDynamic: Boolean = false,
        allowDynamicKernels: Boolean = true,
        bundledAssetsDir: String = "",
    ) {
        synchronized(lock) {
            val app = context.applicationContext
            appContext = app
            store = KernelStore(app)
            builtIns.clear()
            builtInDescriptors.clear()
            failedOverrides.clear()
            factories.forEach { registerBuiltInLocked(it) }
            optionsCache = null
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            dynamicKernelsAllowed = allowDynamicKernels
            this.catalogUrl = if (allowDynamicKernels) {
                catalogUrl.ifBlank { prefs.getString(KEY_CATALOG_URL, "").orEmpty() }
            } else {
                ""
            }
            prefs
                .edit()
                .putString(KEY_CATALOG_URL, this.catalogUrl)
                .apply()
            catalog = if (allowDynamicKernels) {
                loadCachedCatalog()
            } else {
                KernelCatalog(1, "", emptyList())
            }
            // Exo / System 默认用编译期代码；当前阶段 allowDynamicKernels=false，
            // 这里只清理已安装的 exo/system 动态覆盖。debug-plugins/kernels 的
            // 自动安装也只在动态内核启用时才会发生。
            bundledInstallFuture = executor.submit {
                val current = store ?: return@submit
                listOf("exo", "system").forEach { id ->
                    val installation = current.installed(id) ?: return@forEach
                    val builtIn = builtInDescriptors[id] ?: return@forEach
                    if (preferBuiltInOverDynamic ||
                        installation.manifest.versionCode <= builtIn.versionCode()
                    ) {
                        current.uninstall(id)
                        DynamicKernelLoader.invalidate(id)
                        synchronized(lock) { optionsCache = null }
                        KernelLog.info("Removed dynamic $id kernel (using built-in local build)")
                    }
                }
                if (bundledAssetsDir.isNotBlank()) {
                    installBundledAssets(
                        context = app,
                        store = current,
                        assetsDir = bundledAssetsDir,
                        preferBuiltInOverDynamic = preferBuiltInOverDynamic,
                    )
                }
            }
        }
    }

    private fun installBundledAssets(
        context: Context,
        store: KernelStore,
        assetsDir: String,
        preferBuiltInOverDynamic: Boolean,
    ) {
        val entries = runCatching { context.assets.list(assetsDir).orEmpty() }
            .getOrDefault(emptyArray())
            .filter { it.endsWith(".hgtvk", ignoreCase = true) }
            .sorted()
        entries.forEach { name ->
            val temp = File(context.cacheDir, "bundled-kernel-${UUID.randomUUID()}.hgtvk")
            try {
                context.assets.open("$assetsDir/$name").use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                }
                val manifest = ZipFile(temp).use { zip ->
                    val entry = zip.getEntry("kernel.json")
                        ?: throw IllegalArgumentException("缺少 kernel.json")
                    val text = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                    KernelManifest.parse(JSONObject(text))
                }
                if (preferBuiltInOverDynamic && builtInDescriptors.containsKey(manifest.id)) {
                    return@forEach
                }
                val builtIn = builtInDescriptors[manifest.id]
                if (!preferBuiltInOverDynamic &&
                    builtIn != null &&
                    manifest.versionCode <= builtIn.versionCode()
                ) {
                    return@forEach
                }
                val actualSha = KernelStore.sha256(temp)
                val existing = store.installed(manifest.id)
                val unchanged = existing != null &&
                    existing.manifest.sha256.equals(actualSha, ignoreCase = true)
                if (!unchanged) {
                    store.install(temp, expectedSha256 = null, expectedSize = 0L)
                    DynamicKernelLoader.invalidate(manifest.id)
                    synchronized(lock) {
                        failedOverrides.remove(manifest.id)
                        optionsCache = null
                    }
                    KernelLog.info("Installed local debug kernel ${manifest.id} ${manifest.versionName} from $name")
                }
            } catch (problem: Throwable) {
                KernelLog.warn("Bundled kernel install failed: $name", problem)
            } finally {
                temp.delete()
            }
        }
    }

    private fun awaitBundledInstall() {
        val future = bundledInstallFuture ?: return
        if (!future.isDone && Thread.currentThread().name != "hgtv-kernel-host") {
            runCatching { future.get() }
        }
        if (bundledInstallFuture === future && future.isDone) {
            bundledInstallFuture = null
        }
    }

    fun registerBuiltIn(factory: PlayerKernelFactory) {
        synchronized(lock) { registerBuiltInLocked(factory) }
    }

    /**
     * 扫描 `Download/HGTV/kernels/` 下的 `.hgtvk` 包，把比已安装版本新的本地包装进来。
     *
     * 这是开发 / 侧载通道：远端目录还没更新时，把新内核推到手机上也能直接验证。
     * 只在后台线程读包、校验、安装；失败不影响启动和已安装版本。
     */
    fun installLocalUpdates() {
        if (!dynamicKernelsAllowed) return
        executor.execute {
            val store = store ?: return@execute
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "HGTV/kernels",
            )
            if (!dir.isDirectory) return@execute
            dir.listFiles { file -> file.isFile && file.name.endsWith(".hgtvk", ignoreCase = true) }
                ?.sortedBy { it.name }
                ?.forEach { file ->
                    runCatching {
                        val manifest = ZipFile(file).use { zip ->
                            val entry = zip.getEntry("kernel.json")
                                ?: throw IllegalArgumentException("缺少 kernel.json")
                            val text = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                            KernelManifest.parse(JSONObject(text))
                        }
                        // 内置 id 只允许被**更高版本**的动态包覆盖；同版本 / 低版本跳过。
                        val builtIn = builtInDescriptors[manifest.id]
                        if (builtIn != null && manifest.versionCode <= builtIn.versionCode()) {
                            return@forEach
                        }
                        val installed = store.installed(manifest.id)
                        if (installed == null || manifest.versionCode > installed.manifest.versionCode) {
                            store.install(file, expectedSha256 = null, expectedSize = 0L)
                            DynamicKernelLoader.invalidate(manifest.id)
                            synchronized(lock) {
                                failedOverrides.remove(manifest.id)
                                optionsCache = null
                            }
                            KernelLog.info(
                                "Installed local kernel ${manifest.id} ${manifest.versionName} from ${file.name}",
                            )
                        }
                    }.onFailure { problem ->
                        KernelLog.warn("Local kernel install failed: ${file.name}", problem)
                    }
                }
        }
    }

    private fun registerBuiltInLocked(factory: PlayerKernelFactory) {
        if (factory.apiVersion() != PlayerApi.VERSION) {
            KernelLog.warn("Skip built-in kernel with api ${factory.apiVersion()}: ${factory.descriptor().id()}")
            return
        }
        val descriptor = try {
            factory.descriptor()
        } catch (problem: Throwable) {
            throw KernelLoadException(
                KernelErrorCode.KERNEL_LOAD_FAILED,
                "内核描述读取失败：${problem.message.orEmpty()}",
                problem,
            )
        }
        builtIns[descriptor.id()] = factory
        builtInDescriptors[descriptor.id()] = descriptor
        optionsCache = null
    }

    fun setCatalogUrl(url: String) {
        catalogUrl = url
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_CATALOG_URL, url)
            ?.apply()
    }

    fun catalogUrl(): String = catalogUrl

    fun hasCatalog(): Boolean = catalog.kernels.isNotEmpty()

    /**
     * 播放选择器只列“本机已安装且兼容”的内核，更新状态完全不参与。
     *
     * 内置 `exo` / `system` 永远算本地已安装，因此即使没有任何动态内核，
     * 选择器也至少有两个兜底项。目录里有更高版本时，旧版本仍然可以正常选择；
     * 是否更新 / 卸载 / 安装只由内核管理页负责。
     */
    fun localOptions(): List<KernelOption> =
        options().filter { it.installed && it.compatible }

    /** 管理页用：本地内核 + 目录里还没安装 / 可更新的条目。 */
    fun manageOptions(): List<KernelOption> = options()

    fun updateCount(): Int = options().count { it.updateAvailable }

    fun hasUpdates(): Boolean = updateCount() > 0

    fun options(): List<KernelOption> {
        optionsCache?.let { return it }
        val store = store ?: return emptyList()
        val installed = runCatching { store.listInstalled() }
            .getOrElse {
                KernelLog.warn("List installed kernels failed", it)
                emptyList()
            }
            .associateBy { it.manifest.id }
        val result = LinkedHashMap<String, KernelOption>()

        builtInDescriptors.forEach { (id, builtInDescriptor) ->
            val dynamic = installed[id]?.takeIf { usableOverride(it, builtInDescriptor) }
            val activeDescriptor = dynamic?.manifest?.toDescriptor(builtIn = false)
                ?: builtInDescriptor
            val catalogEntry = catalog.kernels.firstOrNull { it.id == id }
            val latest = catalogEntry?.takeIf {
                it.versionCode > activeDescriptor.versionCode() &&
                    !it.url.isNullOrBlank() &&
                    KernelCompatibility.evaluate(it).compatible
            }
            result[id] = KernelOption(
                descriptor = activeDescriptor,
                installed = true,
                builtIn = dynamic == null,
                compatible = true,
                incompatibility = null,
                downloadUrl = latest?.url,
                sha256 = latest?.sha256 ?: dynamic?.manifest?.sha256,
                sizeBytes = latest?.sizeBytes ?: dynamic?.manifest?.sizeBytes ?: 0L,
                description = dynamic?.manifest?.description ?: "内置内核",
                updateAvailable = latest != null,
                hasBuiltIn = true,
                canUninstall = dynamic != null,
                canInstall = false,
                installedVersionName = activeDescriptor.versionName().orEmpty(),
                installedVersionCode = activeDescriptor.versionCode(),
                latestVersionName = latest?.versionName ?: activeDescriptor.versionName().orEmpty(),
                latestVersionCode = latest?.versionCode ?: activeDescriptor.versionCode(),
                pluginFailed = synchronized(lock) { failedOverrides.contains(id) },
            )
        }

        installed.values.forEach { installation ->
            val manifest = installation.manifest
            // 内置 id 已在上面合并过；同版本 / 低版本的动态包不生效。
            if (builtInDescriptors.containsKey(manifest.id)) return@forEach
            val compatibility = KernelCompatibility.evaluate(manifest)
            val catalogEntry = catalog.kernels.firstOrNull { it.id == manifest.id }
            val latest = catalogEntry?.takeIf {
                it.versionCode > manifest.versionCode &&
                    !it.url.isNullOrBlank() &&
                    KernelCompatibility.evaluate(it).compatible
            }
            result[manifest.id] = KernelOption(
                descriptor = manifest.toDescriptor(builtIn = false),
                installed = true,
                builtIn = false,
                compatible = compatibility.compatible,
                incompatibility = compatibility.reason,
                downloadUrl = latest?.url,
                sha256 = latest?.sha256 ?: manifest.sha256,
                sizeBytes = latest?.sizeBytes ?: manifest.sizeBytes,
                description = manifest.description,
                updateAvailable = latest != null,
                hasBuiltIn = false,
                canUninstall = true,
                canInstall = false,
                installedVersionName = manifest.versionName,
                installedVersionCode = manifest.versionCode,
                latestVersionName = latest?.versionName ?: manifest.versionName,
                latestVersionCode = latest?.versionCode ?: manifest.versionCode,
            )
        }

        catalog.kernels.forEach { manifest ->
            if (result.containsKey(manifest.id)) return@forEach
            val compatibility = KernelCompatibility.evaluate(manifest)
            result[manifest.id] = KernelOption(
                descriptor = manifest.toDescriptor(builtIn = false),
                installed = false,
                builtIn = false,
                compatible = compatibility.compatible,
                incompatibility = compatibility.reason,
                downloadUrl = manifest.url,
                sha256 = manifest.sha256,
                sizeBytes = manifest.sizeBytes,
                description = manifest.description,
                updateAvailable = false,
                hasBuiltIn = false,
                canUninstall = false,
                canInstall = compatibility.compatible && !manifest.url.isNullOrBlank(),
                installedVersionName = "",
                installedVersionCode = 0L,
                latestVersionName = manifest.versionName,
                latestVersionCode = manifest.versionCode,
            )
        }

        val sorted = result.values
            .filter { dynamicKernelsAllowed || it.hasBuiltIn }
            .sortedWith(
                compareByDescending<KernelOption> { it.builtIn }
                    .thenByDescending { it.installed }
                    .thenByDescending { it.hasBuiltIn }
                    .thenBy { it.label.lowercase() },
            )
        optionsCache = sorted
        return sorted
    }

    fun descriptor(id: String): PlayerKernelDescriptor? =
        options().firstOrNull { it.id == id }?.descriptor

    fun option(id: String): KernelOption? = options().firstOrNull { it.id == id }

    fun isInstalled(id: String): Boolean {
        if (!dynamicKernelsAllowed) {
            return synchronized(lock) { builtIns.containsKey(id) }
        }
        if (synchronized(lock) { builtIns.containsKey(id) }) return true
        return store?.installed(id) != null
    }

    /**
     * 在后台预先完成动态内核 DEX 类加载与本地 .so 载入，消除首播切换插件时的冷启动停顿。
     * 只做安全异步预热，任何失败均静默忽略。
     */
    fun preload(id: String) {
        if (!dynamicKernelsAllowed) return
        if (id.isBlank() || synchronized(lock) { builtIns.containsKey(id) }) return
        val context = appContext ?: return
        executor.execute {
            runCatching {
                awaitBundledInstall()
                val dynamic = store?.installed(id) ?: return@execute
                val loaded = DynamicKernelLoader.load(context, dynamic)
                warmup(context, loaded.factory)
            }
        }
    }

    /**
     * 创建并初始化一个内核。
     *
     * 失败时抛 [KernelLoadException]，调用方（播放器桥）负责回退到内置 ExoPlayer
     * 并把错误交给统一错误页。这里不静默吞掉任何异常。
     */
    fun create(
        id: String,
        config: PlayerKernelConfig,
        listener: KernelListener,
    ): KernelHandle {
        awaitBundledInstall()
        return createNow(id, config, listener)
    }

    /**
     * 异步创建内核：先在内核宿主专用线程等待 bundled 安装，再把真正的工厂创建
     * 投回主线程。回调永远从主线程返回，避免插件内核在非主线程初始化。
     */
    fun createAsync(
        id: String,
        config: PlayerKernelConfig,
        listener: KernelListener,
        callback: (Result<KernelHandle>) -> Unit,
    ) {
        executor.execute {
            val prepared = runCatching {
                awaitBundledInstall()
                prepareNow(id)
            }
            MainThread.post {
                callback(prepared.mapCatching { instantiatePrepared(it, config, listener) })
            }
        }
    }

    private fun createNow(
        id: String,
        config: PlayerKernelConfig,
        listener: KernelListener,
    ): KernelHandle = instantiatePrepared(prepareNow(id), config, listener)

    private data class PreparedKernel(
        val factory: PlayerKernelFactory,
        val loaded: LoadedKernel?,
    )

    /**
     * 在后台线程完成 classloader / 工厂准备与可选 native 预热。
     *
     * 真正必须主线程的 `factory.create` + `initialize` 留给 [instantiatePrepared]。
     */
    private fun prepareNow(id: String): PreparedKernel {
        val context = appContext ?: throw KernelLoadException(
            KernelErrorCode.KERNEL_LOAD_FAILED,
            "KernelHost 尚未初始化",
        )
        val builtIn = synchronized(lock) { builtIns[id] }
        val installation = store?.installed(id)
        val builtInDescriptor = synchronized(lock) { builtInDescriptors[id] }
        if (!dynamicKernelsAllowed && builtIn == null) {
            throw KernelLoadException(
                KernelErrorCode.KERNEL_NOT_INSTALLED,
                "动态播放内核已停用：$id",
            )
        }
        val useDynamicOverride = builtIn != null &&
            installation != null &&
            builtInDescriptor != null &&
            usableOverride(installation, builtInDescriptor)
        if (builtIn != null && !useDynamicOverride) {
            return PreparedKernel(builtIn, null)
        }
        val dynamic = installation ?: throw KernelLoadException(
            KernelErrorCode.KERNEL_NOT_INSTALLED,
            "内核未安装：$id",
        )
        if (builtIn != null && synchronized(lock) { failedOverrides.contains(id) }) {
            return PreparedKernel(builtIn, null)
        }
        return try {
            val loaded = DynamicKernelLoader.load(context, dynamic)
            warmup(context, loaded.factory)
            PreparedKernel(loaded.factory, loaded)
        } catch (problem: Throwable) {
            if (builtIn == null) throw problem
            synchronized(lock) { failedOverrides += id }
            KernelLog.warn("Dynamic override $id failed; falling back to built-in", problem)
            PreparedKernel(builtIn, null)
        }
    }

    private fun instantiatePrepared(
        prepared: PreparedKernel,
        config: PlayerKernelConfig,
        listener: KernelListener,
    ): KernelHandle {
        val context = appContext ?: throw KernelLoadException(
            KernelErrorCode.KERNEL_LOAD_FAILED,
            "KernelHost 尚未初始化",
        )
        return instantiate(context, prepared.factory, prepared.loaded, config, listener)
    }

    private fun warmup(context: Context, factory: PlayerKernelFactory) {
        if (factory is PlayerKernelWarmup) {
            factory.warmup(context)
        }
    }

    /**
     * 内置 id 的动态覆盖是否真的可用：版本必须更高，且 ABI / minSdk 兼容。
     * 不兼容的覆盖直接忽略，播放继续用内置代码，避免“装了个坏插件把 Exo 弄没”。
     */
    private fun usableOverride(
        installation: KernelInstallation,
        builtIn: PlayerKernelDescriptor,
    ): Boolean =
        dynamicKernelsAllowed &&
            installation.manifest.versionCode > builtIn.versionCode() &&
            KernelCompatibility.evaluate(installation.manifest).compatible

    private fun instantiate(
        context: Context,
        factory: PlayerKernelFactory,
        loaded: LoadedKernel?,
        config: PlayerKernelConfig,
        listener: KernelListener,
    ): KernelHandle {
        if (factory.apiVersion() != PlayerApi.VERSION) {
            throw KernelLoadException(
                KernelErrorCode.KERNEL_API_MISMATCH,
                "内核工厂接口版本 ${factory.apiVersion()}，当前应用需要 ${PlayerApi.VERSION}",
            )
        }
        val descriptor = factory.descriptor()
        KernelCompatibility.behaviorProblem(descriptor.behavior())?.let { problem ->
            throw KernelLoadException(KernelErrorCode.KERNEL_INCOMPATIBLE, problem)
        }
        val rawKernel: PlayerKernel = try {
            factory.create(context, config)
        } catch (problem: Throwable) {
            throw KernelLoadException(
                KernelErrorCode.KERNEL_INIT_FAILED,
                "内核创建失败：${problem.message.orEmpty()}",
                problem,
            )
        }
        val kernel = GuardedPlayerKernel(rawKernel, descriptor.id())
        try {
            kernel.initialize(config, listener)
        } catch (problem: Throwable) {
            runCatching { kernel.release() }
            throw KernelLoadException(
                KernelErrorCode.KERNEL_INIT_FAILED,
                "内核初始化失败：${problem.message.orEmpty()}",
                problem,
            )
        }
        KernelLog.info("Kernel created: ${descriptor.id()} ${descriptor.versionName()}")
        return KernelHandle(
            descriptor = descriptor,
            kernel = kernel,
            classLoader = loaded?.classLoader,
        )
    }

    fun refreshCatalog(callback: (Result<List<KernelOption>>) -> Unit) {
        val url = catalogUrl
        if (url.isBlank()) {
            MainThread.post {
                callback(Result.failure(KernelLoadException(
                    KernelErrorCode.KERNEL_CATALOG_FAILED,
                    "未配置内核目录地址",
                )))
            }
            return
        }
        executor.execute {
            val result = runCatching {
                val fetched = KernelCatalogRepository.fetch(url)
                catalog = fetched.catalog
                store?.saveCatalog(fetched.text)
                synchronized(lock) {
                    optionsCache = null
                }
                fetched.catalog
            }
            MainThread.post {
                result.onSuccess { callback(Result.success(options())) }
                    .onFailure { callback(Result.failure(it)) }
            }
        }
    }

    fun installFromUrl(option: KernelOption, callback: (Result<KernelOption>) -> Unit) {
        val url = option.downloadUrl
        if (url.isNullOrBlank()) {
            callback(Result.failure(KernelLoadException(
                KernelErrorCode.KERNEL_DOWNLOAD_FAILED,
                "这个内核没有下载地址",
            )))
            return
        }
        val context = appContext
        val store = store
        if (context == null || store == null) {
            callback(Result.failure(KernelLoadException(
                KernelErrorCode.KERNEL_LOAD_FAILED,
                "KernelHost 尚未初始化",
            )))
            return
        }
        executor.execute {
            val result = runCatching {
                val dir = File(context.cacheDir, "player-kernels")
                dir.mkdirs()
                val artifact = File(dir, "${option.id}-${option.descriptor.versionCode()}.hgtvk")
                KernelDownloader.download(url, artifact, option.sha256, option.sizeBytes)
                val installation = store.install(artifact, option.sha256, option.sizeBytes)
                DynamicKernelLoader.invalidate(installation.manifest.id)
                val builtIn = builtInDescriptors[installation.manifest.id]
                if (builtIn != null &&
                    installation.manifest.versionCode <= builtIn.versionCode()
                ) {
                    store.uninstall(installation.manifest.id)
                    throw KernelLoadException(
                        KernelErrorCode.KERNEL_INSTALL_FAILED,
                        "动态内核版本不高于内置版本：${installation.manifest.id}",
                    )
                }
                synchronized(lock) {
                    failedOverrides.remove(installation.manifest.id)
                    optionsCache = null
                }
                runCatching { artifact.delete() }
                option(id = option.id)
                    ?: throw KernelLoadException(
                        KernelErrorCode.KERNEL_INSTALL_FAILED,
                        "内核安装后未出现在列表中",
                    )
            }
            MainThread.post {
                result.onSuccess { callback(Result.success(it)) }
                    .onFailure { callback(Result.failure(it)) }
            }
        }
    }

    fun installFromFile(file: File, callback: (Result<KernelOption>) -> Unit) {
        val store = store ?: run {
            callback(Result.failure(KernelLoadException(
                KernelErrorCode.KERNEL_LOAD_FAILED,
                "KernelHost 尚未初始化",
            )))
            return
        }
        executor.execute {
            val result = runCatching {
                val installation = store.install(file, null, 0L)
                DynamicKernelLoader.invalidate(installation.manifest.id)
                val builtIn = builtInDescriptors[installation.manifest.id]
                if (builtIn != null &&
                    installation.manifest.versionCode <= builtIn.versionCode()
                ) {
                    store.uninstall(installation.manifest.id)
                    throw KernelLoadException(
                        KernelErrorCode.KERNEL_INSTALL_FAILED,
                        "动态内核版本不高于内置版本：${installation.manifest.id}",
                    )
                }
                synchronized(lock) {
                    failedOverrides.remove(installation.manifest.id)
                    optionsCache = null
                }
                option(installation.manifest.id)
                    ?: throw KernelLoadException(
                        KernelErrorCode.KERNEL_INSTALL_FAILED,
                        "内核安装后未出现在列表中",
                    )
            }
            MainThread.post {
                result.onSuccess { callback(Result.success(it)) }
                    .onFailure { callback(Result.failure(it)) }
            }
        }
    }

    fun uninstall(id: String, callback: (Result<Unit>) -> Unit = {}) {
        val store = store ?: run {
            callback(Result.failure(KernelLoadException(
                KernelErrorCode.KERNEL_LOAD_FAILED,
                "KernelHost 尚未初始化",
            )))
            return
        }
        executor.execute {
            val result = runCatching {
                if (!store.uninstall(id)) {
                    throw if (builtInDescriptors.containsKey(id)) {
                        KernelLoadException(
                            KernelErrorCode.KERNEL_NOT_INSTALLED,
                            "内置内核不可卸载：$id",
                        )
                    } else {
                        KernelLoadException(
                            KernelErrorCode.KERNEL_NOT_INSTALLED,
                            "内核未安装：$id",
                        )
                    }
                }
                DynamicKernelLoader.invalidate(id)
                synchronized(lock) {
                    failedOverrides.remove(id)
                    optionsCache = null
                }
            }
            MainThread.post { callback(result) }
        }
    }

    private fun loadCachedCatalog(): KernelCatalog {
        val text = store?.loadCatalogText() ?: return KernelCatalog(1, "", emptyList())
        return runCatching { KernelCatalog.parse(text) }
            .getOrElse {
                KernelLog.warn("Cached kernel catalog is invalid", it)
                KernelCatalog(1, "", emptyList())
            }
    }
}

/**
 * 一次内核会话。
 *
 * [release] 幂等；动态内核的 classloader 由这里一直持有到释放。
 */
class KernelHandle(
    val descriptor: PlayerKernelDescriptor,
    val kernel: PlayerKernel,
    val classLoader: ClassLoader?,
) {
    private val released = AtomicBoolean(false)

    fun release() {
        if (!released.compareAndSet(false, true)) return
        runCatching { kernel.release() }
            .onFailure { KernelLog.warn("Kernel release failed: ${descriptor.id()}", it) }
    }
}
