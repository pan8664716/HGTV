// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shell

import android.content.Context
import com.hgtv.star.core.shell.CardSpacing
import com.hgtv.star.core.shell.CardSpec
import com.hgtv.star.core.shell.ShellEntryOverride
import com.hgtv.star.core.shell.ShellForm
import com.hgtv.star.core.shell.ShellLayout
import com.hgtv.star.core.shell.ShellLayoutCodec
import com.hgtv.star.core.shell.ShellLayoutLayer
import com.hgtv.star.core.shell.ShellLayoutResolver
import com.hgtv.star.core.shell.ShellLayouts
import com.hgtv.star.core.shell.DetailModules
import com.hgtv.star.core.shell.ShellSection

/**
 * 壳应用布局覆盖层的读写入口。
 *
 * 只落盘「名称 / 顺序」两类覆盖；页面显隐仍由书库的 `hiddenNav` / `hiddenHome`
 * 负责（备份恢复、旧开关、TV 与手机共用同一份显隐，不在这里再造第二份）。
 *
 * 键分三层：插件声明层目前为空（预留给插件清单），全局层是三端共用，
 * 形态层按 TV / 手机竖屏 / 手机横屏分别覆盖。当前 UI 只编辑全局层。
 */
class ShellConfigStore private constructor(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun layout(form: ShellForm): ShellLayout {
        val base = ShellLayouts.base(form)
        val global = globalLayer()
        val formLayer = ShellLayoutCodec.decode(prefs.getString(formKey(form), null))
        return ShellLayout(
            pages = ShellLayoutResolver.resolve(base.pages, global, formLayer),
            homeColumns = ShellLayoutResolver.resolve(base.homeColumns, global, formLayer),
        )
    }

    /** 改名；空白或改回出厂名时删除覆盖。 */
    fun rename(form: ShellForm, key: String, title: String) {
        val baseTitle = ShellLayouts.baseTitle(form, key) ?: return
        val clean = title.trim().take(ShellLayoutResolver.MAX_TITLE_LENGTH)
        val layer = globalLayer().entries.toMutableMap()
        val current = layer[key] ?: ShellEntryOverride()
        val next = if (clean.isEmpty() || clean == baseTitle) {
            current.copy(title = null)
        } else {
            current.copy(title = clean)
        }
        if (next.title == null && next.order == null) layer.remove(key) else layer[key] = next
        writeGlobal(ShellLayoutLayer(layer))
    }

    /**
     * 在所属分组内上移 / 下移一格（[delta] = -1 / +1）。
     *
     * 顺序写入**形态层**：TV 与手机的页面集合不同（TV 有搜索 / 设置，手机有推荐 / 我的），
     * 在手机上挪动底栏不应把电视导航栏一起改乱；名称仍写全局层，三端共用。
     *
     * 移动后把整组的 order 重写成 0..n-1，后续插入或删除项时顺序仍然确定。
     */
    fun move(form: ShellForm, section: ShellSection, key: String, delta: Int) {
        if (delta == 0) return
        val layout = layout(form)
        val list = when (section) {
            ShellSection.PAGE -> layout.pages
            ShellSection.HOME_COLUMN -> layout.homeColumns
        }
        val from = list.indexOfFirst { it.key == key }
        val to = from + delta
        if (from < 0 || to !in list.indices) return
        val ordered = list.map { it.key }.toMutableList()
        ordered.removeAt(from)
        ordered.add(to, key)
        val layer = formLayer(form).entries.toMutableMap()
        ordered.forEachIndexed { index, itemKey ->
            layer[itemKey] = (layer[itemKey] ?: ShellEntryOverride()).copy(order = index)
        }
        writeForm(form, ShellLayoutLayer(layer))
    }

    /** 海报卡样式：圆角与类型标签，三端共用。 */
    fun cardSpec(): CardSpec = CardSpec(
        cornerRadiusDp = CardSpec.normalizeCorner(
            prefs.getInt(KEY_CARD_CORNER, CardSpec.DEFAULT_CORNER_DP)
        ),
        showTags = prefs.getBoolean(KEY_CARD_TAGS, true),
        posterAspect = CardSpec.normalizeAspect(
            prefs.getFloat(KEY_CARD_ASPECT, CardSpec.DEFAULT_ASPECT)
        ),
        titleLines = CardSpec.normalizeTitleLines(
            prefs.getInt(KEY_CARD_TITLE_LINES, 1)
        ),
        spacing = CardSpacing.fromStored(prefs.getString(KEY_CARD_SPACING, null)),
    )

    fun setCardCorner(radiusDp: Int) {
        prefs.edit().putInt(KEY_CARD_CORNER, CardSpec.normalizeCorner(radiusDp)).apply()
    }

    fun setCardTags(show: Boolean) {
        prefs.edit().putBoolean(KEY_CARD_TAGS, show).apply()
    }

    fun setCardAspect(aspect: Float) {
        prefs.edit().putFloat(KEY_CARD_ASPECT, CardSpec.normalizeAspect(aspect)).apply()
    }

    fun setCardTitleLines(lines: Int) {
        prefs.edit().putInt(KEY_CARD_TITLE_LINES, CardSpec.normalizeTitleLines(lines)).apply()
    }

    fun setCardSpacing(spacing: CardSpacing) {
        prefs.edit().putString(KEY_CARD_SPACING, spacing.name).apply()
    }

    /** 详情页模块是否显示；形态层优先，其次全局层，最后用注册表默认值。 */
    fun moduleVisible(form: ShellForm, key: String): Boolean =
        formLayer(form).entries[key]?.visible
            ?: globalLayer().entries[key]?.visible
            ?: DetailModules.byKey(key)?.defaultVisible
            ?: true

    /** 解析后的详情模块列表，供渲染层按 [DetailModules.ALL] 的顺序使用。 */
    fun detailModules(form: ShellForm): List<com.hgtv.star.core.shell.DetailModuleState> =
        DetailModules.ALL.map { module ->
            com.hgtv.star.core.shell.DetailModuleState(
                module = module,
                visible = moduleVisible(form, module.key),
            )
        }

    /** 详情页模块开关写全局层：电视与手机共用同一份。 */
    fun setModuleVisible(form: ShellForm, key: String, visible: Boolean) {
        if (DetailModules.CONFIGURABLE.none { it.key == key }) return
        val layer = globalLayer().entries.toMutableMap()
        layer[key] = (layer[key] ?: ShellEntryOverride()).copy(visible = visible)
        writeGlobal(ShellLayoutLayer(layer))
    }

    /** 清除当前形态这一组入口的名称与顺序覆盖；显隐不受影响。 */
    fun reset(form: ShellForm) {
        val keys = ShellLayouts.pages(form).map { it.key }.toSet() +
            ShellLayouts.homeColumns().map { it.key } +
            DetailModules.CONFIGURABLE.map { it.key }
        val global = globalLayer().entries.filterKeys { it !in keys }
        writeGlobal(ShellLayoutLayer(global))
        val formLayer = formLayer(form).entries.filterKeys { it !in keys }
        writeForm(form, ShellLayoutLayer(formLayer))
    }

    /** 用户全局覆盖层（三端共用），供 ShellLayoutComposer 组装用户层。 */
    fun globalLayer(): ShellLayoutLayer =
        ShellLayoutCodec.decode(prefs.getString(KEY_GLOBAL, null))

    private fun writeGlobal(layer: ShellLayoutLayer) {
        prefs.edit().apply {
            if (layer.isEmpty()) remove(KEY_GLOBAL)
            else putString(KEY_GLOBAL, ShellLayoutCodec.encode(layer))
        }.apply()
    }

    /** 形态覆盖层，供 ShellLayoutComposer 组装用户层。 */
    fun formLayer(form: ShellForm): ShellLayoutLayer =
        ShellLayoutCodec.decode(prefs.getString(formKey(form), null))

    private fun writeForm(form: ShellForm, layer: ShellLayoutLayer) {
        prefs.edit().apply {
            if (layer.isEmpty()) remove(formKey(form))
            else putString(formKey(form), ShellLayoutCodec.encode(layer))
        }.apply()
    }

    private fun formKey(form: ShellForm): String = when (form) {
        ShellForm.TV -> KEY_TV
        ShellForm.PHONE_PORTRAIT -> KEY_PHONE_PORTRAIT
        ShellForm.PHONE_LANDSCAPE -> KEY_PHONE_LANDSCAPE
    }

    companion object {
        private const val PREFS_NAME = "shell_layout"
        private const val KEY_GLOBAL = "global_v1"
        private const val KEY_TV = "form_tv_v1"
        private const val KEY_PHONE_PORTRAIT = "form_phone_portrait_v1"
        private const val KEY_PHONE_LANDSCAPE = "form_phone_landscape_v1"
        private const val KEY_CARD_CORNER = "card_corner_dp"
        private const val KEY_CARD_TAGS = "card_show_tags"
        private const val KEY_CARD_ASPECT = "card_poster_aspect"
        private const val KEY_CARD_TITLE_LINES = "card_title_lines"
        private const val KEY_CARD_SPACING = "card_spacing"

        @Volatile
        private var instance: ShellConfigStore? = null

        fun get(context: Context): ShellConfigStore =
            instance ?: synchronized(this) {
                instance ?: ShellConfigStore(context.applicationContext).also { instance = it }
            }
    }
}
