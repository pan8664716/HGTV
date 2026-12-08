// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程级内核实例锁。
 *
 * 动态内核由各自的 DexClassLoader 加载，插件里的 static 字段是**每个 classloader 一份**；
 * 内核包更新 / 重装后新 classloader 会拿到一把新锁，而 libmpv 的原生句柄是进程级的，
 * 旧句柄没销毁时再次 `MPVLib.create` 会直接 SIGSEGV。
 *
 * 这个类由宿主（parent classloader）提供，所有插件共享同一份状态。
 */
public final class KernelInstanceLock {
    private static final ConcurrentHashMap<String, Boolean> HELD = new ConcurrentHashMap<>();

    private KernelInstanceLock() {
    }

    /** 抢占某个内核 id 的单实例锁；已占用返回 false。 */
    public static boolean acquire(String kernelId) {
        return HELD.putIfAbsent(kernelId, Boolean.TRUE) == null;
    }

    /** 释放单实例锁；重复释放是空操作。 */
    public static void release(String kernelId) {
        HELD.remove(kernelId);
    }
}
