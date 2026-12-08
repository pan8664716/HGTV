// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import android.content.Context
import com.hgtv.star.player.api.KernelErrorCode
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * 已安装内核的磁盘布局：
 *
 * ```
 * files/player-kernels/
 *   catalog.json                       // 最近一次成功拉取的目录
 *   <id>/
 *     active                           // 当前版本目录名
 *     <versionCode>/
 *       kernel.json                    // 安装时从包内复制
 *       kernel.hgtvk                   // 原始 zip，DexClassLoader 直接从这里读 classes.dex
 *       lib/<abi>/xxx.so               // 只解压当前设备主 ABI
 *       assets/...
 * ```
 *
 * 安装是“临时目录 → 校验 → 原子改名 → 写 active”的顺序；中途失败不会破坏旧版本。
 */
class KernelStore(private val context: Context) {
    val root: File = File(context.filesDir, "player-kernels")
    val catalogFile: File = File(root, "catalog.json")

    fun listInstalled(): List<KernelInstallation> {
        if (!root.isDirectory) return emptyList()
        val result = ArrayList<KernelInstallation>()
        root.listFiles()?.forEach { idDir ->
            if (!idDir.isDirectory) return@forEach
            val activeName = runCatching { File(idDir, "active").readText().trim() }
                .getOrNull()
                ?.takeIf { it.matches(Regex("\\d+")) }
            val versionDir = activeName?.takeIf { it.isNotEmpty() }?.let { File(idDir, it) }
                ?: idDir.listFiles()
                    ?.filter { it.isDirectory }
                    ?.maxByOrNull { it.name.toLongOrNull() ?: 0L }
                ?: return@forEach
            val manifestFile = File(versionDir, "kernel.json")
            val artifact = File(versionDir, "kernel.hgtvk")
            if (!manifestFile.isFile || !artifact.isFile) return@forEach
            val manifest = runCatching {
                KernelManifest.parse(JSONObject(manifestFile.readText()))
            }.getOrNull() ?: return@forEach
            result += KernelInstallation(
                manifest = manifest,
                directory = versionDir,
                artifact = artifact,
                installedAt = versionDir.lastModified(),
            )
        }
        return result.sortedBy { it.manifest.name }
    }

    fun installed(id: String): KernelInstallation? = listInstalled().firstOrNull { it.manifest.id == id }

    fun install(
        artifact: File,
        expectedSha256: String?,
        expectedSize: Long,
    ): KernelInstallation {
        require(artifact.isFile) { "内核包不存在：${artifact.absolutePath}" }
        if (expectedSize > 0L) {
            require(artifact.length() == expectedSize) {
                "内核包大小不符：期望 $expectedSize，实际 ${artifact.length()}"
            }
        }
        val actualSha = sha256(artifact)
        if (!expectedSha256.isNullOrBlank()) {
            require(actualSha.equals(expectedSha256, ignoreCase = true)) {
                "内核包校验失败：期望 $expectedSha256，实际 $actualSha"
            }
        }

        val zip = ZipFile(artifact)
        try {
            val manifestEntry = zip.getEntry("kernel.json")
                ?: throw IllegalArgumentException("内核包缺少 kernel.json")
            val manifest = KernelManifest.parse(JSONObject(zip.readText(manifestEntry, 256 * 1024)))
            val compatibility = KernelCompatibility.evaluate(manifest)
            if (!compatibility.compatible) {
                throw IllegalArgumentException(compatibility.reason ?: "内核与当前设备不兼容")
            }
            if (manifest.entryClass.isBlank()) {
                throw IllegalArgumentException("内核包缺少 entryClass")
            }
            val dexEntry = zip.getEntry("classes.dex")
                ?: throw IllegalArgumentException("内核包缺少 classes.dex")
            if (dexEntry.size <= 0L) throw IllegalArgumentException("classes.dex 为空")
            if (dexEntry.size > 64L * 1024L * 1024L) {
                throw IllegalArgumentException("classes.dex 超过 64MB")
            }

            root.mkdirs()
            val idDir = File(root, manifest.id).apply { mkdirs() }
            val versionName = manifest.versionCode.toString()
            val temp = File(idDir, "$versionName.tmp")
            val target = File(idDir, versionName)
            deleteRecursively(temp)
            temp.mkdirs()

            val installedManifest = manifest.copy(
                sha256 = actualSha,
                sizeBytes = artifact.length(),
                url = null,
            )
            try {
                extract(zip, temp, manifest)
                File(temp, "kernel.json").writeText(installedManifest.toJson().toString())
                val copied = File(temp, "kernel.hgtvk")
                artifact.inputStream().use { input ->
                    FileOutputStream(copied).use { output -> input.copyTo(output) }
                }
                if (!copied.isFile || copied.length() != artifact.length()) {
                    throw IllegalStateException("内核包复制不完整")
                }
                // 先把旧版本挪到备份，再原子切换；rename 失败时恢复旧版本，
                // 避免出现“新包没装上、旧包已经被删”的半升级状态。
                val backup = File(idDir, "$versionName.backup-${UUID.randomUUID()}")
                val hadBackup = target.exists() && target.renameTo(backup)
                if (!temp.renameTo(target)) {
                    if (hadBackup) backup.renameTo(target)
                    throw IllegalStateException("内核目录落盘失败")
                }
                if (hadBackup) deleteRecursively(backup)
            } catch (problem: Throwable) {
                deleteRecursively(temp)
                throw problem
            }

            File(idDir, "active").writeText(versionName)
            // 只保留当前版本，避免旧版本 dex / so 长期占空间。
            idDir.listFiles()?.forEach { child ->
                if (child.isDirectory && child.name != versionName) deleteRecursively(child)
            }
            val installed = KernelInstallation(
                manifest = installedManifest,
                directory = target,
                artifact = File(target, "kernel.hgtvk"),
                installedAt = System.currentTimeMillis(),
            )
            KernelLog.info("Installed kernel ${manifest.id} ${manifest.versionName} (${artifact.length()} bytes)")
            return installed
        } finally {
            runCatching { zip.close() }
        }
    }

    fun uninstall(id: String): Boolean {
        val dir = File(root, id)
        if (!dir.exists()) return false
        return deleteRecursively(dir)
    }

    fun saveCatalog(text: String) {
        root.mkdirs()
        val temp = File(root, "catalog.json.tmp")
        temp.writeText(text)
        val target = catalogFile
        deleteRecursively(target)
        if (!temp.renameTo(target)) {
            target.writeText(text)
            deleteRecursively(temp)
        }
    }

    fun loadCatalogText(): String? =
        runCatching { catalogFile.takeIf { it.isFile }?.readText() }.getOrNull()

    private fun extract(zip: ZipFile, target: File, manifest: KernelManifest) {
        val primaryAbi = KernelCompatibility.primaryAbi()
        val entries = zip.entries()
        var extractedBytes = 0L
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.isDirectory) continue
            val name = entry.name
            if (name == "kernel.json" || name == "classes.dex") continue
            if (name.startsWith("lib/")) {
                val abi = name.removePrefix("lib/").substringBefore('/')
                if (manifest.abis.isNotEmpty() && abi !in manifest.abis) continue
                if (primaryAbi.isNotEmpty() && abi != primaryAbi) continue
            }
            if (entry.size > 64L * 1024L * 1024L) {
                throw IllegalArgumentException("内核包条目过大：$name")
            }
            extractedBytes += entry.size.coerceAtLeast(0L)
            if (extractedBytes > 256L * 1024L * 1024L) {
                throw IllegalArgumentException("内核包解压后超过 256MB")
            }
            val out = File(target, name)
            if (!out.canonicalPath.startsWith(target.canonicalPath + File.separator)) {
                throw IllegalArgumentException("内核包路径非法：$name")
            }
            out.parentFile?.mkdirs()
            zip.getInputStream(entry).use { input ->
                FileOutputStream(out).use { output -> input.copyTo(output) }
            }
        }
        // classes.dex 留在 zip 里给 DexClassLoader；这里只确认它存在。
    }

    private fun ZipFile.readText(entry: ZipEntry, limit: Int): String {
        val size = entry.size
        if (size > limit) throw IllegalArgumentException("kernel.json 过大")
        return getInputStream(entry).use { input ->
            val bytes = input.readBytes()
            if (bytes.size > limit) throw IllegalArgumentException("kernel.json 过大")
            String(bytes, Charsets.UTF_8)
        }
    }

    private fun deleteRecursively(file: File): Boolean {
        if (!file.exists()) return true
        if (file.isDirectory) {
            file.listFiles()?.forEach { child -> deleteRecursively(child) }
        }
        return file.delete()
    }

    companion object {
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }

        fun errorCode(problem: Throwable): String = when (problem) {
            is SecurityException -> KernelErrorCode.KERNEL_CHECKSUM_FAILED
            is java.util.zip.ZipException -> KernelErrorCode.KERNEL_INSTALL_FAILED
            else -> KernelErrorCode.KERNEL_INSTALL_FAILED
        }
    }
}
