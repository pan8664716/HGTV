// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.host

import com.hgtv.star.content.api.ContentApi
import org.json.JSONObject

/**
 * 插件包里的 `plugin.json`。
 *
 * 最小示例：
 * ```json
 * {
 *   "id": "huangguo",
 *   "name": "黄果短剧",
 *   "version": "1.0.0",
 *   "versionCode": 1,
 *   "apiVersion": 1,
 *   "entryClass": "com.example.huangguo.HuangguoPlugin",
 *   "minSdk": 19,
 *   "trusted": false,
 *   "capabilities": ["home", "catalog", "detail", "search", "playback"]
 * }
 * ```
 *
 * `trusted` 只给随应用签名的官方插件使用：允许它复用宿主 `core` 里的协议实现，
 * 从而与页面共享同一个 `ContentRepository`（登录态 / 设备身份 / 播放缓存）。
 * 第三方插件必须保持 `false`，只能依赖 `content-api`。
 */
data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Long,
    val apiVersion: Int,
    val entryClass: String,
    val minSdk: Int,
    val capabilities: Set<String>,
    val description: String,
    val homepage: String,
    val trusted: Boolean,
) {
    companion object {
        private val ID = Regex("[a-z0-9][a-z0-9._-]{0,63}")
        private val VERSION = Regex("[A-Za-z0-9._-]{1,32}")
        private val ENTRY = Regex("[A-Za-z_$][A-Za-z0-9_$.]{0,200}")
        private const val MAX_MANIFEST_BYTES = 64 * 1024

        fun parse(raw: String): PluginManifest {
            require(raw.toByteArray(Charsets.UTF_8).size <= MAX_MANIFEST_BYTES) { "plugin.json 过大" }
            return from(JSONObject(raw))
        }

        fun from(o: JSONObject): PluginManifest {
            val id = o.optString("id", "").trim()
            val name = o.optString("name", "").trim()
            val version = o.optString("version", "1.0.0").trim()
            val entryClass = o.optString("entryClass", "").trim()
            require(ID.matches(id)) { "插件 id 非法: $id" }
            require(name.isNotEmpty()) { "插件 name 不能为空" }
            require(VERSION.matches(version)) { "插件 version 非法: $version" }
            require(ENTRY.matches(entryClass)) { "插件 entryClass 非法: $entryClass" }
            val capabilities = LinkedHashSet<String>()
            val array = o.optJSONArray("capabilities")
            if (array != null) {
                for (index in 0 until array.length()) {
                    val value = array.optString(index, "").trim()
                    if (value.isNotEmpty()) capabilities += value
                }
            }
            return PluginManifest(
                id = id,
                name = name,
                version = version,
                versionCode = o.optLong("versionCode", 0L).coerceAtLeast(0L),
                apiVersion = o.optInt("apiVersion", ContentApi.VERSION),
                entryClass = entryClass,
                minSdk = o.optInt("minSdk", 19),
                capabilities = capabilities,
                description = o.optString("description", "").trim(),
                homepage = o.optString("homepage", "").trim(),
                trusted = o.optBoolean("trusted", false),
            )
        }
    }
}
