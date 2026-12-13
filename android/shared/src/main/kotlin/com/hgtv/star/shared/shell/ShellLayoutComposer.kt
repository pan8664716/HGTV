// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.shell

import com.hgtv.star.core.shell.ShellEntryOverride
import com.hgtv.star.core.shell.ShellForm
import com.hgtv.star.core.shell.ShellLayoutLayer
import com.hgtv.star.core.shell.ShellLayoutResolver
import com.hgtv.star.core.shell.ShellLayouts

/**
 * 条件求值的运行时取值来源；壳侧按当前平台能力 / 平台设置 / 聚合模式 / 表单实现。
 * 任何取值失败都按「可见」处理（协议文档 §七 第 5 条：宁可多显示，不静默吞内容）。
 */
interface ShellConditionContext {
    /** 平台是否声明了该能力（PlatformCapabilities 标签）。 */
    fun capability(name: String): Boolean

    /** 平台设置项当前值（规范化字符串，Boolean → "true"/"false"）；未知返回 null。 */
    fun setting(key: String): String?

    /** 来源聚合模式："single" | "all"。 */
    fun mode(): String

    /** 当前形态："tv" | "phone_portrait" | "phone_landscape"。 */
    fun form(): String
}

/**
 * 编排产物：导航树（页面→tab→栏目）。
 *
 * [ComposedPage.visible] 的所有权：
 * * manifest 路径（有清单）：composer 拥有显隐（manifest.visible × 条件 × 用户覆盖）；
 * * 内置路径（无清单）：composer 不拥有显隐——内建页显隐仍由书库 hiddenNav 负责（现状不变）。
 */
data class ComposedShell(
    val pages: List<ComposedPage>,
    /** 主题覆盖；空串 = 壳默认。 */
    val themeAccent: String = "",
)

data class ComposedPage(
    val key: String,
    val title: String,
    val icon: String = "",
    val visible: Boolean,
    /** 空 = 页面直接渲染 sections（无 tab 结构）。 */
    val tabs: List<ComposedTab> = emptyList(),
    val sections: List<ComposedSection> = emptyList(),
    val builtIn: Boolean,
) {
    val isPluginPage: Boolean get() = key.startsWith("plugin:")
}

data class ComposedTab(
    val key: String,
    val title: String,
    val source: ManifestSource,
)

data class ComposedSection(
    val id: String,
    val type: String,
    val title: String,
    val columns: Int,
    val source: ManifestSource?,
    val pagingParam: String,
    val pageSize: Int,
    val loadMore: String,
    val cacheTtlSec: Int,
)

/**
 * 布局编排：manifest（插件声明层）× 用户覆盖层（全局 + 形态）× 条件求值 → 导航树。
 *
 * 合并语义（协议文档 §七，全部有单测钉住）：
 * 1. manifest 存在 → 页面集合由清单定义；不存在 → 内置出厂布局（无混搭中间态）；
 * 2. 用户覆盖（title/order/visible）按层叠加，晚层赢，优先级高于清单；
 * 3. 锁定项（设置 / 我的入口）的 visible=false 无效，title/order 仍生效；
 * 4. 条件求值失败按可见处理；
 * 5. order 语义与 ShellLayoutResolver 对齐：清单缺省 order = 数组下标，显式覆盖可插位。
 */
object ShellLayoutComposer {

    fun compose(
        manifest: LayoutManifestModel?,
        form: ShellForm,
        userLayers: List<ShellLayoutLayer>,
        context: ShellConditionContext,
    ): ComposedShell {
        if (manifest == null) {
            return ComposedShell(pages = builtInPages(form, userLayers))
        }
        val overrides = mergedOverrides(userLayers)
        val formValue = form.manifestValue()
        val pages = mutableListOf<ComposedPage>()
        manifest.navigation.forEachIndexed { index, page ->
            if (page.forms.isNotEmpty() && formValue !in page.forms) return@forEachIndexed
            val override = overrides[page.key] ?: ShellEntryOverride()
            val locked = isLocked(page.key, form)
            val visible = when {
                locked -> true
                override.visible != null -> override.visible == true
                else -> page.visible && evaluate(page.visibleWhen, context)
            }
            pages += ComposedPage(
                key = page.key,
                title = override.title ?: page.title,
                icon = page.icon,
                visible = visible,
                tabs = page.tabs
                    .filter { it.visible && evaluate(it.visibleWhen, context) }
                    .map { ComposedTab(it.key, it.title, it.source) },
                sections = page.sections
                    .filter { evaluate(it.visibleWhen, context) }
                    .map { it.toComposed() },
                builtIn = isBuiltInKey(page.key, form),
            )
        }
        // order：用户覆盖 > 清单声明 > 数组下标；同值按下标稳定排序。
        val ordered = pages.withIndex()
            .sortedWith(
                compareBy(
                    { overrides[pages[it.index].key]?.order ?: manifest.navigation[manifestIndex(manifest, it.value.key)].order ?: it.index },
                    { it.index },
                )
            )
            .map { it.value }
        return ComposedShell(pages = ordered, themeAccent = manifest.themeAccent)
    }

    private fun manifestIndex(manifest: LayoutManifestModel, key: String): Int =
        manifest.navigation.indexOfFirst { it.key == key }.takeIf { it >= 0 } ?: -1

    /** 内置路径：标题 / 顺序沿用现有 Resolver 语义；显隐不在这里拥有（hiddenNav 负责）。 */
    private fun builtInPages(form: ShellForm, userLayers: List<ShellLayoutLayer>): List<ComposedPage> {
        val resolved = ShellLayoutResolver.resolve(ShellLayouts.pages(form), *userLayers.toTypedArray())
        return resolved.map { entry ->
            ComposedPage(key = entry.key, title = entry.title, visible = true, builtIn = true)
        }
    }

    /** 层内覆盖叠加：晚层赢；空覆盖不计。 */
    private fun mergedOverrides(layers: List<ShellLayoutLayer>): Map<String, ShellEntryOverride> {
        val out = LinkedHashMap<String, ShellEntryOverride>()
        layers.forEach { layer ->
            layer.entries.forEach { (key, override) ->
                if (override.title == null && override.order == null && override.visible == null) return@forEach
                val current = out[key] ?: ShellEntryOverride()
                out[key] = ShellEntryOverride(
                    title = override.title ?: current.title,
                    order = override.order ?: current.order,
                    visible = override.visible ?: current.visible,
                )
            }
        }
        return out
    }

    private fun ManifestSection.toComposed() = ComposedSection(
        id = id,
        type = type,
        title = title,
        columns = columns,
        source = source,
        pagingParam = pagingParam,
        pageSize = pageSize,
        loadMore = loadMore,
        cacheTtlSec = cacheTtlSec,
    )

    /** 锁定项：内置布局里的 locked 入口（TV 设置 / 手机我的）。 */
    private fun isLocked(key: String, form: ShellForm): Boolean =
        ShellLayouts.base(form).pages.firstOrNull { it.key == key }?.locked == true

    private fun isBuiltInKey(key: String, form: ShellForm): Boolean =
        ShellLayouts.base(form).pages.any { it.key == key }

    /** 条件求值；任何异常 / 未知取值一律按可见处理。 */
    fun evaluate(condition: ManifestCondition?, context: ShellConditionContext): Boolean {
        if (condition == null) return true
        return try {
            when (condition) {
                is ManifestCondition.Capability -> context.capability(condition.name)
                is ManifestCondition.Setting -> {
                    val current = context.setting(condition.key) ?: return true
                    current == condition.equals
                }
                is ManifestCondition.Mode -> context.mode() == condition.value
                is ManifestCondition.Form -> context.form() == condition.value
                is ManifestCondition.AllOf -> condition.items.all { evaluate(it, context) }
                is ManifestCondition.AnyOf -> condition.items.any { evaluate(it, context) }
                is ManifestCondition.Not -> !evaluate(condition.item, context)
            }
        } catch (error: Throwable) {
            true
        }
    }
}

/** ShellForm → manifest forms 字段的取值（与 PageRequest.FORM_* 对齐）。 */
fun ShellForm.manifestValue(): String = when (this) {
    ShellForm.TV -> "tv"
    ShellForm.PHONE_PORTRAIT -> "phone_portrait"
    ShellForm.PHONE_LANDSCAPE -> "phone_landscape"
}
