// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.content

import android.content.Context
import com.hgtv.star.content.api.ContentApi
import com.hgtv.star.content.host.PluginStatus
import com.hgtv.star.core.content.platform.GitHubPluginSources
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** 仓库索引里的一条插件。 */
data class PluginEntry(
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Long,
    val apiVersion: Int,
    val minHostVersion: String,
    val url: String,
    val sha256: String,
    val size: Long,
    val description: String,
)

/**
 * 极简插件仓库客户端。
 *
 * 索引格式与 `plugin.json` 同源：`{ "plugins": [ { id, name, version, ... } ] }`。
 * 只做三件事：拉索引、按 SHA-256 下载校验、交给 `ContentPlatforms.installPlugin`。
 * 签名与回滚由后续版本补；当前先保证“可运营、可更新、可校验”。
 */
object PluginRepository {
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    fun fetch(indexUrl: String): List<PluginEntry> {
        val request = Request.Builder()
            .url(freshUrl(indexUrl))
            .header("Accept", "application/json")
            .get()
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val reason = if (response.code() == 404) {
                    "未找到 Release 或 content-plugins.json（HTTP 404）"
                } else {
                    "仓库返回 HTTP ${response.code()}"
                }
                error(reason)
            }
            val body = response.body()?.string().orEmpty()
            return parseIndex(body)
        }
    }

    fun parseIndex(raw: String): List<PluginEntry> {
        val root = runCatching { JSONObject(raw) }.getOrElse {
            error("插件目录格式不正确（非有效 JSON）")
        }
        val array = root.optJSONArray("plugins") ?: error("插件目录缺少 plugins 列表")
        return (0 until array.length()).mapNotNull { index ->
            val o = array.optJSONObject(index) ?: return@mapNotNull null
            val id = o.optString("id", "").trim()
            val url = o.optString("url", "").trim()
            if (id.isEmpty() || url.isEmpty()) return@mapNotNull null
            PluginEntry(
                id = id,
                name = o.optString("name", id).trim(),
                version = o.optString("version", "1.0.0").trim(),
                versionCode = o.optLong("versionCode", 0L),
                apiVersion = o.optInt("apiVersion", ContentApi.VERSION),
                minHostVersion = o.optString("minHostVersion", "").trim(),
                url = url,
                sha256 = o.optString("sha256", "").trim(),
                size = o.optLong("size", 0L),
                description = o.optString("description", "").trim(),
            )
        }
    }

    /** 安装仓库里的全部条目；返回成功数量。任一条失败会抛错，已成功的保留。 */
    fun installRepository(context: Context, indexUrl: String): Int {
        val entries = fetch(indexUrl)
        require(entries.isNotEmpty()) { "仓库里没有插件" }
        var installed = 0
        entries.forEach { entry ->
            install(context, entry).getOrThrow()
            installed++
        }
        return installed
    }

    /**
     * 下载并校验一个插件包，返回缓存文件；调用方负责在使用后删除。
     *
     * 自动更新只下载落盘、不立即加载，因此把“下载校验”和“安装加载”拆开。
     */
    fun download(context: Context, entry: PluginEntry): Result<File> = runCatching {
        require(entry.apiVersion == ContentApi.VERSION) {
            "插件 ${entry.id} 的 ABI ${entry.apiVersion} 与宿主 ${ContentApi.VERSION} 不匹配"
        }
        val appVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
        require(
            entry.minHostVersion.isBlank() ||
                compareVersion(appVersion, entry.minHostVersion) >= 0
        ) {
            "插件 ${entry.id} 需要宿主 ${entry.minHostVersion}，当前 $appVersion"
        }
        val target = File(
            context.cacheDir,
            "plugin-${safeToken(entry.id)}-${safeToken(entry.version)}-${System.nanoTime()}.zip",
        )
        try {
            val downloadUrl = GitHubPluginSources.accelerateAssetUrl(entry.url)
            val request = Request.Builder().url(downloadUrl).get().build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("下载 ${entry.id} 失败：HTTP ${response.code()}")
                val body = response.body() ?: error("下载 ${entry.id} 失败：空响应")
                body.byteStream().use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            }
            if (entry.size > 0) require(target.length() == entry.size) {
                "插件 ${entry.id} 大小不匹配：${target.length()} != ${entry.size}"
            }
            if (entry.sha256.isNotBlank()) {
                val actual = sha256(target)
                val expected = entry.sha256.removePrefix("sha256:").trim()
                require(actual.equals(expected, ignoreCase = true)) {
                    "插件 ${entry.id} SHA-256 不匹配"
                }
            }
            target
        } catch (problem: Throwable) {
            target.delete()
            throw problem
        }
    }

    fun install(context: Context, entry: PluginEntry): Result<PluginStatus> = runCatching {
        val file = download(context, entry).getOrThrow()
        try {
            ContentPlatforms.installPlugin(context, file).getOrThrow()
        } finally {
            file.delete()
        }
    }

    /** 已安装插件与仓库条目的可更新项。 */
    fun updates(context: Context, indexUrl: String): List<PluginEntry> {
        val installed = ContentPlatforms.pluginStatuses().associateBy { it.id }
        return fetch(indexUrl).filter { entry ->
            val current = installed[entry.id] ?: return@filter true
            compareVersion(entry.version, current.version) > 0
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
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

    private fun freshUrl(url: String): String {
        if (!url.contains("content-plugins.json") || url.contains("ts=")) return url
        val separator = if (url.contains('?')) '&' else '?'
        return "$url${separator}ts=${System.currentTimeMillis()}"
    }

    private fun safeToken(value: String): String =
        value.filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }
            .ifBlank { "plugin" }
            .take(64)
}
