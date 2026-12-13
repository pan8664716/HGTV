// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

/** 电视搜索页用哪一套键盘。未选择过时默认使用内建键盘。 */
enum class SearchKeyboard(val storedValue: String, val label: String) {
    /** 内建自绘键盘（旧值 "hongguo" 保持不变：落盘值不能改，否则旧设置会回落到系统输入法）。 */
    BUILTIN("hongguo", "HG键盘"),
    SYSTEM("system", "系统输入法");

    companion object {
        fun fromStored(value: String?) = entries.firstOrNull { it.storedValue == value } ?: BUILTIN
    }
}
