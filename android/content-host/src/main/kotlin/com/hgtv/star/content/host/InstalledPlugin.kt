// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.host

import android.os.Build
import java.io.File

/** 已落盘的一个插件版本。 */
data class InstalledPlugin(
    val manifest: PluginManifest,
    val directory: File,
) {
    val dexFile: File get() = File(directory, "classes.dex")
    /** 包内布局清单；缺失时 null（壳回退内置布局）。 */
    val layoutFile: File? get() = File(directory, LayoutManifest.DEFAULT_FILE_NAME).takeIf { it.isFile }
    val nativeLibDir: File?
        get() {
            val abi = if (Build.VERSION.SDK_INT >= 21) {
                Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
            } else {
                @Suppress("DEPRECATION")
                Build.CPU_ABI.orEmpty()
            }
            if (abi.isEmpty()) return null
            return File(directory, "lib/$abi").takeIf { it.isDirectory }
        }
}

/** 插件加载结果；失败也保留下来给调试面板看。 */
data class PluginStatus(
    val id: String,
    val name: String,
    val version: String,
    val apiVersion: Int,
    val path: String,
    val loaded: Boolean,
    val error: String = "",
)
