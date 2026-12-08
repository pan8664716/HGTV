// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

/**
 * 通用内容 ID 校验。
 *
 * 红果是纯数字，但插件可能用 `huangguo-123` / `uuid` 这类不透明串。历史、收藏与缓存
 * 只把它当键，不做数学运算，因此这里统一放宽；平台自己的解析器仍按各自协议校验。
 *
 * 不允许冒号：播放地址缓存键用 `:` 分隔集 id / 档位（见 `PlaybackCache`），
 * 平台 id 里带冒号会让 `invalidateUrlById` 截错集。
 */
object ContentId {
    private val PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")

    fun valid(value: String?): Boolean = value != null && PATTERN.matches(value)
}
