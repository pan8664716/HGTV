// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.data

import com.hgtv.star.content.api.ContentPluginRegistry
import com.hgtv.star.content.api.ImageUrlRewriteProvider

/**
 * 封面改写的壳侧出口：交给当前活跃平台的 [ImageUrlRewriteProvider]。
 *
 * 平台未实现（第三方域名 / 无清单能力）时原样返回——壳层不再内置任何平台的
 * CDN 改写规则（架构审核 C1：红果换 CDN 模板只换插件包即可，不再发版）。
 */
object CoverUrlRewrite {
    fun rewrite(url: String): String {
        if (url.isBlank()) return url
        val provider = runCatching {
            val registry = ContentPluginRegistry.global()
            registry.get(registry.activeId)?.provider
        }.getOrNull() as? ImageUrlRewriteProvider ?: return url
        return runCatching { provider.rewriteCoverUrl(url) }.getOrNull() ?: url
    }
}
