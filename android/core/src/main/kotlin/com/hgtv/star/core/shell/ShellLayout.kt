// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.shell

import com.hgtv.star.core.HomeLayout

/** 壳应用的三套形态。配置按形态解析，当前 UI 编辑的是三端共用的全局层。 */
enum class ShellForm { TV, PHONE_PORTRAIT, PHONE_LANDSCAPE }

/** 配置作用于哪一组入口：页面入口，或首页栏目。 */
enum class ShellSection { PAGE, HOME_COLUMN }

/**
 * 一个可配置入口的出厂定义。
 *
 * [locked] 只约束显隐：锁定项始终显示（例如「设置」是唯一回到设置页的入口，
 * 手机的「我的」是设置页入口）。名称与顺序仍可调整。
 */
data class ShellEntry(val key: String, val title: String, val locked: Boolean = false)

/** 用户对某一项覆盖的字段；空值表示沿用下一层。 */
data class ShellEntryOverride(
    val title: String? = null,
    val order: Int? = null,
    /** 详情页模块这类「没有顺序」的开关用它；页面 / 栏目显隐仍由书库负责。 */
    val visible: Boolean? = null,
)

/** 一层配置。三层按「插件声明 → 全局 → 形态」的顺序叠加，后者覆盖前者。 */
data class ShellLayoutLayer(val entries: Map<String, ShellEntryOverride> = emptyMap()) {
    fun isEmpty(): Boolean = entries.isEmpty()
}

/** 解析后的最终布局；列表顺序就是界面渲染顺序。 */
data class ShellLayout(val pages: List<ShellEntry>, val homeColumns: List<ShellEntry>)

/**
 * 出厂布局。
 *
 * TV 的「推荐」不是导航栏里的普通入口（它是品牌左侧的独立图标），因此不在
 * [pages] 里；它的显隐继续由书库的 `hiddenNav` 控制。
 */
object ShellLayouts {
    private val TV_PAGES = listOf(
        ShellEntry("search", "搜索"),
        ShellEntry("category", "分类"),
        ShellEntry("rank", "榜单"),
        ShellEntry("settings", "设置", locked = true),
        ShellEntry("profile", "我的"),
    )

    private val PHONE_PAGES = listOf(
        ShellEntry("recommend", "推荐"),
        ShellEntry("category", "分类"),
        ShellEntry("rank", "榜单"),
        ShellEntry("mine", "我的", locked = true),
    )

    fun pages(form: ShellForm): List<ShellEntry> = when (form) {
        ShellForm.TV -> TV_PAGES
        ShellForm.PHONE_PORTRAIT, ShellForm.PHONE_LANDSCAPE -> PHONE_PAGES
    }

    /** 首页栏目沿用 [HomeLayout.columns]：栏目的存在性与顺序仍只有一个出厂来源。 */
    fun homeColumns(): List<ShellEntry> =
        HomeLayout.columns.map { ShellEntry(it.key, it.title) }

    fun base(form: ShellForm): ShellLayout = ShellLayout(pages(form), homeColumns())

    fun baseTitle(form: ShellForm, key: String): String? =
        (pages(form) + homeColumns()).firstOrNull { it.key == key }?.title

    fun locked(form: ShellForm, key: String): Boolean =
        pages(form).firstOrNull { it.key == key }?.locked == true
}

/**
 * 纯函数解析器：按层叠加名称与顺序，未知 key 直接忽略。
 *
 * 顺序规则：
 * 1. 每项默认取它在出厂列表里的下标；
 * 2. 任一层给了 `order` 就覆盖；
 * 3. 按 order 升序排列，order 相同按出厂下标稳定排序。
 *
 * 名称会去掉首尾空白并截到 [MAX_TITLE_LENGTH]；空名称视为未覆盖。
 */
object ShellLayoutResolver {
    const val MAX_TITLE_LENGTH = 12
    private const val MAX_ORDER = 999

    fun resolve(base: List<ShellEntry>, vararg layers: ShellLayoutLayer): List<ShellEntry> {
        if (base.isEmpty()) return base
        val baseIndex = base.mapIndexed { index, entry -> entry.key to index }.toMap()
        val titles = base.associate { it.key to it.title }.toMutableMap()
        val orders = baseIndex.mapValues { it.value }.toMutableMap()
        layers.forEach { layer ->
            layer.entries.forEach { (key, override) ->
                if (key !in baseIndex) return@forEach
                override.title
                    ?.trim()
                    ?.take(MAX_TITLE_LENGTH)
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { titles[key] = it }
                override.order
                    ?.coerceIn(0, MAX_ORDER)
                    ?.let { orders[key] = it }
            }
        }
        return base
            .map { it.copy(title = titles[it.key] ?: it.title) }
            .sortedWith(
                compareBy(
                    { orders[it.key] ?: Int.MAX_VALUE },
                    { baseIndex[it.key] ?: Int.MAX_VALUE },
                )
            )
    }
}
