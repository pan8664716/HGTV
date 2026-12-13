// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

/**
 * 内容类型的用户偏好（备份 / 搜索历史里存的那个"看哪一类"设置）。
 *
 * 壳层只认 [storedValue] 与 [label]；平台私有的搜索 tab 编号与目录路由段
 * 由各内容平台插件自持（旧红果值 `19` / `11` / `comic-drama` 等已下沉）。
 *
 * [storedValue] 写在本机备份的 `settings.type` 与搜索历史里，**取值不能改**：
 * 旧版本的备份文件里是 `comic` / `short`，读进来必须仍然认得。
 */
enum class ContentType(val storedValue: String, val label: String) {
    COMIC("comic", "漫剧"),
    SHORT("short", "短剧"),
    AI("ai", "AI剧");

    companion object {
        fun fromStored(value: String?) = entries.firstOrNull { it.storedValue == value } ?: COMIC
    }
}
