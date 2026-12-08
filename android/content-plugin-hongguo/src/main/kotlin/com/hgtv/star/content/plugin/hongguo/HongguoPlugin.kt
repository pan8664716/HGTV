// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.hongguo

import com.hgtv.star.content.api.ContentPlugin
import com.hgtv.star.content.api.ContentProvider
import com.hgtv.star.content.api.PlatformDescriptor
import com.hgtv.star.content.api.ProviderContext
import com.hgtv.star.core.ContentRepository
import com.hgtv.star.core.HongguoSigning

/**
 * 红果插件入口。
 *
 * 既可由宿主内置注册，也可作为 `classes.dex` 动态加载。动态加载时优先复用
 * [ProviderContext.getHost] 里的进程仓库，保证插件与页面共用登录态、设备身份与播放缓存；
 * 没有 host 时（单测 / 独立运行）才新建一份仓库。
 */
class HongguoPlugin(
    private val repositoryProvider: (() -> ContentRepository)? = null,
    private val providerDescriptor: PlatformDescriptor = HongguoPlatform.descriptor,
) : ContentPlugin {

    /** DexClassLoader 要求 public 无参构造。 */
    constructor() : this(null)

    constructor(providerDescriptor: PlatformDescriptor) : this(null, providerDescriptor)

    override fun descriptor(): PlatformDescriptor = providerDescriptor

    override fun create(context: ProviderContext): ContentProvider {
        HongguoTls.install()
        installSigner()
        val repository = repositoryProvider?.invoke()
            ?: (context.host as? ContentRepository)
            ?: ContentRepository()
        return HongguoContentProvider({ repository }, providerDescriptor, context.settingsStore)
    }

    /**
     * 签名算法在插件 dex 里；宿主只保留 [HongguoSigning] 接口。
     *
     * 用反射而不是编译期引用，避免宿主 APK 也把签名实现拖进来：
     * 宿主没有 `HongguoSignerImpl`，只有插件 ClassLoader 能找到它。
     */
    private fun installSigner() {
        if (HongguoSigning.isInstalled()) return
        runCatching {
            val type = Class.forName(
                "com.hgtv.star.content.plugin.hongguo.sign.HongguoSignerImpl",
                true,
                javaClass.classLoader,
            )
            val signer = type.getDeclaredConstructor().newInstance() as HongguoSigning.Signer
            HongguoSigning.install(signer)
        }
    }

    companion object {
        /** 供 `ContentPlatforms` 注册内置插件；保留工厂方法，避免外部直接 new。 */
        fun bundled(repositoryProvider: () -> ContentRepository): HongguoPlugin =
            HongguoPlugin(repositoryProvider)
    }
}
