// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import java.io.IOException

/** 分类页里的一个小类；旧路径协议保留，子分类本身由红果插件筛选面板下发。 */
data class CategoryTag(val label: String, val path: String, val themeId: String?)

/** 分类页里的一个大类：大类名 + 接口的 `genre` + 它下面的小类（第一个固定是「全部」）。 */
data class CategoryGroup(val label: String, val path: String, val genre: String, val tags: List<CategoryTag>)

/**
 * 顶部体裁对应的稳定路径映射。子分类、主题 / 设定 / 背景、排序、受众等全部
 * 从插件 `filters(catalogId)` 返回；这里不再维护任何小分类标识。
 */
object CategoryCatalog {
    private fun tags(path: String, vararg entries: Pair<String,String>) =
        listOf(CategoryTag("全部",path,null)) +
            entries.map { (label,themeId) -> CategoryTag(label,"$path/$themeId",themeId) }

    val groups: List<CategoryGroup> = listOf(
        CategoryGroup("漫剧","comic-drama",CategoryGenres.COMIC,tags("comic-drama")),
        CategoryGroup("真人","real-drama",CategoryGenres.REAL,tags("real-drama")),
        CategoryGroup("AI剧","ai-drama",CategoryGenres.AI,tags("ai-drama")),
    )

    /** 默认选中：第一组的「全部」。 */
    val defaultTag: CategoryTag get() = groups.first().tags.first()

    /** 按路径反查小类；找不到返回 null。 */
    fun tagOf(path: String): CategoryTag? =
        groups.firstNotNullOfOrNull { group -> group.tags.firstOrNull { it.path==path } }

    /**
     * 按路径反查小类的**中文名**（「全部」返回 null）。
     */
    fun labelOf(path: String): String? = tagOf(path)?.takeIf { it.themeId!=null }?.label

    /** 按路径反查它属于哪一组（界面从缓存里恢复选择时用）。 */
    fun groupOf(path: String) = groups.firstOrNull { group -> group.tags.any { it.path==path } }

    /**
     * 旧路径或直接 `genre` → [CategorySelection]。分类子分类交给插件 `filters`。
     */
    fun selectionOf(path: String): CategorySelection {
        if (path.isBlank()) return CategorySelection()
        groups.firstOrNull { it.genre == path }?.let {
            return CategorySelection(genre = it.genre)
        }
        val group=groupOf(path) ?: throw IOException("分类暂不可用")
        return CategorySelection(genre=group.genre,theme=tagOf(path)?.themeId)
    }

    /** 当前选择的显示文案，例如「漫剧 · 玄幻」。认不出的路径原样返回。 */
    fun describe(path: String): String {
        val group = groupOf(path) ?: return path
        val tag = group.tags.firstOrNull { it.path==path } ?: return group.label
        return if (tag.themeId==null) "${group.label} · 全部" else "${group.label} · ${tag.label}"
    }
}
