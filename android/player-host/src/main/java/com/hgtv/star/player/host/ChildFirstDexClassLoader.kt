// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import dalvik.system.DexClassLoader
import java.io.File

/**
 * 子优先 classloader。
 *
 * 动态内核可能自带 ExoPlayer / Media3 / IJK 的类，而宿主自己也有一份 ExoPlayer。
 * 如果按默认的“父优先”，插件里的 `com.google.android.exoplayer2.*` 会解析到宿主的
 * 2.19.1，插件想要的版本就永远加载不到；反过来，插件也会因为缺少宿主没有的类而崩。
 *
 * 因此只把**平台类、插件 API、Kotlin 运行时**交给父加载器，其余全部先查插件自己的
 * dex。这样 `com.google.android.exoplayer2` / `androidx.media3` / `com.example.ijk`
 * 都按插件打包的版本来，两个内核可以在同一进程里共存。
 *
 * 注意：跨 classloader 传递的对象只能是 [com.hgtv.star.player.api] 里的类型或
 * Android / Java 框架类型；插件不要把自定义类型塞进 API 回调。
 */
internal class ChildFirstDexClassLoader(
    dexPath: String,
    optimizedDirectory: File,
    librarySearchPath: File?,
    parent: ClassLoader,
) : DexClassLoader(
    dexPath,
    optimizedDirectory.absolutePath,
    librarySearchPath?.absolutePath,
    parent,
) {

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        synchronized(this) {
            var loaded = findLoadedClass(name)
            if (loaded == null) {
                loaded = if (delegateToParent(name)) {
                    parent?.loadClass(name) ?: throw ClassNotFoundException(name)
                } else {
                    try {
                        findClass(name)
                    } catch (_: ClassNotFoundException) {
                        // 插件没打包这个类时仍允许回落到宿主（例如 androidx.annotation）。
                        parent?.loadClass(name) ?: throw ClassNotFoundException(name)
                    }
                }
            }
            if (resolve) resolveClass(loaded)
            return loaded
        }
    }

    private fun delegateToParent(name: String): Boolean =
        name.startsWith("java.") ||
            name.startsWith("javax.") ||
            name.startsWith("android.") ||
            name.startsWith("dalvik.") ||
            name.startsWith("sun.") ||
            name.startsWith("libcore.") ||
            name.startsWith("org.json.") ||
            name.startsWith("org.w3c.") ||
            name.startsWith("org.xml.") ||
            name.startsWith("kotlin.") ||
            name.startsWith("com.hgtv.star.player.api.")
}
