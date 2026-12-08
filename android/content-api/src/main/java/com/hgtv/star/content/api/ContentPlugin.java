// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/**
 * 动态插件的入口类：必须有无参构造。
 *
 * 宿主用 DexClassLoader 加载 {@code entryClass}，调用 {@link #create(ProviderContext)}
 * 取得 {@link ContentProvider} 后注册。插件只能依赖本模块与 Android / Java 标准库。
 */
public interface ContentPlugin {
    PlatformDescriptor descriptor();

    ContentProvider create(ProviderContext context) throws ContentException;
}
