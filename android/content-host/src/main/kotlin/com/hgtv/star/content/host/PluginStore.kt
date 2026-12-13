// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.host

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * 插件包目录：`files/content-plugins/<id>/<version>/`。
 *
 * 包格式：
 * ```
 * plugin.json
 * classes.dex
 * lib/<abi>/libname.so      （可选）
 * ```
 * 安装先解到同盘临时目录，校验通过后再原子改名，失败不会留下半个插件。
 */
object PluginStore {
    private const val MAX_ENTRIES = 512
    private const val MAX_ENTRY_BYTES = 32L * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 64L * 1024 * 1024
    private const val MAX_MANIFEST_BYTES = 64 * 1024
    private val SAFE_VERSION = Regex("[A-Za-z0-9._-]{1,32}")

    fun root(context: Context): File = File(context.filesDir, "content-plugins")

    @Synchronized
    fun install(context: Context, packageFile: File): InstalledPlugin {
        require(packageFile.isFile && packageFile.length() in 1..MAX_TOTAL_BYTES) {
            "插件包不存在或超过 64MB"
        }
        val root = root(context).apply { mkdirs() }
        val temp = File(root, ".tmp-${UUID.randomUUID()}")
        try {
            extract(packageFile, temp)
            val manifestFile = File(temp, "plugin.json")
            require(manifestFile.isFile && manifestFile.length() <= MAX_MANIFEST_BYTES) {
                "插件包缺少 plugin.json"
            }
            val parsedManifest = PluginManifest.parse(manifestFile.readText(Charsets.UTF_8))
            // plugin.json 是攻击者可控输入；trusted 只有通过内置公钥验签后才能生效。
            val trusted = ZipFile(packageFile).use { artifact ->
                PluginTrust.resolveTrusted(artifact, parsedManifest.trusted)
            }
            // 官方插件声明 trusted=true 就必须带有效签名；否则会被当成
            // untrusted 加载，随后在 core 类上失败，错误信息反而更难懂。
            require(!parsedManifest.trusted || trusted) {
                "插件声明 trusted=true，但缺少有效的 plugin.sig（官方插件必须签名）"
            }
            val manifest = parsedManifest.copy(trusted = trusted)
            require(File(temp, "classes.dex").isFile) { "插件包缺少 classes.dex" }
            require(SAFE_VERSION.matches(manifest.version)) { "插件 version 非法" }
            val target = File(File(root, manifest.id), manifest.version)
            target.parentFile?.mkdirs()
            // 旧版本先挪到备份再切换；rename 失败时恢复旧目录，避免半升级。
            val backup = File(target.parentFile, "${manifest.version}.backup-${UUID.randomUUID()}")
            val hadBackup = target.exists() && target.renameTo(backup)
            require(temp.renameTo(target)) {
                if (hadBackup) backup.renameTo(target)
                "插件安装落盘失败"
            }
            if (hadBackup) backup.deleteRecursively()
            return InstalledPlugin(manifest, target)
        } finally {
            if (temp.exists()) temp.deleteRecursively()
        }
    }

    /**
     * 把内置 / 本地调试插件包安装到私有目录。
     *
     * 判定规则：
     * * [forceReplace] 为 true（debug 本地加载）：始终优先使用当前包；只有 versionCode 与
     *   `classes.dex` 完全一致时才跳过，并在切换版本时清掉其他残留版本目录；
     * * [forceReplace] 为 false（release 随包）：仓库装了更高 versionCode 时不降级。
     */
    fun installBundled(
        context: Context,
        assetPath: String,
        forceReplace: Boolean = false,
    ): Boolean {
        val temp = File(context.cacheDir, "bundled-${UUID.randomUUID()}.zip")
        return try {
            context.assets.open(assetPath).use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            val manifest = readManifest(temp) ?: return false
            val existing = installed(context).firstOrNull { it.manifest.id == manifest.id }
            if (!forceReplace && existing != null && existing.manifest.versionCode > manifest.versionCode) {
                // 目录下载的新版本高于随包版本：保留，不降级。
                return false
            }
            if (existing != null &&
                existing.manifest.versionCode == manifest.versionCode &&
                existing.dexFile.isFile &&
                runCatching { sameDexWithZip(existing.dexFile, temp) }.getOrDefault(false)
            ) {
                // 同版本且 dex 逐字节一致：跳过。
                return false
            }
            val installedPlugin = install(context, temp)
            if (forceReplace) {
                // Debug 本地构建不递增 versionCode：清掉旧的高版本目录，避免 installed() 选中旧包。
                val idDir = File(root(context), manifest.id)
                idDir.listFiles().orEmpty()
                    .filter { it.isDirectory && it.canonicalFile != installedPlugin.directory.canonicalFile }
                    .forEach { it.deleteRecursively() }
            }
            true
        } finally {
            temp.delete()
        }
    }

    /** 比较已安装 dex 与压缩包里的 `classes.dex` 是否逐字节一致（长度 + SHA-256）。 */
    private fun sameDexWithZip(installed: File, packageZip: File): Boolean {
        ZipFile(packageZip).use { zip ->
            val entry = zip.getEntry("classes.dex") ?: return false
            if (entry.size >= 0L && installed.length() != entry.size) return false
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val da = installed.inputStream().use { input -> digestBytes(input, digest) }
            digest.reset()
            val db = zip.getInputStream(entry).use { input -> digestBytes(input, digest) }
            return da.contentEquals(db)
        }
    }

    private fun digestBytes(input: java.io.InputStream, digest: java.security.MessageDigest): ByteArray {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
        return digest.digest()
    }

    fun readManifest(packageFile: File): PluginManifest? = runCatching {
        ZipFile(packageFile).use { zip ->
            val entry = zip.getEntry("plugin.json") ?: return null
            if (entry.size > MAX_MANIFEST_BYTES) return null
            zip.getInputStream(entry).use { input ->
                PluginManifest.parse(input.readBytes().toString(Charsets.UTF_8))
            }
        }
    }.getOrNull()

    @Synchronized
    fun installed(context: Context): List<InstalledPlugin> {
        val root = root(context)
        if (!root.isDirectory) return emptyList()
        val result = LinkedHashMap<String, InstalledPlugin>()
        root.listFiles().orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .forEach { idDir ->
                idDir.listFiles().orEmpty()
                    .filter { it.isDirectory }
                    .forEach { versionDir ->
                        val manifestFile = File(versionDir, "plugin.json")
                        if (!manifestFile.isFile || manifestFile.length() > MAX_MANIFEST_BYTES) return@forEach
                        val manifest = runCatching {
                            PluginManifest.parse(manifestFile.readText(Charsets.UTF_8))
                        }.getOrNull() ?: return@forEach
                        if (manifest.id != idDir.name) return@forEach
                        if (!File(versionDir, "classes.dex").isFile) return@forEach
                        val current = result[manifest.id]
                        if (current == null || manifest.versionCode >= current.manifest.versionCode) {
                            result[manifest.id] = InstalledPlugin(manifest, versionDir)
                        }
                    }
            }
        return result.values.toList()
    }

    @Synchronized
    fun uninstall(context: Context, id: String): Boolean {
        if (!Regex("[a-z0-9][a-z0-9._-]{0,63}").matches(id)) return false
        return File(root(context), id).deleteRecursively()
    }

    private fun extract(packageFile: File, target: File) {
        target.mkdirs()
        val canonicalRoot = target.canonicalFile
        var entries = 0
        var total = 0L
        ZipInputStream(packageFile.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries++
                require(entries <= MAX_ENTRIES) { "插件包条目过多" }
                val name = entry.name.replace('\\', '/').trimStart('/')
                require(name.isNotEmpty()) { "插件包存在空条目" }
                require(!name.contains("..")) { "插件包路径非法: $name" }
                val output = File(target, name)
                require(output.canonicalPath.startsWith(canonicalRoot.path + File.separator)) {
                    "插件包路径越界: $name"
                }
                if (entry.isDirectory) {
                    output.mkdirs()
                    continue
                }
                output.parentFile?.mkdirs()
                FileOutputStream(output).use { sink ->
                    val buffer = ByteArray(8192)
                    var size = 0L
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        size += read
                        total += read
                        require(size <= MAX_ENTRY_BYTES) { "插件包单文件过大: $name" }
                        require(total <= MAX_TOTAL_BYTES) { "插件包解压后过大" }
                        sink.write(buffer, 0, read)
                    }
                }
            }
        }
        require(entries > 0) { "插件包为空" }
    }
}
