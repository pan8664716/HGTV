// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import android.util.Log
import com.hgtv.star.player.api.KernelLogger

/** 宿主统一日志出口。动态内核通过 [KernelLogger] 写到这里，方便一起关停 / 过滤。 */
object KernelLog {
    private const val TAG = "HGTV-KERNEL"

    @Volatile
    var verbose: Boolean = false

    fun debug(message: String) {
        if (verbose) Log.d(TAG, message)
    }

    fun info(message: String) = Log.i(TAG, message)

    fun warn(message: String, problem: Throwable? = null) {
        Log.w(TAG, message, problem)
    }

    fun error(message: String, problem: Throwable? = null) {
        Log.e(TAG, message, problem)
    }

    val logger: KernelLogger = object : KernelLogger {
        override fun log(level: Int, tag: String, message: String, error: Throwable?) {
            val text = "${tag}: $message"
            when (level) {
                KernelLogger.DEBUG -> debug(text)
                KernelLogger.INFO -> info(text)
                KernelLogger.WARN -> warn(text, error)
                else -> error(text, error)
            }
        }
    }
}
