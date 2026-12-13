// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.shell

import android.content.Context
import com.hgtv.star.content.host.LayoutManifest

/**
 * layout.json 的「上次良好」缓存与降级链（协议文档 §一 第 4 条、§八 降级链）。
 *
 * 解析链：插件当前 raw → lastGood 缓存 → 内置布局（由 Composer 的 manifest==null 分支兜底）。
 * 插件包更新（stagedUpdate）后 raw 变化：解析成功即刷新缓存，失败继续用上一份可用布局。
 */
class ShellLayoutManifestCache(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun readLastGood(platformId: String): String? =
        prefs.getString(lastGoodKey(platformId), null)

    fun writeLastGood(platformId: String, raw: String) {
        prefs.edit().putString(lastGoodKey(platformId), raw).apply()
    }

    fun clear(platformId: String) {
        prefs.edit().remove(lastGoodKey(platformId)).apply()
    }

    /**
     * 带降级链的入口。
     *
     * @param raw 插件当前的 layout.json 原文（可为 null = 包里没有清单）。
     */
    fun loadWithFallback(platformId: String, raw: String?): ShellLayoutManifestLoader.Result {
        val fresh = ShellLayoutManifestLoader.parse(raw, platformId)
        if (fresh.ok) {
            writeLastGood(platformId, raw!!)
            return fresh
        }
        val lastGood = readLastGood(platformId)
        if (lastGood.isNullOrEmpty()) return fresh
        val fallback = ShellLayoutManifestLoader.parse(lastGood, platformId)
        if (!fallback.ok) {
            // lastGood 也坏了（理论上不该发生）：清掉，交内置布局兜底。
            clear(platformId)
            return fresh
        }
        val notes = fresh.warnings + listOf("layout.json 解析失败，已回退上次良好清单")
        return ShellLayoutManifestLoader.Result(fallback.model, notes)
    }

    private fun lastGoodKey(platformId: String) = "last_good_$platformId"

    companion object {
        private const val PREFS_NAME = "shell-layout-manifest"

        /** 供测试与内容侧复用的大小/版本约束（与 content-host 同源）。 */
        const val MAX_BYTES = LayoutManifest.MAX_BYTES
    }
}
