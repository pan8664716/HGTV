// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.view.Surface

/**
 * P1-01：主播放面的状态管理，从 [SessionPlaybackPlayer] 拆出。
 *
 * 只管 `surface` 字段的读写和有效性判断；kernel 的 `setSurface` / `clearSurface`
 * 调用由 SessionPlaybackPlayer 在正确时机触发（无缝换集有独立时序）。
 */
internal class SurfaceCoordinator {
    private var current: Surface? = null

    /** 当前输出面；可能已失效（Surface 被系统回收）。 */
    val surface: Surface? get() = current

    val hasValidSurface: Boolean get() = current?.isValid == true

    /** 设置输出面；同实例且有效时是空操作。 */
    fun set(surface: Surface?): Surface? {
        val valid = surface?.takeIf { it.isValid }
        if (valid != null && current === valid) return null
        current = valid
        return valid
    }

    /** 清空输出面。 */
    fun clear() {
        current = null
    }

    /** 无缝换集提交：直接覆盖。 */
    fun commit(surface: Surface?) {
        current = surface?.takeIf { it.isValid }
    }
}
