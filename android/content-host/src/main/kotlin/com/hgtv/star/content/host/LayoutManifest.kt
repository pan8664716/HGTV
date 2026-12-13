// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.host

import org.json.JSONObject

/**
 * 插件包内 `layout.json` 的安装期 / 读取期校验。

 * 规则（见 docs/壳布局声明协议-JSON方案.md 第八节）：
 * * ≤ 256KB、UTF-8、可解析的 JSON 对象；
 * * `schemaVersion` 必须是宿主支持的版本（当前 1）；
 * * `platform` 必须与 plugin.json 的 id 一致；
 * * 校验失败返回 null + 原因（调用方写日志），插件内容功能不受影响。
 */
object LayoutManifest {
    const val SUPPORTED_SCHEMA_VERSION = 1
    const val MAX_BYTES = 256 * 1024
    const val DEFAULT_FILE_NAME = "layout.json"
    const val MAX_DEPTH = 12

    /** 校验结果；[raw] 原样透传给壳侧解析器。 */
    data class Valid(val raw: String, val schemaVersion: Int)

    /**
     * 校验一份 layout.json 原文。
     *
     * @param platformId plugin.json 里的 id，用于比对 `platform` 字段。
     * @return 校验通过返回 [Valid]；不通过返回 null，并把原因写进 [errorOut]。
     */
    fun validate(raw: String?, platformId: String, errorOut: StringBuilder? = null): Valid? {
        if (raw.isNullOrEmpty()) {
            errorOut?.append("layout.json 为空")
            return null
        }
        val bytes = raw.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) {
            errorOut?.append("layout.json 过大: ${bytes.size}B > $MAX_BYTES")
            return null
        }
        val root = try {
            JSONObject(raw)
        } catch (error: Throwable) {
            errorOut?.append("layout.json 不是合法 JSON 对象: ${error.message}")
            return null
        }
        if (depth(root) > MAX_DEPTH) {
            errorOut?.append("layout.json 嵌套超过 $MAX_DEPTH 层")
            return null
        }
        val schema = root.optInt("schemaVersion", -1)
        if (schema != SUPPORTED_SCHEMA_VERSION) {
            errorOut?.append("layout.json schemaVersion 不支持: $schema（宿主支持 $SUPPORTED_SCHEMA_VERSION）")
            return null
        }
        val platform = root.optString("platform", "").trim()
        if (platform != platformId) {
            errorOut?.append("layout.json platform=$platform 与插件 id=$platformId 不一致")
            return null
        }
        val navigation = root.optJSONArray("navigation")
        if (navigation == null || navigation.length() == 0) {
            errorOut?.append("layout.json navigation 缺失或为空")
            return null
        }
        return Valid(raw, schema)
    }

    /** 从插件版本目录读取并校验 layout.json；缺失或非法返回 null（[errorOut] 带原因）。 */
    fun readFromPluginDir(pluginDir: java.io.File, platformId: String, errorOut: StringBuilder? = null): String? {
        val file = java.io.File(pluginDir, DEFAULT_FILE_NAME)
        if (!file.isFile) {
            errorOut?.append("插件包未包含 $DEFAULT_FILE_NAME")
            return null
        }
        val raw = try {
            file.readText(Charsets.UTF_8)
        } catch (error: Throwable) {
            errorOut?.append("layout.json 读取失败: ${error.message}")
            return null
        }
        return validate(raw, platformId, errorOut)?.raw
    }

    /** org.json 不暴露深度；这里手工递归计数。 */
    private fun depth(value: Any?, current: Int = 1): Int {
        if (current > MAX_DEPTH + 1) return current
        var deepest = current
        when (value) {
            is JSONObject -> {
                val keys = value.keys()
                while (keys.hasNext()) {
                    deepest = maxOf(deepest, depth(value.opt(keys.next()), current + 1))
                }
            }
            is org.json.JSONArray -> {
                for (index in 0 until value.length()) {
                    deepest = maxOf(deepest, depth(value.opt(index), current + 1))
                }
            }
        }
        return deepest
    }
}
