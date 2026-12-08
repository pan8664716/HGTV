// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.shell

/** 详情页模块的渲染区：头部信息区、正文区、底部大块（选集 / 相关 / 作者）。 */
enum class DetailSlot { HEADER, BODY, BOTTOM }

/**
 * 详情页模块注册表。
 *
 * 每个模块只声明「key、显示名、渲染区、默认是否显示、是否主链路」；
 * TV 与手机各自按 [slot] 把模块放进自己的版面，不再各自维护一份 if 列表。
 *
 * [essential] 的模块（播放 / 选集）不参与界面定制的开关：关掉会让用户无法播放或换集。
 */
data class DetailModule(
    val key: String,
    val title: String,
    val slot: DetailSlot,
    val defaultVisible: Boolean = true,
    val essential: Boolean = false,
)

/** 解析后的模块状态：注册表条目 + 当前是否显示。 */
data class DetailModuleState(
    val module: DetailModule,
    val visible: Boolean,
)

object DetailModules {
    val SYNOPSIS = DetailModule(
        key = "detail.synopsis",
        title = "简介",
        slot = DetailSlot.HEADER,
    )
    val EPISODES = DetailModule(
        key = "detail.episodes",
        title = "选集",
        slot = DetailSlot.BOTTOM,
        essential = true,
    )
    val AUTHOR = DetailModule(
        key = "detail.author",
        title = "作者作品",
        slot = DetailSlot.BOTTOM,
    )
    val RELATED = DetailModule(
        key = "detail.related",
        title = "相关剧集",
        slot = DetailSlot.BOTTOM,
    )
    val PLUGIN_EXTENSIONS = DetailModule(
        key = "detail.plugin_extensions",
        title = "平台扩展",
        slot = DetailSlot.BOTTOM,
    )

    /** 顺序即手机正文的默认摆放顺序；TV 的底部大块由版面自己决定互斥关系。 */
    val ALL = listOf(SYNOPSIS, EPISODES, AUTHOR, RELATED, PLUGIN_EXTENSIONS)

    /** 界面定制里可开关的模块；主链路（选集）不在其中。 */
    val CONFIGURABLE = ALL.filterNot { it.essential }

    fun byKey(key: String): DetailModule? = ALL.firstOrNull { it.key == key }
}
