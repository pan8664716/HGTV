// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shell

import android.app.Activity
import com.hgtv.star.core.shell.ShellForm

/**
 * 一种形态的入口 renderer。
 *
 * `app` 的 LaunchActivity 只问工厂「这个形态的主界面是哪一个 Activity」，
 * 不再直接 import `TvMainActivity` / `PhoneMainActivity`。后续把页面实现
 * 迁进 `feature-shell` 时，工厂仍然是唯一的形态选择点。
 */
interface ShellRenderer {
    val form: ShellForm
    val mainActivity: Class<out Activity>
}

object ShellRendererFactory {
    private val renderers = LinkedHashMap<ShellForm, ShellRenderer>()

    @Synchronized
    fun register(renderer: ShellRenderer) {
        renderers[renderer.form] = renderer
    }

    @Synchronized
    fun of(form: ShellForm): ShellRenderer? = renderers[form]

    fun mainActivityOf(form: ShellForm): Class<out Activity>? = of(form)?.mainActivity
}
