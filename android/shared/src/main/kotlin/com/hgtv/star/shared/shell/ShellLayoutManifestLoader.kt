// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.shell

import org.json.JSONArray
import org.json.JSONObject

/**
 * layout.json → [LayoutManifestModel] 的宽容解析器。
 *
 * 解析纪律（协议文档 §一）：
 * * 整段坏 JSON → null（调用方走 lastGood → 内置布局降级链）；
 * * 单项坏数据 → 只丢该项并记 warning，其余照常渲染；
 * * 结构校验（schemaVersion / platform / navigation 非空）在这里再钉一遍，
 *   不信任宿主安装期校验的时序（两道闸互不依赖）。
 */
object ShellLayoutManifestLoader {
    /** 与 content-host `LayoutManifest.SUPPORTED_SCHEMA_VERSION` 对齐。 */
    const val SUPPORTED_SCHEMA_VERSION = 1

    /** page / tab / section 稳定键约束；`plugin:` 前缀保留给插件新页。 */
    val KEY = Regex("[a-z0-9][a-z0-9:._-]{0,63}")

    data class Result(val model: LayoutManifestModel?, val warnings: List<String>) {
        val ok: Boolean get() = model != null
    }

    fun parse(raw: String?, expectedPlatform: String?): Result {
        if (raw.isNullOrBlank()) return Result(null, emptyList())
        val warnings = mutableListOf<String>()
        val root = try {
            JSONObject(raw)
        } catch (error: Throwable) {
            return Result(null, listOf("layout.json 不是合法 JSON 对象: ${error.message}"))
        }
        val schema = root.optInt("schemaVersion", -1)
        if (schema != SUPPORTED_SCHEMA_VERSION) {
            return Result(null, listOf("schemaVersion 不支持: $schema"))
        }
        val platform = root.optString("platform", "").trim()
        if (platform.isEmpty() || (expectedPlatform != null && platform != expectedPlatform)) {
            return Result(null, listOf("platform 字段缺失或与插件 id 不一致: $platform"))
        }
        val navigation = mutableListOf<ManifestNavPage>()
        val navArray = root.optJSONArray("navigation") ?: JSONArray()
        for (index in 0 until navArray.length()) {
            val item = navArray.optJSONObject(index)
            if (item == null) {
                warnings += "navigation[$index] 不是对象，已丢弃"
                continue
            }
            val page = parseNavPage(item, "navigation[$index]", warnings) ?: continue
            if (navigation.any { it.key == page.key }) {
                warnings += "navigation key 重复: ${page.key}，后者丢弃"
                continue
            }
            navigation += page
        }
        if (navigation.isEmpty()) {
            warnings += "navigation 解析后为空"
            return Result(null, warnings)
        }
        val themeAccent = root.optJSONObject("theme")?.optString("accent", "")?.trim().orEmpty()
        return Result(
            model = LayoutManifestModel(
                schemaVersion = schema,
                platform = platform,
                themeAccent = themeAccent,
                navigation = navigation,
                home = parseHome(root.optJSONObject("home"), warnings),
                detail = parseDetail(root.optJSONObject("detail"), warnings),
                player = parsePlayer(root.optJSONObject("player"), warnings),
                profile = parseProfile(root.optJSONObject("profile"), warnings),
                settings = parseSettings(root.optJSONObject("settings"), warnings),
            ),
            warnings = warnings,
        )
    }

    private fun parseNavPage(item: JSONObject, path: String, warnings: MutableList<String>): ManifestNavPage? {
        val key = item.optString("key", "").trim()
        if (!KEY.matches(key)) {
            warnings += "$path key 非法: \"$key\"，整页丢弃"
            return null
        }
        val tabs = mutableListOf<ManifestTab>()
        val tabArray = item.optJSONArray("tabs") ?: JSONArray()
        val tabKeys = mutableSetOf<String>()
        for (index in 0 until tabArray.length()) {
            val tabItem = tabArray.optJSONObject(index)
            if (tabItem == null) {
                warnings += "$path.tabs[$index] 不是对象，已丢弃"
                continue
            }
            val tab = parseTab(tabItem, "$path.tabs[$index]", warnings) ?: continue
            if (!tabKeys.add(tab.key)) {
                warnings += "$path.tabs key 重复: ${tab.key}，后者丢弃"
                continue
            }
            tabs += tab
        }
        val sections = parseSections(item.optJSONArray("sections"), path, warnings)
        return ManifestNavPage(
            key = key,
            title = item.optString("title", "").trim().ifBlank { key }.take(24),
            icon = item.optString("icon", "").trim(),
            order = item.optIntOrNull("order"),
            visible = item.optBoolean("visible", true),
            mount = item.optString("mount", "").trim(),
            forms = item.optJSONArray("forms").toStringSet(),
            visibleWhen = parseCondition(item.optJSONObject("visibleWhen"), "$path.visibleWhen", warnings),
            tabs = tabs.sortedByOrderOrPosition(),
            sections = sections,
        )
    }

    private fun parseTab(item: JSONObject, path: String, warnings: MutableList<String>): ManifestTab? {
        val key = item.optString("key", "").trim()
        if (!KEY.matches(key)) {
            warnings += "$path key 非法，tab 丢弃"
            return null
        }
        val source = parseSource(item.optJSONObject("source"), "$path.source", warnings)
        if (source == null) {
            warnings += "$path 缺少可用的 source，tab 丢弃"
            return null
        }
        return ManifestTab(
            key = key,
            title = item.optString("title", "").trim().ifBlank { key }.take(24),
            order = item.optIntOrNull("order"),
            visible = item.optBoolean("visible", true),
            visibleWhen = parseCondition(item.optJSONObject("visibleWhen"), "$path.visibleWhen", warnings),
            source = source,
        )
    }

    private fun parseSections(array: JSONArray?, path: String, warnings: MutableList<String>): List<ManifestSection> {
        val sections = mutableListOf<ManifestSection>()
        val source = array ?: JSONArray()
        val ids = mutableSetOf<String>()
        for (index in 0 until source.length()) {
            val item = source.optJSONObject(index)
            if (item == null) {
                warnings += "$path.sections[$index] 不是对象，已丢弃"
                continue
            }
            val id = item.optString("id", "").trim()
            if (!KEY.matches(id)) {
                warnings += "$path.sections[$index] id 非法，栏目丢弃"
                continue
            }
            if (!ids.add(id)) {
                warnings += "$path.sections id 重复: $id，后者丢弃"
                continue
            }
            val type = item.optString("type", "").trim()
            if (type.isEmpty()) {
                warnings += "$path.sections[$id] 缺少 type，栏目丢弃"
                continue
            }
            val paging = item.optJSONObject("paging")
            val cache = item.opt("cache")
            val ttl = when (cache) {
                is JSONObject -> cache.optInt("ttlSec", 0)
                is Number -> cache.toInt()
                else -> 0
            }.coerceIn(0, 86_400)
            sections += ManifestSection(
                id = id,
                type = type,
                title = item.optString("title", "").trim().take(24),
                columns = item.optInt("columns", 0).coerceIn(0, 12),
                source = parseSource(item.optJSONObject("source"), "$path.sections[$id].source", warnings),
                pagingParam = paging?.optString("param", "")?.trim().orEmpty(),
                pageSize = paging?.optInt("pageSize", 0)?.coerceIn(0, 100) ?: 0,
                loadMore = paging?.optString("loadMore", "auto")?.trim()?.takeIf { it.isNotEmpty() } ?: "auto",
                cacheTtlSec = ttl,
                visibleWhen = parseCondition(item.optJSONObject("visibleWhen"), "$path.sections[$id].visibleWhen", warnings),
            )
        }
        return sections
    }

    private fun parseSource(item: JSONObject?, path: String, warnings: MutableList<String>): ManifestSource? {
        if (item == null) return null
        val type = item.optString("type", "").trim()
        if (type.isEmpty()) {
            warnings += "$path 缺少 type"
            return null
        }
        val params = LinkedHashMap<String, String>()
        val paramsJson = item.optJSONObject("params")
        if (paramsJson != null) {
            val keys = paramsJson.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                params[key] = paramsJson.opt(key)?.toString().orEmpty()
            }
        }
        return ManifestSource(type = type, pageId = item.optString("pageId", "").trim(), params = params)
    }

    private fun parseCondition(item: JSONObject?, path: String, warnings: MutableList<String>): ManifestCondition? {
        if (item == null || item.length() == 0) return null
        return try {
            when {
                item.has("allOf") -> ManifestCondition.AllOf(parseConditionList(item.optJSONArray("allOf"), path, warnings))
                item.has("anyOf") -> ManifestCondition.AnyOf(parseConditionList(item.optJSONArray("anyOf"), path, warnings))
                item.has("not") -> parseCondition(item.optJSONObject("not"), path, warnings)
                    ?.let { ManifestCondition.Not(it) }
                item.has("capability") -> ManifestCondition.Capability(item.optString("capability").trim())
                item.has("setting") -> ManifestCondition.Setting(
                    key = item.optString("setting").trim(),
                    equals = normalizeValue(item.opt("equals")),
                )
                item.has("mode") -> ManifestCondition.Mode(item.optString("mode").trim())
                item.has("form") -> ManifestCondition.Form(item.optString("form").trim())
                else -> {
                    warnings += "$path 条件字段无法识别，按可见处理"
                    null
                }
            }
        } catch (error: Throwable) {
            warnings += "$path 条件解析失败按可见处理: ${error.message}"
            null
        }
    }

    private fun parseConditionList(array: JSONArray?, path: String, warnings: MutableList<String>): List<ManifestCondition> {
        val list = mutableListOf<ManifestCondition>()
        val source = array ?: JSONArray()
        for (index in 0 until source.length()) {
            parseCondition(source.optJSONObject(index), "$path[$index]", warnings)?.let { list += it }
        }
        return list
    }

    private fun parseHome(item: JSONObject?, warnings: MutableList<String>): ManifestHome? {
        if (item == null) return null
        return ManifestHome(
            localColumns = item.optJSONArray("localColumns").toStringList(),
            shelves = parseSections(item.optJSONArray("shelves"), "home", warnings),
        )
    }

    private fun parseDetail(item: JSONObject?, warnings: MutableList<String>): ManifestDetail? {
        if (item == null) return null
        val modules = mutableListOf<ManifestDetailModule>()
        val moduleArray = item.optJSONArray("modules") ?: JSONArray()
        for (index in 0 until moduleArray.length()) {
            val module = moduleArray.optJSONObject(index) ?: continue
            val key = module.optString("key", "").trim()
            if (key.isNotEmpty()) {
                modules += ManifestDetailModule(key, module.optBoolean("visible", true), module.optIntOrNull("order"))
            }
        }
        val extensions = item.optJSONObject("extensions")
        return ManifestDetail(
            modules = modules,
            extensionsPosition = extensions?.optString("position", "")?.trim().orEmpty(),
            extensions = extensions?.let { parseSource(it.optJSONObject("source"), "detail.extensions.source", warnings) },
        )
    }

    private fun parsePlayer(item: JSONObject?, warnings: MutableList<String>): ManifestPlayer? {
        if (item == null) return null
        fun actions(key: String): List<ManifestPlayerAction> {
            val array = item.optJSONArray(key) ?: JSONArray()
            val result = mutableListOf<ManifestPlayerAction>()
            for (index in 0 until array.length()) {
                val action = array.optJSONObject(index) ?: continue
                val title = action.optString("title", "").trim()
                if (title.isEmpty()) continue
                result += ManifestPlayerAction(
                    title = title.take(24),
                    actionType = action.optString("action", "").trim().ifBlank {
                        action.optString("actionType", "").trim()
                    },
                    targetId = action.optString("targetId", "").trim(),
                    params = action.optJSONObject("params").toParamsMap(),
                )
            }
            return result
        }
        return ManifestPlayer(menuExtras = actions("menuExtras"), infoChips = actions("infoChips"))
    }

    private fun parseProfile(item: JSONObject?, warnings: MutableList<String>): ManifestProfile? {
        if (item == null) return null
        val shortcuts = mutableListOf<ManifestProfileShortcut>()
        val array = item.optJSONArray("shortcuts") ?: JSONArray()
        for (index in 0 until array.length()) {
            val entry = array.optJSONObject(index) ?: continue
            val key = entry.optString("key", "").trim()
            if (key.isNotEmpty()) {
                shortcuts += ManifestProfileShortcut(key, entry.optString("title", "").trim().take(24), entry.optIntOrNull("order"))
            }
        }
        return ManifestProfile(shortcuts)
    }

    private fun parseSettings(item: JSONObject?, warnings: MutableList<String>): ManifestSettings? {
        if (item == null) return null
        val groups = mutableListOf<ManifestSettingsGroup>()
        val array = item.optJSONArray("groups") ?: JSONArray()
        for (index in 0 until array.length()) {
            val entry = array.optJSONObject(index) ?: continue
            val ref = entry.optString("ref", "").trim()
            if (ref.isNotEmpty()) {
                groups += ManifestSettingsGroup(ref, entry.optString("page", "").trim(), entry.optIntOrNull("order"))
            }
        }
        return ManifestSettings(groups)
    }

    /** JSON 值 → 规范化字符串（条件比较用）：Boolean → true/false，其余 toString。 */
    private fun normalizeValue(value: Any?): String = when (value) {
        null -> ""
        is Boolean -> value.toString()
        else -> value.toString()
    }

    /** 按 order 稳定排序：order 缺省时保持原位置下标。 */
    private fun <T> List<T>.sortedByOrderOrPosition(orderOf: (T) -> Int?): List<T> =
        withIndex().sortedWith(compareBy({ orderOf(it.value) ?: it.index }, { it.index })).map { it.value }

    private fun List<ManifestTab>.sortedByOrderOrPosition(): List<ManifestTab> =
        sortedByOrderOrPosition { it.order }

    private fun JSONObject.optIntOrNull(key: String): Int? =
        if (has(key) && !isNull(key)) optInt(key, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE } else null

    private fun JSONArray?.toStringSet(): Set<String> {
        val out = mutableSetOf<String>()
        val array = this ?: return out
        for (index in 0 until array.length()) out += array.optString(index, "").trim()
        out -= ""
        return out
    }

    private fun JSONArray?.toStringList(): List<String> {
        val out = mutableListOf<String>()
        val array = this ?: return out
        for (index in 0 until array.length()) {
            val value = array.optString(index, "").trim()
            if (value.isNotEmpty()) out += value
        }
        return out
    }

    private fun JSONObject?.toParamsMap(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val json = this ?: return out
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            out[key] = json.opt(key)?.toString().orEmpty()
        }
        return out
    }
}
