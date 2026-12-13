// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.shell

import android.content.Context
import com.hgtv.star.content.api.ContentPluginRegistry
import com.hgtv.star.content.api.PlatformDescriptor
import com.hgtv.star.content.api.PlatformSettingsProvider
import com.hgtv.star.content.host.PluginStore
import com.hgtv.star.core.shell.ShellForm
import com.hgtv.star.core.shell.ShellLayoutLayer
import com.hgtv.star.shared.content.ContentService
import com.hgtv.star.shared.content.SourceMode

/**
 * 布局清单的进程内运行时：解析 → 缓存 → 编排 → 插件页提取。
 *
 * 降级链（协议文档 §八）：清单缺失 / 校验失败 → lastGood → 内置布局。
 * 缓存键是 platformId + versionCode + 用户覆盖层摘要 + form：插件更新或用户改布局后自动重算；
 * 同键进程内复用。无清单的插件（现状全部插件）零行为差异——内置路径逐字节等于今天。
 */
object ShellLayoutRuntime {

    /** manifest 路径下提取出的一个插件挂载页（供壳导航 / 我的页消费）。 */
    data class PluginNavPage(
        val platformId: String,
        val pageId: String,
        val key: String,
        val title: String,
        val mount: String,
    )

    private data class CacheEntry(
        val key: String,
        val shell: ComposedShell,
        val model: LayoutManifestModel?,
        val platformId: String,
    )

    @Volatile private var cache: CacheEntry? = null

    /** 编排当前平台的导航树。userLayers 由调用方读 ShellConfigStore（全局层 + 形态层）。 */
    fun composedShell(
        context: Context,
        form: ShellForm,
        userLayers: List<ShellLayoutLayer>,
        /** 显式平台 id；缺省解析当前活跃平台（注册表 → ContentService）。 */
        platformId: String? = null,
    ): ComposedShell {
        val installed = runCatching { PluginStore.installed(context) }.getOrDefault(emptyList())
        val resolvedPlatform = platformId
            ?: runCatching { ContentPluginRegistry.global().activeId }.getOrDefault("")
                .ifBlank { runCatching { ContentService.activeSourceId() }.getOrDefault("") }
        val plugin = installed.firstOrNull { it.manifest.id == resolvedPlatform }
        val descriptor = runCatching {
            ContentPluginRegistry.global().get(resolvedPlatform)?.descriptor
        }.getOrNull()
        val cacheKey = listOf(
            resolvedPlatform,
            plugin?.manifest?.versionCode?.toString() ?: "-",
            layersHash(userLayers),
            form.name,
        ).joinToString("|")
        cache?.let { if (it.key == cacheKey) return it.shell }
        val mode = runCatching { ContentService.mode() }.getOrDefault(SourceMode.SINGLE)
        val raw = plugin?.layoutFile?.let { file -> runCatching { file.readText(Charsets.UTF_8) }.getOrNull() }
        val model = ShellLayoutManifestCache(context).loadWithFallback(resolvedPlatform, raw).model
        val shell = ShellLayoutComposer.compose(
            manifest = model,
            form = form,
            userLayers = userLayers,
            context = conditionContext(descriptor, form, mode),
        )
        cache = CacheEntry(cacheKey, shell, model, resolvedPlatform)
        return shell
    }

    /** manifest 路径下的插件挂载页（按 mount 过滤，已按编排顺序与可见性过滤）。 */
    fun pluginPages(
        context: Context,
        form: ShellForm,
        mount: String,
        platformId: String? = null,
        /** 与 composedShell 相同的覆盖层：保证缓存命中并反映同一份标题 / 显隐。 */
        userLayers: List<ShellLayoutLayer> = emptyList(),
    ): List<PluginNavPage> {
        composedShell(context, form, userLayers, platformId)
        val entry = cache ?: return emptyList()
        return entry.shell.pages
            .filter { it.isPluginPage && it.visible }
            .mapNotNull { page ->
                val manifestPage = entry.model?.navigation?.firstOrNull { it.key == page.key }
                    ?: return@mapNotNull null
                if (manifestPage.mount != mount) return@mapNotNull null
                PluginNavPage(
                    platformId = entry.platformId,
                    pageId = page.key.removePrefix("plugin:"),
                    key = page.key,
                    title = page.title,
                    mount = manifestPage.mount,
                )
            }
    }

    /**
     * 按页 key 取清单页（含 tabs / sections 原始声明）。
     * 无清单 / 无该页返回 null；随 composedShell 缓存。
     */
    fun manifestPage(
        context: Context,
        form: ShellForm,
        key: String,
        platformId: String? = null,
        userLayers: List<ShellLayoutLayer> = emptyList(),
    ): ManifestNavPage? {
        composedShell(context, form, userLayers, platformId)
        return cache?.model?.navigation?.firstOrNull { it.key == key }
    }

    /** 清单是否声明了手机「首页」页（决定 tab 0 内容是剧架首页还是推荐流）。 */
    fun phoneHomeActive(
        context: Context,
        platformId: String? = null,
        userLayers: List<ShellLayoutLayer> = emptyList(),
    ): Boolean {
        val pages = composedShell(context, ShellForm.PHONE_PORTRAIT, userLayers, platformId).pages
        return pages.any { it.key == "home" }
    }

    /** 当前平台的清单 home 段（无清单 / 无 home 段返回 null）；随 composedShell 缓存。 */
    fun manifestHome(
        context: Context,
        platformId: String? = null,
        userLayers: List<ShellLayoutLayer> = emptyList(),
    ): ManifestHome? {
        composedShell(context, ShellForm.TV, userLayers, platformId)
        return cache?.model?.home
    }

    /** 清空进程内缓存（插件重装 / Debug「重载布局」用）。 */
    fun invalidate() {
        cache = null
    }

    /** 条件取值：能力来自平台描述符；设置项来自插件 settings 当前值（取不到按可见）。 */
    private fun conditionContext(
        descriptor: PlatformDescriptor?,
        form: ShellForm,
        mode: SourceMode,
    ): ShellConditionContext = object : ShellConditionContext {
        override fun capability(name: String): Boolean = descriptor?.supports(name) ?: false

        override fun setting(key: String): String? {
            val provider = descriptor?.id?.let { id ->
                runCatching { ContentPluginRegistry.global().get(id)?.provider as? PlatformSettingsProvider }.getOrNull()
            } ?: return null
            return runCatching {
                provider.settings().asSequence()
                    .flatMap { group -> group.getItems().asSequence() }
                    .firstOrNull { it.getId() == key }
                    ?.let { item ->
                        if ("switch" == item.getType()) item.isChecked().toString() else item.getValue().toString()
                    }
            }.getOrNull()
        }

        override fun mode(): String = if (mode == SourceMode.ALL) "all" else "single"
        override fun form(): String = form.manifestValue()
    }

    /** 用户覆盖层摘要：改名 / 排序 / 显隐任一变化都让缓存失效。 */
    private fun layersHash(layers: List<ShellLayoutLayer>): Int = layers.map { layer ->
        layer.entries.entries
            .sortedBy { it.key }
            .joinToString("|") { (key, override) -> "$key=${override.title}:${override.order}:${override.visible}" }
    }.joinToString("#").hashCode()
}
