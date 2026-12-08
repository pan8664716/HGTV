// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.host

import android.content.Context
import com.hgtv.star.player.api.KernelErrorCode
import com.hgtv.star.player.api.PlayerApi
import com.hgtv.star.player.api.PlayerKernelFactory
import java.io.File

/**
 * 动态内核的加载结果。
 *
 * 必须把 [classLoader] 一直持有到内核 release 之后；classloader 被 GC 掉并不会
 * 卸载类，但会让后续反射 / 资源查找失败，所以由 [KernelHandle] 持有。
 */
class LoadedKernel(
    val factory: PlayerKernelFactory,
    val installation: KernelInstallation,
    val classLoader: ClassLoader,
)

/**
 * 从已安装目录加载一个动态内核。
 *
 * 只做“类加载 + 工厂实例化 + ABI 校验”，不创建播放器；创建与初始化由
 * [KernelHost.create] 负责。
 */
object DynamicKernelLoader {
    /**
     * 同一个安装目录只创建一个 ClassLoader。
     *
     * libmpv 这类 JNI 会在静态初始化里 `System.loadLibrary`；Android 的 linker 不允许
     * 同一个绝对路径的 .so 被两个 ClassLoader 分别加载。以前每次 create 都新建
     * ChildFirstDexClassLoader，第二个 MPV 实例必然 UnsatisfiedLinkError，然后被静默
     * 回落到 system——用户看到的就是“设置切了 MPV，播放页还是旧内核”。
     */
    private val cache = HashMap<String, LoadedKernel>()

    fun load(context: Context, installation: KernelInstallation): LoadedKernel {
        val cacheKey = installation.directory.absolutePath
        synchronized(cache) {
            cache[cacheKey]?.let { return it }
            val manifest = installation.manifest
            val compatibility = KernelCompatibility.evaluate(manifest)
            if (!compatibility.compatible) {
                throw KernelLoadException(
                    compatibility.reasonCode ?: KernelErrorCode.KERNEL_INCOMPATIBLE,
                    compatibility.reason ?: "内核与当前设备不兼容",
                )
            }
            if (manifest.apiVersion != PlayerApi.VERSION) {
                throw KernelLoadException(
                    KernelErrorCode.KERNEL_API_MISMATCH,
                    "内核接口版本 ${manifest.apiVersion}，当前应用需要 ${PlayerApi.VERSION}",
                )
            }
            val artifact = installation.artifact
            if (!artifact.isFile) {
                throw KernelLoadException(
                    KernelErrorCode.KERNEL_NOT_INSTALLED,
                    "内核包不存在：${artifact.absolutePath}",
                )
            }
            if (manifest.entryClass.isBlank()) {
                throw KernelLoadException(
                    KernelErrorCode.KERNEL_LOAD_FAILED,
                    "内核缺少 entryClass",
                )
            }

            val optimized = optimizedDir(context, manifest)
            optimized.mkdirs()
            val nativeDir = nativeDir(installation)
            val parent = PlayerKernelFactory::class.java.classLoader
                ?: DynamicKernelLoader::class.java.classLoader
                ?: ClassLoader.getSystemClassLoader()
            val loader = ChildFirstDexClassLoader(
                dexPath = artifact.absolutePath,
                optimizedDirectory = optimized,
                librarySearchPath = nativeDir,
                parent = parent,
            )

            val factory = try {
                val type = Class.forName(manifest.entryClass, true, loader)
                if (!PlayerKernelFactory::class.java.isAssignableFrom(type)) {
                    throw KernelLoadException(
                        KernelErrorCode.KERNEL_LOAD_FAILED,
                        "入口类没有实现 PlayerKernelFactory：${manifest.entryClass}",
                    )
                }
                type.getDeclaredConstructor().newInstance() as PlayerKernelFactory
            } catch (problem: KernelLoadException) {
                throw problem
            } catch (problem: Throwable) {
                throw KernelLoadException(
                    KernelErrorCode.KERNEL_LOAD_FAILED,
                    "内核入口加载失败：${problem.message.orEmpty()}",
                    problem,
                )
            }

            if (factory.apiVersion() != PlayerApi.VERSION) {
                throw KernelLoadException(
                    KernelErrorCode.KERNEL_API_MISMATCH,
                    "工厂接口版本 ${factory.apiVersion()}，当前应用需要 ${PlayerApi.VERSION}",
                )
            }
            val descriptor = factory.descriptor()
            if (descriptor.id() != manifest.id) {
                throw KernelLoadException(
                    KernelErrorCode.KERNEL_LOAD_FAILED,
                    "工厂 id=${descriptor.id()} 与 kernel.json id=${manifest.id} 不一致",
                )
            }
            KernelLog.info("Loaded dynamic kernel ${manifest.id} ${manifest.versionName} from ${artifact.name}")
            val loaded = LoadedKernel(factory, installation, loader)
            cache[cacheKey] = loaded
            return loaded
        }
    }

    /** 安装 / 卸载 / 更新后丢掉对应 classloader；null 表示全部清空。 */
    fun invalidate(id: String? = null) {
        synchronized(cache) {
            if (id == null) {
                cache.clear()
                return
            }
            val stale = cache.entries
                .filter { it.value.installation.manifest.id == id }
                .map { it.key }
            stale.forEach(cache::remove)
        }
    }

    private fun optimizedDir(context: Context, manifest: KernelManifest): File {
        val base = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            context.codeCacheDir
        } else {
            context.getDir("kernel-opt", Context.MODE_PRIVATE)
        }
        return File(base, "kernel-${manifest.id}-${manifest.versionCode}")
    }

    private fun nativeDir(installation: KernelInstallation): File? {
        val abi = KernelCompatibility.primaryAbi()
        if (abi.isBlank()) return null
        val dir = File(installation.directory, "lib/$abi")
        return dir.takeIf { it.isDirectory }
    }
}
