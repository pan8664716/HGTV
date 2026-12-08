// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import android.content.Context;

/**
 * 内核插件入口。
 *
 * <p>动态内核的 `kernel.json.entryClass` 必须指向一个**公开、无参构造**的
 * 实现类；宿主用 `DexClassLoader` 加载后强转成本接口。</p>
 *
 * <p>内置内核也实现同一接口，由 `:shared` 在启动时注册，因此设置页、错误映射、
 * 能力判断只有一套代码。</p>
 */
public interface PlayerKernelFactory {
    /** 必须等于 {@link PlayerApi#VERSION}，否则宿主拒绝加载。 */
    int apiVersion();

    /** 静态描述。id 必须与 `kernel.json.id` 一致。 */
    PlayerKernelDescriptor descriptor();

    /**
     * 创建一个内核实例。
     *
     * <p>只创建对象，不做耗时初始化；真正的初始化在
     * {@link PlayerKernel#initialize(PlayerKernelConfig, KernelListener)}。</p>
     */
    PlayerKernel create(Context context, PlayerKernelConfig config);
}
