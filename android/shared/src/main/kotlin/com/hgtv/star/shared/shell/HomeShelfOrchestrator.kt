// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.shell

/**
 * 首页编排的纯函数（协议文档 §4.5）：清单 `home` 段对首页剧架的编排。
 *
 * 语义：
 * * **本机栏**：`localColumns` 声明顺序与取舍——非空 = 按声明顺序重排（声明里不存在的 key 忽略）；
 *   空数组 = 隐藏全部本机栏；manifest 无 home 段 = 用壳现状（ShellConfigStore 顺序）。
 *   用户 hiddenHome 开关独立生效，编排只管顺序与取舍。
 * * **插件剧架**：`shelves` 里 `source.type=="home"` 的 `params.shelfId` 声明插件剧架的
 *   顺序与取舍——声明之外的剧架**按原顺序追加**（不静默丢内容，宁可多显示）。
 */
object HomeShelfOrchestrator {

    /** 本机栏编排结果。 */
    data class LocalOrder(
        val keys: List<String>,
        /** true = 清单未提供 home 段，沿用壳现状（不走编排）。 */
        val passthrough: Boolean,
    )

    fun localOrder(
        manifestHome: ManifestHome?,
        availableKeys: List<String>,
    ): LocalOrder {
        if (manifestHome == null) return LocalOrder(availableKeys, passthrough = true)
        val declared = manifestHome.localColumns
        if (declared.isEmpty()) return LocalOrder(emptyList(), passthrough = false)
        val keys = declared.filter { it in availableKeys }
        return LocalOrder(keys, passthrough = false)
    }

    /** 插件剧架编排结果：按清单 shelfId 声明排序；未声明的按原顺序追加。 */
    fun genericOrder(
        manifestHome: ManifestHome?,
        genericShelfIds: List<String>,
    ): List<String> {
        val wanted = manifestHome?.shelves
            ?.mapNotNull { section ->
                if (section.source?.type == "home") section.source.params["shelfId"]?.takeIf { it.isNotEmpty() } else null
            }
            .orEmpty()
        if (wanted.isEmpty()) return genericShelfIds
        val known = wanted.filter { it in genericShelfIds }.toSet()
        val ordered = wanted.filter { it in genericShelfIds }
        val rest = genericShelfIds.filterNot { it in known }
        return ordered + rest
    }
}
