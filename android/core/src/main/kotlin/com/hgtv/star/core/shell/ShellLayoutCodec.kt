// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.shell

import org.json.JSONObject

/**
 * 布局覆盖层的落盘格式：
 *
 * ```json
 * {"v":1,"entries":{"search":{"title":"找片","order":0}}}
 * ```
 *
 * 解码对坏数据一律宽容：整段坏 JSON 退回空层，单项坏字段只丢该项。
 * 这样升级 / 降级 / 手工改坏文件都不会让界面起不来。
 */
object ShellLayoutCodec {
    private const val VERSION = 1

    fun encode(layer: ShellLayoutLayer): String {
        val entries = JSONObject()
        layer.entries.toSortedMap().forEach { (key, override) ->
            val item = JSONObject()
            override.title?.let { item.put("title", it) }
            override.order?.let { item.put("order", it) }
            override.visible?.let { item.put("visible", it) }
            if (item.length() > 0) entries.put(key, item)
        }
        return JSONObject().put("v", VERSION).put("entries", entries).toString()
    }

    fun decode(raw: String?): ShellLayoutLayer {
        if (raw.isNullOrBlank()) return ShellLayoutLayer()
        return runCatching {
            val root = JSONObject(raw)
            val entries = root.optJSONObject("entries") ?: return ShellLayoutLayer()
            val parsed = LinkedHashMap<String, ShellEntryOverride>()
            entries.keys().forEach { key ->
                val item = entries.optJSONObject(key) ?: return@forEach
                val title = item.optString("title", "")
                    .trim()
                    .take(ShellLayoutResolver.MAX_TITLE_LENGTH)
                    .takeIf { it.isNotEmpty() }
                val order = if (item.has("order")) {
                    item.optInt("order", -1).takeIf { it >= 0 }
                } else {
                    null
                }
                val visible = if (item.has("visible")) item.optBoolean("visible", true) else null
                if (title != null || order != null || visible != null) {
                    parsed[key] = ShellEntryOverride(title = title, order = order, visible = visible)
                }
            }
            ShellLayoutLayer(parsed)
        }.getOrDefault(ShellLayoutLayer())
    }
}
