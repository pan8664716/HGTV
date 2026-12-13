// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.shell

/**
 * layout.json 的解析结果模型（docs/壳布局声明协议-JSON方案.md 第四节）。
 *
 * 全部字段不可变；解析期已做宽容降级（坏项丢弃），这里不再持有任何 JSON 结构。
 */
data class LayoutManifestModel(
    val schemaVersion: Int,
    val platform: String,
    /** 主题覆盖（v1 只收 accent，`#RRGGBB`）；空串 = 用壳默认。 */
    val themeAccent: String = "",
    val navigation: List<ManifestNavPage> = emptyList(),
    val home: ManifestHome? = null,
    val detail: ManifestDetail? = null,
    val player: ManifestPlayer? = null,
    val profile: ManifestProfile? = null,
    val settings: ManifestSettings? = null,
)

/** 一个导航页。key 稳定（焦点/进度记忆），`plugin:` 前缀表示插件新挂载页。 */
data class ManifestNavPage(
    val key: String,
    val title: String,
    val icon: String = "",
    val order: Int? = null,
    val visible: Boolean = true,
    /** 空串 = 内建页位置；`nav_tab` / `mine_shortcut` 见 PageDescriptor 常量。 */
    val mount: String = "",
    /** 空集 = 全端可用；否则按 `tv` / `phone_portrait` / `phone_landscape` 过滤。 */
    val forms: Set<String> = emptySet(),
    val visibleWhen: ManifestCondition? = null,
    val tabs: List<ManifestTab> = emptyList(),
    val sections: List<ManifestSection> = emptyList(),
)

/** 导航页内一个 tab；source 缺失的 tab 无法取数，解析期丢弃。 */
data class ManifestTab(
    val key: String,
    val title: String,
    val order: Int? = null,
    val visible: Boolean = true,
    val visibleWhen: ManifestCondition? = null,
    val source: ManifestSource,
)

/** tab 内一个栏目；type 决定渲染形态（rail/grid/banner/chips/filters/paging_list…）。 */
data class ManifestSection(
    val id: String,
    val type: String,
    val title: String = "",
    /** grid 列数；0 = 按端默认。 */
    val columns: Int = 0,
    val source: ManifestSource? = null,
    /** 分页参数名（`page` / `cursor`）；空 = 不分页。 */
    val pagingParam: String = "",
    val pageSize: Int = 0,
    /** auto | manual | none */
    val loadMore: String = "auto",
    /** 该栏目内容缓存 TTL（秒）；0 = 用壳默认。 */
    val cacheTtlSec: Int = 0,
    val visibleWhen: ManifestCondition? = null,
)

/** 栏目数据源绑定。typed 直连 SPI；`plugin` 走 PluginPageProvider.loadPage。 */
data class ManifestSource(
    val type: String,
    /** `plugin` 源的 pageId；typed 源忽略。 */
    val pageId: String = "",
    val params: Map<String, String> = emptyMap(),
)

/** 显隐条件树；求值失败按 true（宁可多显示，不静默吞内容）。 */
sealed interface ManifestCondition {
    data class Capability(val name: String) : ManifestCondition
    data class Setting(val key: String, val equals: String) : ManifestCondition
    data class Mode(val value: String) : ManifestCondition
    data class Form(val value: String) : ManifestCondition
    data class AllOf(val items: List<ManifestCondition>) : ManifestCondition
    data class AnyOf(val items: List<ManifestCondition>) : ManifestCondition
    data class Not(val item: ManifestCondition) : ManifestCondition
}

/** 首页编排：本机三栏顺序 + 插件剧架（可引用 navigation 里的 section 或内联）。 */
data class ManifestHome(
    val localColumns: List<String> = emptyList(),
    val shelves: List<ManifestSection> = emptyList(),
)

/** 详情页模块编排（key 对应 DetailModules 内建键）。 */
data class ManifestDetailModule(val key: String, val visible: Boolean = true, val order: Int? = null)

/** 详情页扩展区块的位置：before_title | after_episodes | bottom。 */
data class ManifestDetail(
    val modules: List<ManifestDetailModule> = emptyList(),
    val extensionsPosition: String = "",
    val extensions: ManifestSource? = null,
)

/** 播放页菜单附加项；actionType/targetId/params 语义同 PageAction。 */
data class ManifestPlayerAction(
    val title: String,
    val actionType: String = "",
    val targetId: String = "",
    val params: Map<String, String> = emptyMap(),
)

data class ManifestPlayer(
    val menuExtras: List<ManifestPlayerAction> = emptyList(),
    /** 信息条附加 chip；targetId 复用为 icon 名。 */
    val infoChips: List<ManifestPlayerAction> = emptyList(),
)

data class ManifestProfileShortcut(val key: String, val title: String, val order: Int? = null)

data class ManifestProfile(val shortcuts: List<ManifestProfileShortcut> = emptyList())

data class ManifestSettingsGroup(val ref: String, val page: String = "", val order: Int? = null)

data class ManifestSettings(val groups: List<ManifestSettingsGroup> = emptyList())
