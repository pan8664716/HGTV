// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.host

import android.content.Context
import android.os.Build
import com.hgtv.star.content.api.ContentApi
import com.hgtv.star.content.api.ContentException
import com.hgtv.star.content.api.ContentPlugin
import com.hgtv.star.content.api.ContentPluginRegistry
import com.hgtv.star.content.api.ProviderContext
import java.io.File

/** 校验一个已落盘插件并注册到全局表；任何失败都归一成 PluginStatus。 */
internal object PluginLoader {
    fun load(
        context: Context,
        installed: InstalledPlugin,
        environment: PluginEnvironment,
    ): PluginStatus {
        val manifest = installed.manifest
        val path = installed.directory.absolutePath
        try {
            require(manifest.minSdk <= Build.VERSION.SDK_INT) {
                "插件要求 Android API ${manifest.minSdk}，当前 ${Build.VERSION.SDK_INT}"
            }
            require(manifest.apiVersion == ContentApi.VERSION) {
                "插件 ABI ${manifest.apiVersion} 与宿主 ${ContentApi.VERSION} 不匹配"
            }
            val optimized = File(context.codeCacheDirOrCache(), "content-plugins/${manifest.id}").apply { mkdirs() }
            val loader = PluginClassLoader(
                installed.dexFile.absolutePath,
                optimized.absolutePath,
                installed.nativeLibDir?.absolutePath,
                ContentPlugin::class.java.classLoader ?: PluginLoader::class.java.classLoader,
                manifest.trusted,
            )
            val type = Class.forName(manifest.entryClass, true, loader)
            require(ContentPlugin::class.java.isAssignableFrom(type)) {
                "入口类没有实现 ContentPlugin"
            }
            val plugin = type.getDeclaredConstructor().newInstance() as ContentPlugin
            val descriptor = plugin.descriptor()
            require(descriptor.id == manifest.id) {
                "插件描述 id=${descriptor.id} 与 manifest id=${manifest.id} 不一致"
            }
            val existing = ContentPluginRegistry.global().get(manifest.id)
            require(existing == null || !existing.descriptor.isBuiltIn) {
                "插件不能覆盖内置平台 ${manifest.id}"
            }
            val pluginDir = File(context.filesDir, "content-plugins/${manifest.id}/data").apply { mkdirs() }
            val cacheDir = File(context.cacheDir, "content-plugins/${manifest.id}").apply { mkdirs() }
            val settingsStore = SharedPrefsPluginSettingsStore(context.applicationContext, manifest.id)
            val provider = plugin.create(
                ProviderContext(
                    environment.appVersion,
                    Build.VERSION.SDK_INT,
                    environment.deviceProfile,
                    cacheDir,
                    pluginDir,
                    environment.logger,
                    environment.host ?: context.applicationContext,
                    settingsStore,
                )
            )
            ContentPluginRegistry.global().register(descriptor, provider)
            environment.logger.log(TAG, "已加载内容插件 ${manifest.id}@${manifest.version}", null)
            return PluginStatus(
                id = manifest.id,
                name = manifest.name,
                version = manifest.version,
                apiVersion = manifest.apiVersion,
                path = path,
                loaded = true,
            )
        } catch (error: Throwable) {
            val message = when (error) {
                is ContentException -> "${error.code}: ${error.message}"
                else -> error.message ?: error.javaClass.simpleName
            }
            environment.logger.log(TAG, "内容插件加载失败 ${manifest.id}: $message", error)
            return PluginStatus(
                id = manifest.id,
                name = manifest.name,
                version = manifest.version,
                apiVersion = manifest.apiVersion,
                path = path,
                loaded = false,
                error = message,
            )
        }
    }

    private const val TAG = "ContentPlugin"
}

private fun Context.codeCacheDirOrCache(): File =
    if (Build.VERSION.SDK_INT >= 21) codeCacheDir else cacheDir
