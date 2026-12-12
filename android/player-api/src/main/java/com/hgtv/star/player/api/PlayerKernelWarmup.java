// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import android.content.Context;

/**
 * 可选的内核预热钩子。
 *
 * <p>宿主会在**后台线程**调用 {@link #warmup(Context)}，用于提前完成 native 库加载、
 * 解码器类扫描等与主线程无关的准备工作。实现方不得在这里创建必须绑定主线程的
 * Player 实例，也不得回调 {@link KernelListener}。</p>
 *
 * <p>这是独立接口而不是 {@link PlayerKernelFactory} 的新方法：旧插件没有实现它也能
 * 正常加载，宿主用 {@code instanceof} 判断即可。</p>
 */
public interface PlayerKernelWarmup {
    void warmup(Context context) throws Exception;
}
