// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import android.os.Handler
import android.os.Looper

internal object MainThread {
    private val handler = Handler(Looper.getMainLooper())

    fun post(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else handler.post(block)
    }
}
