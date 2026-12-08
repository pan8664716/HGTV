// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shell

import android.app.Activity
import com.hgtv.star.core.shell.ShellForm
import com.hgtv.star.phone.PhoneMainActivity
import com.hgtv.star.tv.TvMainActivity

/**
 * 内置三态 renderer 的注册入口。
 *
 * 页面实现已经和工厂同属 `feature-shell`，`app` 不再需要认识
 * `TvMainActivity` / `PhoneMainActivity`；启动时只调用这里一次。
 */
object ShellRenderers {
    private class Entry(
        override val form: ShellForm,
        override val mainActivity: Class<out Activity>,
    ) : ShellRenderer

    @Synchronized
    fun registerDefaults() {
        ShellRendererFactory.register(Entry(ShellForm.TV, TvMainActivity::class.java))
        ShellRendererFactory.register(Entry(ShellForm.PHONE_PORTRAIT, PhoneMainActivity::class.java))
        ShellRendererFactory.register(Entry(ShellForm.PHONE_LANDSCAPE, PhoneMainActivity::class.java))
    }
}
