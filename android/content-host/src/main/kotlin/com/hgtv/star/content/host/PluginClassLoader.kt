// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.host

import dalvik.system.DexClassLoader

/**
 * 子优先插件 ClassLoader。
 *
 * 插件可以自带 OkHttp / JSON / 协程实现，避免与宿主版本打架；平台类、Android 框架、
 * SPI 走父加载器，保证 `ContentPlugin` 是同一个 Class 对象。
 *
 * 宿主内部包（core / shared / player / tv / phone / app）**明确拒绝**：插件只能依赖
 * `content-api`。这样宿主重构不会把动态插件一起拖垮，插件也不会绕过 SPI 读写宿主数据。
 *
 * 例外：`trusted=true` 的官方插件（当前只有红果）允许复用 `com.hgtv.star.core.*`。
 * 红果协议、登录态与播放缓存都在 `core` 里，动态插件必须拿到同一个仓库实例，
 * 否则页面用宿主仓库、插件用另一份仓库，登录态会分叉。
 */
class PluginClassLoader(
    dexPath: String,
    optimizedDirectory: String,
    librarySearchPath: String?,
    parent: ClassLoader,
    private val trusted: Boolean = false,
) : DexClassLoader(dexPath, optimizedDirectory, librarySearchPath, parent) {

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        if (denied(name)) {
            throw ClassNotFoundException("插件不得依赖宿主内部类: $name")
        }
        if (parentFirst(name)) return super.loadClass(name, resolve)
        synchronized(this) {
            findLoadedClass(name)?.let { loaded ->
                if (resolve) resolveClass(loaded)
                return loaded
            }
            val local = runCatching { findClass(name) }.getOrNull()
            if (local != null) {
                if (resolve) resolveClass(local)
                return local
            }
            return super.loadClass(name, resolve)
        }
    }

    private fun parentFirst(name: String): Boolean =
        name.startsWith("java.") ||
            name.startsWith("javax.") ||
            name.startsWith("android.") ||
            name.startsWith("androidx.") ||
            name.startsWith("dalvik.") ||
            name.startsWith("kotlin.") ||
            name.startsWith("kotlinx.") ||
            name.startsWith("org.json.") ||
            name.startsWith("org.xmlpull.") ||
            name.startsWith("com.hgtv.star.content.api.")

    private fun denied(name: String): Boolean =
        name.startsWith("com.hgtv.star.") &&
            !name.startsWith("com.hgtv.star.content.api.") &&
            !name.startsWith("com.hgtv.star.content.plugin.") &&
            !(trusted && name.startsWith("com.hgtv.star.core."))
}
